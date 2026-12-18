package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1JoinQuit.Event.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1JoinQuitEditTest {
    private static final long WORLD = 0x0300_0001_0000_0000L, PLAYER = 0x0100_0003_0000_0007L;
    private static final byte[] OLD_WIRE = hex("0a0800076d65737361676500036f6c64040006706c61796572010000030000000700");
    private static final byte[] NEW_WIRE = hex("0a0800076d65737361676500036e6577040006706c61796572010000030000000700");
    private static final byte[] OMIT_WIRE = hex("0a040006706c61796572010000030000000700");
    private static final NbtCodec.StringTag OLD = new NbtCodec.StringTag("old");
    private static final NbtCodec.StringTag NEW = new NbtCodec.StringTag("new");
    private CalciteV1JoinQuitEditTest() {}

    public static void main(String[] args) {
        var called = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(1)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public void world(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    tests(turn);
                    called.set(true);
                }
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(1, 0, 0, 0, 1, 0)), List.of());
                }
            });
        }
        if (!called.get()) throw new AssertionError("missing actor turn");
        System.out.println("CalciteV1JoinQuitEditTest: ok (normalize, suppress, rollback, denial and 8 MiB quota)");
    }

    private static void tests(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, 0, 64, 0, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, turn.actor(), 0, 0, "", false);
        var directory = new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 9, turn.actor());
        var inv = new CalciteV1.Invocation(token, 0, 1);
        byte[] message = network(new NbtCodec.CompoundTag(Map.of("text", NEW)));
        byte[] invalidComponent = network(new NbtCodec.IntTag(7));
        byte[] mem = new byte[70_000];

        var changed = CalciteV1JoinQuit.lendEditable(turn, world, directory, PLAYER, JOIN, NORMAL, 2, OLD,
                inv, "fixture", CalciteV1JoinQuit.plainText(), (call, core) -> {
                    eq(OLD_WIRE.length, call.inputLength());
                    mem[4] = (byte) 0xff;
                    eq(-13, core.dispatch(77, token, mem, 4, 1, -1, 1));
                    eq(-1, core.dispatch(77, token, mem, -1, 1, 0, 0));
                    writeName(mem, "unknown");
                    eq(-1, core.dispatch(77, token, mem, 0, 7, -1, 1)); // memory precedes field lookup
                    eq(-9, field(core, token, mem, "unknown", new byte[] {99}));
                    eq(-10, field(core, token, mem, "player", new byte[0]));
                    eq(-14, field(core, token, mem, "message", new byte[] {8}));
                    eq(-14, field(core, token, mem, "message", hex("0800016100")));
                    eq(-1, field(core, token, mem, "message", invalidComponent));
                    eq(OLD_WIRE.length, core.dispatch(6, token, mem, -1, 0));
                    eq(0, field(core, token, mem, "message", message));
                    eq(OLD_WIRE.length, core.dispatch(135, token, mem, 100, 60));
                    assertBytes(OLD_WIRE, mem, 100);
                    eq(NEW_WIRE.length, core.dispatch(6, token, mem, 100, 60));
                    assertBytes(NEW_WIRE, mem, 100);
                    return 7;
                });
        expect(changed, 7, true, NEW);

        var departing = new CalciteV1PlayerView.Player(player.identity(), player.world(), player.x(), player.y(), player.z(),
                player.gameMode(), player.pingMillis(), player.fallback(), player.reserved(),
                player.region(), player.yaw(), player.pitch(), player.locale(), true);
        var quitDirectory = new CalciteV1PlayerView(List.of(departing), List.of(), null, List.of(), null, null);
        var suppressed = CalciteV1JoinQuit.lendEditable(turn, world, quitDirectory, PLAYER, QUIT, LATE, 4, OLD,
                inv, "fixture", null, (call, core) -> {
                    eq(-6, field(core, token, mem, "message", message)); // binding did not lend registry codecs
                    eq(0, field(core, token, mem, "message", new byte[0]));
                    eq(OMIT_WIRE.length, core.dispatch(6, token, mem, 100, 60));
                    assertBytes(OMIT_WIRE, mem, 100);
                    return 0;
                });
        expect(suppressed, 0, true, null);

        var rolledBack = CalciteV1JoinQuit.lendEditable(turn, world, directory, PLAYER, JOIN, EARLY, 1, OLD,
                inv, "fixture", CalciteV1JoinQuit.plainText(), (call, core) -> {
                    eq(0, field(core, token, mem, "message", message));
                    eq(NEW_WIRE.length, core.dispatch(6, token, mem, 100, 60)); // visible within the failing call only
                    assertBytes(NEW_WIRE, mem, 100);
                    return -10;
                });
        expect(rolledBack, -10, false, OLD);

        var observer = CalciteV1JoinQuit.lendEditable(turn, world, directory, PLAYER, JOIN, OBSERVE, 8, OLD,
                inv, "fixture", CalciteV1JoinQuit.plainText(), (call, core) -> {
                    eq(-10, field(core, token, mem, "message", new byte[] {99}));
                    eq(-10, field(core, token, mem, "message", new byte[0]));
                    eq(-9, field(core, token, mem, "unknown", new byte[] {99}));
                    eq(OLD_WIRE.length, core.dispatch(6, token, mem, 100, 60));
                    assertBytes(OLD_WIRE, mem, 100);
                    return 0;
                });
        expect(observer, 0, false, OLD);

        var largeTag = new NbtCodec.StringTag("x".repeat(60_000));
        var large = network(largeTag);
        var budget = CalciteV1JoinQuit.lendEditable(turn, world, directory, PLAYER, JOIN, NORMAL, 2, OLD,
                inv, "fixture", CalciteV1JoinQuit.plainText(), (call, core) -> {
                    for (int i = 0; i < 139; i++) eq(0, field(core, token, mem, "message", large));
                    eq(-15, field(core, token, mem, "message", large));
                    return 0;
                });
        expect(budget, 0, true, largeTag);
    }

    private static void expect(CalciteV1JoinQuit.MessageResult result, int status, boolean changed, NbtCodec.Tag message) {
        if (result.status() != status || result.changed() != changed
                || !java.util.Objects.equals(message, result.message().orElse(null))) throw new AssertionError(result.status());
    }
    private static void assertBytes(byte[] want, byte[] mem, int at) {
        if (!Arrays.equals(want, Arrays.copyOfRange(mem, at, at + want.length))) throw new AssertionError("payload differs");
    }
    private static byte[] network(NbtCodec.Tag tag) {
        try { return NbtCodec.writeNetwork(tag); } catch (java.io.IOException e) { throw new AssertionError(e); }
    }
    private static byte[] hex(String data) { return java.util.HexFormat.of().parseHex(data); }
    private static int writeName(byte[] mem, String field) {
        byte[] name = field.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(name, 0, mem, 0, name.length);
        return name.length;
    }
    private static int field(CalciteV1Core core, CalciteV1.ContextToken ctx, byte[] mem, String name, byte[] value) {
        int len = writeName(mem, name);
        System.arraycopy(value, 0, mem, 16, value.length);
        return core.dispatch(77, ctx, mem, 0, len, 16, value.length);
    }
    private static void eq(int expected, int got) { if (expected != got) throw new AssertionError("expected " + expected + " got " + got); }
}
