package calcite.world;

import calcite.data.JsonReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPInputStream;

public final class StockFindTopTest {
    private static final ClimateRouter.BlendAccess DEFAULT_BLEND=new ClimateRouter.BlendAccess() {
        public float alpha(int x,int z) { return 1f; }
        public float offset(int x,int z) { return 0f; }
        public float density(int x,int y,int z,float v) { return v; }
    };
    public static void main(String[] args) throws Exception {
        List<?> data;
        try(var stream=new GZIPInputStream(ClimateRouter.class.getResourceAsStream("terrain-blending-26.4.1.json.gz"))) {
            data=ClimateRouter.list(JsonReader.parseFrame(new String(stream.readAllBytes(),StandardCharsets.UTF_8)));
        }
        var settings=(Map<?,?>)data.getFirst();
        var table=ClimateRouter.list(data.get(1));
        int checked=0;
        for(String name:List.of("overworld","large_biomes","amplified")) {
            var roots=ClimateRouter.list(settings.get("minecraft:"+name));
            var top=ClimateRouter.list(table.get(ClimateRouter.integer(roots.get(1+TerrainDensity.AQUIFER_SURFACE))));
            int root=ClimateRouter.integer(top.get(1));
            var plan=StockFindTop.compile(table,root);
            if(plan==null) throw new AssertionError("no column program for "+name);
            for(long seed:new long[]{0,Long.MIN_VALUE,129771}) {
                var router=new ClimateRouter(name,seed,true);
                var compiled=router.context();var original=router.context();
                original.blendAccess(DEFAULT_BLEND);
                var random=new Random(seed);
                for(int i=0;i<21;i++) {
                    int x=i==0?0:random.nextInt(-30_000_000,30_000_001),z=i==0?0:random.nextInt(-30_000_000,30_000_001);
                    for(boolean volume:new boolean[]{false,true}) {
                        raw(router.terrainValue(original,TerrainDensity.AQUIFER_SURFACE,x,0,z,volume),
                                router.terrainValue(compiled,TerrainDensity.AQUIFER_SURFACE,x,0,z,volume));
                        float[] regs=new float[StockFindTop.SCRATCH];
                        plan.prepare(volume?compiled::asVolume:compiled::call,regs,x,z);
                        for(int y=-88;y<=384;y+=4) {
                            float expected=volume?original.asVolume(root,x,y,z):original.call(root,x,y,z);
                            raw(expected,plan.at(regs,y)); checked++;
                        }
                    }
                }
            }
        }
        if(StockFindTop.compile(List.of(List.of("grid",0L,4L,8L,4L)),0)!=null) throw new AssertionError("unsupported grid");
        var many=new ArrayList<List<?>>();
        many.add(List.of("g",1L,-8L,8L,-1f,1f,0L));
        for(int i=0;i<64;i++) many.add(List.of("quarter_negative",(long)i));
        if(StockFindTop.compile(many,64)!=null || StockFindTop.compile(many,63)==null) throw new AssertionError("Y instructions cap");
        many.clear(); many.add(List.of("g",1L,-8L,8L,-1f,1f,0L)); int previous=0;
        for(int i=0;i<33;i++) {
            int constant=many.size(); many.add(List.of("v",(float)i));
            many.add(List.of("add",(long)constant,(long)previous)); previous=many.size()-1;
        }
        if(StockFindTop.compile(many,previous)!=null || StockFindTop.compile(many,previous-2)==null)
            throw new AssertionError("column inputs cap");
        System.out.println(checked+" stock FindTop density values matched the direct graph bit-for-bit");
    }
    private static void raw(float expected,float actual) {
        if(Float.floatToRawIntBits(expected)!=Float.floatToRawIntBits(actual))
            throw new AssertionError(expected+" != "+actual);
    }
}
