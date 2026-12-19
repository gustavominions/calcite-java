package calcite.oracle;

import calcite.world.DensityArithmeticSlice;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DensityArithmeticSliceTest {
    private static final List<String> BINARY = List.of("add", "sub", "mul", "div", "min", "max");
    private static final Set<String> TYPES = Set.of("add", "sub", "mul", "div", "min", "max", "clamp");

    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0, lerpCount = 0, lerpSamples = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            String id = (String)row.get("id");
            String[] parts = id.split("-", 3);
            boolean lerp = id.equals("type-lerp") || id.startsWith("type-lerp-")
                    || id.equals("tree-58") || id.equals("rejected-lerp-infinite-alpha");
            if (!lerp && (parts.length != 3 || !parts[0].equals("type") || !TYPES.contains(parts[1]))) continue;
            var input = Json.object(row.get("input"));
            if (!ArithmeticDensityProfile.accepts(input)) throw new AssertionError("fixture not admitted: " + id);
            var spec = (List<?>)((List<?>)row.get("blobs")).getFirst();
            var result = DensityArithmeticSlice.run(input, List.of(DensitySliceFixtures.points(spec)));
            DensitySliceFixtures.check(id, (String)expected.get(id), result.output(), result.blobs());
            int n = result.blobs().getFirst().length / 4;
            if (lerp) {
                lerpSamples += n;
                lerpCount++;
            } else {
                samples += n;
                count++;
            }
        }
        if (count != 59 || samples != 141998) throw new AssertionError("incomplete arithmetic fixture");
        if (lerpCount != 9 || lerpSamples != 18720) throw new AssertionError("incomplete lerp fixture: " + lerpSamples);
        endpoints();
        authored();
        reject();
        System.out.println("Density arithmetic: 68 sealed cases and 924 authored expressions match");
    }

    private static void endpoints() {
        var nai = unary("sqrt", -1L);
        for (var lerp : List.of(
                Map.of("type", "lerp", "alpha", -0.0, "first", -0.0, "second", nai),
                Map.of("type", "lerp", "alpha", 1L, "first", nai, "second", -0.0))) {
            var input = Map.of("seed", "1", "legacy_random", false, "cached", true,
                    "functions", List.of(Map.of("function", lerp)),
                    "ops", List.of(Map.of("fn", 0L, "points", 1L),
                            Map.of("fn", 0L, "volume", List.of(1L, 2L, 1L, 0L, -1L, 0L, 1L, 1L, 1L))));
            var result = DensityArithmeticSlice.run(input, List.of(new byte[12]));
            var out = ByteBuffer.wrap(result.blobs().getFirst());
            for (int i = 0; i < 3; i++) if (out.getInt() != 0x80000000)
                throw new AssertionError("lerp endpoint did not preserve negative zero beside NaI");
            if (out.hasRemaining() || Json.object(((List<?>)result.output().get("functions")).getFirst()).get("range") != null)
                throw new AssertionError("lerp endpoint changed the framing or the NaI range");
        }
    }

    private static void authored() throws Exception {
        List<Object> values = List.of(0L, -0.0, 1L, -1L, unary("negate", -0.0), unary("negate", 0L),
                unary("sqrt", -1L), unary("reciprocal", 0L), unary("reciprocal", -0.0),
                gradient(0, 1), gradient(-1, 0), Map.of("type", "beardifier"));
        var roots = new ArrayList<Map<String,Object>>();
        for (String type : BINARY) for (var left : values) for (var right : values)
            roots.add(Map.of("function", Map.of("type", type, "left", left, "right", right)));
        for (var value : values) for (var range : List.of(List.of(-1L, 1L), List.of(-0.0, 0.0), List.of(0.0, -0.0),
                List.of(-1L, -0.0), List.of(0L, 2L)))
            roots.add(Map.of("function", Map.of("type", "clamp", "input", value, "min", range.get(0), "max", range.get(1))));

        var sha = MessageDigest.getInstance("SHA-256");
        int samples = 0;
        for (int offset = 0; offset < roots.size(); offset += 80) {
            var batch = roots.subList(offset, Math.min(offset + 80, roots.size()));
            var steps = new ArrayList<Map<String,Object>>();
            var positions = ByteBuffer.allocate(batch.size() * 36);
            for (long i = 0; i < batch.size(); i++) {
                steps.add(Map.of("fn", i, "points", 3L));
                steps.add(Map.of("fn", i, "volume", List.of(1L, 4L, 1L, 0L, -1L, 0L, 1L, 1L, 1L)));
                for (int y = -1; y <= 1; y++) positions.putInt(0).putInt(y).putInt(0);
            }
            var input = Map.of("seed", "7", "cached", offset % 160 == 0, "legacy_random", false,
                    "functions", batch, "ops", steps);
            var result = DensityArithmeticSlice.run(input, List.of(positions.array()));
            sha.update(DensitySliceFixtures.digest(result.output(), result.blobs()));
            samples += result.blobs().getFirst().length / 4;
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        // Aggregate of the framed native digests for pinned source 2246d810.
        if (roots.size() != 924 || samples != 6468 || !actual.equals("de4d358a8be88dcc6393e64394c5683f3bf14187567e17d6f5be65dee2ac4d2d"))
            throw new AssertionError("native arithmetic matrix changed: " + actual);
    }

    private static void reject() {
        var input = new HashMap<String,Object>(Map.of("seed", "1", "legacy_random", false, "cached", false, "ops", List.of()));
        var badRoots = List.of(Map.of("type", "pow", "base", 2L, "exponent", 3L),
                Map.of("type", "add", "left", "minecraft:overworld/depth", "right", 0L),
                Map.of("type", "mul", "left", Map.of("type", "cache", "input", 2L), "right", 3L));
        for (var f : badRoots) {
            input.put("functions", List.of(Map.of("function", f)));
            try {
                DensityArithmeticSlice.run(input, List.of(new byte[0]));
                throw new AssertionError("accepted an unsupported arithmetic function");
            } catch (UnsupportedOperationException expected) {}
        }
    }

    private static Map<String,Object> unary(String type, Object input) { return Map.of("type", type, "input", input); }

    private static Map<String,Object> gradient(long from, long to) {
        return Map.of("type", "gradient", "axis", "y", "from_coordinate", 0L, "to_coordinate", 1L,
                "from_value", from, "to_value", to);
    }
}
