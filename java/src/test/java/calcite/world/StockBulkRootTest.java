package calcite.world;

import calcite.data.JsonReader;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

public final class StockBulkRootTest {
    public static void main(String[] args) throws Exception {
        try(var stream=new GZIPInputStream(ClimateRouter.class.getResourceAsStream("terrain-blending-26.4.1.json.gz"))) {
            var data=ClimateRouter.list(JsonReader.parseFrame(new String(stream.readAllBytes(),StandardCharsets.UTF_8)));
            var settings=(Map<?,?>)data.getFirst(); var nodes=ClimateRouter.list(data.get(1));
            if(settings.size()!=7) throw new AssertionError("stock router count");
            for(var e:settings.entrySet()) {
                int root=ClimateRouter.integer(ClimateRouter.list(e.getValue()).get(7));
                if(StockBulkRoot.compile(nodes,root)==null) throw new AssertionError("uncompiled "+e.getKey());
            }
        }
        var nodes=new ArrayList<List<?>>();
        for(int i=0;i<3;i++) nodes.add(List.of("grid",0L,4L,8L,4L));
        nodes.add(List.of("v",-0.0));
        nodes.add(List.of("mul",0L,1L));
        nodes.add(List.of("range",0L,-1.0,0.5,4L,2L));
        nodes.add(List.of("max",5L,3L)); nodes.add(List.of("abs",5L));
        nodes.add(List.of("min",6L,7L)); nodes.add(List.of("squeeze",8L));
        nodes.add(List.of("add",9L,3L));
        var plan=StockBulkRoot.compile(nodes,10);
        var scratch=plan.scratch();
        float[] gates={-0f,+0f,-1f,Math.nextDown(-1f),Math.nextDown(0.5f),0.5f,1f,
                Float.intBitsToFloat(0x7fc01234),Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY};
        int tested=0;
        for(int height:new int[]{1,31,32,33,63,64,65,127}) {
            var box=new TerrainNoise.Volume(2,height,2,-3,-61,2,2,3,3);
            float[] out=new float[box.size()];
            final int[][] calls=new int[3][out.length];
            plan.fill((node,x,y,z)->{
                int i=(((x-box.x())/box.stepX())*box.depth()+(z-box.z())/box.stepZ())*box.height()+(y-box.y())/box.stepY();
                if(++calls[node][i]!=1) throw new AssertionError("repeated grid lane");
                return sample(node,i,gates);
            },scratch,box,out);
            for(int i=0;i<out.length;i++) {
                float gate=sample(0,i,gates);
                boolean in=gate>=-1f&&gate<0.5f;
                float q=in?(gate==0f?0f:gate*sample(1,i,gates)):sample(2,i,gates);
                float expected=DensityUnary.SQUEEZE.sample(Math.min(Math.max(q,-0f),Math.abs(q)))+-0f;
                if(Float.floatToRawIntBits(out[i])!=Float.floatToRawIntBits(expected)||
                        calls[0][i]!=1||calls[1][i]!=(in&&gate!=0f?1:0)||calls[2][i]!=(in?0:1))
                    throw new AssertionError("mask or result at "+height+":"+i);
            }
            tested+=out.length;
        }
        nodes.add(List.of("old",1.0)); nodes.add(List.of("add",0L,11L));
        if(StockBulkRoot.compile(nodes,12)!=null) throw new AssertionError("unsupported root did not fall back");
        int idx=0;
        for(int i=0;i<35;i++) { nodes.add(List.of("abs",(long)idx)); idx=nodes.size()-1; }
        if(StockBulkRoot.compile(nodes,idx)!=null) throw new AssertionError("oversized root did not fall back");
        System.out.println("stock bulk roots: 7 compiled; "+tested+" branch masks and raw floats");
    }
    private static float sample(int node,int i,float[] gates) {
        return switch(node) {
            case 0 -> gates[i%gates.length];
            case 1 -> i%13==0?Float.POSITIVE_INFINITY:Float.intBitsToFloat(0x3f810a30+(i&0xffff));
            case 2 -> i%7==0?-0f:i%13==0?Float.NaN:(i%17-8)*0.125f;
            default -> throw new AssertionError(node);
        };
    }
}
