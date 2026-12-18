package calcite.world;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

/** Port of the noise probe's binary32 scalar/grid/range output. */
public final class NoiseOracle {
    private NoiseOracle() {}
    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<String,Object> args,List<byte[]> blobs) {
        var kind = switch (string(args.get("random"))) {
            case "legacy" -> TerrainNoise.RandomKind.LEGACY;
            case "xoroshiro" -> TerrainNoise.RandomKind.XOROSHIRO;
            default -> throw new IllegalArgumentException("unknown random source");
        };
        long seed = Long.parseLong(string(args.get("seed")));
        if (!(args.get("noise") instanceof Map<?,?> n)) throw new IllegalArgumentException("expected noise description");
        TerrainNoise noise;
        try {
            noise = switch (string(n.get("type"))) {
                case "perlin" -> TerrainNoise.perlin(kind,seed);
                case "smeared" -> TerrainNoise.smeared(kind,seed,decimal(n.get("fudge_y_scale")));
                case "simplex" -> TerrainNoise.simplex(kind,seed,Boolean.TRUE.equals(n.get("discard_offset")));
                case "fbm" -> TerrainNoise.fbm(kind,seed,integer(n.get("first_octave")),decimal(n.get("smear_scale_y")),decimal(n.get("value_factor")));
                case "normal" -> TerrainNoise.normal(kind,seed,parameters(n.get("parameters")),false);
                case "legacy_nether" -> TerrainNoise.normal(kind,seed,parameters(n.get("parameters")),true);
                default -> throw new IllegalArgumentException("unknown noise type");
            };
        } catch (IllegalArgumentException | IllegalStateException e) {
            return new Result(Map.of("exception",e.getClass().getSimpleName(),"error",e.getMessage()),List.of());
        }
        String fn = string(args.get("fn"));
        ByteBuffer out;
        switch (fn) {
            case "get2", "get3" -> {
                int columns = fn.equals("get3") ? 3 : 2;
                if (blobs.size()!=1 || blobs.getFirst().length%(8*columns)!=0)
                    throw new IllegalArgumentException("expected one blob of whole position records");
                var src=ByteBuffer.wrap(blobs.getFirst());
                out=ByteBuffer.allocate(src.remaining()/(2*columns));
                while(src.hasRemaining()) {
                    double x=src.getDouble(), y=src.getDouble();
                    float val=columns==3 ? noise.sample(x,y,src.getDouble()) : noise.sample(x,y);
                    out.putInt(Float.floatToIntBits(val));
                }
            }
            case "volume" -> {
                if (!blobs.isEmpty()) throw new IllegalArgumentException("volume takes no blobs");
                if (!(args.get("volume") instanceof List<?> v) || v.size()!=9)
                    throw new IllegalArgumentException("invalid volume input");
                int[] a=v.stream().mapToInt(NoiseOracle::integer).toArray();
                var volume=new TerrainNoise.Volume(a[0],a[1],a[2],a[3],a[4],a[5],a[6],a[7],a[8]);
                float[] vals=noise.volume(volume,decimal(args.get("xz_scale")),decimal(args.get("y_scale")),Float.parseFloat(string(args.get("amplitude"))));
                out=ByteBuffer.allocate(vals.length*4);
                for (float f : vals) out.putInt(Float.floatToIntBits(f));
            }
            case "range" -> {
                if (!blobs.isEmpty()) throw new IllegalArgumentException("range takes no blobs");
                out=ByteBuffer.allocate(noise.normalParametersRange()==null ? 8 : 16);
                range(out,noise.range());
                if (noise.normalParametersRange()!=null) range(out,noise.normalParametersRange());
            }
            default -> throw new IllegalArgumentException("unknown noise probe operation");
        }
        return new Result(Map.of(),List.of(out.array()));
    }

    private static TerrainNoise.NormalParameters parameters(Object value) {
        if (!(value instanceof Map<?,?> args)) throw new IllegalArgumentException("expected normal noise parameters");
        var modifiers = args.get("amplitude_modifiers") instanceof List<?> list
                ? list.stream().map(x->((Number)x).doubleValue()).toList() : List.<Double>of();
        Object flag=args.get("normalize");
        var normalization=Boolean.FALSE.equals(flag) ? TerrainNoise.Normalization.DISABLED :
                "legacy".equals(flag) ? TerrainNoise.Normalization.LEGACY : TerrainNoise.Normalization.ENABLED;
        return new TerrainNoise.NormalParameters(args.get("base_amplitude") instanceof Number n ? n.doubleValue() : 1.0,
                integer(args.get("base_octave")),args.containsKey("octave_count") ? integer(args.get("octave_count")) : 1,
                normalization,modifiers);
    }
    private static void range(ByteBuffer out,TerrainNoise.Range v) {
        out.putInt(Float.floatToIntBits(v.min())).putInt(Float.floatToIntBits(v.max()));
    }
    private static int integer(Object value) {
        if (!(value instanceof Long n)) throw new IllegalArgumentException("expected integer");
        return Math.toIntExact(n);
    }
    private static String string(Object value) {
        if (!(value instanceof String s)) throw new IllegalArgumentException("expected string");
        return s;
    }
    private static double decimal(Object value) {
        return switch (string(value)) {
            case "nan" -> Double.NaN;
            case "inf", "infinity" -> Double.POSITIVE_INFINITY;
            case "-inf", "-infinity" -> Double.NEGATIVE_INFINITY;
            default -> Double.parseDouble(string(value));
        };
    }
}
