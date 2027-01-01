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
    private final boolean preseeded,chunkCut,columnCut;
    private final int cutX,cutY,cutZ,cutTop;
    // Native cell_status/locations: a bounded dense Y/Z/X bank for
    // ordinary generation volumes. Retain the scalar map for unusual
    // packed-int diagnostics/out-of-cut internal probes.
    private final int minGX,minGY,minGZ,sizeX,sizeY,sizeZ;
    private final Cell[] cellBank;
    private Map<Grid,Cell> spill;
    private final byte[] bandState;
    private final int[] bandLevel;
    private final Status[] bandFluid;
    // Native box_voronoi_pruned scratch: union of at most 3×4×3 cells.
    private Cell[] boxCells;
    private int[] boxMinDistance;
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
    private static final boolean NATIVE_SPAN=Boolean.getBoolean("calcite.referenceNativeAquiferSpan");
    private final boolean safeSpanOwner;
    private int safeX=Integer.MIN_VALUE,safeZ=Integer.MIN_VALUE,safeLow=1,safeHigh=0,safeLevel=Integer.MIN_VALUE,safeFluid;
    private int nearMinY;
    // Native RECIP_2DY: conservative floor reciprocal, valid for the
    // actual bounded 3-band location span (at most 32 vertical units).
    private static final int[] RECIP_2DY={0,32768,16384,10922,8192,6553,5461,4681,4096,3640,3276,2978,
            2730,2520,2340,2184,2048,1927,1820,1724,1638,1560,1489,1424,1365,1310,1260,1213,
            1170,1129,1092,1057,1024,992,963,936};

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
        cutX=minX;cutY=minY;cutZ=minZ;cutTop=maxY+1;
        chunkCut=(long)maxX-minX==15&&(long)maxZ-minZ==15;
        columnCut=minX==maxX&&minZ==maxZ;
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
        safeSpanOwner=NATIVE_SPAN&&bands&&chunkCut&&!preseeded&&!fields.legacyRandom();
        safeFluid=air;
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
    void clearMark(){marked=false;}
    boolean ordinaryBoxProofs(){return bandState!=null&&!preseeded;}
    boolean ownsEarlyCut(TerrainDensity owner,int bx,int low,int bz,int height){
        return fields==owner&&chunkCut&&ordinaryBoxProofs()&&cutX==bx&&cutY==low&&cutZ==bz
                &&height>0&&(long)low+height<=cutTop;
    }
    boolean ownsColumnCut(TerrainDensity owner,TerrainNoise.Volume v){
        return fields==owner&&columnCut&&ordinaryBoxProofs()&&sea==63&&v.width()==1&&v.depth()==1
                &&v.x()==cutX&&v.y()==cutY&&v.z()==cutZ&&(long)v.y()+v.height()==cutTop
                &&v.stepX()==1&&v.stepY()==1&&v.stepZ()==1;
    }
    // Native filled-row global/lava overrides; only the selected stock
    // water aquifer can use this ordinary branch.
    static final int UNKNOWN_ROW=-1,SOLID_ROW=-2,EARLY_FLUID_ROW=1<<30;
    static boolean earlyRow(int row){return row==SOLID_ROW||row>=0&&(row&EARLY_FLUID_ROW)!=0;}
    /** Native prove: negative bound is not sufficient for a local
     * aquifer unless the whole tile has an identical FluidStatus;
     * exclude both lava-adjacent heights at the lower boundary. */
    boolean proveEarlyNegative(int[] rows,int at,int wx,int bottom,int wz,int top){
        if(!ordinaryBoxProofs())return false;
        if(bottom>skipAbove){
            for(int y=bottom;y<top;y++)rows[at+y-bottom]=EARLY_FLUID_ROW|global(y).at(y,air);
            return true;
        }
        if(global(bottom).at(bottom,air)==lava||global(bottom-1).at(bottom-1,air)==lava)return false;
        BoxProof found=boxUniformOrMax(wx,bottom,wz,wx+3,top-1,wz+3);
        if(found.kind!=2)return false;
        for(int y=bottom;y<top;y++)rows[at+y-bottom]=EARLY_FLUID_ROW|(y<found.level?found.fluid:air);
        return true;
    }
    record BoxProof(int kind,int level,int fluid){}
    private static final BoxProof NO_BOX=new BoxProof(0,0,0);

    BoxProof boxUniformOrMax(int x0,int y0,int z0,int x1,int y1,int z1){
        if(!ordinaryBoxProofs()||x1<x0||y1<y0||z1<z0)return NO_BOX;
        int xa0=(x0-5)>>4,xa1=(x1-5)>>4,ya0=Math.floorDiv(y0+1,12),ya1=Math.floorDiv(y1+1,12),
                za0=(z0-5)>>4,za1=(z1-5)>>4;
        if(xa1-xa0>1||ya1-ya0>1||za1-za0>1||!bandInBounds(xa0,ya0,za0)||!bandInBounds(xa1,ya1,za1))
            return NO_BOX;
        Status common=null;boolean uniform=true;
        bands: for(int ya=ya0;ya<=ya1;ya++)for(int za=za0;za<=za1;za++)for(int xa=xa0;xa<=xa1;xa++){
            int b=index(xa,ya,za);byte state=bandState[b];
            // The Java band state also contains the first-hit marker;
            // native box proof may classify a not-yet-queried band directly.
            if(state<2)state=classifyBand(xa,ya,za,b);
            if(state!=3){uniform=false;break bands;}
            Status found=bandFluid[b];
            if(common==null)common=found;
            else if(!common.equals(found)){uniform=false;break bands;}
        }
        if(uniform&&common!=null)return new BoxProof(2,common.level,common.block);
        // Exact native box_voronoi_pruned. m_box is the best farthest
        // distance among the intersection of all bands' neighborhoods.
        // Cells outside the m_box+70 strict cutoff cannot participate
        // in any of the pressure/scheduling comparisons.
        if(boxCells==null){boxCells=new Cell[36];boxMinDistance=new int[36];}
        int n=0,mBox=Integer.MAX_VALUE;
        for(int gx=xa0;gx<=xa1+1;gx++){
            boolean inX=gx>=xa1&&gx<=xa0+1;
            for(int gy=ya0-1;gy<=ya1+1;gy++){
                boolean inXY=inX&&gy>=ya1-1&&gy<=ya0+1;
                for(int gz=za0;gz<=za1+1;gz++){
                    Cell c=cell(gx,gy,gz);
                    int dx=c.x<x0?x0-c.x:c.x>x1?c.x-x1:0,
                        dy=c.y<y0?y0-c.y:c.y>y1?c.y-y1:0,
                        dz=c.z<z0?z0-c.z:c.z>z1?c.z-z1:0;
                    boxCells[n]=c;boxMinDistance[n++]=dx*dx+dy*dy+dz*dz;
                    if(inXY&&gz>=za1&&gz<=za0+1){
                        int mx=Math.max(Math.abs(c.x-x0),Math.abs(c.x-x1)),
                            my=Math.max(Math.abs(c.y-y0),Math.abs(c.y-y1)),
                            mz=Math.max(Math.abs(c.z-z0),Math.abs(c.z-z1));
                        mBox=Math.min(mBox,mx*mx+my*my+mz*mz);
                    }
                }
            }
        }
        if(mBox==Integer.MAX_VALUE)return NO_BOX;
        int cutoff=mBox+70,max=NO_SURFACE;
        Status first=null;uniform=true;
        for(int k=0;k<n;k++)if(boxMinDistance[k]<cutoff){
            Status status=learn(boxCells[k]);max=Math.max(max,status.level);
            if(first==null)first=status;else if(!first.equals(status))uniform=false;
        }
        if(first==null)return NO_BOX;
        return uniform?new BoxProof(2,first.level,first.block):new BoxProof(1,max,air);
    }

    /** Native filled-layer proof for the unblended ordinary stock water
     * aquifer. Positive density still selects solid; never bypass the
     * real water-over-lava scheduling case. */
    boolean globalRows(int bottom,int top){return bottom>skipAbove||top-1<Math.min(-54,sea);}
    void proveRows(int[] rows,int at,int wx,int bottom,int wz,int top){
        if(!ordinaryBoxProofs()){java.util.Arrays.fill(rows,at,at+top-bottom,UNKNOWN_ROW);return;}
        int guard=Math.min(-54,sea);
        BoxProof box=globalRows(bottom,top)?NO_BOX:boxUniformOrMax(wx,bottom,wz,wx+3,top-1,wz+3);
        for(int y=bottom;y<top;y++){
            int fluid=UNKNOWN_ROW;
            if(y<guard)fluid=lava;
            else if(y>skipAbove)fluid=global(y).at(y,air);
            else if(box.kind==2){
                int f=y<box.level?box.fluid:air;
                if(f!=water||y-1>=guard)fluid=f;
            }else if(box.kind==1&&y>=box.level+5)fluid=air;
            rows[at+y-bottom]=fluid;
        }
    }

    int skyAbove(){return Math.max(sea,skipAbove+1);}

    /** The source-defined single-column span is a proved nonpositive
     * density result with no flow mark, never an arbitrary cached point.
     * It may be reused only inside this aquifer's original ordinary cut. */
    record SafeSpan(int x,int z,int low,int high,int level,int fluid){
        boolean contains(int x,int y,int z){return this.x==x&&this.z==z&&y>=low&&y<=high;}
    }
    SafeSpan safeSpan(){return new SafeSpan(safeX,safeZ,safeLow,safeHigh,safeLevel,safeFluid);}
    private void rememberSpan(int x,int y,int z,int bottom,int level,int fluid){
        int lo=Math.max(cutY,bottom);
        if(lo<y){safeX=x;safeZ=z;safeLow=lo;safeHigh=y;safeLevel=level;safeFluid=fluid;}
    }

    /** Native integer vertical dominance: d_k(y-s)-d_i(y-s)
     * is affine after the y^2 terms cancel. Keep its conservative
     * fixed-point reciprocal, never substitute approximate noise. */
    static int spanOne(int[] nearY,int[] keys,int nearMin,int i1,int d1,int threshold,int length){
        if(length<=0)return 0;
        int yi=nearY[i1];
        if(yi>nearMin){
            int base=d1+threshold;
            for(int k=0;k<12;k++)if(nearY[k]<yi){
                int dy=yi-nearY[k],gap=(keys[k]>>4)-base,step=dy<<1;
                if(dy>=RECIP_2DY.length||gap<step)return 0;
                if(gap<length*step)length=(gap*RECIP_2DY[dy])>>16;
            }
        }
        return length;
    }
    /** Native equal-status two-cell dominance, margin 45.
     * The first branch checks the initial margin of every competitor;
     * the second already established diff23>=45. */
    static int spanPair(int[] nearY,int[] keys,int nearMin,int i1,int i2,int d2,int length,boolean checkAll){
        if(length<=0)return 0;
        int hi=Math.max(nearY[i1],nearY[i2]),base=d2+45;
        if(checkAll||hi>nearMin)for(int k=0;k<12;k++)if(k!=i1&&k!=i2){
            int gap=(keys[k]>>4)-base;
            if(checkAll&&gap<0)return 0;
            int dy=hi-nearY[k];
            if(dy>0){
                int step=dy<<1;
                if(dy>=RECIP_2DY.length||gap<step)return 0;
                if(gap<length*step)length=(gap*RECIP_2DY[dy])>>16;
            }
        }
        return length;
    }
    /** Native dry two-cell dominance, margin 25, independently
     * constrain each top cell and its competitors. */
    static int spanDry(int[] nearY,int[] keys,int nearMin,int i1,int i2,int d1,int d2,int length){
        if(length<=0)return 0;
        int y1=nearY[i1],y2=nearY[i2],hi=Math.max(y1,y2),base1=d1+25,base2=d2+25;
        if(hi>nearMin)for(int k=0;k<12;k++)if(k!=i1&&k!=i2&&nearY[k]<hi){
            int dk=keys[k]>>4,dy=y1-nearY[k];
            if(dy>0){
                int step=dy<<1,gap=dk-base1;
                if(dy>=RECIP_2DY.length||gap<step)return 0;
                if(gap<length*step)length=(gap*RECIP_2DY[dy])>>16;
            }
            dy=y2-nearY[k];
            if(dy>0){
                int step=dy<<1,gap=dk-base2;
                if(dy>=RECIP_2DY.length||gap<step)return 0;
                if(gap<length*step)length=(gap*RECIP_2DY[dy])>>16;
            }
        }
        return length;
    }

    /** Return the block at a signed density, setting the last block's post-process flag. */
    int substance(int x,int y,int z,float density) {
        marked=false;
        if (density>0f) return solid;
        boolean span=safeSpanOwner&&x>=cutX&&x<cutX+16&&z>=cutZ&&z<cutZ+16&&y>=cutY&&y<cutTop;
        if(span&&x==safeX&&z==safeZ&&y>=safeLow&&y<=safeHigh)return y<safeLevel?safeFluid:air;
        if (y>skipAbove) return global(y).at(y,air);
        int guard=Math.min(-54,sea);
        if (y<guard) return lava;

        int gx=(x-5)>>4, gy=Math.floorDiv(y+1,12), gz=(z-5)>>4;
        int yBandLow=Math.max(gy*12-1,guard);
        if(bandState!=null&&bandInBounds(gx,gy,gz)) {
            int bi=index(gx,gy,gz);
            byte state=bandState[bi];
            if(state==0) bandState[bi]=1; // native: classify on the second hit
            else {
                boolean newBand=state==1;
                if(newBand) state=classifyBand(gx,gy,gz,bi);
                if(state==3) {
                    Status st=bandFluid[bi];int result=st.at(y,air);
                    // Preserve the real water-over-lava scheduling edge.
                    if(result!=water || y-1>=guard){
                        if(span){
                            int lo=yBandLow;
                            // Native known uniform band can descend
                            // across already-learned identical statuses.
                            // A newly classified band stays in its own Y band.
                            if(!newBand){
                                int stride=sizeX*sizeZ,cy=gy,idx=bi;
                                while(cy-1>minGY&&lo>guard){
                                    int next=idx-stride;
                                    if(bandState[next]!=3||bandLevel[next]!=st.level||!st.equals(bandFluid[next]))break;
                                    cy--;idx=next;lo=Math.max(cy*12-1,guard);
                                }
                            }
                            rememberSpan(x,y,z,st.block==water?Math.max(lo,guard+1):lo,st.level,st.block);
                        }
                        return result;
                    }
                } else if(y>=bandLevel[bi]+5) {
                    if(span)rememberSpan(x,y,z,Math.max(yBandLow,bandLevel[bi]+5),Integer.MIN_VALUE,air);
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
        long pair=nearestKeys(nearY,horizontalSquared,y,distanceKeys);
        int k1=(int)pair,k2=(int)(pair>>32);
        int d1=k1>>4,d2=k2>>4,i1=15-(k1&15),i2=15-(k2&15);
        Status a=learn(nearby[i1]);
        int result=a.at(y,air);
        int diff12=d2-d1;
        if (diff12>=45){
            if(span){
                int len=spanOne(nearY,distanceKeys,nearMinY,i1,d1,45,y-yBandLow);
                if(len>0)rememberSpan(x,y,z,y-len,a.level,a.block);
            }
            return result;
        }
        if (diff12>=25) {
            if(result==air){
                if(span){
                    int len=spanOne(nearY,distanceKeys,nearMinY,i1,d1,25,y-Math.max(yBandLow,a.level));
                    if(len>0)rememberSpan(x,y,z,y-len,Integer.MIN_VALUE,air);
                }
                return air;
            }
            Status b=learn(nearby[i2]);marked=!a.equals(b);
            if(span&&!marked){
                int floor=a.block==water?Math.max(yBandLow,guard+1):yBandLow;
                int len=spanPair(nearY,distanceKeys,nearMinY,i1,i2,d2,y-floor,true);
                if(len>0)rememberSpan(x,y,z,y-len,a.level,a.block);
            }
            return result;
        }
        if (result==water && global(y-1).at(y-1,air)==lava) {
            marked=true;
            return result;
        }
        Status b=learn(nearby[i2]);
        int k3=0,d3=0,diff13=0,diff23=0;
        if(span){
            k3=nextKey(distanceKeys,k2);d3=k3>>4;diff13=d3-d1;diff23=d3-d2;
            // Native dry two-cell and equal-status two-cell fast paths,
            // before any barrier noise is needed.
            if(result==air&&diff23>=25&&y>=a.level+5&&y>=b.level+5){
                int floor=Math.max(yBandLow,Math.max(a.level+5,b.level+5));
                int len=spanDry(nearY,distanceKeys,nearMinY,i1,i2,d1,d2,y-floor);
                if(len>0)rememberSpan(x,y,z,y-len,Integer.MIN_VALUE,air);
                return air;
            }
            if(a.equals(b)&&diff23>=45){
                int floor=a.block==water?Math.max(yBandLow,guard+1):yBandLow;
                int len=spanPair(nearY,distanceKeys,nearMinY,i1,i2,d2,y-floor,false);
                if(len>0)rememberSpan(x,y,z,y-len,a.level,a.block);
                return result;
            }
        }
        double similarity=similarity(diff12);
        barrier=Double.NaN;
        if (!a.equals(b)&&density+similarity*pressure(x,y,z,a,b)>0.0) return solid;

        if(!span){k3=nextKey(distanceKeys,k2);d3=k3>>4;diff13=d3-d1;diff23=d3-d2;}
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
        if(safeSpanOwner){nearMinY=nearY[0];for(int k=1;k<12;k++)nearMinY=Math.min(nearMinY,nearY[k]);}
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
