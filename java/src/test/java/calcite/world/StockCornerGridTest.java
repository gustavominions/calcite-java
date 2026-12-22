package calcite.world;

import java.util.List;

public final class StockCornerGridTest {
    private static final List<TerrainNoise.Volume> BOXES=List.of(
            new TerrainNoise.Volume(6,11,5,-18,-62,-23,1,1,1),
            new TerrainNoise.Volume(5,4,4,0,-32,4,4,8,4),
            new TerrainNoise.Volume(1,17,1,5,-70,-9,1,1,1),
            new TerrainNoise.Volume(3,1,4,17,55,-12,2,9,2),
            new TerrainNoise.Volume(4,3,5,-19,51,31,3,2,6),
            new TerrainNoise.Volume(5,1,2,-32,24,4,2,1,4),
            new TerrainNoise.Volume(4,2,1,22,20,-24,2,4,2),
            new TerrainNoise.Volume(2,2,2,-28_800_000,97,28_800_000,900_000,8,901),
            new TerrainNoise.Volume(1,1,1,-30_000_000,62,30_000_000,1,1,1));

    public static void main(String[] args) {
        int checked=0;
        for(var setting:List.of("overworld","large_biomes","amplified","end","caves","floating_islands","nether")) {
            for(long seed:new long[]{0,Long.MIN_VALUE}) {
                ClimateRouter r=new ClimateRouter(setting,seed,true);
                var current=r.context();
                var original=r.context();
                for(var v:BOXES) checked+=compare(r,current,original,v);
            }
        }
        var r=new ClimateRouter("overworld",2991,true);
        var a=r.context(); var b=r.context();
        var ca=new BlendTrace(); var cb=new BlendTrace();
        a.blendAccess(ca); b.blendAccess(cb);
        for(var v:BOXES.subList(0,3)) checked+=compare(r,a,b,v);
        if(ca.count==0||ca.count!=cb.count||ca.trace!=cb.trace) throw new AssertionError("blender call sequence changed");
        a.blendAccess(null); b.blendAccess(null);
        checked+=compare(r,a,b,BOXES.getFirst());
        bounds();
        System.out.println("stock corner grids: "+checked+" raw densities");
    }

    private static int compare(ClimateRouter r,ClimateRouter.Context a,ClimateRouter.Context b,TerrainNoise.Volume v) {
        float[] kept=new float[v.size()];
        r.terrainBulkVolume(a,6,v,kept);
        int i=0;
        for(int x=0;x<v.width();x++) for(int z=0;z<v.depth();z++) for(int y=0;y<v.height();y++) {
            float original=r.terrainBulkValue(b,6,v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),v);
            if(Float.floatToRawIntBits(original)!=Float.floatToRawIntBits(kept[i++]))
                throw new AssertionError("corner mismatch at "+v+" index "+(i-1));
        }
        return i;
    }

    private static final class BlendTrace implements ClimateRouter.BlendAccess {
        long count,trace;
        void note(int kind,int x,int y,int z) {
            count++; trace=31*(31*(31*(31*trace+kind)+x)+y)+z;
        }
        public float alpha(int x,int z) { note(1,x,0,z); return 0.375f; }
        public float offset(int x,int z) { note(2,x,0,z); return -0.125f; }
        public float density(int x,int y,int z,float in) { note(3,x,y,z); return in*0.875f; }
    }

    private static void bounds() {
        var full=new StockCornerGrid.Scope(new TerrainNoise.Volume(16,256,16,0,-64,0,1,1,1),2);
        var first=full.get(0,1,1,1);
        if(first==null || first!=full.get(0,1,1,1) || full.get(1,4,8,4)!=null)
            throw new AssertionError("whole-volume storage bound");
        for(var v:List.of(
                new TerrainNoise.Volume(2,2,2,-29_000_000,-64,-29_000_000,29_000_000,64,29_000_000),
                new TerrainNoise.Volume(2,2,2,Integer.MIN_VALUE,0,0,Integer.MAX_VALUE,8,4),
                new TerrainNoise.Volume(2,2,2,Integer.MAX_VALUE-1,0,0,5,8,4))) {
            var sparse=new StockCornerGrid.Scope(v,1);
            if(sparse.get(0,4,8,4)!=null || sparse.get(0,4,8,4)!=null) throw new AssertionError("unkept grid");
        }
    }
}
