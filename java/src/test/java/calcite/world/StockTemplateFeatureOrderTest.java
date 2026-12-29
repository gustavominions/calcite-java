package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** Compares the verified stock loader and both detached callers with native_template_feature_order.calx. */
public final class StockTemplateFeatureOrderTest {
    private static final List<String> IDS=List.of("minecraft:desert_well/well","minecraft:desert_well/suspicious_sand",
            "minecraft:spring/sulfur_spring_small_1","minecraft:fossil/skull_1","minecraft:fossil/skull_1_coal");
    private static void word(ByteArrayOutputStream out,int n){
        out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}

    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE"),ff=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(bundle==null||ff==null)StandaloneSkip.missing("stock templates and feature facts");
        var ts=StockStructureTemplates.open(Path.of(bundle));
        var f=FeatureFacts.open(Path.of(ff));
        var out=new ByteArrayOutputStream();
        int rows=0,moved=0,placed=0;
        for(String id:IDS){
            var t=ts.template(id);
            for(int i=0;i<t.palettes().size();i++){
                var palette=t.placementPalette(i,f);
                word(out,palette.size());
                for(int j=0;j<palette.size();j++){
                    var b=palette.get(j);rows++;
                    if(!b.equals(t.palettes().get(i).get(j)))moved++;
                    word(out,b.x());word(out,b.y());word(out,b.z());word(out,b.state());word(out,b.data()==null?0:1);
                }
            }
        }
        var decoration=new TemplateDecoration(()->ts,f);
        var level=new NoiseTerrain.Level(0,64);
        var base=new NoiseTerrain.Chunk(level,new int[16384],new int[256],new int[256],
                List.of(List.of(),List.of(),List.of(),List.of()));
        // An order-sensitive stock processor: each draw is consumed in palette order.
        var rot=List.of(Map.of("processor_type","minecraft:block_rot","integrity",0.625));
        for(int kind=0;kind<4;kind++)for(long seed:new long[]{3,19}){
            var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
            var region=new FeatureRegion(0,0,f,chunks,1L,null,null,63,64);
            var rng=WorldgenRandom.xoroshiro(seed);
            var pos=new FeatureRegion.Pos(8,16,8);
            boolean ok;
            if(kind<3){
                var entry=Map.of("weight",1L,"data",Map.of("id",IDS.get(kind),"rotations",
                        List.of("none","clockwise_90","180","counterclockwise_90")));
                ok=decoration.template(Map.of("templates",List.of(entry),"processors",rot),region,rng,pos);
            }else{
                ok=decoration.fossil(Map.of("fossil_structures",List.of(IDS.get(3)),
                        "overlay_structures",List.of(IDS.get(4)),"fossil_processors",rot,"overlay_processors",rot,
                        "max_empty_corners_allowed",8L),region,rng,pos);
            }
            check(ok,"stock placement refused");
            word(out,1);word(out,rng.nextInt());
            for(int y=0;y<64;y++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
                int state=region.state(new FeatureRegion.Pos(x,y,z));
                if(state!=FeatureRegion.AIR){word(out,x);word(out,y);word(out,z);word(out,state);placed++;}
            }
            word(out,Integer.MIN_VALUE);
        }
        byte[] transcript=out.toByteArray();
        if(args.length>0){
            byte[] nativeRows=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(nativeRows,transcript),"native differs at byte "+Arrays.mismatch(nativeRows,transcript));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(transcript));
        check(rows==883&&moved==239&&placed==769&&transcript.length==30080
                &&hash.equals("708402b2e1bc16b8a3cec9244f154b7786fa0c17c48e897b834e9cda29282200"),
                "pinned Calx 0a957126 stock template feature transcript changed: "+hash);
        System.out.printf("%d palette rows (%d reordered), 8 seeded placements, %d non-air cells, %d bytes, sha256 %s%n",
                rows,moved,placed,transcript.length,hash);
    }
}
