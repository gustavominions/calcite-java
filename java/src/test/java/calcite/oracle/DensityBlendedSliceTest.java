package calcite.oracle;

import calcite.world.DensityBlendedSlice;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class DensityBlendedSliceTest {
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
            if (!BlendedDensityProfile.accepts(input)) continue;
            Object spec = ((List<?>)row.get("blobs")).getFirst();
            var points = DensitySliceFixtures.points(spec instanceof List<?> parts ? parts : List.of(spec));
            var result = DensityBlendedSlice.run(input, List.of(points));
            DensitySliceFixtures.check(id, (String)expected.get(id), result.output(), result.blobs());
            samples += result.blobs().getFirst().length / 4;
            count++;
        }
        if (count != 14 || samples != 47545) throw new AssertionError("incomplete blended noise fixture");
        authored();
        reject();
        System.out.println("Blended density: 14 sealed cases and two authored native cases match");
    }

    private static void authored() throws Exception {
        var roots = List.of("overworld/base_3d_noise", "minecraft:nether/base_3d_noise", "minecraft:end/base_3d_noise",
                noise(0.001, 0.001, 1000, 1000, 1), noise(1000, 1000, 0.001, 0.001, 8),
                noise(0.001, 1000, 0.001, 1000, 2.5), noise(999.5, 0.001, 0.1, 0.001, 7.999))
                .stream().map(f -> Map.of("function", f)).toList();
        int[][] xyz = {
                {Integer.MIN_VALUE,-64,-1}, {0,63,0}, {Integer.MAX_VALUE,319,Integer.MIN_VALUE},
                {16777215,16777216,-16777216}, {-33554432,-1,33554431}, {5,2,-7}
        };
        var positions = ByteBuffer.allocate(roots.size() * xyz.length * 12);
        var ops = new ArrayList<Map<String,Object>>();
        for (long i = 0; i < roots.size(); i++) {
            ops.add(Map.of("fn", i, "volume", List.of(3L, 4L, 2L, -16777219L, -64L, 16777212L, 7L, 128L, 5L)));
            ops.add(Map.of("fn", i, "points", (long)xyz.length));
            for (int[] p : xyz) for (int v : p) positions.putInt(v);
        }
        // Framed cases produced by the pinned native adapter, source 2246d810.
        var digests = List.of("0237eb5d3edfe75ed92db3e08c29d030b4a6c8f7d5a60b088f06855a8ca28894",
                "7a35374cf16594217e2acf983cbd5cd4d6d1e1a0b01d22f1c2f6456592b12e23");
        for (int i = 0; i < digests.size(); i++) {
            var request = Map.of("seed", Long.toString(i == 0 ? Long.MIN_VALUE : Long.MAX_VALUE),
                    "legacy_random", i == 1, "cached", i == 0, "functions", roots, "ops", ops);
            var result = DensityBlendedSlice.run(request, List.of(positions.array()));
            DensitySliceFixtures.check("native blended " + i, digests.get(i), result.output(), result.blobs());
            if (result.blobs().getFirst().length != 210 * 4) throw new AssertionError("incomplete authored blended case");
        }
    }

    private static void reject() {
        var request = new HashMap<String,Object>(Map.of("seed", "42", "legacy_random", false, "cached", false, "ops", List.of()));
        for (var f : List.of("minecraft:overworld/depth", Map.of("type", "noise", "noise", "minecraft:temperature"),
                noise(0, 1, 1, 1, 1), noise(1, 1, 1000.0001, 1, 1), noise(1, 1, 1, 1, 8.0001))) {
            request.put("functions", List.of(Map.of("function", f)));
            try {
                DensityBlendedSlice.run(request, List.of(new byte[0]));
                throw new AssertionError("accepted a function outside the blended slice");
            } catch (UnsupportedOperationException | IllegalArgumentException expected) {}
        }
    }

    private static Map<String,Object> noise(double xz, double y, double fx, double fy, double smear) {
        return Map.of("type", "old_blended_noise", "xz_scale", xz, "y_scale", y,
                "xz_factor", fx, "y_factor", fy, "smear_scale_multiplier", smear);
    }
}
