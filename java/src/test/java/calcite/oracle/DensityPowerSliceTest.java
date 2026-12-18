package calcite.oracle;

import calcite.world.DensityPowerSlice;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class DensityPowerSliceTest {
    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            String id = (String)row.get("id");
            if (!id.startsWith("type-pow-")) continue;
            var points = DensitySliceFixtures.points((List<?>)((List<?>)row.get("blobs")).getFirst());
            var result = DensityPowerSlice.run(Json.object(row.get("input")), List.of(points));
            DensitySliceFixtures.check(id, (String)expected.get(id), result.output(), result.blobs());
            samples += result.blobs().getFirst().length / 4;
            count++;
        }
        if (count != 32 || samples != 79392) throw new AssertionError("incomplete power corpus");
        authored();
        reject();
        System.out.println("Density power: 32 sealed cases and 572 authored expressions match");
    }

    private static void authored() throws Exception {
        var mixed = gradient("y", -1, 1);
        var positive = gradient("y", 0, 2);
        var negative = gradient("y", -2, 0);
        var beard = Map.of("type", "beardifier");
        List<Object> bases = List.of(0L, -0.0, 0.5, 1L, -1L, 2L, -2L, Map.of("type", "constant", "value", -0.0),
                unary("negate", 0L), unary("sqrt", -1L), unary("reciprocal", 0L), unary("reciprocal", -0.0),
                mixed, positive, negative, unary("reciprocal", mixed), unary("reciprocal", positive),
                unary("reciprocal", negative), beard, gradient("x", -3.5, -0.5), gradient("x", 0.5, 2),
                Map.of("type", "mul", "left", 1e-45, "right", 0.25));
        List<Object> exponents = List.of(-3L, -2L, -1L, -0.5, -0.0, 0L, 0.5, 1L, 2L, 3L, 1.5, -1.5, 10L, -1_000_000L,
                Map.of("type", "constant", "value", 2L), unary("sqrt", -1L), unary("reciprocal", 0L), unary("reciprocal", -0.0),
                mixed, gradient("x", -4.5, 3.5), gradient("x", 0.5, 1.5), gradient("x", 2.1, 2.7),
                unary("reciprocal", mixed), unary("reciprocal", positive), unary("reciprocal", negative), beard);
        var roots = new ArrayList<Map<String,Object>>();
        for (var b : bases) for (var e : exponents) roots.add(Map.of("function", power(b, e)));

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
            var result = DensityPowerSlice.run(request, List.of(coords.array()));
            sha.update(DensitySliceFixtures.digest(result.output(), result.blobs()));
            samples += result.blobs().getFirst().length / 4;
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        // Aggregate of framed native digests from pinned source 2246d810.
        if (roots.size() != 572 || samples != 4004 || !actual.equals("d4a57650e68b4c137e537c4b56a08814d6576a7e446a62094f4dcb00d557e1a0"))
            throw new AssertionError("native power matrix changed: " + actual);
    }

    private static void reject() {
        var request = new HashMap<String,Object>(Map.of("seed", "1", "legacy_random", false, "cached", false, "ops", List.of()));
        for (var f : List.of(unary("abs", -1L), power("minecraft:overworld/depth", 3L), power(power(3L, 4L), 0.5),
                power(2L, Map.of("type", "cache", "input", 1L)))) {
            request.put("functions", List.of(Map.of("function", f)));
            try {
                DensityPowerSlice.run(request, List.of(new byte[0]));
                throw new AssertionError("accepted a function outside the power slice");
            } catch (UnsupportedOperationException expected) {}
        }
    }

    private static Map<String,Object> power(Object base, Object exponent) {
        return Map.of("type", "pow", "base", base, "exponent", exponent);
    }

    private static Map<String,Object> unary(String type, Object v) { return Map.of("type", type, "input", v); }

    private static Map<String,Object> gradient(String axis, Number from, Number to) {
        return Map.of("type", "gradient", "axis", axis, "from_coordinate", -1L, "to_coordinate", 1L,
                "from_value", from, "to_value", to);
    }
}
