package calcite.world;

import calcite.data.JsonReader;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPInputStream;

public final class StockShiftedXzTest {
    private static final ClimateRouter.BlendAccess DEFAULT=new ClimateRouter.BlendAccess() {
        public float alpha(int x,int z){return 1f;}
        public float offset(int x,int z){return 0f;}
        public float density(int x,int y,int z,float value){return value;}
    };

    public static void main(String[] args) throws Exception {
        cells();
        int count=0,roots=0;
        for(boolean terrain:new boolean[]{false,true}) {
            String file=terrain?"terrain-blending-26.4.1.json.gz":"climate-router-26.4.1.json.gz";
            List<?> nodes;
            try(var stream=new GZIPInputStream(ClimateRouter.class.getResourceAsStream(file))) {
                var data=ClimateRouter.list(JsonReader.parseFrame(new String(stream.readAllBytes(),StandardCharsets.UTF_8)));
                nodes=ClimateRouter.list(data.get(1));
            }
            for(int i=0;i<nodes.size();i++) if(ClimateRouter.list(nodes.get(i)).getFirst().equals("n")) roots++;
            for(long seed:new long[]{0,55,Long.MIN_VALUE}) {
                var r=new ClimateRouter("overworld",seed,terrain);
                var c=r.context(); var original=r.context(); original.blendAccess(DEFAULT);
                for(int x:new int[]{-30_000_000,-939,-1,0,1,5455,30_000_000}) {
                    int z=713-x;
                    r.atBlock(c,x,64,z); r.atBlock(original,x,64,z);
                    for(int i=0;i<nodes.size();i++) if(ClimateRouter.list(nodes.get(i)).getFirst().equals("n")) {
                        for(int y:new int[]{-120,0,30,307,-46,220}) {
                            raw(original.call(i,x,y,z),c.call(i,x,y,z));
                            raw(original.asVolume(i,x,y,z),c.asVolume(i,x,y,z));
                            raw(original.call(i,x+1,y,z),c.call(i,x+1,y,z));
                            raw(original.asVolume(i,x,y+1,z),c.asVolume(i,x,y+1,z));
                            count+=4;
                        }
                    }
                }
            }
        }
        if(roots!=20) throw new AssertionError("stock shifted graph count");
        System.out.println("shifted xz: "+roots+" stock nodes, "+count+" raw samples");
    }

    private static void cells() {
        var nodes=List.of(List.of("a",0L),List.of("v",0.0),List.of("b",0L),List.of("v",-0.0),List.of("old",1.0));
        int[] reads={0}, offsetCalls={0}; float[] shift={-0f,-0f};
        StockShiftedXz.Noise noise=(x,z)->++reads[0];
        StockShiftedXz.Offsets offsets=(node,x,y,z)->{ offsetCalls[0]++; return shift[node==0?0:1]; };
        var flat=StockShiftedXz.compile(nodes,0,1,2,+0.0,+0.0,noise);
        if(flat==null || StockShiftedXz.compile(nodes,0,3,2,1,0,noise)!=null ||
                StockShiftedXz.compile(nodes,0,1,2,1,1,noise)!=null || StockShiftedXz.compile(nodes,4,1,2,1,0,noise)!=null)
            throw new AssertionError("shift specialization");
        var c=new StockShiftedXz.Cell();
        raw(1f,flat.sample(c,4,false,offsets,-1,-3,-1));
        raw(1f,flat.sample(c,4,false,offsets,-1,15,-1));
        shift[0]=+0f; raw(2f,flat.sample(c,4,false,offsets,-1,20,-1));
        shift[1]=+0f; raw(3f,flat.sample(c,4,true,offsets,-1,20,-1));
        shift[0]=-0f; raw(4f,flat.sample(c,4,false,offsets,-1,19,-1));
        int before=offsetCalls[0];
        raw(3f,flat.sample(c,4,true,offsets,-1,-120,-1));
        if(offsetCalls[0]!=before) throw new AssertionError("volume column recomputed shifts");
        raw(5f,flat.sample(c,5,true,offsets,-1,19,-1));
        raw(6f,flat.sample(new StockShiftedXz.Cell(),5,true,offsets,-1,19,-1));
    }

    private static void raw(float a,float b) {
        if(Float.floatToRawIntBits(a)!=Float.floatToRawIntBits(b)) throw new AssertionError(a+" != "+b);
    }
}
