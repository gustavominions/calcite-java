package calcite.world;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Detached stock unary transforms and their supported inputs, not a general density codec. */
public final class DensityUnarySlice {
    private DensityUnarySlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        if (!(input.get("seed") instanceof String seed) || !(input.get("legacy_random") instanceof Boolean legacy))
            throw new IllegalArgumentException("expected density seed and options");
        var reader = new Reader(Long.parseLong(seed), legacy);
        var result = DirectDensitySlice.run(input, blobs, "unary density", r -> reader.unary(r, 0));
        return new Result(result.output(), result.blobs());
    }

    private record Reader(long seed, boolean legacy, Map<String,TerrainNoise> noises) {
        Reader(long seed, boolean legacy) { this(seed, legacy, new HashMap<>()); }

        DirectDensitySlice.Root unary(Map<?,?> node, int depth) {
            if (depth > 16) throw new IllegalArgumentException("unary input exceeds nesting limit");
            DensityUnary operation;
            try {
                operation = DensityUnary.named(kind(node));
            } catch (IllegalArgumentException e) {
                throw new UnsupportedOperationException("expected a stock unary density transform");
            }
            var child = input(node.get("input"), depth + 1);
            return new DirectDensitySlice.Root(child.axes(), operation.range(child.range()), new DirectDensitySlice.Sampler() {
                @Override public float sample(int x, int y, int z) { return operation.sample(child.sampler().sample(x, y, z)); }
                @Override public float inVolume(int x, int y, int z) { return operation.sample(child.sampler().inVolume(x, y, z)); }
            });
        }

        private DirectDensitySlice.Root input(Object raw, int depth) {
            if (raw instanceof Number || raw instanceof Boolean) return literal(constant(raw));
            if (!(raw instanceof Map<?,?> node)) throw new UnsupportedOperationException("density references are not supported");
            return switch (kind(node)) {
                case "constant" -> literal(constant(node));
                case "gradient" -> {
                    var g = DensityGradient.read(node);
                    yield new DirectDensitySlice.Root(g.axes(), g.range(), g::sample);
                }
                case "distance_to_point" -> distance(node);
                case "beardifier" -> new DirectDensitySlice.Root(7,
                        DensityUnary.bounds(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY), (x, y, z) -> 0f);
                case "noise" -> noise(node);
                case "sub" -> shiftedDistance(node);
                default -> unary(node, depth);
            };
        }

        private static DirectDensitySlice.Root distance(Map<?,?> node) {
            var d = DensityDistance.read(node);
            return new DirectDensitySlice.Root(d.axes(), d.range(), d::sample);
        }

        private static DirectDensitySlice.Root shiftedDistance(Map<?,?> node) {
            if (!(node.get("left") instanceof Map<?,?> left) || !kind(left).equals("distance_to_point"))
                throw new UnsupportedOperationException("only distance minus a literal is supported");
            var d = distance(left);
            float c = constant(node.get("right"));
            return new DirectDensitySlice.Root(d.axes(), DensityUnary.bounds(d.range().min() - c, d.range().max() - c),
                    (x, y, z) -> d.sampler().sample(x, y, z) + -c);
        }

        private DirectDensitySlice.Root noise(Map<?,?> node) {
            if (!(node.get("noise") instanceof String key))
                throw new UnsupportedOperationException("only named stock normal noise is supported");
            var n = noises.computeIfAbsent(key, id -> ClimateRouter.stockNoise(id, seed, legacy));
            double xz = number(node.get("xz_scale")).doubleValue(), ys = number(node.get("y_scale")).doubleValue();
            if (!Double.isFinite(xz) || !Double.isFinite(ys))
                throw new IllegalArgumentException("non-finite density noise scale");
            float sx = shift(node, "shift_x"), sy = shift(node, "shift_y"), sz = shift(node, "shift_z");
            boolean shiftedY = Float.floatToRawIntBits(sy) != 0;
            boolean shifted = shiftedY || Float.floatToRawIntBits(sx) != 0 || Float.floatToRawIntBits(sz) != 0;
            int axes = (xz == 0 ? 0 : 5) | (ys == 0 ? 0 : 2);
            return new DirectDensitySlice.Root(axes, n.normalParametersRange(), new DirectDensitySlice.Sampler() {
                @Override public float sample(int x, int y, int z) {
                    if (!shifted) return n.sample(x * xz, y * ys, z * xz);
                    double baseY = y * ys;
                    double shiftedYCoord = shiftedY ? baseY + sy : (ys == 0 ? 0.0 : baseY);
                    return n.sample(x * xz + sx, shiftedYCoord, z * xz + sz);
                }

                @Override public float inVolume(int x, int y, int z) {
                    return shifted ? sample(x, y, z) : n.volumePoint(x, y, z, xz, ys, 1f);
                }
            });
        }
    }

    private static String kind(Map<?,?> node) {
        if (!(node.get("type") instanceof String name)) throw new IllegalArgumentException("expected density type");
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    private static DirectDensitySlice.Root literal(float n) {
        return new DirectDensitySlice.Root(0, DensityUnary.bounds(n, n), (x, y, z) -> n);
    }

    private static float shift(Map<?,?> node, String key) {
        return node.containsKey(key) ? constant(node.get(key)) : 0f;
    }

    private static float constant(Object raw) {
        if (raw instanceof Map<?,?> n) {
            if (!kind(n).equals("constant")) throw new UnsupportedOperationException("expected a literal density input");
            raw = n.get("value");
        }
        float n = number(raw).floatValue();
        if (!(n >= -1_000_000f && n <= 1_000_000f)) throw new IllegalArgumentException("density constant outside codec range");
        return n;
    }

    private static Number number(Object raw) {
        if (raw instanceof Number n) return n;
        if (raw instanceof Boolean b) return b ? 1 : 0;
        throw new IllegalArgumentException("expected a density number");
    }
}
