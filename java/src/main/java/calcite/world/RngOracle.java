package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Oracle v1 operation adapter over the actual world-generation random sources. */
public final class RngOracle {
    private RngOracle() {}

    public record Result(Map<String, Object> output, byte[] data) {}

    public static Result run(Map<String, Object> input) throws IOException {
        WorldgenRandomBits current = switch (string(input.get("kind"))) {
            case "legacy", "single_threaded" -> new WorldgenRandom.Legacy(seed(input.get("seed")));
            case "xoroshiro" -> new WorldgenRandom.Xoroshiro(seed(input.get("seed")));
            case "xoroshiro128" -> WorldgenRandom.Xoroshiro.of(seed(input.get("seed_lo")), seed(input.get("seed_hi")));
            case "worldgen_legacy" -> WorldgenRandom.legacy(seed(input.get("seed")));
            case "worldgen_xoroshiro" -> WorldgenRandom.xoroshiro(seed(input.get("seed")));
            default -> throw new IllegalArgumentException("unknown random source");
        };
        if (!(input.get("ops") instanceof List<?> ops)) throw new IllegalArgumentException("ops must be an array");
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            for (int i = 0; i < ops.size(); i++) {
                if (!(ops.get(i) instanceof List<?> op) || op.isEmpty())
                    throw new IllegalArgumentException("expected nonempty operation array at " + i);
                String name = string(op.getFirst());
                if ((name.equals("nextInt") && op.size() == 2 && number(op.get(1)) <= 0)
                        || (name.equals("nextIntBetween") && op.size() == 3
                            && number(op.get(2)) - number(op.get(1)) + 1 <= 0))
                    return rejected(bytes, i, "Bound must be positive");
                if (name.equals("nextIntRange") && op.size() == 3) {
                    int origin = number(op.get(1)), bound = number(op.get(2));
                    if (origin >= bound) return rejected(bytes, i, "bound - origin is non positive");
                    if (bound - origin <= 0) return rejected(bytes, i, "Bound must be positive");
                }
                current = operate(out, current, name, op);
            }
        }
        return new Result(Map.of(), bytes.toByteArray());
    }

    private static Result rejected(ByteArrayOutputStream bytes, int i, String message) {
        return new Result(Map.of("exception", "IllegalArgumentException", "error", message, "at", i),
                bytes.toByteArray());
    }

    private static WorldgenRandomBits operate(DataOutputStream out, WorldgenRandomBits source, String command, List<?> a) throws IOException {
        int size = switch (command) {
            case "nextInt" -> a.size() == 1 ? 1 : 2;
            case "nextLong", "nextBoolean", "nextFloat", "nextDouble", "nextGaussian", "fork" -> 1;
            case "setSeed", "consume", "fromHashOf", "fromSeed" -> 2;
            case "nextIntRange", "nextIntBetween", "triangle" -> 3;
            case "at", "setDecorationSeed", "setFeatureSeed", "setLargeFeatureSeed" -> 4;
            case "setLargeFeatureWithSalt" -> 5;
            default -> throw new IllegalArgumentException("unknown random operation " + command);
        };
        if (a.size() != size) throw new IllegalArgumentException("incorrect argument count for " + command);
        switch (command) {
            case "nextInt" -> out.writeInt(a.size() == 1 ? source.nextInt() : source.nextInt(number(a.get(1))));
            case "nextIntRange" -> out.writeInt(source.nextIntRange(number(a.get(1)), number(a.get(2))));
            case "nextIntBetween" -> out.writeInt(source.nextIntBetween(number(a.get(1)), number(a.get(2))));
            case "nextLong" -> out.writeLong(source.nextLong());
            case "nextBoolean" -> out.writeBoolean(source.nextBoolean());
            case "nextFloat" -> out.writeInt(Float.floatToRawIntBits(source.nextFloat()));
            case "nextDouble" -> out.writeLong(Double.doubleToRawLongBits(source.nextDouble()));
            case "nextGaussian" -> out.writeLong(Double.doubleToRawLongBits(source.nextGaussian()));
            case "triangle" -> out.writeLong(Double.doubleToRawLongBits(source.triangle(floating(a.get(1)), floating(a.get(2)))));
            case "setSeed" -> source.setSeed(seed(a.get(1)));
            case "consume" -> {
                int n = number(a.get(1));
                if (n > 1_000_000) throw new IllegalArgumentException("consume exceeds oracle work limit");
                source.consume(n);
            }
            case "fork", "at", "fromHashOf", "fromSeed" -> {
                WorldRandomBits underlying = source instanceof WorldgenRandom generator
                        ? generator.underlyingSource() : source;
                if (underlying instanceof WorldgenRandom.Legacy legacy) {
                    if (command.equals("fork")) return legacy.fork();
                    var positions = legacy.forkPositional();
                    return switch (command) {
                        case "at" -> positions.at(number(a.get(1)), number(a.get(2)), number(a.get(3)));
                        case "fromHashOf" -> positions.fromHashOf(string(a.get(1)));
                        default -> WorldgenRandom.LegacyPositions.fromSeed(seed(a.get(1)));
                    };
                }
                if (underlying instanceof WorldgenRandom.Xoroshiro xoro) {
                    if (command.equals("fork")) return xoro.fork();
                    var positions = xoro.forkPositional();
                    return switch (command) {
                        case "at" -> positions.at(number(a.get(1)), number(a.get(2)), number(a.get(3)));
                        case "fromHashOf" -> positions.fromHashOf(string(a.get(1)));
                        default -> positions.fromSeed(seed(a.get(1)));
                    };
                }
                throw new IllegalArgumentException("unsupported positional source");
            }
            default -> {
                if (!(source instanceof WorldgenRandom generator))
                    throw new IllegalArgumentException("world-generation operation requires a worldgen source");
                long seed = seed(a.get(1));
                int x = number(a.get(2)), z = number(a.get(3));
                switch (command) {
                    case "setDecorationSeed" -> out.writeLong(generator.setDecorationSeed(seed, x, z));
                    case "setFeatureSeed" -> generator.setFeatureSeed(seed, x, z);
                    case "setLargeFeatureSeed" -> generator.setLargeFeatureSeed(seed, x, z);
                    case "setLargeFeatureWithSalt" -> generator.setLargeFeatureWithSalt(seed, x, z, number(a.get(4)));
                    default -> throw new AssertionError();
                }
            }
        }
        return source;
    }

    private static String string(Object value) {
        if (value instanceof String s) return s;
        throw new IllegalArgumentException("expected string");
    }
    private static int number(Object value) {
        if (value instanceof Long n) return Math.toIntExact(n);
        throw new IllegalArgumentException("expected integer");
    }
    private static long seed(Object value) { return Long.parseLong(string(value)); }
    private static double floating(Object value) { return Double.parseDouble(string(value)); }
}
