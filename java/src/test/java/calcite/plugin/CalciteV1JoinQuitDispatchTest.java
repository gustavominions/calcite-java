package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.wire.NbtCodec;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1JoinQuit.Event.QUIT;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;
import static calcite.plugin.CalciteV1JoinQuitDispatch.End.*;

public final class CalciteV1JoinQuitDispatchTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final String LEFT_FRAME = "0a0800076d65737361676500046c656674040006706c61796572010000030000000800";
    private static final String BYE_FRAME = "0a0800076d6573736167650003627965040006706c61796572010000030000000800";
    private static final String OMIT_FRAME = "0a040006706c61796572010000030000000800";
    private static final List<CalciteV1EventRegistration.Plan> PLANS = List.of(
            new CalciteV1EventRegistration.Plan("zeta", Map.of(4L, 3), 2),
            new CalciteV1EventRegistration.Plan("alpha", Map.of(4L, 10), 4),
            new CalciteV1EventRegistration.Plan("breaker", Map.of(4L, 12), 6));
    private CalciteV1JoinQuitDispatchTest() {}

    public static void main(String[] args) {
        var ran = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(1)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public void world(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    exercise(turn);
                    ran.set(true);
                }
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(8, 0, 0, 0, 2, 0)), List.of());
                }
            });
        }
        if (!ran.get()) throw new AssertionError("worker did not execute");
        System.out.println("CalciteV1JoinQuitDispatchTest: ok (route selection, detached commit, owner filter, faults and skips)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, 0, 64, 0, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, turn.actor(), 0, 0, "", true);
        var dir = new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
        var left = new NbtCodec.StringTag("left");
        var routes = CalciteV1EventRegistration.joinQuitRoutes(QUIT, PLANS);
        if (!routes.equals(List.of(
                new CalciteV1EventRegistration.Route("zeta", EARLY, 0x1_0000_0004L),
                new CalciteV1EventRegistration.Route("zeta", NORMAL, 0x2_0000_0004L),
                new CalciteV1EventRegistration.Route("alpha", NORMAL, 0x2_0000_0004L),
                new CalciteV1EventRegistration.Route("breaker", LATE, 0x3_0000_0004L),
                new CalciteV1EventRegistration.Route("alpha", OBSERVE, 0x4_0000_0004L),
                new CalciteV1EventRegistration.Route("breaker", OBSERVE, 0x4_0000_0004L))))
            throw new AssertionError("routing order");
        for (boolean fails : new boolean[] {false, true}) {
            var ordered = List.of(
                    reply(routes.get(0), 1, RETURNED, 0, text("bye")),
                    reply(routes.get(1), 2, RETURNED, fails ? -1 : 0, text("changed"), new byte[0]),
                    reply(routes.get(2), 3, SKIPPED, 0),
                    reply(routes.get(3), 4, FAULT_DISABLED, 0),
                    reply(routes.get(4), 5, RETURNED, 0, text("denied")),
                    reply(routes.get(5), 6, RETURNED, 0, text("not run")));
            var outcome = CalciteV1JoinQuitDispatch.replay(turn, world, dir, PLAYER, QUIT, left, PLANS, null,
                    ordered.reversed()); // arrival order must not become dispatch order
            if (!outcome.changed() || !outcome.disabled() || !outcome.skipped() || outcome.visits().size() != 5)
                throw new AssertionError("incorrect detached flags or disabled plugin ran again");
            var expected = fails ? new NbtCodec.StringTag("bye") : null;
            if (!java.util.Objects.equals(expected, outcome.message().orElse(null))) throw new AssertionError("wrong committed message");
            var trace = outcome.visits();
            wire(LEFT_FRAME, trace.get(0).input());
            wire(BYE_FRAME, trace.get(1).input());
            if (!trace.get(1).writeStatuses().equals(List.of(0, 0))) throw new AssertionError("batched writes not staged");
            if (trace.get(2).input().length != 0 || trace.get(2).end() != SKIPPED) throw new AssertionError("skipped route read input");
            wire(fails ? BYE_FRAME : OMIT_FRAME, trace.get(3).input());
            wire(fails ? BYE_FRAME : OMIT_FRAME, trace.get(4).input());
            if (!trace.get(4).writeStatuses().equals(List.of(-10))) throw new AssertionError("observer allowed edit");
        }
        var only = CalciteV1JoinQuitDispatch.replay(turn, world, dir, PLAYER, QUIT, left, PLANS, "alpha",
                List.of(reply(routes.get(4), 5, RETURNED, 0), reply(routes.get(2), 3, RETURNED, 0, text("local"))));
        if (!only.changed() || only.visits().size() != 2 || !only.message().orElseThrow().equals(new NbtCodec.StringTag("local")))
            throw new AssertionError("owner-only selection");
        var unknown = CalciteV1JoinQuitDispatch.replay(turn, world, dir, PLAYER, QUIT, left, PLANS, "missing", List.of());
        if (unknown.changed() || !unknown.visits().isEmpty() || !unknown.message().orElseThrow().equals(left))
            throw new AssertionError("unknown owner invoked someone");
        reject(() -> CalciteV1JoinQuitDispatch.replay(turn, world, dir, PLAYER, QUIT, left, PLANS, "alpha",
                List.of(reply(routes.get(2), 3, RETURNED, 0), reply(routes.get(4), 3, RETURNED, 0))));
        reject(() -> CalciteV1JoinQuitDispatch.replay(turn, world, dir, PLAYER, QUIT, left, PLANS, "alpha",
                List.of(reply(routes.get(0), 1, RETURNED, 0))));
    }

    private static CalciteV1JoinQuitDispatch.Reply reply(CalciteV1EventRegistration.Route route, int serial,
                                                       CalciteV1JoinQuitDispatch.End end, int status, byte[]... values) {
        var t = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, serial, 0);
        return new CalciteV1JoinQuitDispatch.Reply(route, new CalciteV1.Invocation(t, 0, 1), end, status, List.of(values));
    }
    private static byte[] text(String value) {
        try { return NbtCodec.writeNetwork(new NbtCodec.StringTag(value)); }
        catch (java.io.IOException e) { throw new AssertionError(e); }
    }
    private static void wire(String golden, byte[] actual) {
        if (!Arrays.equals(HexFormat.of().parseHex(golden), actual)) throw new AssertionError(HexFormat.of().formatHex(actual));
    }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid response transcript accepted");
    }
}
