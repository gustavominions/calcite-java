package calcite.oracle;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class DirectDensityOracleTest {
    public static void main(String[] args) {
        var gradient = new HashMap<String, Object>(Map.of("type", "minecraft:gradient", "axis", "y", "from_coordinate", 0L,
                "to_coordinate", 4L, "from_value", 0L, "to_value", 1L));
        var input = new HashMap<String, Object>(Map.of("seed", "1", "legacy_random", false, "cached", true,
                "functions", List.of(Map.of("function", gradient)),
                "ops", List.of(Map.of("fn", 0L, "points", 2L),
                        Map.of("fn", 0L, "volume", List.of(1L, 3L, 1L, 0L, 1L, 0L, 1L, 1L, 1L)))));
        var points = ByteBuffer.allocate(24).putInt(0).putInt(-2).putInt(0).putInt(0).putInt(5).putInt(0).array();
        var result = DirectDensityOracle.run(input, List.of(points));
        equal(Map.of("functions", List.of(Map.of("axes", 2, "range", List.of("00000000", "3f800000")))), result.output());
        equal("000000003f8000003e8000003f0000003f400000", HexFormat.of().formatHex(result.blobs().getFirst()));

        reject(with(input, "settings", "minecraft:overworld"), points);
        reject(with(input, "functions", List.of(Map.of("router", "depth"))), points);
        reject(with(input, "functions", List.of(Map.of("function", "minecraft:overworld/depth"))), points);
        reject(with(input, "functions", List.of(Map.of("function", Map.of("type", "abs", "argument", gradient)))), points);
        reject(with(input, "functions", List.of(Map.of("function", gradient), Map.of("function", gradient))), points);
        reject(function(input, with(gradient, "tiling", "mirror")), points);
        reject(function(input, with(gradient, "axis", "latitude")), points);
        reject(function(input, with(gradient, "ignored", true)), points);
        reject(function(input, with(gradient, "from_coordinate", Map.of("absolute", 0L, "below_top", 0L))), points);
        reject(function(input, with(with(gradient, "axis", "x"), "from_coordinate", Map.of("above_bottom", 0L))), points);

        var distance = Map.<String, Object>of("type", "minecraft:distance_to_point", "point", List.of(0L, 0L, 0L),
                "metric", "euclidean_squared");
        result = DirectDensityOracle.run(function(input, distance), List.of(points));
        equal(Map.of("functions", List.of(Map.of("axes", 7, "range", List.of("00000000", "7f800000")))), result.output());
        equal("4080000041c800003f8000004080000041100000", HexFormat.of().formatHex(result.blobs().getFirst()));
        reject(function(input, with(distance, "metric", "custom")), points);
        reject(function(input, with(distance, "point", List.of(0L, 0L))), points);
        reject(function(input, with(distance, "extra", gradient)), points);

        try {
            DirectDensityOracle.run(input, List.of(new byte[0]));
            throw new AssertionError("accepted an incorrect point blob length");
        } catch (IllegalArgumentException expected) { }
        System.out.println("Direct density oracle: exact point and volume bytes, unsupported profiles rejected");
    }

    private static Map<String, Object> function(Map<String, Object> input, Map<String, Object> function) {
        return with(input, "functions", List.of(Map.of("function", function)));
    }

    private static Map<String, Object> with(Map<String, Object> map, String key, Object value) {
        var copy = new HashMap<>(map);
        copy.put(key, value);
        return copy;
    }

    private static void reject(Map<String, Object> input, byte[] points) {
        try {
            DirectDensityOracle.run(input, List.of(points));
            throw new AssertionError("accepted an unsupported density profile: " + input);
        } catch (UnsupportedOperationException expected) { }
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
