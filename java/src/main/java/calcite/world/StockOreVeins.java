package calcite.world;

import java.util.function.Function;

/**
 * The two authenticated stock ore density buffers (material.OreBuffers).
 * The positive branch is exactly 0.7 and every other branch exactly -1.
 * Store only that decision, not a float per block. The compiled gradient
 * and three interpolated rasters are the stock material density DAG.
 * No seed, position random, richness or gap is consumed by this owner.
 */
final class StockOreVeins {
    private static final String PREFIX="minecraft:overworld/ore_vein/";
    private static final int IRON=-60, IRON_END=-8, COPPER=0, COPPER_END=50;
    private static final float DENSITY=.7f;
    private final TerrainNoise toggle,a,b;
    private final DensityGradient y;

    private StockOreVeins(SurfaceAssets assets,SurfaceAssets.Settings settings,Function<String,TerrainNoise> noise) {
        // SurfaceAssets.open admits only either of the two pinned full
        // projections; neither permits an altered definition of these six roots.
        toggle=noise.apply("minecraft:ore_veininess");
        a=noise.apply("minecraft:ore_vein_a");
        b=noise.apply("minecraft:ore_vein_b");
        y=DensityGradient.read(SurfaceAssets.map(assets.densities.get("minecraft:y")),
                settings.minY(),settings.height(),settings.sea());
    }

    static StockOreVeins stock(SurfaceAssets assets,SurfaceAssets.Settings settings,Function<String,TerrainNoise> noise) {
        return switch(settings.rule()){
            case "minecraft:overworld","minecraft:overworld_caves","minecraft:overworld_floating_islands" ->
                    new StockOreVeins(assets,settings,noise);
            default -> null;
        };
    }

    static int kind(java.util.Map<?,?> fields){
        if(!(PREFIX+"richness").equals(fields.get("richness"))||
                !(PREFIX+"gap").equals(fields.get("filler_gap")))return -1;
        if((PREFIX+"iron_density").equals(fields.get("density")))return 0;
        if((PREFIX+"copper_density").equals(fields.get("density")))return 1;
        return -1;
    }

    private static int start(int kind){return kind==0?IRON:COPPER;}
    private static int end(int kind){return kind==0?IRON_END:COPPER_END;}

    static final class Buffers {
        final int bx,bz,low,high;
        final long[][] positive=new long[2][256];
        Buffers(int bx,int bz,int low,int high){this.bx=bx;this.bz=bz;this.low=low;this.high=high;}
        boolean inside(int x,int y,int z){return x>=bx&&x-bx<16&&z>=bz&&z-bz<16&&y>=low&&y<high;}
        long mask(int kind,int x,int z){return positive[kind][(x-bx)*16+z-bz];}
        float density(int kind,int x,int y,int z){
            int delta=y-start(kind);
            return delta>=0&&y<end(kind)&&(mask(kind,x,z)&(1L<<delta))!=0?DENSITY:-1f;
        }
        int maskStart(int kind){return start(kind);}
    }

    Buffers fill(int bx,int bz,int low,int high){
        if((bx&15)!=0||(bz&15)!=0||high<=low||bx>30_000_000-16||bx< -30_000_000
                ||bz>30_000_000-16||bz< -30_000_000)throw new IllegalArgumentException("not a stock ore cut");
        var out=new Buffers(bx,bz,low,high);
        int first=Math.max(low,IRON),stop=Math.min(high,COPPER_END);
        if(stop<=first)return out;
        // Native ore_positive_y_range restricts the region to possible
        // positive cells; for these roots there are only two disjoint Y
        // windows. The pinned minecraft:y gradient has factor 1 and its
        // integer values throughout these windows are exactly representable.
        // Test the common toggle before evaluating the vein mask.
        var toggleGrid=new Grid(toggle,1.5d,0f,bx,bz);
        var aGrid=new Grid(a,4d,1f,bx,bz);
        var bGrid=new Grid(b,4d,1f,bx,bz);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            int col=x*16+z;
            for(int kind=0;kind<2;kind++){
                int begin=start(kind),end=end(kind);
                for(int by=Math.max(first,begin);by<Math.min(stop,end);by++){
                    float t=toggleGrid.sample(x,by,z);
                    // mask's range_choice, then the outer signed toggle.
                    if(t>=-.4f&&t<.4f)continue;
                    float signed=kind==0?-t:t;
                    float edge=Math.clamp(Math.min((float)end-by,(float)by-begin),0f,20f);
                    float strength=(signed-.4f)+(edge*.01f+-.2f);
                    if(!DensitySelector.inRange(strength,0f,1_000_000f))continue;
                    float mask=.08f-Math.max(Math.abs(aGrid.sample(x,by,z)),Math.abs(bGrid.sample(x,by,z)));
                    if(DensitySelector.inRange(mask,0f,1_000_000f))out.positive[kind][col]|=1L<<(by-begin);
                }
            }
        }
        return out;
    }

    /** Compiled native 4/8/4 linear grids, X/Z/Y corners, scoped to this cut. */
    private final class Grid {
        private static final int NY=16, BOTTOM=-64;
        final TerrainNoise noise;
        final double scale;
        final float outside;
        final int bx,bz;
        final float[] corners=new float[25*NY];
        final long[] present=new long[(25*NY+63)/64];
        Grid(TerrainNoise noise,double scale,float outside,int bx,int bz){
            this.noise=noise;this.scale=scale;this.outside=outside;this.bx=bx;this.bz=bz;
        }
        float corner(int x,int dy,int z){
            int by=BOTTOM+dy*8;
            int id=(x*5+z)*NY+dy;
            long bit=1L<<(id&63);
            if((present[id>>>6]&bit)==0){
                float vertical=y.sample(0,by,0);
                corners[id]=DensitySelector.inRange(vertical,-64f,57f)
                        ?noise.volumePoint(bx+x*4,by,bz+z*4,scale,scale,1f):outside;
                present[id>>>6]|=bit;
            }
            return corners[id];
        }
        float sample(int x,int y,int z){
            int ix=x>>2,iy=(y-BOTTOM)>>3,iz=z>>2,dx=x&3,dy=(y-BOTTOM)&7,dz=z&3;
            if((dx|dy|dz)==0)return corner(ix,iy,iz);
            float wx=(float)dx/4f,wz=(float)dz/4f;
            float x00=(1f-wx)*corner(ix,iy,iz)+wx*corner(ix+1,iy,iz);
            float x01=(1f-wx)*corner(ix,iy,iz+1)+wx*corner(ix+1,iy,iz+1);
            float x10=(1f-wx)*corner(ix,iy+1,iz)+wx*corner(ix+1,iy+1,iz);
            float x11=(1f-wx)*corner(ix,iy+1,iz+1)+wx*corner(ix+1,iy+1,iz+1);
            float lo=(1f-wz)*x00+wz*x01,hi=(1f-wz)*x10+wz*x11;
            return lo+(hi-lo)*.125f*dy;
        }
    }
}
