package calcite.world;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import static calcite.world.TerrainNoise.RandomKind.LEGACY;

public final class TerrainNoiseTest {
    // Published 26.4.1 strict-math cases, selected to exercise actual scalar/grid math.
    public static void main(String[] args) throws Exception {
        var simplex=TerrainNoise.simplex(LEGACY,0,false);
        check("simplex-legacy-cells-0","b2eeea62b0acd08aa244acbea8f5709611fe798ee0b8c4911da9acd41b8c873f",
                simplex.volume(new TerrainNoise.Volume(5,49,5,7371312,-64,12333488,4,8,4),0.5,0.5,1));
        var normal=TerrainNoise.normal(LEGACY,5485579359874047911L,
                new TerrainNoise.NormalParameters(1.2453007926713473,-10,6,TerrainNoise.Normalization.ENABLED,
                        List.of(1.5,0.0,1.0,0.0,0.0,0.0)),false);
        check("normal-temperature-legacy-cells-0","5d3ccd5a4f08daabf950c553ce22a4ee4d6fed699a60d736cc0ea8c72cf2e4ca",
                normal.volume(new TerrainNoise.Volume(5,49,5,-18045904,-64,9538736,4,8,4),0.25,0,1));
        var fbm=TerrainNoise.fbm(LEGACY,0,-15,684.412,0.9999847412109375);
        check("fbm-0-legacy-cells-0","b780f7cfc44230c1631cb8a62451202c6fef22e6642035d4cbd2fddf20ec2765",
                fbm.volume(new TerrainNoise.Volume(5,49,5,-6702496,-64,-7162000,4,8,4),171.103,85.5515,1));
        var nether=TerrainNoise.normal(LEGACY,7558755974225039758L,
                new TerrainNoise.NormalParameters(0.9494731054427981,-7,2,TerrainNoise.Normalization.ENABLED,List.of()),true);
        check("legacy-nether-0-range","f929fdc07b55ecf4361a277bb6ebd0a672db7d1c41e03703424bbcafbf3737c0",
                new float[]{nether.range().min(), nether.range().max(), nether.normalParametersRange().min(),
                        nether.normalParametersRange().max()});
        System.out.println("TerrainNoiseTest: 4 independently sourced 26.4.1 golden hashes, including 3,675 sampled grid values");
    }

    private static void check(String id, String expected, float[] values) throws Exception {
        ByteBuffer buffer=ByteBuffer.allocate(4*values.length);
        for(float value : values) buffer.putInt(Float.floatToIntBits(value));
        var sha=MessageDigest.getInstance("SHA-256");
        sha.update("{}".getBytes(StandardCharsets.UTF_8));
        sha.update(ByteBuffer.allocate(8).putLong(buffer.array().length).array());
        String actual=HexFormat.of().formatHex(sha.digest(buffer.array()));
        if(!expected.equals(actual)) throw new AssertionError(id+": expected "+expected+", got "+actual);
    }
}
