package calcite.world;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Local-cell aquifer from pinned worldgen/terrain.calx, without the upstream vector shortcuts. */
final class TerrainAquifer {
    private static final int NO_SURFACE=-32512, MAX_CELLS=16_777_216;
    private static final int[] SURFACE_OFFSETS={0,0,-2,-1,-1,-1,0,-1,1,-1,-3,0,-2,0,-1,0,1,0,-2,1,-1,1,0,1,1,1};

    record Status(int level,int block) {
        int at(int y,int air) { return y<level?block:air; }
    }

    static final class Limit extends RuntimeException {
        final String kind;
        Limit(String kind,String message) { super(message); this.kind=kind; }
    }

    record Grid(int x,int y,int z) {}
    private static final class Cell {
        final int x,y,z;
        Status learned;
        Cell(int x,int y,int z) { this.x=x; this.y=y; this.z=z; }
    }

    private final TerrainDensity fields;
    private final ClimateRouter.Context context;
    private final WorldgenRandom.XoroshiroPositions random;
    private final int sea,air,water,lava,solid,skipAbove;
    private final Status globalWater, globalLava;
    private final Map<Grid,Cell> cells=new HashMap<>();
    private final Map<Long,Integer> surfaces=new HashMap<>();
    private final Cell[] nearby=new Cell[12], top=new Cell[4];
    private final int[] keys=new int[4];
    // Native band states: 0 unresolved, 1 mixed/max level, 2 exactly uniform.
    private final byte[] bandState,bandHits;
    private final int[] bandLevel,bandFluid;
    private final int bandX,bandY,bandZ,bandWidth,bandHeight,bandDepth;
    private int gridX=Integer.MIN_VALUE,gridY,gridZ;
    private double barrier;
    private boolean marked;

    TerrainAquifer(TerrainDensity fields,long seed,int sea,int air,int water,int lava,int solid,
                   int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        this(fields,seed,sea,air,water,lava,solid,minX,minY,minZ,maxX,maxY,maxZ,null);
    }

    TerrainAquifer(TerrainDensity fields,long seed,int sea,int air,int water,int lava,int solid,
                   int minX,int minY,int minZ,int maxX,int maxY,int maxZ,ClimateRouter.BlendAccess blend) {
        this.fields=fields; this.sea=sea;
        this.air=air; this.water=water; this.lava=lava; this.solid=solid;
        globalWater=new Status(sea,water); globalLava=new Status(-54,lava);
        context=fields.context();
        context.blendAccess(blend);
        random=new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf("minecraft:aquifer").forkPositional();
        // Use native packed-int grid arithmetic for diagnostics before acquiring scratch caches.
        int minGX=(minX-5)>>4, maxGX=((maxX-5)>>4)+1;
        int minGZ=(minZ-5)>>4, maxGZ=((maxZ-5)>>4)+1;
        int sx=maxGX-minGX+1, sy=Math.floorDiv(maxY+1,12)-Math.floorDiv(minY+1,12)+3, sz=maxGZ-minGZ+1;
        int cells=sx*sy*sz;
        if(cells<0) throw new Limit("NegativeArraySizeException",Integer.toString(cells));
        if(cells>MAX_CELLS) throw new Limit("OutOfMemoryError","Java heap space");
        bandX=minGX; bandY=Math.floorDiv(minY+1,12)-1; bandZ=minGZ;
        bandWidth=sx; bandHeight=sy; bandDepth=sz;
        // Pinned stock density graphs are pure with no external blender. Restrict early
        // learning to bounded ordinary grids and the ordinary non-lava ocean fluid.
        int bands=blend==null&&water!=lava&&sx>0&&sx<=16&&sy>0&&sy<=512&&sz>0&&sz<=16&&(long)sx*sy*sz<=8192
                ?sx*sy*sz:0;
        bandState=new byte[bands];bandHits=new byte[bands];bandLevel=new int[bands];bandFluid=new int[bands];
        int minQX=(minGX<<4)>>2, maxQX=((maxGX<<4)+9)>>2;
        int minQZ=(minGZ<<4)>>2, maxQZ=((maxGZ<<4)+9)>>2;
        int qx=maxQX-minQX+1, qz=maxQZ-minQZ+1;
        if(qx<=0 || qz<=0) throw new Limit("IllegalArgumentException","Size must be positive, was: "+qx+"x1x"+qz);
        if(qx>64 || qz>64) throw new Limit("OutOfMemoryError","Java heap space");
        int maxSurface=Integer.MIN_VALUE;
        for(int iz=0;iz<qz;iz++) for(int ix=0;ix<qx;ix++)
            maxSurface=Math.max(maxSurface,surface((minQX+ix)<<2,(minQZ+iz)<<2,true));
        skipAbove=(Math.floorDiv(maxSurface+20,12)+1)*12+10;
    }

    /** From here on, the nonpositive branch is exactly the unmarked global air. */
    int signOnlySkyFloor() { return Math.max(sea, skipAbove == Integer.MAX_VALUE ? skipAbove : skipAbove + 1); }

    boolean marksFluid() { return marked; }

    /** Return the block at a signed density, setting the last block's post-process flag. */
    int substance(int x,int y,int z,float density) {
        marked=false;
        if (density>0f) return solid;
        if (y>skipAbove) return global(y).at(y,air);
        if (y<Math.min(-54,sea)) return lava;

        int gx=(x-5)>>4, gy=Math.floorDiv(y+1,12), gz=(z-5)>>4;
        int band=bandIndex(gx,gy,gz);
        if(band>=0){
            if(bandState[band]==0&&++bandHits[band]==2)checkBand(gx,gy,gz,band);
            if(bandState[band]==2){
                int fluid=y<bandLevel[band]?bandFluid[band]:air;
                // Keep the ordinary nearest/schedule branch at the water/lava boundary.
                if(!(fluid==water&&global(y-1).at(y-1,air)==lava))return fluid;
            }else if(bandState[band]==1&&(long)y>=((long)bandLevel[band])+5){
                // All 12 are air here and each pair's gradient is below -2:
                // no barrier, pressure > 0 or fluid scheduling is possible.
                return air;
            }
        }
        if (gx!=gridX||gy!=gridY||gz!=gridZ) ensureNearby(gx,gy,gz);
        Arrays.fill(keys,Integer.MAX_VALUE);
        for (int i=0;i<nearby.length;i++) {
            Cell cell=nearby[i];
            int dx=cell.x-x,dy=cell.y-y,dz=cell.z-z;
            int key=((dx*dx+dy*dy+dz*dz)<<4)|(15-i);
            for(int slot=0;slot<4;slot++) {
                if (key>=keys[slot]) continue;
                for(int j=3;j>slot;j--) { keys[j]=keys[j-1]; top[j]=top[j-1]; }
                keys[slot]=key; top[slot]=cell;
                break;
            }
        }
        int d1=keys[0]>>4, d2=keys[1]>>4;
        Status a=learn(top[0]);
        int result=a.at(y,air);
        int diff12=d2-d1;
        if (diff12>=45) return result;
        if (diff12>=25) {
            if(result!=air) marked=!a.equals(learn(top[1]));
            return result;
        }
        if (result==water && global(y-1).at(y-1,air)==lava) {
            marked=true;
            return result;
        }
        Status b=learn(top[1]);
        double similarity=similarity(diff12);
        barrier=Double.NaN;
        if (!a.equals(b)&&density+similarity*pressure(x,y,z,a,b)>0.0) return solid;

        int d3=keys[2]>>4, diff13=d3-d1, diff23=d3-d2;
        if (diff13<45 || diff23<45) {
            Status c=learn(top[2]);
            if (diff13<25&&!a.equals(c)&&density+similarity*similarity(diff13)*pressure(x,y,z,a,c)>0.0) return solid;
            if (diff23<25&&!b.equals(c)&&density+similarity*similarity(diff23)*pressure(x,y,z,b,c)>0.0) return solid;
            if (result!=air) marked=!a.equals(b)||(diff23<45&&!b.equals(c))||(diff13<45&&!a.equals(c));
        } else if (result!=air) {
            marked=!a.equals(b);
        }
        if (result!=air && !marked && diff13<45 && (keys[3]>>4)-d1<45)
            marked=!a.equals(learn(top[3]));
        return result;
    }

    private double pressure(int x,int y,int z,Status a,Status b) {
        int va=a.at(y,air), vb=b.at(y,air);
        if ((va==lava&&vb==water)||(va==water&&vb==lava)) return 2.0;
        int delta=Math.abs(a.level-b.level);
        if (delta==0) return 0.0;
        double above=y+0.5-(a.level+b.level)*0.5;
        double toward=delta/2.0-Math.abs(above);
        double gradient;
        if (above>0.0) gradient=toward>0.0?toward/1.5:toward/2.5;
        else {
            double center=3.0+toward;
            gradient=center>0.0?center/3.0:center/10.0;
        }
        double adjustment=0.0;
        if (!(gradient < -2.0) && !(gradient > 2.0)) {
            if (Double.isNaN(barrier)) barrier=sample(TerrainDensity.BARRIER,x,y,z);
            adjustment=barrier;
        }
        return 2.0*(adjustment+gradient);
    }

    private int bandIndex(int gx,int gy,int gz) {
        if(bandState.length==0)return -1;
        int ix=gx-bandX,iy=gy-bandY,iz=gz-bandZ;
        if(ix<0||ix>=bandWidth-1||iy<1||iy>=bandHeight-1||iz<0||iz>=bandDepth-1)return -1;
        return (iy*bandDepth+iz)*bandWidth+ix;
    }

    private void checkBand(int gx,int gy,int gz,int band) {
        if(gx!=gridX||gy!=gridY||gz!=gridZ)ensureNearby(gx,gy,gz);
        Status first=learn(nearby[0]);int max=first.level;boolean uniform=true;
        for(int i=1;i<nearby.length;i++){
            Status status=learn(nearby[i]);
            max=Math.max(max,status.level);
            if(uniform&&!first.equals(status))uniform=false;
        }
        bandState[band]=(byte)(uniform?2:1);
        bandLevel[band]=max;
        if(uniform)bandFluid[band]=first.block;
    }

    private void ensureNearby(int gx,int gy,int gz) {
        int i=0;
        for(int dx=0;dx<2;dx++) for(int dy=-1;dy<2;dy++) for(int dz=0;dz<2;dz++) {
            Grid p=new Grid(gx+dx,gy+dy,gz+dz);
            Cell cell=cells.get(p);
            if(cell==null) {
                var source=random.at(p.x,p.y,p.z);
                int x=p.x*16+source.nextInt(10), y=p.y*12+source.nextInt(9), z=p.z*16+source.nextInt(10);
                // The original caches packed BlockPos values: 26 signed horizontal bits, 12 vertical.
                cell=new Cell((x<<6)>>6,(y<<20)>>20,(z<<6)>>6);
                cells.put(p,cell);
            }
            nearby[i++]=cell;
        }
        gridX=gx; gridY=gy; gridZ=gz;
    }

    private Status learn(Cell p) {
        if(p.learned==null) p.learned=fluid(p.x,p.y,p.z);
        return p.learned;
    }

    private Status fluid(int x,int y,int z) {
        Status global=global(y);
        int lowest=Integer.MAX_VALUE;
        boolean centerUnder=false;
        for(int i=0;i<SURFACE_OFFSETS.length;i+=2) {
            int level=surface(x+16*SURFACE_OFFSETS[i],z+16*SURFACE_OFFSETS[i+1],false);
            int adjusted=level+8;
            if(i==0 && y-12>adjusted) return global;
            boolean pokes=y+12>adjusted;
            if(i==0 || pokes) {
                Status atSurface=global(adjusted);
                if(atSurface.at(adjusted,air)!=air) {
                    if(i==0) centerUnder=true;
                    if(pokes) return atSurface;
                }
            }
            lowest=Math.min(lowest,level);
        }
        int level=NO_SURFACE;
        if(!(sample(TerrainDensity.EXCLUSION,x,y,z)>0f)) {
            double factor=centerUnder?1.0-Math.clamp((lowest+8-y)/64.0,0.0,1.0):0.0;
            double flood=Math.clamp((double)sample(TerrainDensity.FLOODEDNESS,x,y,z),-1.0,1.0);
            double fullyAt=-0.3+((factor-1.0)/-1.0)*(0.8-(-0.3));
            double partlyAt=-0.8+((factor-1.0)/-1.0)*(0.4-(-0.8));
            if(flood-fullyAt>0.0) level=global.level;
            else if(flood-partlyAt>0.0) {
                int cellY=Math.floorDiv(y,40), middle=cellY*40+20;
                float spread=sample(TerrainDensity.SPREAD,x>>4,cellY,z>>4)*10f;
                level=Math.min(lowest,middle+(int)Math.floor(spread/3.0)*3);
            }
        }
        int block=global.block;
        if(level<=-10 && level!=NO_SURFACE && block!=lava &&
                Math.abs((double)sample(TerrainDensity.LAVA,x>>6,Math.floorDiv(y,40),z>>6))>0.3) block=lava;
        return new Status(level,block);
    }

    private int surface(int x,int z,boolean bulk) {
        int qx=(x>>2)<<2, qz=(z>>2)<<2;
        long key=((long)qx<<32)|Integer.toUnsignedLong(qz);
        Integer known=surfaces.get(key);
        if(known!=null) return known;
        float value=bulk?fields.aquiferVolumePoint(context,TerrainDensity.AQUIFER_SURFACE,qx,qz)
                :sample(TerrainDensity.AQUIFER_SURFACE,qx,0,qz);
        int level=(int)Math.floor(value);
        surfaces.put(key,level);
        return level;
    }

    private Status global(int y) { return y<Math.min(-54,sea)?globalLava:globalWater; }
    private float sample(int field,int x,int y,int z) { return fields.aquiferPoint(context,field,x,y,z); }
    private static double similarity(int difference) { return 1.0-difference/25.0; }
}
