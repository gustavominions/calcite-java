package calcite.world;

import java.util.Map;

import static calcite.world.DirectDensitySlice.integer;

/** Pinned stock GradientFunction: one block axis, with clamp or signed tiling. */
public final class DensityGradient {
    private final int axis, mode, from, low, high, span;
    private final float fromValue, toValue, factor;

    private DensityGradient(int axis, int mode, int from, int to, float fromValue, float toValue) {
        this.axis = axis;
        this.mode = mode;
        this.from = from;
        low = Math.min(from, to);
        high = Math.max(from, to);
        span = to - from;
        this.fromValue = fromValue;
        this.toValue = toValue;
        factor = (toValue - fromValue) / (float)span;
    }

    static DensityGradient resolved(int axis, int mode, int from, int to, float first, float last) {
        // different anchors can resolve to the same coordinate.
        return new DensityGradient(axis, mode, from, from == to ? from + 1 : to, first, last);
    }

    /** Decode a direct gradient under the probe's default Overworld anchor context. */
    public static DensityGradient read(Map<?,?> function) {
        return read(function,-64,384,63);
    }

    static DensityGradient read(Map<?,?> function,int minY,int height,int sea) {
        Object type = function.get("type");
        if (!"gradient".equals(type) && !"minecraft:gradient".equals(type))
            throw new UnsupportedOperationException("expected a direct stock gradient");
        int axis = switch (word(function.get("axis"))) {
            case "x" -> 0;
            case "y" -> 1;
            case "z" -> 2;
            default -> throw new IllegalArgumentException("unknown gradient axis");
        };
        int mode = !function.containsKey("tiling") ? 0 : switch (word(function.get("tiling"))) {
            case "clamp_to_edge" -> 0;
            case "repeat" -> 1;
            case "mirrored_repeat" -> 2;
            default -> throw new IllegalArgumentException("unknown gradient tiling");
        };
        var from = coordinate(function.get("from_coordinate"));
        var to = coordinate(function.get("to_coordinate"));
        if (from.equals(to)) throw new IllegalArgumentException("from_coordinate cannot be equal to to_coordinate");
        if (axis != 1 && (from.kind != 0 || to.kind != 0))
            throw new IllegalArgumentException("vertical anchors require the y axis");
        return resolved(axis, mode, from.resolve(minY,height,sea), to.resolve(minY,height,sea),
                value(function.get("from_value")), value(function.get("to_value")));
    }

    public int axes() { return 1 << axis; }

    public TerrainNoise.Range range() {
        float min = Math.min(fromValue, toValue), max = Math.max(fromValue, toValue);
        return new TerrainNoise.Range(max == 1f && min == 0f ? 0f : min, max);
    }

    public float sample(int x, int y, int z) {
        int coord = switch (axis) {
            case 0 -> x;
            case 1 -> y;
            case 2 -> z;
            default -> throw new IllegalStateException("invalid gradient axis");
        };
        int relative = coord - from;
        int local = switch (mode) {
            case 0 -> Math.clamp(coord, low, high) - from;
            case 1 -> Math.floorMod(relative, span);
            case 2 -> {
                int tile = Math.floorDiv(relative, span), part = relative - tile * span;
                yield (tile & 1) == 0 ? part : span - part;
            }
            default -> throw new IllegalStateException("invalid gradient tiling");
        };
        return fromValue + (float)local * factor;
    }

    private record Coordinate(int kind, int value) {
        int resolve(int minY,int height,int sea) {
            return switch (kind) {
                case 0, 1 -> value;
                case 2 -> minY + value;
                case 3 -> minY + height - 1 - value;
                case 4 -> sea + value;
                default -> throw new IllegalStateException("invalid gradient anchor");
            };
        }
    }

    private static Coordinate coordinate(Object raw) {
        if (!(raw instanceof Map<?,?> anchor)) return new Coordinate(0, integer(raw));
        String[] parts = {"absolute", "above_bottom", "below_top", "relative_to_sea_level"};
        Integer[] values = new Integer[4];
        for (int i = 0; i < parts.length; i++)
            if (anchor.get(parts[i]) instanceof Long num && num >= -2032 && num <= 2031) values[i]=num.intValue();
        // The codec nests exclusive alternatives from the right.
        Coordinate inner=exclusive(values[2],3,values[3]==null?null:new Coordinate(4,values[3]));
        Coordinate middle=exclusive(values[1],2,inner);
        Coordinate found=exclusive(values[0],1,middle);
        if (found == null) throw new IllegalArgumentException("no gradient anchor");
        return found;
    }

    private static Coordinate exclusive(Integer value,int kind,Coordinate other) {
        return value==null?other:other==null?new Coordinate(kind,value):null;
    }

    private static String word(Object raw) {
        if (!(raw instanceof String s)) throw new IllegalArgumentException("expected a gradient identifier");
        return s;
    }

    private static float value(Object raw) {
        float n;
        if (raw instanceof Number num) n = num.floatValue();
        else if (raw instanceof Boolean yes) n = yes ? 1f : 0f;
        else throw new IllegalArgumentException("expected a gradient value");
        if (!(n >= -1_000_000f && n <= 1_000_000f)) throw new IllegalArgumentException("gradient value outside codec range");
        return n;
    }
}
