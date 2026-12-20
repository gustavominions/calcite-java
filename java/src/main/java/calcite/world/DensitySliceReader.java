package calcite.world;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** The shared stock inputs of the bounded density slices. */
final class DensitySliceReader {
    private final long seed;
    private final boolean legacy, arithmetic, cached, extended;
    private final Map<String,TerrainNoise> noises = new HashMap<>();
    private final Map<DensityNoise.Shift,DirectDensitySlice.Root> shiftAliases = new EnumMap<>(DensityNoise.Shift.class);
    private final StockDensityAssets assets;
    private final int minY,height,sea;
    private final Map<String,DirectDensitySlice.Root> named=new HashMap<>();
    private final Map<Object,DirectDensitySlice.Root> cachedInputs=new HashMap<>();
    private final HashSet<String> visiting=new HashSet<>();
    private DirectDensitySlice.Root endIslands;
    private int nodes;

    DensitySliceReader(Map<?,?> input, boolean arithmetic) {
        this(input, arithmetic, false);
    }

    DensitySliceReader(Map<?,?> input, boolean arithmetic, boolean extended) {
        this(input,arithmetic,extended,null,-64,384,63);
    }

    DensitySliceReader(Map<?,?> input,boolean arithmetic,boolean extended,StockDensityAssets assets,int minY,int height,int sea) {
        if (!(input.get("seed") instanceof String seedText) || !(input.get("legacy_random") instanceof Boolean legacyRandom))
            throw new IllegalArgumentException("expected density seed and options");
        seed = Long.parseLong(seedText);
        legacy = legacyRandom;
        this.arithmetic = arithmetic;
        this.extended = extended;
        cached = Boolean.TRUE.equals(input.get("cached"));
        this.assets=assets;this.minY=minY;this.height=height;this.sea=sea;
    }

    DirectDensitySlice.Root extendedRoot(Object raw) {
        return input(raw, 0);
    }

    DirectDensitySlice.Root root(Map<?,?> node) {
        return arithmetic ? arithmetic(node, 0) : unary(node, 0);
    }

    DirectDensitySlice.Root axisSlice(Map<?,?> node) {
        return axisSlice(node, 0);
    }

    private DirectDensitySlice.Root axisSlice(Map<?,?> node, int depth) {
        if (depth >= (assets==null?17:64) || ++nodes > (assets==null?2048:16384)) throw new IllegalArgumentException("density expression exceeds limits");
        if (!kind(node).equals("slice"))
            throw new UnsupportedOperationException("expected a stock axis slice");
        int coordinate = DirectDensitySlice.integer(node.get("coordinate"));
        var child = node.get("input");
        var root = child instanceof Map<?,?> nested && kind(nested).equals("slice")
                ? axisSlice(nested, depth + 1) : input(child, depth + 1);
        return DensityAxisSlice.Axis.named(node.get("axis")).compile(root, coordinate);
    }

    DirectDensitySlice.Root rounding(Map<?,?> node) {
        var operation = DensityRounding.named(kind(node));
        var value = input(node.get("input"), 1);
        Object raw = node.containsKey("multiple") ? node.get("multiple") : 1L;
        var multiple = input(raw, 1);
        Float literal = constantValue(raw);
        return operation.compile(value, multiple, literal != null && literal == 1f);
    }

    DirectDensitySlice.Root power(Map<?,?> node) {
        if (!kind(node).equals("pow")) throw new UnsupportedOperationException("expected a stock density power function");
        Object base = node.get("base"), exponent = node.get("exponent");
        var b = input(base, 1);
        var e = input(exponent, 1);
        // A literal base takes precedence over the compiler's constant exponent cases.
        Float fixedExponent = constantValue(base) == null ? constantValue(exponent) : null;
        return DensityPower.compile(b, e, fixedExponent);
    }

    DirectDensitySlice.Root selector(Map<?,?> node) {
        return switch (kind(node)) {
            case "range_choice" -> DensitySelector.rangeChoice(
                    input(node.get("input"), 1),
                    literalNumber(node.get("min_inclusive")), literalNumber(node.get("max_exclusive")),
                    input(node.get("when_in_range"), 1), input(node.get("when_out_of_range"), 1));
            case "interval_select" -> intervalSelect(node);
            default -> throw new UnsupportedOperationException("expected a stock density selector");
        };
    }

    private DirectDensitySlice.Root intervalSelect(Map<?,?> node) {
        if (!(node.get("thresholds") instanceof List<?> thresholds) || !(node.get("functions") instanceof List<?> functions)
                || thresholds.isEmpty() || functions.size() != thresholds.size() + 1 || functions.size() > 64)
            throw new IllegalArgumentException("expected two to 64 interval functions and one fewer threshold");
        float[] limits = new float[thresholds.size()];
        for (int i = 0; i < limits.length; i++) {
            if (!(thresholds.get(i) instanceof Number value)) throw new IllegalArgumentException("non-numeric interval threshold");
            limits[i] = literalNumber(value);
            if (i > 0 && limits[i] < limits[i - 1]) throw new IllegalArgumentException("interval thresholds must be ascending");
        }
        var condition = input(node.get("input"), 1);
        var branches = new ArrayList<DirectDensitySlice.Root>();
        for (var branch : functions) branches.add(input(branch, 1));
        return DensitySelector.intervalSelect(condition, limits, List.copyOf(branches));
    }

    private DirectDensitySlice.Root arithmetic(Map<?,?> node, int depth) {
        String kind = kind(node);
        if (kind.equals("lerp")) {
            return DensityLerp.compile(input(node.get("alpha"), depth + 1),
                    input(node.get("first"), depth + 1), input(node.get("second"), depth + 1));
        }
        if (kind.equals("clamp")) {
            var child = input(node.get("input"), depth + 1);
            float min = literalNumber(node.get("min")), max = literalNumber(node.get("max"));
            return DensityBinary.clamp(child, min, max);
        }
        var op = DensityBinary.named(kind);
        Object left = node.get("left"), right = node.get("right");
        var l = input(left, depth + 1);
        var r = input(right, depth + 1);
        return op.compile(l, r, constantValue(left), constantValue(right));
    }

    private DirectDensitySlice.Root unary(Map<?,?> node, int depth) {
        DensityUnary operation;
        try {
            operation = DensityUnary.named(kind(node));
        } catch (IllegalArgumentException e) {
            throw new UnsupportedOperationException("expected a stock unary density transform");
        }
        var child = input(node.get("input"), depth + 1);
        return new DirectDensitySlice.Root(child.axes(), operation.range(child.range()), new DirectDensitySlice.Sampler() {
            @Override public float sample(int x, int y, int z) { return operation.sample(child.sampler().sample(x, y, z)); }
            @Override public void beginVolume(TerrainNoise.Volume volume) { child.sampler().beginVolume(volume); }
            @Override public float inVolume(int x, int y, int z) { return operation.sample(child.sampler().inVolume(x, y, z)); }
        });
    }

    private DirectDensitySlice.Root input(Object raw, int depth) {
        if (depth > (assets==null?17:64) || ++nodes > (assets==null?2048:16384)) throw new IllegalArgumentException("density expression exceeds limits");
        if (raw instanceof Number || raw instanceof Boolean) return literal(constant(raw));
        if (extended && raw instanceof String name) {
            if(assets!=null&&assets.definition(name)!=null) return named(name,depth);
            if (name.equals("minecraft:zero") || name.equals("zero")) return literal(0);
            if (name.equals("minecraft:end/islands") || name.equals("end/islands")) return endIslands();
            if (name.endsWith("/base_3d_noise")) return DensityBlendedSlice.root(name,seed,legacy);
            return stockShift(name);
        }
        if (!(raw instanceof Map<?,?> node)) throw new UnsupportedOperationException("density references are not supported");
        if (extended) {
            switch (kind(node)) {
                case "blend_density": {
                    var child = input(node.get("input"), depth + 1);
                    return child;
                }
                case "blend_alpha": return DensityMarkerSlice.sampleWithoutContext(5, new TerrainNoise.Range(0, 1), 1);
                case "blend_offset": return DensityMarkerSlice.sampleWithoutContext(5,
                        new TerrainNoise.Range(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY), 0);
                case "end_outer_islands": return endIslands();
                case "noise": return normalNoise(node, depth + 1, true);
                case "old_blended_noise": return DensityBlendedSlice.root(node,seed,legacy);
                case "shift_a": return DensityNoise.shift(namedNoise(node), DensityNoise.Shift.A);
                case "shift_b": return DensityNoise.shift(namedNoise(node), DensityNoise.Shift.B);
                case "shift": return DensityNoise.shift(namedNoise(node), DensityNoise.Shift.XYZ);
                case "pow": return power(node);
                case "range_choice", "interval_select": return selector(node);
                case "ceil", "floor", "round", "truncate": return rounding(node);
                case "cache": return cache(node.get("input"),depth+1);
                case "domain_warp": {
                    Object dx=node.containsKey("offset_x")?node.get("offset_x"):0L;
                    Object dy=node.containsKey("offset_y")?node.get("offset_y"):0L;
                    Object dz=node.containsKey("offset_z")?node.get("offset_z"):0L;
                    Float cx=constantValue(dx), cy=constantValue(dy), cz=constantValue(dz);
                    if (cx!=null && cy!=null && cz!=null && Float.floatToRawIntBits(cx)==0
                            && Float.floatToRawIntBits(cy)==0 && Float.floatToRawIntBits(cz)==0)
                        throw new IllegalArgumentException("At least one of offset_x, offset_y, or offset_z must be specified");
                    return DensityExtended.warp(input(node.get("input"), depth + 1), input(dx, depth + 1),
                            input(dy, depth + 1), input(dz, depth + 1), cx,cy,cz);
                }
                case "find_top_surface": return DensityExtended.findTop(input(node.get("density"), depth + 1),
                        input(node.get("upper_bound"), depth + 1), DirectDensitySlice.integer(node.get("lower_bound")),
                        DirectDensitySlice.integer(node.get("cell_height")));
                case "upscale": return DensityExtended.upscale(input(node.get("input"), depth + 1), node);
                case "spline": return DensitySpline.read(node.get("spline"), rawValue -> input(rawValue, depth + 1));
                case "slice": return axisSlice(node, depth);
                default: break;
            }
        }
        return switch (kind(node)) {
            case "constant" -> literal(constant(node));
            case "gradient" -> {
                var g = DensityGradient.read(node,minY,height,sea);
                yield new DirectDensitySlice.Root(g.axes(), g.range(), g::sample);
            }
            case "distance_to_point" -> distance(node);
            case "beardifier" -> DensityMarkerSlice.beardifierWithoutContext();
            case "noise" -> noise(node);
            case "sub" -> arithmetic ? arithmetic(node, depth) : shiftedDistance(node);
            case "add", "mul", "div", "min", "max", "clamp", "lerp" -> {
                if (!arithmetic) throw new UnsupportedOperationException("expected a stock unary density input");
                yield arithmetic(node, depth);
            }
            default -> unary(node, depth);
        };
    }

    private DirectDensitySlice.Root cache(Object raw,int depth) {
        if(!cached) return input(raw,depth);
        // The seeded compiler prepares a cache once per input, including equal inline subgraphs.
        var prepared=cachedInputs.get(raw);
        if(prepared!=null) return prepared;
        prepared=DensityExtended.cache(input(raw,depth));
        cachedInputs.put(raw,prepared);
        return prepared;
    }

    private DirectDensitySlice.Root named(String id,int depth) {
        String name=ClimateRouter.qualified(id);
        var known=named.get(name);
        if(known!=null) return known;
        if(!visiting.add(name)) throw new IllegalArgumentException("cyclic stock density reference "+name);
        try {
            var decoded=input(assets.definition(name),depth+1);
            named.put(name,decoded);
            return decoded;
        } finally { visiting.remove(name); }
    }

    private DirectDensitySlice.Root endIslands() {
        if (endIslands==null) endIslands=DensityEndIslands.root(seed);
        return endIslands;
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

    DirectDensitySlice.Root noiseRoot(Object value) {
        if (value instanceof String name) return stockShift(name);
        if (value instanceof Map<?,?> node) return noiseExpression(node, 0);
        throw new UnsupportedOperationException("expected named stock density noise");
    }

    private DirectDensitySlice.Root noiseExpression(Map<?,?> node, int depth) {
        if (depth > 16 || ++nodes > 2048) throw new IllegalArgumentException("density noise expression exceeds limits");
        return switch (kind(node)) {
            case "noise" -> normalNoise(node, depth, true);
            case "shift_a" -> DensityNoise.shift(namedNoise(node), DensityNoise.Shift.A);
            case "shift_b" -> DensityNoise.shift(namedNoise(node), DensityNoise.Shift.B);
            case "shift" -> DensityNoise.shift(namedNoise(node), DensityNoise.Shift.XYZ);
            default -> throw new UnsupportedOperationException("expected a stock density noise or shift");
        };
    }

    private DirectDensitySlice.Root stockShift(String id) {
        var kind = switch (id) {
            case "shift_x", "minecraft:shift_x" -> DensityNoise.Shift.A;
            case "shift_z", "minecraft:shift_z" -> DensityNoise.Shift.B;
            default -> throw new UnsupportedOperationException("unsupported stock density shift reference");
        };
        return shiftAliases.computeIfAbsent(kind, shift -> {
            var noise = noises.computeIfAbsent("minecraft:offset", key -> ClimateRouter.stockNoise(key, seed, legacy));
            var root = DensityNoise.shift(noise, shift);
            return cached ? DensityNoise.cachedShift(root) : root;
        });
    }

    private DirectDensitySlice.Root noise(Map<?,?> node) {
        return normalNoise(node, 0, false);
    }

    private DirectDensitySlice.Root normalNoise(Map<?,?> node, int depth, boolean dynamic) {
        var n = namedNoise(node);
        double xz = number(node.get("xz_scale")).doubleValue(), ys = number(node.get("y_scale")).doubleValue();
        if (!Double.isFinite(xz) || !Double.isFinite(ys))
            throw new IllegalArgumentException("non-finite density noise scale");
        return DensityNoise.normal(n, xz, ys, shift(node, "shift_x", depth, dynamic),
                shift(node, "shift_y", depth, dynamic), shift(node, "shift_z", depth, dynamic));
    }

    private TerrainNoise namedNoise(Map<?,?> node) {
        if(node.get("noise") instanceof Map<?,?> inline) {
            validateInlineNoise(inline);
            // The seeded runtime assigns a stream by registry key, which inline holders do not have.
            throw new DensityCompileRejection("NoSuchElementException","No value present");
        }
        if (!(node.get("noise") instanceof String key))
            throw new IllegalArgumentException("expected a named or inline normal noise");
        return noises.computeIfAbsent(key, id -> ClimateRouter.stockNoise(id, seed, legacy));
    }

    private static void validateInlineNoise(Map<?,?> inline) {
        double amplitude=inline.containsKey("base_amplitude")?noiseNumber(inline.get("base_amplitude")):1;
        int octave=DirectDensitySlice.integer(inline.get("base_octave"));
        int count=inline.containsKey("octave_count")?DirectDensitySlice.integer(inline.get("octave_count")):1;
        TerrainNoise.Normalization normalization=inline.containsKey("normalize")?switch(inline.get("normalize")) {
            case Boolean enabled -> enabled?TerrainNoise.Normalization.ENABLED:TerrainNoise.Normalization.DISABLED;
            case String text when text.equals("legacy") -> TerrainNoise.Normalization.LEGACY;
            case null, default -> throw new IllegalArgumentException("invalid inline noise normalization");
        }:TerrainNoise.Normalization.ENABLED;
        var modifiers=inline.containsKey("amplitude_modifiers")
                ?ClimateRouter.list(inline.get("amplitude_modifiers")).stream().map(DensitySliceReader::noiseNumber).toList()
                :List.<Double>of();
        new TerrainNoise.NormalParameters(amplitude,octave,count,normalization,modifiers);
    }

    private static double noiseNumber(Object raw) {
        if(!(raw instanceof Number n)) throw new IllegalArgumentException("expected a numeric noise parameter");
        return n.doubleValue();
    }

    private DensityNoise.Offset shift(Map<?,?> node, String field, int depth, boolean dynamic) {
        Object raw = node.containsKey(field) ? node.get(field) : 0L;
        if (extended && (raw instanceof String || raw instanceof Map<?,?> sub && !kind(sub).equals("constant")))
            return new DensityNoise.Offset(input(raw, depth + 1), false);
        if (dynamic && raw instanceof String name)
            return new DensityNoise.Offset(stockShift(name), false);
        if (dynamic && raw instanceof Map<?,?> sub && !kind(sub).equals("constant"))
            return new DensityNoise.Offset(noiseExpression(sub, depth + 1), false);
        float value = constant(raw);
        return new DensityNoise.Offset(literal(value), Float.floatToRawIntBits(value) == 0);
    }

    private static String kind(Map<?,?> node) {
        if (!(node.get("type") instanceof String name)) throw new IllegalArgumentException("expected density type");
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    private static DirectDensitySlice.Root literal(float n) {
        return new DirectDensitySlice.Root(0, DensityUnary.bounds(n, n), (x, y, z) -> n);
    }

    private static float constant(Object raw) {
        if (raw instanceof Map<?,?> n) {
            if (!kind(n).equals("constant")) throw new UnsupportedOperationException("expected a literal density input");
            raw = n.get("value");
        }
        return literalNumber(raw);
    }

    private static Float constantValue(Object raw) {
        return raw instanceof Number || raw instanceof Boolean
                || raw instanceof Map<?,?> node && kind(node).equals("constant") ? constant(raw) : null;
    }

    private static float literalNumber(Object raw) {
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
