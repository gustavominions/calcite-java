package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.plugin.CalciteV1JoinQuit.Event.*;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;

public final class CalciteV1JoinQuitTest {
    private static final long WORLD = 0x0300_0001_0000_0000L, JOINER = 0x0100_0003_0000_0007L, LEAVING = JOINER + 1;
    private static final CalciteV1ChunkView.World OVERWORLD = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
    private static final byte[] JOIN_FRAME = hex("0a0800076d657373616765000777656c636f6d65040006706c61796572010000030000000700");
    private static final byte[] QUIT_FRAME = hex("0a0800076d6573736167650003627965040006706c61796572010000030000000800");
    private static final byte[] SAFE_FALLBACK = hex("0a040006706c61796572010000030000000800");
    private CalciteV1JoinQuitTest() {}

    public static void main(String[] args) {
        if (CalciteV1JoinQuit.target(JOIN, NORMAL, 2) != 3L) throw new AssertionError("single priority");
        if (CalciteV1JoinQuit.target(QUIT, OBSERVE, 9) != 0x0000_0004_0000_0004L)
            throw new AssertionError("multi-priority target");
        refuse(() -> CalciteV1JoinQuit.target(QUIT, LATE, 2));
        refuse(() -> CalciteV1JoinQuit.target(QUIT, LATE, 20));
        var checked = new AtomicInteger();
        try (var scheduler = new RegionScheduler<Void>(2)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public void world(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    checked.incrementAndGet();
                    long owner = turn.layout().regionOfPlayer(1);
                    var directory = new CalciteV1PlayerView(List.of(player(JOINER, owner, false),
                            player(LEAVING, owner, true)), List.of(), null, List.of(), null, null);
                    var token = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 8, turn.actor());
                    var invocation = new CalciteV1.Invocation(token, 0, 1);
                    if (turn.actor() != owner) {
                        refuse(() -> CalciteV1JoinQuit.lend(turn, OVERWORLD, directory, JOINER, JOIN, NORMAL, 2, null,
                                invocation, "fixture", (call, core) -> { throw new AssertionError("foreign actor called"); }));
                        return;
                    }
                    refuse(() -> CalciteV1JoinQuit.lend(turn, OVERWORLD, directory, LEAVING, JOIN, NORMAL, 2, null,
                            invocation, "fixture", (call, core) -> { throw new AssertionError("departure called as join"); }));
                    var wrong = new CalciteV1.Invocation(CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, true, 8, 0), 0, 1);
                    refuse(() -> CalciteV1JoinQuit.lend(turn, OVERWORLD, directory, JOINER, JOIN, NORMAL, 2, null,
                            wrong, "fixture", (call, core) -> { throw new AssertionError("load called"); }));
                    run(turn, directory, JOIN, JOINER, NORMAL, 2, new NbtCodec.StringTag("welcome"), JOIN_FRAME, 3L, invocation);
                    run(turn, directory, QUIT, LEAVING, OBSERVE, 9, new NbtCodec.StringTag("bye"), QUIT_FRAME, 0x4_0000_0004L, invocation);
                    run(turn, directory, QUIT, LEAVING, OBSERVE, 8, new NbtCodec.StringTag("x".repeat(65536)), SAFE_FALLBACK, 4L, invocation);
                    run(turn, directory, QUIT, LEAVING, OBSERVE, 8, null, SAFE_FALLBACK, 4L, invocation);
                    try (var noEvent = new CalciteV1Core(invocation, "fixture", new byte[0])) {
                        eq(-6, noEvent.dispatch(75, token, new byte[0], 1));
                        eq(-6, noEvent.dispatch(76, token, new byte[0]));
                        eq(-1, noEvent.dispatch(75, token, new byte[0], 2));
                    }
                }
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(1, 0, 0, 0, 1, 0),
                            new RegionLayout.Player(2, 0, 50, 50, 1, 1)), List.of());
                }
            });
        }
        eq(2, checked.get());
        System.out.println("CalciteV1JoinQuitTest: ok (exact payload and target, owner/departure boundaries, stale on exit)");
    }

    private static void run(RegionScheduler.Turn<Void> turn, CalciteV1PlayerView directory,
                            CalciteV1JoinQuit.Event event, long subject, CalciteV1JoinQuit.Priority priority, int mask,
                            NbtCodec.Tag message, byte[] bytes, long target, CalciteV1.Invocation invocation) {
        var token = invocation.token();
        var issued = CalciteV1JoinQuit.lend(turn, OVERWORLD, directory, subject, event, priority, mask, message,
                invocation, "fixture", (call, core) -> {
                    if (call.kind() != 0 || call.target() != target || call.inputLength() != bytes.length)
                        throw new AssertionError("endpoint call shape");
                    byte[] mem = new byte[96];
                    eq(bytes.length, core.dispatch(6, token, mem, -1, 0));
                    eq(bytes.length, core.dispatch(135, token, mem, 0, 96));
                    if (!Arrays.equals(bytes, Arrays.copyOf(mem, bytes.length)))
                        throw new AssertionError("event frame: " + HexFormat.of().formatHex(Arrays.copyOf(mem, bytes.length)));
                    eq(0, core.dispatch(76, token, mem));
                    eq(-10, core.dispatch(75, token, mem, 1));
                    eq(-10, core.dispatch(75, token, mem, 0));
                    eq(-1, core.dispatch(75, token, mem, 2));
                    eq(-4, core.dispatch(77, token, mem, 0, 0, 0, 0)); // no message editing here
                    eq(0, core.dispatch(76, token, mem));
                    eq(40, core.dispatch(31, token, mem, subject, 0, 40));
                    eq(event == QUIT ? -3 : 0, core.dispatch(38, token, mem, subject, 0));
                    eq(-8, core.dispatch(76, new CalciteV1.ContextToken(0), mem));
                    return core;
                });
        eq(-8, issued.dispatch(76, token, new byte[0]));
    }

    private static CalciteV1PlayerView.Player player(long handle, long region, boolean departing) {
        return new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(handle, "Fixture", new UUID(1, handle)),
                WORLD, 0, 64, 0, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, region, 0, 0, "en_US", departing);
    }
    private static byte[] hex(String value) { return HexFormat.of().parseHex(value); }
    private static void eq(int expected, int actual) { if (expected != actual) throw new AssertionError("expected " + expected + " got " + actual); }
    private static void refuse(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("authority check accepted invalid input");
    }
}
