package calcite.oracle;

import calcite.world.DensityRoundingSlice;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class DensityRoundingSliceTest {
    private static final List<String> TYPES = List.of("floor", "round", "ceil", "truncate");

    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            String id = (String)row.get("id");
            String[] parts = id.split("-", 3);
            if (parts.length != 3 || !parts[0].equals("type") || !TYPES.contains(parts[1])) continue;
            var points = DensitySliceFixtures.points((List<?>)((List<?>)row.get("blobs")).getFirst());
            var result = DensityRoundingSlice.run(Json.object(row.get("input")), List.of(points));
            DensitySliceFixtures.check(id, (String)expected.get(id), result.output(), result.blobs());
            samples += result.blobs().getFirst().length / 4;
            count++;
        }
        if (count != 32 || samples != 76310) throw new AssertionError("incomplete rounding fixture");
        authored();
        reject();
        System.out.println("Density rounding: 32 sealed cases and 952 authored expressions match");
    }

    private static void authored() throws Exception {
        var huge = Map.of("type", "mul", "left", 1_000_000L, "right", 1_000_000L);
        List<Object> values = List.of(0L, -0.0, 0.5, -0.5, 0.49999997, -0.50000006, 1.5, -1.5, 1e-45, -1e-45,
                unary("sqrt", -1L), unary("reciprocal", 0L), unary("reciprocal", -0.0),
                huge, unary("negate", huge), gradient("y", -1, 2), gradient("x", -1, 2));
        List<Object> multiple = Arrays.asList(null, true, Map.of("type", "constant", "value", 1L), 0L, -0.0, 0.5, -2L,
                1e-45, -1e-45, 1_000_000L, unary("negate", 0L), unary("sqrt", -1L),
                unary("reciprocal", 0L), gradient("x", -1, 1));
        var roots = new ArrayList<Map<String,Object>>();
        for (String type : TYPES) for (var value : values) for (var m : multiple)
            roots.add(Map.of("function", m == null ? unary(type, value) : Map.of("type", type, "input", value, "multiple", m)));

        var sha = MessageDigest.getInstance("SHA-256");
        int samples = 0;
        for (int offset = 0; offset < roots.size(); offset += 80) {
            var batch = roots.subList(offset, Math.min(offset + 80, roots.size()));
            var steps = new ArrayList<Map<String,Object>>();
            var coords = ByteBuffer.allocate(batch.size() * 36);
            for (long i = 0; i < batch.size(); i++) {
                steps.add(Map.of("fn", i, "points", 3L));
                steps.add(Map.of("fn", i, "volume", List.of(1L, 4L, 1L, -1L, -1L, 0L, 1L, 1L, 1L)));
                for (int c = -1; c <= 1; c++) coords.putInt(c).putInt(c).putInt(0);
            }
            var request = Map.of("seed", "7", "legacy_random", false, "cached", offset % 160 == 0,
                    "functions", batch, "ops", steps);
            var result = DensityRoundingSlice.run(request, List.of(coords.array()));
            sha.update(DensitySliceFixtures.digest(result.output(), result.blobs()));
            samples += result.blobs().getFirst().length / 4;
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        // Aggregate of framed native digests from pinned source 2246d810.
        if (roots.size() != 952 || samples != 6664 || !actual.equals("1b0757eccd8950b957ce20d2d3e9b70b73d7c3aa04d1c27d1797a37b37336311"))
            throw new AssertionError("native rounding matrix changed: " + actual);
    }

    private static void reject() {
        var input = new HashMap<String,Object>(Map.of("seed", "1", "legacy_random", false, "cached", false, "ops", List.of()));
        for (var f : List.of(unary("abs", -1L), unary("floor", "minecraft:overworld/depth"), unary("round", unary("ceil", 3L)),
                Map.of("type", "ceil", "input", 2L, "multiple", Map.of("type", "cache", "input", 1L)))) {
            input.put("functions", List.of(Map.of("function", f)));
            try {
                DensityRoundingSlice.run(input, List.of(new byte[0]));
                throw new AssertionError("accepted a function outside the rounding slice");
            } catch (UnsupportedOperationException expected) {}
        }
    }

    private static Map<String,Object> unary(String type, Object input) { return Map.of("type", type, "input", input); }

    private static Map<String,Object> gradient(String axis, long from, long to) {
        return Map.of("type", "gradient", "axis", axis, "from_coordinate", -1L, "to_coordinate", 1L,
                "from_value", from, "to_value", to);
    }
}
