package calcite.oracle;

import calcite.world.DensityNoiseSlice;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class DensityNoiseSliceTest {
    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0, samples = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            String id = (String)row.get("id");
            var input = Json.object(row.get("input"));
            if (!NoiseDensityProfile.accepts(input)) continue;
            Object spec = ((List<?>)row.get("blobs")).getFirst();
            var points = DensitySliceFixtures.points(spec instanceof List<?> parts ? parts : List.of(spec));
            var result = DensityNoiseSlice.run(input, List.of(points));
            DensitySliceFixtures.check(id, (String)expected.get(id), result.output(), result.blobs());
            samples += result.blobs().getFirst().length / 4;
            count++;
        }
        if (count != 26 || samples != 64506) throw new AssertionError("incomplete density noise fixture");
        authored();
        reject();
        System.out.println("Density noise: 26 sealed cases and four authored native cases match");
    }

    private static void authored() throws Exception {
        String sx = "minecraft:shift_x", sz = "minecraft:shift_z";
        var roots = List.of(sx, sz, "shift_x", shift("shift_a", "minecraft:offset"), shift("shift_b", "minecraft:offset"),
                shift("shift", "minecraft:jagged"), noise("minecraft:erosion", 0.25, 0, Map.of("shift_x", sx, "shift_z", sz)),
                noise("minecraft:nether/vegetation", 0.25, -1.5, Map.of("shift_x", sx, "shift_y", sz, "shift_z", sx)),
                noise("minecraft:ridge", 0, 3.125, Map.of(
                        "shift_x", noise("minecraft:temperature", 0.25, 0, Map.of("shift_x", sx, "shift_z", sz)),
                        "shift_y", noise("minecraft:patch", 0.8, 1.125, Map.of("shift_y", shift("shift_a", "minecraft:offset"))))),
                noise("minecraft:packed_ice", -2.0, 0, Map.of("shift_z", -0.0)))
                .stream().map(f -> Map.of("function", f)).toList();
        var a = List.of(3L, 5L, 4L, 16L, -5L, -24L, 3L, 4L, 2L);
        var b = List.of(2L, 2L, 3L, -33554464L, 4092L, 67L, 7L, 9L, 4L);
        int[][] points = {
                {16,-5,-24},{16,4091,-24},{16 + (1<<26),-5,-24},{16,-5,-24 + (1<<26)},
                {19,-1,-22},{17,2,-22},{Integer.MIN_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE-1},
                {Integer.MAX_VALUE,Integer.MIN_VALUE,Integer.MIN_VALUE}
        };
        int[][] sequence = {
                {0,0},{2,2},{6,1},{1,2},{7,0},{0,2},{8,1},{2,2},{8,2},{9,0},
                {4,2},{3,2},{5,1},{5,2},{0,1},{6,2},{2,1},{1,0},{1,2},{9,2}
        };
        var ops = new ArrayList<Map<String,Object>>();
        var positions = ByteBuffer.allocate(20 * points.length * 12);
        for (int[] step : sequence) {
            long fn = step[0];
            if (step[1] == 2) {
                ops.add(Map.of("fn", fn, "points", (long)points.length));
                for (int[] p : points) for (int c : p) positions.putInt(c);
            } else {
                ops.add(Map.of("fn", fn, "volume", step[1] == 0 ? a : b));
            }
        }
        var blob = new byte[positions.position()];
        positions.flip().get(blob);
        // Framed cases produced by the pinned native adapter, source 2246d810.
        var expected = List.of("8aa24f3f835e2903345ca06bec61765b399d223e3efeef5aa560148b08532310",
                "03461e329b41dfee0ce8f3b83e717b73d9d34b4c02d8fe30cd4e69f70bf0c7c5",
                "b3c2da94f00af01426f6e8c7282b66957cc8944b18662998496b48fda43a07b8",
                "0eaf9d3e38f6d04817778f40e88207a19e79a88a261fc2a2d327268100141a65");
        for (int i = 0; i < expected.size(); i++) {
            boolean legacy = i >= 2;
            var input = Map.of("seed", legacy ? Long.toString(Long.MIN_VALUE) : "42", "legacy_random", legacy,
                    "cached", i % 2 != 0, "functions", roots, "ops", ops);
            var result = DensityNoiseSlice.run(input, List.of(blob));
            DensitySliceFixtures.check("native shift cell " + i, expected.get(i), result.output(), result.blobs());
            if (result.blobs().getFirst().length != 388 * 4) throw new AssertionError("incomplete shift cell sample");
        }
    }

    private static void reject() {
        var request = new HashMap<String,Object>(Map.of("seed", "1", "legacy_random", false, "cached", true, "ops", List.of()));
        for (var f : List.of("minecraft:overworld/depth", Map.of("type", "constant", "value", 1L),
                Map.of("type", "cache", "input", "minecraft:shift_x"),
                noise("minecraft:temperature", 1, 1, Map.of("shift_x", "minecraft:overworld/depth")),
                Map.of("type", "shift_a", "noise", Map.of("base_octave", 1L)))) {
            request.put("functions", List.of(Map.of("function", f)));
            try {
                DensityNoiseSlice.run(request, List.of(new byte[0]));
                throw new AssertionError("accepted a function outside the density noise slice");
            } catch (UnsupportedOperationException expected) {}
        }
    }

    private static Map<String,Object> noise(String id, double xz, double y, Map<String,Object> offsets) {
        var f = new HashMap<String,Object>(Map.of("type", "noise", "noise", id, "xz_scale", xz, "y_scale", y));
        f.putAll(offsets);
        return f;
    }

    private static Map<String,Object> shift(String type, String id) {
        return Map.of("type", type, "noise", id);
    }
}
