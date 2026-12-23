package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class PlacedFeatureTest {
    public static void main(String[] args) throws Exception {
        var invalid=Files.createTempFile("calcite-features-invalid-", ".gz");
        try {
            Files.write(invalid,new byte[]{31,-117,8,0});
            try {
                FeatureFacts.open(invalid);
                throw new AssertionError("unauthenticated feature facts accepted");
            } catch(IOException rejected) {
                if(!rejected.getMessage().contains("file SHA-256 mismatch")) throw rejected;
            }
        } finally { Files.deleteIfExists(invalid); }
        order();
        String a=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(a==null||a.isBlank()||s==null||s.isBlank()||c==null||c.isBlank()) {
            System.out.println("Placed features integration skipped: set CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, and CALCITE_TEST_CARVER_ASSETS");
            System.out.println("ok");
            return;
        }
        var feature=Map.of("feature",Map.of("type","minecraft:simple_block","to_place",Map.of("type","minecraft:weighted",
                "entries",List.of(Map.of("weight",3L,"data",Map.of("id","minecraft:glass")),
                Map.of("weight",1L,"data",Map.of("id","minecraft:stone"))))),
                "placement",List.of(Map.of("type","minecraft:count","count",14L),Map.of("type","minecraft:in_square"),
                Map.of("type","minecraft:block_predicate_filter","predicate",Map.of("type","minecraft:matching_blocks","blocks","minecraft:air"))));
        var input=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:the_end"),
                "feature",feature,"ops",List.of(List.of("place",2L,-3L,32L,320L,-48L,"81251")));
        var surfaces=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=Path.of(a);
        var result=PlacedFeatureOracle.run(input,List.of(),surfaces,carvers,facts);
        region(result,"25f1d8f147a05b98eb1952cea9ff070dc1c3003e7f1ef26c29068eb13c3e98e8","weighted");
        var cold=Map.of("feature",Map.of("type","minecraft:sequence","features",List.of(fixed("water",2),fixed("grass_block",4),fixed("stone",6),
                            Map.of("feature","minecraft:freeze_top_layer","placement",List.of()))),"placement",List.of());
        var coldInput=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                             "source",Map.of("type","minecraft:fixed","biome","minecraft:snowy_plains"),
                             "feature",cold,"ops",List.of(List.of("place",0L,0L,0L,320L,0L,"81251")));
        var frozen=counts(region(PlacedFeatureOracle.run(coldInput,List.of(),surfaces,carvers,facts),
                         "464ed5c1d082677568c1dff30ce32a35a2dadd9de6b0ff3f7ddb7d5f10f0bc9f","cold surface"));
        int icy=SurfaceAssets.state("minecraft:ice"),snow=SurfaceAssets.state("minecraft:snow");
        int snowyGrass=FeatureFacts.property(SurfaceAssets.state("minecraft:grass_block"),"snowy","true");
        require(frozen.getOrDefault(icy,0)==1&&frozen.getOrDefault(snow,0)==2&&frozen.getOrDefault(snowyGrass,0)==1,
                "nontrivial cold fixture must freeze the water, lay snow, and change the grass state");
        var stockInput=Map.of("seed","1837523","settings","minecraft:end","level",List.of(320L,16L),
                              "source",Map.of("type","minecraft:fixed","biome","minecraft:the_void"),"ops",List.of(List.of("decorate",0L,0L)));
        var platform=counts(region(PlacedFeatureOracle.run(stockInput,List.of(),surfaces,carvers,facts),
                                    "45f936e67f9772be89493281bea48695331c27e3e476e9acf11f171e0313fd40","stock Void platform"));
        require(platform.getOrDefault(SurfaceAssets.state("minecraft:stone"),0)==255
                &&platform.getOrDefault(SurfaceAssets.state("minecraft:cobblestone"),0)==1,
                "stock Void platform must place the registered feature, including its center");
    }

    private static Map<String,?> fixed(String block,long coordinate) {
        return Map.of("feature",Map.of("type","minecraft:simple_block",
                      "to_place",Map.of("type","minecraft:simple","state",Map.of("id","minecraft:"+block))),
                      "placement",List.of(Map.of("type","minecraft:fixed_placement","positions",List.of(List.of(coordinate,320L,coordinate)))));
    }

    private static void order() {
        var graph=new LinkedHashMap<String,List<List<String>>>();
        graph.put("a",List.of(List.of("x","z"),List.of("later")));
        graph.put("b",List.of(List.of("y","z"),List.of("later")));
        var schedule=new FeatureSchedule(graph);
        require(schedule.order().equals(List.of(List.of("y","x","z"),List.of("later"))),"cross-biome global order");
        require(schedule.forBiomes(java.util.Set.of("a")).equals(List.of(new FeatureSchedule.Entry(0,1,"x"),
                new FeatureSchedule.Entry(0,2,"z"),new FeatureSchedule.Entry(1,0,"later"))),"local filtering must retain global seed indices");
        graph.put("b",List.of(List.of("z","x"),List.of("later")));
        try { new FeatureSchedule(graph); throw new AssertionError("cyclic feature graph accepted"); }
        catch(IllegalStateException expected) { require(expected.getMessage().contains("cycle"),"wrong feature graph diagnostic"); }
    }

    private static Map<Integer,Integer> counts(byte[] data) {
        var counts=new HashMap<Integer,Integer>();
        var bytes=ByteBuffer.wrap(data);
        for(int chunk=0;chunk<9;chunk++) {
            int runs=bytes.getInt();
            for(int run=0;run<runs;run++) counts.merge(bytes.getInt(),bytes.getInt(),Integer::sum);
            bytes.position(bytes.position()+8*256);
            int marks=bytes.getInt(); // These authored fixtures each have one section.
            bytes.position(bytes.position()+4*marks+16*256);
            for(int container=0;container<4;container++) require(bytes.getInt()==0,"unexpected metadata in authored region");
        }
        require(bytes.getInt()==0&&!bytes.hasRemaining(),"unexpected POI or extra bytes in authored region");
        return counts;
    }

    private static void require(boolean condition,String reason) {
        if(!condition) throw new AssertionError(reason);
    }

    private static byte[] region(TerrainOracle.Result result,String expected,String label) throws Exception {
        if(!result.output().isEmpty()||result.blobs().size()!=1) throw new AssertionError(label+" feature did not produce the serialized region");
        var blob=result.blobs().getFirst();
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        String observed=HexFormat.of().formatHex(hash.digest());
        require(expected.equals(observed),label+" region digest: "+observed);
        return blob;
    }
}
