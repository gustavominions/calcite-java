package calcite.world;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** Adapter for the upstream palette probe. The bytes come from the routable palette implementations. */
public final class PaletteOracle {
    private PaletteOracle() {}

    public static byte[] run(Map<String, Object> input) throws IOException {
        var cases = list(input.get("ops"));
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        switch (string(input.get("of"))) {
            case "container" -> container(out, input, cases);
            case "storage" -> storage(out, input, cases);
            default -> throw new IllegalArgumentException("of must be container or storage");
        }
        return bytes.toByteArray();
    }

    private static void container(DataOutputStream out, Map<String, Object> input, List<?> cases) throws IOException {
        int registry = number(input.get("registry"));
        if (registry < 1 || registry > 1 << 20) throw new IllegalArgumentException("invalid registry size");
        var kind = switch (string(input.get("strategy"))) {
            case "block_states" -> RuntimePalette.Kind.BLOCK_STATES;
            case "biomes" -> RuntimePalette.Kind.BIOMES;
            case "noise_biomes" -> RuntimePalette.Kind.NOISE_BIOMES;
            default -> throw new IllegalArgumentException("invalid palette strategy");
        };
        var palette = new RuntimePalette(kind, registry, number(input.get("value")));
        int entries = kind.entries();
        for (Object item : cases) {
            var op = list(item);
            switch (string(op.getFirst())) {
                case "set" -> palette.set(number(op.get(1)), number(op.get(2)));
                case "get" -> out.writeInt(palette.get(number(op.get(1))));
                case "get_and_set" -> out.writeInt(palette.getAndSet(number(op.get(1)), number(op.get(2))));
                case "random_sets" -> {
                    var draws = new Draws(Long.parseLong(string(op.get(1))));
                    int count = number(op.get(2)), low = number(op.get(3)), high = number(op.get(4));
                    if (low < 0 || low >= high || high > registry || count > 2_000_000)
                        throw new IllegalArgumentException("invalid random set bounds");
                    for (int n = 0; n < count; n++) palette.set(draws.next() % entries, low + draws.next() % (high - low));
                }
                case "bits" -> out.writeInt(palette.bits());
                case "write" -> {
                    byte[] wire = palette.wire();
                    out.writeInt(wire.length);
                    out.write(wire);
                }
                case "pack" -> {
                    var packed = palette.pack();
                    ints(out, packed.palette());
                    long[] data = packed.data();
                    out.writeBoolean(data != null);
                    if (data != null) longs(out, data);
                }
                case "unpack", "repack" -> {
                    try {
                        var packed = string(op.getFirst()).equals("repack") ? palette.pack()
                                : new RuntimePalette.DiskData(list(op.get(1)).stream().mapToInt(PaletteOracle::number).toArray(),
                                op.get(2) == null ? null : parsedLongs(op.get(2)));
                        palette = RuntimePalette.unpack(kind, registry, packed);
                        out.writeByte(0);
                    } catch (IllegalArgumentException e) {
                        out.writeByte(1);
                        message(out, e.getMessage());
                    }
                }
                case "counts" -> {
                    var counts = palette.counts();
                    out.writeInt(counts.size());
                    for (var count : counts) {
                        out.writeInt(count.value());
                        out.writeInt(count.count());
                    }
                }
                default -> throw new IllegalArgumentException("unrecognized container operation");
            }
        }
    }

    private static void storage(DataOutputStream out, Map<String, Object> input, List<?> cases) throws IOException {
        int bits = number(input.get("bits")), size = number(input.get("size"));
        if (size < 0 || size > 4096) throw new IllegalArgumentException("invalid storage size");
        var storage = new BitStorage(bits, size);
        for (Object item : cases) {
            var op = list(item);
            switch (string(op.getFirst())) {
                case "set" -> storage.set(number(op.get(1)), number(op.get(2)));
                case "get" -> out.writeInt(storage.get(number(op.get(1))));
                case "get_and_set" -> out.writeInt(storage.getAndSet(number(op.get(1)), number(op.get(2))));
                case "fill" -> storage.fill(number(op.get(1)));
                case "random_sets" -> {
                    var draws = new Draws(Long.parseLong(string(op.get(1))));
                    int count = number(op.get(2)), low = number(op.get(3)), high = number(op.get(4));
                    if (size == 0 || low < 0 || low >= high || high - 1 > storage.mask() || count > 2_000_000)
                        throw new IllegalArgumentException("invalid random set bounds");
                    for (int n = 0; n < count; n++) storage.set(draws.next() % size, low + draws.next() % (high - low));
                }
                case "values" -> ints(out, storage.values());
                case "longs" -> longs(out, storage.words());
                case "load" -> {
                    try {
                        storage = new BitStorage(bits, size, parsedLongs(op.get(1)));
                        out.writeByte(0);
                    } catch (IllegalArgumentException e) {
                        out.writeByte(1);
                        message(out, e.getMessage());
                    }
                }
                default -> throw new IllegalArgumentException("unrecognized storage operation");
            }
        }
    }

    private static void ints(DataOutputStream out, int[] values) throws IOException {
        out.writeInt(values.length);
        for (int v : values) out.writeInt(v);
    }
    private static void longs(DataOutputStream out, long[] values) throws IOException {
        out.writeInt(values.length);
        for (long v : values) out.writeLong(v);
    }
    private static void message(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }
    private static int number(Object o) {
        if (!(o instanceof Number n)) throw new IllegalArgumentException("expected number");
        return Math.toIntExact(n.longValue());
    }
    private static String string(Object o) {
        if (!(o instanceof String s)) throw new IllegalArgumentException("expected string");
        return s;
    }
    private static List<?> list(Object o) {
        if (!(o instanceof List<?> list)) throw new IllegalArgumentException("expected list");
        return list;
    }
    private static long[] parsedLongs(Object o) { return list(o).stream().mapToLong(x -> Long.parseLong(string(x))).toArray(); }

    private static final class Draws {
        long state;
        Draws(long seed) { state = seed; }
        int next() {
            state = state * 6364136223846793005L + 1442695040888963407L;
            return (int) (state >>> 33);
        }
    }
}
