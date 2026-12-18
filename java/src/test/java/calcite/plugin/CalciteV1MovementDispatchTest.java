package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;
import static calcite.plugin.CalciteV1MovementDispatch.*;
import static calcite.plugin.CalciteV1MovementDispatch.End.*;
import static calcite.plugin.CalciteV1MovementDispatch.Event.*;

public final class CalciteV1MovementDispatchTest {
    private static final long PLAYER = 0x0100_0003_0000_0008L, WORLD = 0x0300_0001_0000_0000L;
    private static final String MOVE_FRAME = "0a050006746f5f7961774234000005000a66726f6d5f7069746368c1200000050008746f5f"
            + "70697463684178000009000466726f6d0600000003bfd000000000000040500000000000004006000000000000090002746f0600000003"
            + "3fd00000000000004050000000000000400a000000000000040006706c61796572010000030000000805000866726f6d5f79617741f0000000";
    private static final String BLOCK_FRAME = "0a0300056361757365000000000b000466726f6d00000003ffffffff00000040000000020b0002746f"
            + "00000003000000000000004000000003040006706c61796572010000030000000800";
    private static final AcceptedMove TO = new AcceptedMove(0.25, 64, 3.25, 45, 15.5f, true);
    private static final List<CalciteV1EventRegistration.Plan> PLANS = List.of(
            new CalciteV1EventRegistration.Plan("zeta", Map.of(50L, 9, 6L, 2), 3),
            new CalciteV1EventRegistration.Plan("alpha", Map.of(50L, 2, 6L, 8), 5),
            new CalciteV1EventRegistration.Plan("fault", Map.of(50L, 4, 6L, 1), 7));
    private CalciteV1MovementDispatchTest() {}

    public static void main(String[] args) {
        var ran = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(1)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    exercise(turn);
                    ran.set(true);
                }
                @Override public void world(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(8, 0, -1, 0, 2, 0)), List.of());
                }
            });
        }
        if (!ran.get()) throw new AssertionError("region packet turn did not execute");
        System.out.println("CalciteV1MovementDispatchTest: ok (golden frames, owner, rollback, observe, budget skip, event order)");
    }

    private static void exercise(RegionScheduler.Turn<Void> turn) {
        var world = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
        var dir = directory(turn.actor(), false);
        var move = routes(MOVE, PLANS);
        var block = routes(MOVE_BLOCK, PLANS);
        if (!move.equals(List.of(
                new CalciteV1EventRegistration.Route("zeta", EARLY, 0x1_0000_0032L),
                new CalciteV1EventRegistration.Route("alpha", NORMAL, 50),
                new CalciteV1EventRegistration.Route("fault", LATE, 50),
                new CalciteV1EventRegistration.Route("zeta", OBSERVE, 0x4_0000_0032L)))
                || !block.equals(List.of(
                    new CalciteV1EventRegistration.Route("fault", EARLY, 6),
                    new CalciteV1EventRegistration.Route("zeta", NORMAL, 6),
                    new CalciteV1EventRegistration.Route("alpha", OBSERVE, 6))))
            throw new AssertionError("movement selection/target priority");
        var full = List.of(
                reply(move.get(0), 1, RETURNED, 0, new Inspect(), new Cancel(1), new Inspect(),
                        new Cancel(2), new Inspect(), new WriteField("to"), new WriteField("to_yaw"), new WriteField("cause")),
                reply(move.get(1), 2, RETURNED, -1, new Inspect(), new Cancel(0), new Inspect()),
                reply(move.get(2), 3, RETURNED, 0, new Inspect()),
                reply(move.get(3), 4, RETURNED, 0, new Cancel(0), new Inspect()),
                reply(block.get(0), 5, RETURNED, 0, new Inspect()),
                reply(block.get(1), 6, RETURNED, 0, new Cancel(1), new Inspect(), new WriteField("cause"), new WriteField("to_yaw")),
                reply(block.get(2), 7, RETURNED, 0, new Cancel(0), new Inspect()));
        var cancelled = replay(turn, world, dir, PLAYER, TO, PLANS, full.reversed());
        if (cancelled.cancelledBy().orElseThrow() != MOVE || cancelled.visits().size() != 4)
            throw new AssertionError("negative result escaped or the block event was not short-circuited");
        for (var visit : cancelled.visits()) wire(MOVE_FRAME, visit.input());
        results(cancelled, 0, List.of(0, 0, 1, -1, 1, -10, -10, -9));
        results(cancelled, 1, List.of(1, 0, 0));
        results(cancelled, 2, List.of(1));
        results(cancelled, 3, List.of(-10, 1));

        var spill = List.of(full.get(0),
                reply(move.get(1), 2, RETURNED, 0, new Cancel(0), new Inspect()),
                reply(move.get(2), 3, FAULT_DISABLED, 0),
                reply(move.get(3), 4, SKIPPED, 0), full.get(4), full.get(5), full.get(6));
        var allowedMove = replay(turn, world, dir, PLAYER, TO, PLANS, spill);
        if (allowedMove.cancelledBy().orElseThrow() != MOVE_BLOCK || !allowedMove.disabled() || !allowedMove.skipped()
                || allowedMove.visits().size() != 6 || allowedMove.visits().get(3).input().length != 0)
            throw new AssertionError("move un-cancel, disabled plugin, observer skip or block order");
        wire(BLOCK_FRAME, allowedMove.visits().get(4).input());
        wire(BLOCK_FRAME, allowedMove.visits().get(5).input());
        if (allowedMove.visits().get(4).initialCancellation()) throw new AssertionError("stale cancellation crossed events");
        results(allowedMove, 1, List.of(0, 0));
        results(allowedMove, 4, List.of(0, 1, -10, -9));
        results(allowedMove, 5, List.of(-10, 1));

        var noJudge = List.of(reply(move.get(0), 1, SKIPPED, 0), full.get(1), full.get(2), full.get(3),
                full.get(4), full.get(5), full.get(6));
        var forced = replay(turn, world, dir, PLAYER, TO, PLANS, noJudge);
        if (forced.cancelledBy().orElseThrow() != MOVE || !forced.skipped() || forced.disabled() || forced.visits().size() != 4)
            throw new AssertionError("unjudged writable route did not fail closed at the event boundary");
        results(forced, 2, List.of(0)); // later handlers don't see synthetic cancellation until the event ends

        var looked = new AcceptedMove(-0.25, 64, 2.75, 45, 15.5f, false);
        var lookOnly = replay(turn, world, dir, PLAYER, looked, PLANS, List.of(
                reply(move.get(0), 1, RETURNED, 0, new Cancel(0)), full.get(1), full.get(2), spill.get(3)));
        if (lookOnly.cancelledBy().isPresent() || !lookOnly.skipped() || lookOnly.visits().size() != 4)
            throw new AssertionError("look-only path or observing skip");
        var stopped = new AcceptedMove(-0.25, 64, 2.75, 30, -10, true);
        if (!replay(turn, world, dir, PLAYER, stopped, PLANS, List.of()).visits().isEmpty())
            throw new AssertionError("unchanged position and rotation invoked a route");
        if (!replay(turn, world, dir, PLAYER, TO, List.of(), List.of()).visits().isEmpty())
            throw new AssertionError("empty registration invoked a route");

        reject(() -> replay(turn, world, dir, PLAYER, TO, PLANS, full.subList(0, 6)));
        reject(() -> replay(turn, world, directory(turn.actor(), true), PLAYER, TO, PLANS, full));
        reject(() -> replay(turn, world, directory(0, false), PLAYER, TO, PLANS, full));
        reject(() -> replay(turn, world, dir, PLAYER, TO, PLANS, List.of(full.get(0),
                reply(move.get(1), 1, RETURNED, 0), full.get(2), full.get(3), full.get(4), full.get(5), full.get(6))));
        reject(() -> replay(turn, world, dir, PLAYER, new AcceptedMove(1, 64, 2.75, 35, 0, false), PLANS, full));
        reject(() -> new AcceptedMove(Double.NaN, 64, 3, 45, 15.5f, true));
    }

    private static CalciteV1PlayerView directory(long actor, boolean departing) {
        var player = new CalciteV1PlayerView.Player(new CalciteV1PlayerView.Identity(PLAYER, "Fixture", new UUID(1, 2)),
                WORLD, -0.25, 64, 2.75, 0, 0, new CalciteV1PlayerView.WireName(new byte[0], 0), 0, actor, 30, -10, "", departing);
        return new CalciteV1PlayerView(List.of(player), List.of(), null, List.of(), null, null);
    }

    private static Reply reply(CalciteV1EventRegistration.Route route, int serial, End end, int status, Operation... ops) {
        var t = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, serial, 0);
        return new Reply(route, new CalciteV1.Invocation(t, 0, 1), end, status, List.of(ops));
    }
    private static void results(Outcome outcome, int at, List<Integer> expected) {
        if (!outcome.visits().get(at).results().equals(expected)) throw new AssertionError(outcome.visits().get(at));
    }
    private static void wire(String golden, byte[] actual) {
        if (!Arrays.equals(HexFormat.of().parseHex(golden), actual)) throw new AssertionError(HexFormat.of().formatHex(actual));
    }
    private static void reject(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid transcript or snapshot accepted");
    }
}
