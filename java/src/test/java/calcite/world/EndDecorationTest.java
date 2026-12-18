package calcite.world;

import calcite.data.JsonReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Synthetic crystal, gateway block entity, and branched chorus snapshots checked against both originals. */
public final class EndDecorationTest {
    private static final String PREFIX="""
            {"seed":"1837523","settings":"minecraft:end","level":[320,16],
             "source":{"type":"minecraft:fixed","biome":"minecraft:the_end"},"feature":{"feature":
            """;
    private static final String SUFFIX="""
            ,"placement":[]},"ops":[["place",0,0,5,322,5,"81251"]]}
            """;

    public static void main(String[] args) throws Exception {
        String a=System.getenv("CALCITE_TEST_FEATURE_FACTS"),s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),
                c=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(a==null||a.isBlank()||s==null||s.isBlank()||c==null||c.isBlank()) {
            System.out.println("End decoration integration skipped: set CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS, and CALCITE_TEST_CARVER_ASSETS");
            return;
        }
        var surface=SurfaceAssets.open(Path.of(s));
        var carvers=CarverAssets.open(Path.of(c));
        var facts=Path.of(a);
        run(surface,carvers,facts,"""
                {"type":"minecraft:end_spike","spikes":[{"centerX":5,"centerZ":5,"radius":2,"height":328,"guarded":true}],
                 "crystal_invulnerable":true,"crystal_beam_target":[18,320,27]}
                ""","84af075878a2ee7f88cad2b8693700871ad1d25bf9a5381d4038e762fb9e8636");
        run(surface,carvers,facts,"""
                {"type":"minecraft:end_gateway","exit":[18,320,27],"exact":true}
                ""","043c12bed30a14d93e730ddf60b9ff1878673fbd8c3407c7032d063f3b71b4a8");
        run(surface,carvers,facts,"""
                {"type":"minecraft:sequence","features":[
                 {"feature":{"type":"minecraft:simple_block","to_place":{"type":"minecraft:simple","state":{"id":"minecraft:end_stone"}}},
                  "placement":[{"type":"minecraft:fixed_placement","positions":[[5,321,5]]}]},
                 {"feature":"minecraft:chorus_plant","placement":[]}]}
                ""","3a1ad0e591572653a3b960fa32e04074fed9b5655b9812b348e18f68c8c4d812");
    }

    private static void run(SurfaceAssets surface,CarverAssets carvers,Path facts,String feature,String expected) throws Exception {
        var input=(Map<?,?>)JsonReader.parseFrame(PREFIX+feature+SUFFIX);
        var result=PlacedFeatureOracle.run(input,List.of(),surface,carvers,facts);
        if(!result.output().isEmpty()||result.blobs().size()!=1) throw new AssertionError("End fixture lacks a region");
        var blob=result.blobs().getFirst();
        var hash=MessageDigest.getInstance("SHA-256");
        hash.update("{}".getBytes(StandardCharsets.US_ASCII));
        hash.update(ByteBuffer.allocate(Long.BYTES).putLong(blob.length).array());
        hash.update(blob);
        String fingerprint=HexFormat.of().formatHex(hash.digest());
        if(!expected.equals(fingerprint)) throw new AssertionError("End decoration fingerprint: "+fingerprint);
    }
}
