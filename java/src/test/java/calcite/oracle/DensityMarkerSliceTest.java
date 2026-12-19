package calcite.oracle;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DensityMarkerSliceTest {
    private static final Set<String> TYPES = Set.of("blend_alpha", "blend_offset", "beardifier");

    public static void main(String[] args) throws Exception {
        sealedCases();
        metadataAndSamples();
        scope();
        System.out.println("Density markers: three sealed cases, separate metadata and fallback values, strict default context");
    }

    private static void sealedCases() throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = new ArrayList<Map<String, Object>>();
        for (String version : List.of("26.4", "26.4.1")) {
            var reference = Json.object(Json.parse(Files.readString(repo.resolve("expected/" + version + "/density.json"))));
            expected.add(Json.object(reference.get("hashes")));
        }
        var seen = new HashSet<String>();
        for (var raw : (List<?>) source.get("cases")) {
            var row = Json.object(raw);
            var input = Json.object(row.get("input"));
            var roots = (List<?>) input.get("functions");
            if (roots.size() != 1 || !(Json.object(roots.getFirst()).get("function") instanceof Map<?,?> f)
                    || !TYPES.contains(UnaryDensityProfile.kind(f))) continue;
            var spec = (List<?>) ((List<?>) row.get("blobs")).getFirst();
            var result = DirectDensityOracle.run(input, List.of(DensitySliceFixtures.points(spec)));
            String id = (String) row.get("id");
            for (var hashes : expected)
                DensitySliceFixtures.check(id, (String) hashes.get(id), result.output(), result.blobs());
            if (!seen.add(UnaryDensityProfile.kind(f))) throw new AssertionError("duplicate marker case: " + id);
        }
        if (!seen.equals(TYPES)) throw new AssertionError("incomplete marker fixtures: " + seen);
    }

    private static void metadataAndSamples() {
        for (String type : TYPES) for (boolean cached : List.of(false, true)) {
            var input = input(Map.of("type", "minecraft:" + type));
            input.put("cached", cached);
            input.put("legacy_random", !cached);
            input.put("ops", List.of(Map.of("fn", 0L, "points", 2L), Map.of("fn", 0L,
                    "volume", List.of(2L, 2L, 3L, -5L, 7L, -50L, 1L, 3L, 5L))));
            var points = ByteBuffer.allocate(24)
                    .putInt(Integer.MIN_VALUE).putInt(17).putInt(Integer.MAX_VALUE)
                    .putInt(-29).putInt(Integer.MAX_VALUE).putInt(Integer.MIN_VALUE).array();
            var result = DirectDensityOracle.run(input, List.of(points));
            int axes = type.equals("beardifier") ? 7 : 5;
            boolean alpha = type.equals("blend_alpha");
            var range = alpha ? List.of("00000000", "3f800000") : List.of("ff800000", "7f800000");
            var expected = Map.of("functions", List.of(Map.of("axes", axes, "range", range)));
            if (!expected.equals(result.output())) throw new AssertionError(type + " metadata " + result.output());
            var values = ByteBuffer.wrap(result.blobs().getFirst());
            if (values.remaining() != 14 * Float.BYTES) throw new AssertionError("incorrect sample count");
            int bits = Float.floatToRawIntBits(alpha ? 1f : 0f);
            while (values.hasRemaining())
                if (values.getInt() != bits) throw new AssertionError("incorrect fallback for " + type);
        }
    }

    private static void scope() {
        var marker = Map.of("type", "minecraft:blend_offset");
        var custom = input(marker);
        custom.remove("legacy_random");
        custom.put("settings", "minecraft:overworld");
        reject(custom);
        var context = input(marker);
        context.put("blender", Map.of());
        reject(context);
        reject(input(Map.of("type", "minecraft:beardifier", "input", 0)));
        reject(input(Map.of("type", "custom:blend_offset")));
        reject(input(Map.of("type", "blend_density", "input", marker)));
        var multiple = input(marker);
        multiple.put("functions", List.of(Map.of("function", marker), Map.of("function", marker)));
        reject(multiple);
    }

    private static Map<String, Object> input(Map<String, ?> marker) {
        return new HashMap<>(Map.of("seed", "1", "legacy_random", false, "cached", true,
                "functions", List.of(Map.of("function", marker)), "ops", List.of()));
    }

    private static void reject(Map<String, Object> input) {
        try {
            DirectDensityOracle.run(input, List.of(new byte[0]));
            throw new AssertionError("accepted unsupported marker request " + input);
        } catch (UnsupportedOperationException expected) {}
    }
}
