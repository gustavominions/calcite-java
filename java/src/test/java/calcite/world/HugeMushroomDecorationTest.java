package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.data.JsonReader;
import calcite.world.FeatureRegion.Pos;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class HugeMushroomDecorationTest {
    public static void main(String[] args) throws Exception {
        String f=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(f==null||s==null||c==null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=FeatureFacts.open(Path.of(f));
        Path featurePath=Path.of(f);
        checkAuthored(surface,carvers,featurePath,"brown",123,"fed992e8babd5f71899ec1ce749c755c3d3733eb11cebbe5f3b091750b0ddd60");
        checkAuthored(surface,carvers,featurePath,"brown",104,"4ad4119280422cde0b78ab724ddbe26302e9e769277580027a1bf2d93216aff2");
        checkAuthored(surface,carvers,featurePath,"red",123,"3ad379ab2a62afcf29c06a9d92d3531d4166f51ba0112c80ad0c7b574ecd88dd");
        checkAuthored(surface,carvers,featurePath,"red",104,"d3f30ef7da0789a50aa25f2916cd4eb6824798ce81e4e03ec013f8bfabd99535");
        if(args.length==1&&args[0].equals("--sealed")) checkSealed(surface,carvers,featurePath);

        var level=new NoiseTerrain.Level(0,32);
        var floor=new Pos(8,4,8);
        var origin=floor.move(0,1,0);
        int dirt=SurfaceAssets.state("minecraft:dirt"),stem=SurfaceAssets.state("minecraft:mushroom_stem"),
                red=SurfaceAssets.state("minecraft:red_mushroom_block"),brown=SurfaceAssets.state("minecraft:brown_mushroom_block");
        for(boolean isRed:new boolean[]{false,true}) {
            var blank=new NoiseTerrain.Chunk(level,new int[8192],new int[256],new int[256],List.of(List.of(),List.of()));
            var chunks=Collections.nCopies(9,blank).stream().map(FeatureRegion.Chunk::new).toList();
            var region=new FeatureRegion(0,0,facts,chunks,123,null,surface,0,32);
            var builder=new HugeMushroomDecoration(isRed,(w,r,p)->isRed?red:brown,(w,r,p)->stem,2,
                    (w,p)->w.state(p)==dirt,Set.of(),Set.of());
            assert !builder.place(region,WorldgenRandom.xoroshiro(123),origin);
            region.set(floor,dirt,3);
            var probe=WorldgenRandom.xoroshiro(123);
            int height=4+probe.nextInt(3);
            if(probe.nextInt(12)==0) height*=2;
            assert builder.place(region,WorldgenRandom.xoroshiro(123),origin);
            for(int y=0;y<height;y++) assert region.state(origin.move(0,y,0))==stem;
            assert FeatureFacts.blockId(region.state(origin.move(0,height,0)))==FeatureFacts.blockId(isRed?red:brown);
            var westEdge=region.state(origin.move(isRed?-1:-2,height,0));
            assert FeatureFacts.property(westEdge,"west","true")==westEdge;
            assert FeatureFacts.property(westEdge,"east","false")==westEdge;
            assert region.state(origin.move(-2,height,-2))==0;
            assert !builder.place(region,WorldgenRandom.xoroshiro(123),origin);
        }
        System.out.println("Huge mushroom decoration: four pinned native authored cases, cap faces, and substrate/clearance checks");
    }

    private static void checkAuthored(SurfaceAssets surface,CarverAssets carvers,Path facts,String kind,
                                      int seed,String expected)throws Exception {
        String input="""
                {"seed":"123","settings":"minecraft:end","level":[320,32],
                 "source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},
                 "feature":{"feature":{"type":"minecraft:sequence","features":[
                  {"feature":{"type":"minecraft:fill_layer","height":0,"state":"minecraft:mycelium"},"placement":[]},
                  {"feature":"minecraft:huge_%s_mushroom","placement":[]}
                 ]},"placement":[]},
                 "ops":[["place",0,0,8,321,8,"%d"]]}
                """.formatted(kind,seed);
        var result=PlacedFeatureOracle.run((Map<?,?>)JsonReader.parseFrame(input),List.of(),surface,carvers,facts);
        assert hash(result).equals(expected):kind+"/"+seed;
    }

    private static String hash(TerrainOracle.Result result)throws Exception {
        assert result.output().isEmpty()&&result.blobs().size()==1:result.output();
        var hash=MessageDigest.getInstance("SHA-256");
        var blob=result.blobs().getFirst();
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        return HexFormat.of().formatHex(hash.digest());
    }

    private static void checkSealed(SurfaceAssets surface,CarverAssets carvers,Path facts)throws Exception {
        var checked=Set.of("feature-huge_brown_mushroom","feature-huge_red_mushroom","feature-mushroom_island_vegetation");
        var repo=Files.isRegularFile(Path.of("cases/features/generated.json"))?Path.of("."):Path.of("..");
        var fixtures=(Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("cases/features/generated.json")));
        var expected=(Map<?,?>)((Map<?,?>)JsonReader.parseFrame(Files.readString(repo.resolve("expected/26.4.1/features.json")))).get("hashes");
        int count=0;
        for(var raw:(List<?>)fixtures.get("cases")) {
            var row=(Map<?,?>)raw;
            if(!checked.contains(row.get("id"))) continue;
            var result=PlacedFeatureOracle.run((Map<?,?>)row.get("input"),List.of(),surface,carvers,facts);
            var actual=hash(result);
            assert actual.equals(expected.get(row.get("id"))):row.get("id")+": "+actual;
            count++;
        }
        assert count==checked.size():count;

    }
}
