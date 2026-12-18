package calcite.oracle;

import calcite.world.DensitySelectorSlice;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;

public final class DensitySelectorSliceTest {
    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0;
        for (String file : List.of("generated.json", "range_choice_holes.json")) {
            var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density").resolve(file))));
            for (var raw : (List<?>)source.get("cases")) {
                var row = Json.object(raw);
                String id = (String)row.get("id");
                if (!id.startsWith("type-range-") && !id.startsWith("type-interval-") && !id.equals("range-choice-holes")) continue;
                Object spec = ((List<?>)row.get("blobs")).getFirst();
                var points = DensitySliceFixtures.points(spec instanceof List<?> parts ? parts : List.of(spec));
                var result = DensitySelectorSlice.run(Json.object(row.get("input")), List.of(points));
                DensitySliceFixtures.check(id, (String)expected.get(id), result.output(), result.blobs());
                samples += result.blobs().getFirst().length / 4;
                count++;
            }
        }
        if (count != 13 || samples != 28981) throw new AssertionError("incomplete selector fixture");
        authored();
        reject();
        System.out.println("Density selectors: 13 sealed cases and 252 authored expressions match");
    }

    private static void authored() throws Exception {
        var nai = unary("sqrt", -1L);
        var lower = noise("minecraft:ore_gap", 1.891, 0.25, Map.of());
        var upper = noise("minecraft:patch", 4.619, 0.26, Map.of("shift_x", -0.0, "shift_y", 7.125));
        List<Object> conditions = List.of(-0.0, 0L, -1L, 1L, nai, unary("reciprocal", 0L), unary("reciprocal", -0.0),
                gradient("x", -1, 1, false), gradient("y", -1, 1, false), gradient("y", -1, 1, true),
                noise("minecraft:temperature", 0, 0.879, Map.of()),
                noise("minecraft:badlands_pillar", 0, 1, Map.of("shift_x", 2.014)));
        var bounds = List.of(List.of(-0.5, 0.5), List.of(0L, 1L), List.of(1L, 0L), List.of(-0.0, 0.0));
        List<List<Object>> branches = List.of(List.of(0L, unary("negate", 0L)), List.of(nai, unary("sqrt", -2L)),
                List.of(nai, gradient("z", -1, 1, false)), List.of(lower, upper));
        List<List<? extends Number>> thresholds = List.of(List.of(0L), List.of(-0.0, 0.0), List.of(-1L, 0L, 0L, 1L),
                List.of(-0.5, 0.5, 0.5, 0.5), LongStream.rangeClosed(-31, 31).boxed().toList());
        List<Object> pattern = List.of(-0.0, nai, lower, 2L, gradient("z", -2, 2, false));
        var roots = new ArrayList<Map<String,Object>>();
        for (var c : conditions) for (var b : bounds) for (var f : branches)
            roots.add(Map.of("function", range(c, b.get(0), b.get(1), f.get(0), f.get(1))));
        for (var c : conditions) for (var t : thresholds) {
            var f = new ArrayList<Object>();
            for (int i = 0; i <= t.size(); i++) f.add(pattern.get(i % pattern.size()));
            roots.add(Map.of("function", interval(c, t, f)));
        }

        var sha = MessageDigest.getInstance("SHA-256");
        int samples = 0;
        for (int offset = 0; offset < roots.size(); offset += 24) {
            var batch = roots.subList(offset, Math.min(offset + 24, roots.size()));
            var steps = new ArrayList<Map<String,Object>>();
            var coords = ByteBuffer.allocate(batch.size() * 60);
            for (long i = 0; i < batch.size(); i++) {
                steps.add(Map.of("fn", i, "points", 5L));
                steps.add(Map.of("fn", i, "volume", List.of(2L, 19L, 3L, -3L, -26L, 1L, 3L, 3L, 4L)));
                for (int c : new int[]{-3,-1,0,1,3}) coords.putInt(c).putInt(c).putInt(0);
            }
            var request = Map.of("seed", "7", "legacy_random", false, "cached", offset % 48 == 0,
                    "functions", batch, "ops", steps);
            var result = DensitySelectorSlice.run(request, List.of(coords.array()));
            sha.update(DensitySliceFixtures.digest(result.output(), result.blobs()));
            samples += result.blobs().getFirst().length / 4;
        }
        String actual = HexFormat.of().formatHex(sha.digest());
        // Aggregate of framed native digests from pinned source 2246d810.
        if (roots.size() != 252 || samples != 29988 || !actual.equals("c82411abc7f553802873202059278a7d2491d391e70eb7bdd29724d03e69bc58"))
            throw new AssertionError("native selector matrix changed: " + actual);
    }

    private static void reject() {
        var request = new HashMap<String,Object>(Map.of("seed", "1", "legacy_random", false, "cached", false, "ops", List.of()));
        for (var f : List.of(unary("abs", -1L), range("minecraft:overworld/depth", 0, 1, 2L, 3L),
                range(0L, 0, 1, 2L, range(0L, 0, 1, 2L, 3L)),
                interval(0L, List.of(1L, 0L), List.of(1L, 2L, 3L)), interval(0L, List.of(true), List.of(1L, 2L)),
                interval(0L, List.of(0L), List.of(1L, 2L, 3L)))) {
            request.put("functions", List.of(Map.of("function", f)));
            try {
                DensitySelectorSlice.run(request, List.of(new byte[0]));
                throw new AssertionError("accepted a function outside the selector slice");
            } catch (UnsupportedOperationException | IllegalArgumentException expected) {}
        }
    }

    private static Map<String,Object> unary(String type, Object v) { return Map.of("type", type, "input", v); }

    private static Map<String,Object> gradient(String axis, long from, long to, boolean repeat) {
        var f = new HashMap<String,Object>(Map.of("type", "gradient", "axis", axis,
                "from_coordinate", -3L, "to_coordinate", 3L, "from_value", from, "to_value", to));
        if (repeat) f.put("tiling", "repeat");
        return f;
    }

    private static Map<String,Object> noise(String id, double xz, double y, Map<String,Object> shift) {
        var f = new HashMap<String,Object>(Map.of("type", "noise", "noise", id, "xz_scale", xz, "y_scale", y));
        f.putAll(shift);
        return f;
    }

    private static Map<String,Object> range(Object condition, Number min, Number max, Object inside, Object outside) {
        return Map.of("type", "range_choice", "input", condition, "min_inclusive", min, "max_exclusive", max,
                "when_in_range", inside, "when_out_of_range", outside);
    }

    private static Map<String,Object> interval(Object condition, List<?> thresholds, List<?> functions) {
        return Map.of("type", "interval_select", "input", condition, "thresholds", thresholds, "functions", functions);
    }
}
