package calcite.world;

import calcite.data.JsonReader;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPInputStream;

public final class StockAxisFieldsTest {
    public static void main(String[] args) throws Exception {
        scope();
        List<?> nodes;
        try(var stream=new GZIPInputStream(ClimateRouter.class.getResourceAsStream("terrain-blending-26.4.1.json.gz"))) {
            nodes=ClimateRouter.list(ClimateRouter.list(JsonReader.parseFrame(new String(stream.readAllBytes(),
                    StandardCharsets.UTF_8))).get(1));
        }
        var fields=new StockAxisFields(nodes);
        int count=0,skipped=0;
        for(String name:List.of("overworld","amplified","large_biomes")) {
            var r=new ClimateRouter(name,-29407,true);
            var original=r.context(); var candidate=r.context();
            r.atBlock(original,-136,17,97); r.atBlock(candidate,-136,17,97);
            var v=new TerrainNoise.Volume(2,4,2,-136,-24,97,4,13,2);
            var projected=fields.scope(v);
            for(int node=0;node<nodes.size();node++) {
                int id=node;
                int[] calls={0};
                ClimateRouter.Sampler src=(c,x,y,z)->{ calls[0]++; return c.asVolume(id,x,y,z); };
                for(int x=0;x<v.width();x++) for(int y=0;y<v.height();y++) for(int z=0;z<v.depth();z++) {
                    int bx=v.x()+x*v.stepX(), by=v.y()+y*v.stepY(), bz=v.z()+z*v.stepZ();
                    float expected=original.asVolume(id,bx,by,bz);
                    float actual=projected.sample(id,bx,by,bz,src,candidate);
                    if(Float.floatToRawIntBits(expected)!=Float.floatToRawIntBits(actual))
                        throw new AssertionError(name+" node "+id+" at "+bx+","+by+","+bz);
                    count++;
                }
                skipped+=v.size()-calls[0];
            }
        }
        if(skipped==0) throw new AssertionError("no broadcast in stock graph");
        System.out.println("axis fields: "+count+" stock raw values; "+skipped+" repeated evaluations skipped");
    }

    private static void scope() {
        var nodes=List.of(List.of("g",1L,-64L,64L,-1.0,1.0,0L),List.of("a",0L),List.of("v",0.25),
                List.of("add",1L,2L),List.of("mul",0L,1L),List.of("grid",1L,4L,8L,4L),List.of("bd",1L),
                List.of("clamp",1L,2.0,1.0),List.of("add",0L,2L));
        var fields=new StockAxisFields(nodes);
        var v=new TerrainNoise.Volume(3,4,3,-12,-1,6,2,1,2);
        var scope=fields.scope(v);
        int[] calls={0};
        ClimateRouter.Sampler counted=(c,x,y,z)->++calls[0];
        eq(1,scope.sample(0,-12,0,6,counted,null)); eq(1,scope.sample(0,-8,0,10,counted,null));
        eq(2,scope.sample(1,-12,-1,6,counted,null)); eq(2,scope.sample(1,-12,2,6,counted,null));
        eq(3,scope.sample(3,-8,-1,10,counted,null)); eq(3,scope.sample(3,-8,2,10,counted,null));
        for(int id:new int[]{4,5,6,7}) {
            int n=calls[0];
            eq(n+1,scope.sample(id,-12,-1,6,counted,null)); eq(n+2,scope.sample(id,-12,-1,6,counted,null));
        }
        int n=calls[0];
        eq(n+1,scope.sample(3,-11,-1,6,counted,null)); eq(n+2,scope.sample(3,-11,-1,6,counted,null));
        eq(n+3,fields.scope(v).sample(3,-8,2,10,counted,null));
        var huge=fields.scope(new TerrainNoise.Volume(1,65_536,1,0,0,0,1,1,1));
        eq(n+4,huge.sample(1,0,0,0,counted,null)); eq(n+4,huge.sample(1,0,1,0,counted,null));
        var flat=fields.scope(new TerrainNoise.Volume(2,32768,1,0,0,0,1,1,1));
        float v0=flat.sample(0,0,0,0,counted,null);
        eq(v0,flat.sample(0,1,0,0,counted,null));
        flat.sample(1,0,0,0,counted,null);
        int before=calls[0];
        eq(before+1,flat.sample(8,0,10,0,counted,null));
        eq(before+2,flat.sample(8,1,10,0,counted,null));
    }
    private static void eq(float a,float b) { if(a!=b) throw new AssertionError(a+" != "+b); }
}
