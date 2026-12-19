package calcite.plugin;

import static calcite.plugin.CalciteV1.Scope.GLOBAL;
import static calcite.plugin.CalciteV1.Scope.WORLDGEN;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

public final class CalciteV1DensityStageTest {
    private static final int DENSITY = 109;
    private static final long WORLDGEN_FEATURE = 1L << 1;
    private static final long HIGH_INDEX = 0x8000_0004L;
    private static final Map<Long, String> STOCK = Map.of(
            1L, "minecraft:overworld/continents", 2L, "minecraft:overworld/erosion",
            3L, "minecraft:overworld/ridges", HIGH_INDEX, "test:unsupported");
    private static final long CONTINENTS = entry(21, 1);

    public static void main(String[] args) throws Exception {
        var worldgen = invocation(WORLDGEN, WORLDGEN_FEATURE);
        int checked = 0;
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                CalciteV1DensityStageTest.class.getResourceAsStream("worldgen-density-1197.tsv")),
                StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                String[] row = line.split("\t");
                long seed = Long.parseUnsignedLong(row[0]);
                long index = switch (row[1]) {
                    case "minecraft:overworld/continents" -> 1;
                    case "minecraft:overworld/erosion" -> 2;
                    case "minecraft:overworld/ridges" -> 3;
                    default -> throw new AssertionError("unexpected native function " + row[1]);
                };
                long bits = Long.parseUnsignedLong(row[5]);
                var stage = new CalciteV1DensityStage(STOCK, seed);
                try (var core = CalciteV1Core.densityLoan(worldgen, "fixture", new byte[0], stage)) {
                    var mem = blank();
                    for (int repeat = 0; repeat < 2; repeat++) {
                        check(0, core.dispatch(DENSITY, worldgen.token(), mem, entry(21, index),
                                Integer.parseInt(row[2]), Integer.parseInt(row[3]), Integer.parseInt(row[4]), 1));
                        check(bits, ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getLong(1));
                        check(0xa5, Byte.toUnsignedInt(mem[0]));
                        check(0xa5, Byte.toUnsignedInt(mem[9]));
                    }
                }
                checked++;
            }
        }
        check(45, checked);

        var sampled = new CalciteV1DensityStage(STOCK, 0);
        try (var core = new CalciteV1Core(worldgen, "fixture", new byte[0])) {
            rejected(core, worldgen, -6, CONTINENTS, 1);
            rejected(core, worldgen, -2, 0, 99); // the outer ABI checks kind before pointer
            rejected(core, worldgen, -1, CONTINENTS, 99);
        }
        try (var core = CalciteV1Core.densityLoan(worldgen, "fixture", new byte[0], sampled)) {
            rejected(core, worldgen, -2, entry(2, 1), 1);
            rejected(core, worldgen, -2, entry(21, 77), 1);
            rejected(core, worldgen, -4, entry(21, HIGH_INDEX), 1);
            rejected(core, -8, null, CONTINENTS, 1);
        }
        var withoutFeature = invocation(WORLDGEN, 1);
        var global = invocation(GLOBAL, WORLDGEN_FEATURE);
        try (var core = CalciteV1Core.densityLoan(withoutFeature, "fixture", new byte[0], sampled)) {
            rejected(core, withoutFeature, -4, CONTINENTS, 1);
        }
        try (var core = CalciteV1Core.densityLoan(global, "fixture", new byte[0], sampled)) {
            rejected(core, global, -5, CONTINENTS, 1);
        }
        try (var core = CalciteV1Core.densityLoan(worldgen, "fixture", new byte[0], new CalciteV1DensityStage(STOCK))) {
            rejected(core, worldgen, -6, CONTINENTS, 1);
            rejected(core, worldgen, -2, entry(21, 77), 1);
        }
        System.out.println("Plugin density loan: " + checked + " raw Calx points, repeated reads and ABI refusal ordering.");
    }

    private static CalciteV1.Invocation invocation(CalciteV1.Scope scope, long features) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(scope, false, 1, 1), 0, features);
    }

    private static long entry(int generation, long index) {
        return CalciteV1.Handle.make(6, index, generation).raw();
    }

    private static byte[] blank() {
        var bytes = new byte[10];
        Arrays.fill(bytes, (byte) 0xa5);
        return bytes;
    }

    private static void rejected(CalciteV1Core core, CalciteV1.Invocation inv, int status, long raw, long out) {
        rejected(core, status, inv.token(), raw, out);
    }

    private static void rejected(CalciteV1Core core, int status, CalciteV1.ContextToken token, long raw, long out) {
        var mem = blank();
        check(status, core.dispatch(DENSITY, token, mem, raw, -29, 73, 41, out));
        if (!Arrays.equals(mem, blank())) throw new AssertionError("failed density read wrote output");
    }

    private static void check(long expected, long actual) {
        if (expected != actual) throw new AssertionError(Long.toHexString(expected)
                + " != " + Long.toHexString(actual));
    }
}
