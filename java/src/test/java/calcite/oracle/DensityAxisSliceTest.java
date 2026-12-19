package calcite.oracle;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class DensityAxisSliceTest {
    public static void main(String[] args) throws Exception {
        Path repo = Files.isDirectory(Path.of("cases/density")) ? Path.of(".") : Path.of("..");
        var source = Json.object(Json.parse(Files.readString(repo.resolve("cases/density/generated.json"))));
        var expected = Json.object(Json.object(Json.parse(Files.readString(repo.resolve("expected/26.4.1/density.json"))))
                .get("hashes"));
        int count = 0;
        for (var raw : (List<?>)source.get("cases")) {
            var row = Json.object(raw);
            var input = Json.object(row.get("input"));
            var roots = (List<?>) input.get("functions");
            if (roots.size() != 1 || !(Json.object(roots.getFirst()).get("function") instanceof Map<?,?> f)
                    || !UnaryDensityProfile.kind(f).equals("slice") || !ArithmeticDensityProfile.acceptsAxisSlice(f)) continue;
            var spec = (List<?>) ((List<?>) row.get("blobs")).getFirst();
            var output = DirectDensityOracle.run(input, List.of(DensitySliceFixtures.points(spec)));
            String id = (String) row.get("id");
            DensitySliceFixtures.check(id, (String) expected.get(id), output.output(), output.blobs());
            count++;
        }
        if (count != 13) throw new AssertionError("incomplete axis slice fixture");
        reverseNestedCoordinate();
        rejectOutsideScope();
        System.out.println("Density axis slices: 13 sealed point and volume cases, nested axis replacement and strict shapes");
    }

    private static void reverseNestedCoordinate() {
        var gradient = Map.of("type", "gradient", "axis", "x", "from_coordinate", 0L,
                "to_coordinate", 10L, "from_value", 0L, "to_value", 10L);
        var roots = List.of(Map.of("function", slice("x", 3L, slice("x", 6L, gradient))));
        var ops = List.of(Map.of("fn", 0L, "points", 1L), Map.of("fn", 0L,
                "volume", List.of(2L, 1L, 2L, -2L, -1L, 0L, 3L, 5L, 7L)));
        var output = DirectDensityOracle.run(input(roots, ops), List.of(new byte[12]));
        if (!output.output().equals(Map.of("functions", List.of(Map.of("axes", 0,
                "range", List.of("00000000", "41200000"))))))
            throw new AssertionError("axis projection must preserve range and remove X");
        var values = ByteBuffer.wrap(output.blobs().getFirst());
        if (values.remaining() != 20) throw new AssertionError("unexpected projected size");
        while (values.hasRemaining()) if (values.getFloat() != 6f)
            throw new AssertionError("the innermost slice must set the final coordinate");
    }

    private static void rejectOutsideScope() {
        var bad = List.of(slice("other", 0L, 1L), slice("x", 1.5, 1L), slice("x", 2147483648L, 1L),
                slice("x", 1L, Map.of("type", "cache", "input", 1L)),
                Map.of("type", "slice", "axis", "x", "coordinate", 1L, "input", 1L, "unknown", true));
        for (var value : bad) {
            try {
                DirectDensityOracle.run(input(List.of(Map.of("function", value)), List.of()), List.of(new byte[0]));
                throw new AssertionError("accepted unsupported axis slice");
            } catch (UnsupportedOperationException expected) {}
        }
    }

    private static Map<String,Object> slice(String axis, Object coordinate, Object value) {
        return Map.of("type", "minecraft:slice", "axis", axis, "coordinate", coordinate, "input", value);
    }

    private static Map<String,Object> input(List<?> roots, List<?> ops) {
        return Map.of("seed", "1", "cached", true, "legacy_random", false, "functions", roots, "ops", ops);
    }
}
