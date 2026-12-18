package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class CalciteV1WorldViewTest {
    private static final long A = 0x0300_0001_0000_0000L, DYNAMIC = 0x0300_0002_0000_0000L;
    private static final long PENDING = DYNAMIC + 1, FAILED = DYNAMIC + 2, READY = DYNAMIC + 3;
    private static final String OVERWORLD = "minecraft:overworld", OPEN_WORLD = "fixture:ready";
    private static final List<CalciteV1WorldView.Entry> PUBLISHED = List.of(
            new CalciteV1WorldView.Entry(0, A, OVERWORLD),
            new CalciteV1WorldView.Entry(1, 0, "fixture:retired"),
            new CalciteV1WorldView.Entry(2, READY, OPEN_WORLD));
    private static final Map<Long, CalciteV1WorldView.Open> OPENS = Map.of(
            PENDING, CalciteV1WorldView.Open.PENDING, FAILED, CalciteV1WorldView.Open.FAILED,
            READY, CalciteV1WorldView.Open.READY);
    private static final long DYNAMIC_FEATURE = 1L << 2, DYNAMIC_CAP = 1L << 11;
    private CalciteV1WorldViewTest() {}
    public static void main(String[] args) {
        byte[] memory = new byte[128];
        var view = new CalciteV1WorldView(PUBLISHED, OPENS, null);
        var global = token(CalciteV1.Scope.GLOBAL);
        try (var core = core(global, DYNAMIC_CAP, 1 | DYNAMIC_FEATURE, view)) {
            memory[90] = (byte) 0xff;
            eq(-13, core.dispatch(51, global, memory, 90, 1, -1)); // UTF-8 before result pointer
            eq(-1, core.dispatch(51, global, memory, -1, 1, -1));
            eq(-9, lookup(core, global, memory, "fixture:retired", 120));
            eq(-9, lookup(core, global, memory, "fixture:pending", 120));
            eq(-9, lookup(core, global, memory, "Minecraft:Overworld", 120));
            eq(-1, lookup(core, global, memory, OVERWORLD, 121));
            eq(0, lookup(core, global, memory, OVERWORLD, 120));
            if (word(memory, 120) != A) throw new AssertionError("static handle bytes");
            eq(0, lookup(core, global, memory, OPEN_WORLD, 120));
            if (word(memory, 120) != READY) throw new AssertionError("dynamic handle bytes");
            eq(-2, core.dispatch(52, global, memory, 0, -1, 1));
            eq(-1, core.dispatch(52, global, memory, PENDING, -1, 1));
            eq(-18, core.dispatch(52, global, memory, PENDING, 0, 20));
            eq(-17, core.dispatch(52, global, memory, FAILED, 0, 20));
            eq(-3, core.dispatch(52, global, memory, DYNAMIC + 99, 0, 20));
            eq(-3, core.dispatch(52, global, memory, A + 1, 0, 20));
            eq(OVERWORLD.length(), core.dispatch(52, global, memory, A, -1, 0));
            eq(OVERWORLD.length(), core.dispatch(135, global, memory, 100, 20));
            text(OVERWORLD, memory, 100);
            eq(OPEN_WORLD.length(), core.dispatch(52, global, memory, READY, 100, 20));
            text(OPEN_WORLD, memory, 100);
            eq(-2, core.dispatch(170, global, memory, 0L, -1));
            eq(-1, core.dispatch(170, global, memory, READY, 125));
            eq(-3, core.dispatch(170, global, memory, A, 124));
            eq(0, core.dispatch(170, global, memory, PENDING, 124));
            eq(0, integer(memory, 124));
            eq(0, core.dispatch(170, global, memory, READY, 124));
            eq(1, integer(memory, 124));
            eq(0, core.dispatch(170, global, memory, FAILED, 124));
            eq(2, integer(memory, 124));
        }
        try (var subject = core(global, 0, 1, new CalciteV1WorldView(PUBLISHED, OPENS,
                new CalciteV1WorldView.Subject(PENDING, "fixture:subject")))) {
            eq(-6, lookup(subject, global, memory, OVERWORLD, 120));
            eq(-3, subject.dispatch(52, global, memory, A, 0, 40));
            String visible = "fixture:subject";
            eq(visible.length(), subject.dispatch(52, global, memory, PENDING, 0, 40));
            text(visible, memory, 0);
        }
        try (var unpublished = core(global, 0, 1, new CalciteV1WorldView(null, OPENS, null))) {
            eq(-6, unpublished.dispatch(52, global, memory, A, 0, 40));
            eq(-6, unpublished.dispatch(52, global, memory, READY, 0, 40));
            eq(-18, unpublished.dispatch(52, global, memory, PENDING, 0, 40));
        }
        try (var noFeature = core(global, DYNAMIC_CAP, 1, view);
                var noCap = core(global, 0, DYNAMIC_FEATURE | 1, view)) {
            eq(-4, noFeature.dispatch(170, global, memory, READY, 0));
            eq(-7, noCap.dispatch(170, global, memory, READY, 0));
        }
        var region = token(CalciteV1.Scope.REGION);
        var worldgen = token(CalciteV1.Scope.WORLDGEN);
        try (var inRegion = core(region, DYNAMIC_CAP, DYNAMIC_FEATURE | 1, view);
                var inWorldgen = core(worldgen, 0, 1, view)) {
            eq(0, lookup(inRegion, region, memory, OPEN_WORLD, 120));
            eq(-5, inRegion.dispatch(170, region, memory, READY, 0));
            eq(-5, lookup(inWorldgen, worldgen, memory, OPEN_WORLD, 120));
            eq(OPEN_WORLD.length(), inWorldgen.dispatch(52, worldgen, memory, READY, 0, 100));
        }
        System.out.println("CalciteV1WorldViewTest: ok (wire names, statuses, permission boundary, gates)");
    }

    private static CalciteV1.ContextToken token(CalciteV1.Scope scope) {
        return CalciteV1.ContextToken.make(scope, false, 4, 0);
    }
    private static CalciteV1Core core(CalciteV1.ContextToken token, long cap, long features, CalciteV1WorldView view) {
        return new CalciteV1Core(new CalciteV1.Invocation(token, cap, features), "world-fixture", new byte[0], new byte[0], null, null, view);
    }
    private static int lookup(CalciteV1Core core, CalciteV1.ContextToken token, byte[] target, String key, long out) {
        var name = key.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, target, 0, name.length);
        return core.dispatch(51, token, target, 0, name.length, out);
    }
    private static void text(String key, byte[] memory, int at) {
        if (!Arrays.equals(key.getBytes(StandardCharsets.UTF_8), Arrays.copyOfRange(memory, at, at + key.length())))
            throw new AssertionError("wrong name bytes");
    }
    private static long word(byte[] data, int offset) { return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getLong(offset); }
    private static int integer(byte[] data, int offset) { return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(offset); }
    private static void eq(int expected, int actual) {
        if (expected != actual) throw new AssertionError("expected " + expected + " got " + actual);
    }
}
