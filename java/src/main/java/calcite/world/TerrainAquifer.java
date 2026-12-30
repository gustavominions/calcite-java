package calcite.world;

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
    @FunctionalInterface private interface Positions {
        WorldgenRandomBits at(int x,int y,int z);
    }
    private final Positions random;
    private final int sea,air,water,lava,solid,skipAbove;
    private final Status globalWater, globalLava;
    private final int maxSurface;
    private final boolean preseeded;
    // Native cell_status/locations: a bounded dense Y/Z/X bank for
    // ordinary generation volumes. Retain the scalar map for unusual
    // packed-int diagnostics/out-of-cut internal probes.
    private final int minGX,minGY,minGZ,sizeX,sizeY,sizeZ;
    private final Cell[] cellBank;
    private Map<Grid,Cell> spill;
    private final byte[] bandState;
    private final int[] bandLevel;
    private final Status[] bandFluid;
    private final Map<Long,Integer> pointSurfaces=new HashMap<>();
    private final int surfaceX,surfaceZ,surfaceWidth,surfaceDepth;
    private final int[] bulkSurfaces;
    private final Cell[] nearby=new Cell[12];
    private final int[] nearY=new int[12],distanceKeys=new int[12],horizontalSquared=new int[12];
    private int cachedX,cachedZ;
    private boolean horizontalValid;
    private int gridX=Integer.MIN_VALUE,gridY,gridZ;
    private double barrier;
    private boolean marked;

    TerrainAquifer(TerrainDensity fields,long seed,int sea,int air,int water,int lava,int solid,
                   int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        this(fields,seed,sea,air,water,lava,solid,minX,minY,minZ,maxX,maxY,maxZ,null);
    }

    TerrainAquifer(TerrainDensity fields,long seed,int sea,int air,int water,int lava,int solid,
                   int minX,int minY,int minZ,int maxX,int maxY,int maxZ,ClimateRouter.BlendAccess blend) {
        this(fields,seed,sea,air,water,lava,solid,minX,minY,minZ,maxX,maxY,maxZ,blend,null);
    }

    TerrainAquifer(TerrainDensity fields,long seed,int sea,int air,int water,int lava,int solid,
                   int minX,int minY,int minZ,int maxX,int maxY,int maxZ,ClimateRouter.BlendAccess blend,
                   NativeTerrainFill given) {
        preseeded=given!=null;
        this.fields=fields; this.sea=sea;
        this.air=air; this.water=water; this.lava=lava; this.solid=solid;
        globalWater=new Status(sea,water); globalLava=new Status(-54,lava);
        context=fields.context();
        context.blendAccess(blend);
        random=fields.legacyRandom()
                ?new WorldgenRandom.Legacy(seed).forkPositional().fromHashOf("minecraft:aquifer").forkPositional()::at
                :new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf("minecraft:aquifer").forkPositional()::at;
        // Use native packed-int grid arithmetic for diagnostics before acquiring scratch caches.
        int minGX=(minX-5)>>4, maxGX=((maxX-5)>>4)+1;
        int minGZ=(minZ-5)>>4, maxGZ=((maxZ-5)>>4)+1;
        int sx=maxGX-minGX+1, sy=Math.floorDiv(maxY+1,12)-Math.floorDiv(minY+1,12)+3, sz=maxGZ-minGZ+1;
        int cells=sx*sy*sz;
        if(cells<0) throw new Limit("NegativeArraySizeException",Integer.toString(cells));
        if(cells>MAX_CELLS) throw new Limit("OutOfMemoryError","Java heap space");
        int minQX=(minGX<<4)>>2, maxQX=((maxGX<<4)+9)>>2;
        int minQZ=(minGZ<<4)>>2, maxQZ=((maxGZ<<4)+9)>>2;
        int qx=maxQX-minQX+1, qz=maxQZ-minQZ+1;
        if(qx<=0 || qz<=0) throw new Limit("IllegalArgumentException","Size must be positive, was: "+qx+"x1x"+qz);
        if(qx>64 || qz>64) throw new Limit("OutOfMemoryError","Java heap space");
        surfaceX=minQX; surfaceZ=minQZ; surfaceWidth=qx; surfaceDepth=qz;
        this.minGX=minGX;this.minGY=Math.floorDiv(minY+1,12)-1;this.minGZ=minGZ;
        sizeX=sx;sizeY=sy;sizeZ=sz;
        cellBank=sx>0&&sy>0&&sz>0&&cells>0&&cells<=4096&&(long)sx*sy*sz==cells?new Cell[cells]:null;
        // Stock pure samplers, same bounded packed-block geometry as the
        // native band proof. Never infer uniformity from blended input.
        boolean bands=cellBank!=null&&blend==null&&water!=air&&water!=lava
                &&minX>=-30000000&&maxX<=30000000&&minZ>=-30000000&&maxZ<=30000000
                &&minY>=-2032&&maxY<=2031&&sea>=-2032&&sea<=2031;
        bandState=bands?new byte[cells]:null;
        bandLevel=bands?new int[cells]:null;
        bandFluid=bands?new Status[cells]:null;
        if (preseeded) {
            if (blend!=null || sx!=3 || sz!=3 || given.layout().cellCount()!=cells)
                throw new IllegalArgumentException("incompatible filled aquifer");
            // Native Aquifer.given consumes the packed levels instead of querying the surface.
            bulkSurfaces=new int[0];
            maxSurface=given.maxSurface();
            skipAbove=(Math.floorDiv(maxSurface+20,12)+1)*12+10;
            for(int i=0;i<cells;i++) {
                Cell cell=cell(minGX+i%3,minGY+i/9,minGZ+i/3%3);
                cell.learned=given.cell(i);
            }
            return;
        }
        bulkSurfaces=new int[qx*qz];
        // Only stock, unblended bulk samples are shareable across these aquifers.
        var shared=blend==null ? fields.sharedBulkLevels() : null;
        int maxSurface=Integer.MIN_VALUE;
        for(int iz=0;iz<qz;iz++) for(int ix=0;ix<qx;ix++) {
            int x=minQX+ix,z=minQZ+iz;
            int level=shared==null?SharedSurfaceLevels.MISS:shared.get(x,z);
            if(level==SharedSurfaceLevels.MISS) {
                level=(int)Math.floor(fields.aquiferVolumePoint(context,TerrainDensity.AQUIFER_SURFACE,x<<2,z<<2));
                if(shared!=null) shared.put(x,z,level);
            }
            bulkSurfaces[iz*qx+ix]=level;
            maxSurface=Math.max(maxSurface,level);
        }
        this.maxSurface=maxSurface;
        skipAbove=(Math.floorDiv(maxSurface+20,12)+1)*12+10;
    }

    boolean marksFluid() { return marked; }

    int skyAbove(){return Math.max(sea,skipAbove+1);}

    /** Return the block at a signed density, setting the last block's post-process flag. */
    int substance(int x,int y,int z,float density) {
        marked=false;
        if (density>0f) return solid;
        if (y>skipAbove) return global(y).at(y,air);
        if (y<Math.min(-54,sea)) return lava;

        int gx=(x-5)>>4, gy=Math.floorDiv(y+1,12), gz=(z-5)>>4;
        if(bandState!=null&&bandInBounds(gx,gy,gz)) {
            int bi=index(gx,gy,gz);
            byte state=bandState[bi];
            if(state==0) bandState[bi]=1; // native: classify on the second hit
            else {
                if(state==1) state=classifyBand(gx,gy,gz,bi);
                if(state==3) {
                    int result=bandFluid[bi].at(y,air);
                    // Preserve the real water-over-lava scheduling edge.
                    if(result!=water || y-1>=Math.min(-54,sea)) return result;
                } else if(y>=bandLevel[bi]+5) {
                    // All neighbouring statuses at least five blocks below:
                    // both pressure and flow tests are non-positive.
                    return air;
                }
            }
        }
        if (gx!=gridX||gy!=gridY||gz!=gridZ) ensureNearby(gx,gy,gz);
        if(!horizontalValid||cachedX!=x||cachedZ!=z){
            for(int i=0;i<nearby.length;i++){
                Cell cell=nearby[i];
                int dx=cell.x-x,dz=cell.z-z;
                horizontalSquared[i]=dx*dx+dz*dz;
            }
            cachedX=x;cachedZ=z;horizontalValid=true;
        }
        // Native terrain_fast.aquifer_nearest12 finds the two closest
        // first, retaining the packed keys for the optional later queries.
        // A larger source index wins an equal-distance tie (15-i).
        long pair=nearestKeys(nearY,horizontalSquared,y,distanceKeys);
        int k1=(int)pair,k2=(int)(pair>>32);
        int d1=k1>>4,d2=k2>>4;
        Status a=learn(nearby[15-(k1&15)]);
        int result=a.at(y,air);
        int diff12=d2-d1;
        if (diff12>=45) return result;
        if (diff12>=25) {
            if(result!=air) marked=!a.equals(learn(nearby[15-(k2&15)]));
            return result;
        }
        if (result==water && global(y-1).at(y-1,air)==lava) {
            marked=true;
            return result;
        }
        Status b=learn(nearby[15-(k2&15)]);
        double similarity=similarity(diff12);
        barrier=Double.NaN;
        if (!a.equals(b)&&density+similarity*pressure(x,y,z,a,b)>0.0) return solid;

        int k3=nextKey(distanceKeys,k2);
        int d3=k3>>4,diff13=d3-d1,diff23=d3-d2;
        if (diff13<45 || diff23<45) {
            Status c=learn(nearby[15-(k3&15)]);
            if (diff13<25&&!a.equals(c)&&density+similarity*similarity(diff13)*pressure(x,y,z,a,c)>0.0) return solid;
            if (diff23<25&&!b.equals(c)&&density+similarity*similarity(diff23)*pressure(x,y,z,b,c)>0.0) return solid;
            if (result!=air) marked=!a.equals(b)||(diff23<45&&!b.equals(c))||(diff13<45&&!a.equals(c));
        } else if (result!=air) {
            marked=!a.equals(b);
        }
        if(result!=air&&!marked&&diff13<45){
            int k4=nextKey(distanceKeys,k3);
            if((k4>>4)-d1<45)marked=!a.equals(learn(nearby[15-(k4&15)]));
        }
        return result;
    }

    /** Scalar JVM counterpart of the native packed 12-lane minimum
     * reduction. The scratch belongs to this aquifer (not a global cache). */
    static long nearestKeys(int[] nearY,int[] xzSquared,int y,int[] keys){
        int first=Integer.MAX_VALUE,second=Integer.MAX_VALUE;
        for(int i=0;i<12;i++){
            int dy=nearY[i]-y,key=((xzSquared[i]+dy*dy)<<4)|(15-i);
            keys[i]=key;
            second=Math.min(second,Math.max(first,key));
            first=Math.min(first,key);
        }
        return (first&0xffffffffL)|((long)second<<32);
    }

    /** Native aquifer_next12: minimum key strictly greater than previous. */
    static int nextKey(int[] keys,int previous){
        int next=Integer.MAX_VALUE;
        for(int i=0;i<12;i++){
            int key=keys[i];
            if(key>previous&&key<next)next=key;
        }
        return next;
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

    private void ensureNearby(int gx,int gy,int gz) {
        int i=0;
        for(int dx=0;dx<2;dx++) for(int dy=-1;dy<2;dy++) for(int dz=0;dz<2;dz++) {
            Cell c=cell(gx+dx,gy+dy,gz+dz);
            nearby[i]=c;nearY[i++]=c.y;
        }
        gridX=gx; gridY=gy; gridZ=gz;horizontalValid=false;
    }

    private boolean inBounds(int gx,int gy,int gz) {
        return gx>=minGX&&(long)gx-minGX<sizeX&&gy>=minGY&&(long)gy-minGY<sizeY
                &&gz>=minGZ&&(long)gz-minGZ<sizeZ;
    }
    private boolean bandInBounds(int gx,int gy,int gz) {
        return inBounds(gx,gy-1,gz)&&inBounds(gx+1,gy+1,gz+1);
    }
    private int index(int gx,int gy,int gz){return ((gy-minGY)*sizeZ+(gz-minGZ))*sizeX+gx-minGX;}

    private Cell cell(int gx,int gy,int gz) {
        if(cellBank!=null&&inBounds(gx,gy,gz)){
            int i=index(gx,gy,gz);Cell c=cellBank[i];
            if(c==null)cellBank[i]=c=newCell(gx,gy,gz);
            return c;
        }
        if(spill==null)spill=new HashMap<>();
        Grid p=new Grid(gx,gy,gz);Cell c=spill.get(p);
        if(c==null)spill.put(p,c=newCell(gx,gy,gz));
        return c;
    }
    private Cell newCell(int gx,int gy,int gz) {
        var source=random.at(gx,gy,gz);
        int x=gx*16+source.nextInt(10), y=gy*12+source.nextInt(9), z=gz*16+source.nextInt(10);
        // The original caches packed BlockPos values: 26 signed horizontal bits, 12 vertical.
        return new Cell((x<<6)>>6,(y<<20)>>20,(z<<6)>>6);
    }

    /** Native check_band_uniform: all twelve positions, in original order.
     * Only identical complete FluidStatus values prove a uniform band;
     * otherwise retain their greatest level for the native dry bound. */
    private byte classifyBand(int gx,int gy,int gz,int bi) {
        Status first=null;boolean uniform=true;int max=Integer.MIN_VALUE;
        for(int dx=0;dx<2;dx++)for(int dy=-1;dy<2;dy++)for(int dz=0;dz<2;dz++){
            var s=learn(cell(gx+dx,gy+dy,gz+dz));max=Math.max(max,s.level);
            if(first==null)first=s;else if(!first.equals(s))uniform=false;
        }
        bandLevel[bi]=max;
        if(uniform)bandFluid[bi]=first;
        return bandState[bi]=(byte)(uniform?3:2);
    }

    int maximumSurface(){ return maxSurface; }
    Status gridStatus(int gx,int gy,int gz){ return learn(cell(gx,gy,gz)); }

    private Status learn(Cell p) {
        if(p.learned==null) {
            if(preseeded) throw new IllegalArgumentException("aquifer cell outside filled cut");
            p.learned=fluid(p.x,p.y,p.z);
        }
        return p.learned;
    }

    private Status fluid(int x,int y,int z) {
        Status global=global(y);
        int lowest=Integer.MAX_VALUE;
        boolean centerUnder=false;
        for(int i=0;i<SURFACE_OFFSETS.length;i+=2) {
            int level=surface(x+16*SURFACE_OFFSETS[i],z+16*SURFACE_OFFSETS[i+1]);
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

    private int surface(int x,int z) {
        int qx=x>>2, qz=z>>2, ix=qx-surfaceX, iz=qz-surfaceZ;
        if(ix>=0 && ix<surfaceWidth && iz>=0 && iz<surfaceDepth) return bulkSurfaces[iz*surfaceWidth+ix];
        long key=((long)qx<<32)|Integer.toUnsignedLong(qz);
        Integer known=pointSurfaces.get(key);
        if(known!=null) return known;
        int level=(int)Math.floor(sample(TerrainDensity.AQUIFER_SURFACE,qx<<2,0,qz<<2));
        pointSurfaces.put(key,level);
        return level;
    }

    private Status global(int y) { return y<Math.min(-54,sea)?globalLava:globalWater; }
    private float sample(int field,int x,int y,int z) { return fields.aquiferPoint(context,field,x,y,z); }
    private static double similarity(int difference) { return 1.0-difference/25.0; }
}
