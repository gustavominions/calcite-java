package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.plugin.CalciteV1JoinQuit.Priority.*;
import static calcite.plugin.CalciteV1TickClock.*;

public final class CalciteV1TickClockTest {
    private static final long GAME_TIME = 0x0102_0304_0506_0708L, WORLD = 0x0300_0001_0000_0000L;
    private static final long OTHER = 0x0300_0002_0000_0009L, NO_CLOCK = 0x0300_0001_0000_0002L;
    private static final long NO_FLAG = 0x0300_0001_0000_0003L, STALE = 0x0300_0001_0000_0004L;
    private static final long PLAYER = 0x0100_0003_0000_0008L;
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] FRAME = HEX.parseHex("0a0400047469636b010203040506070800");
    private static final byte[] SIGNED = HEX.parseHex("0a0400047469636bfffffffffffffffe00");
    private static final CalciteV1EventRegistration.Plan PLAN = new CalciteV1EventRegistration.Plan("fixture", Map.of(39L, 10), 2);
    private static final ClockView VIEWS = new ClockView(Map.of(WORLD, true, OTHER, true, NO_CLOCK, false, NO_FLAG, false), false);
    private static final List<TimeChange> STAGED = List.of(
            new TimeChange(WORLD, 7), new TimeChange(OTHER, Integer.MAX_VALUE), new TimeChange(WORLD, 0));
    private static final List<Step> SCRIPT = List.of(
            new ReadInput(), new SetCancelled(1), new SetCancelled(2), new ReadCancelled(),
            new ProbeImmutableField("tick"), new ProbeImmutableField("time"),
            new SetTime(PLAYER, 0xffff_ffffL), new SetTime(WORLD, 0xffff_ffffL),
            new SetTime(STALE, 1), new SetTime(NO_CLOCK, 1), new SetTime(NO_FLAG, 1),
            new SetTime(WORLD, 0x1_0000_0007L), new SetTime(OTHER, 0x7fff_ffffL), new SetTime(WORLD, 0),
            new ReadInput());
    private CalciteV1TickClockTest() {}

    public static void main(String[] args) {
        var ran = new AtomicBoolean();
        try (var scheduler = new RegionScheduler<Void>(2)) {
            scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {}
                @Override public void world(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {
                    exercise(snapshot);
                    ran.set(true);
                }
                @Override public RegionScheduler.Placement barrier() { return RegionScheduler.Placement.empty(); }
            });
        }
        if (!ran.get()) throw new AssertionError("global Java callback did not execute");
        System.out.println("CalciteV1TickClockTest: ok (global lifetime, i64 tick, clock proposal order/budget, observer and rollback)");
    }

    private static void exercise(RegionLayout.Snapshot layout) {
        var invocation = invocation(CalciteV1.Scope.GLOBAL, 4, false);
        Loan loan = new Loan(layout, GAME_TIME, VIEWS);
        try (loan) {
            if (loan.layout() != layout) throw new AssertionError("wrong borrowed layout");
            for (var priority : List.of(NORMAL, OBSERVE)) {
                for (int status : new int[]{0, -1}) {
                    var outcome = replay(loan, PLAN, priority, invocation, SCRIPT, status);
                    long target = ((priority == OBSERVE ? 4L : 2L) << 32) | 39;
                    if (outcome.target() != target || outcome.status() != status
                            || !outcome.proposals().equals(status < 0 ? List.of() : STAGED)
                            || outcome.reservedBytes() != (status < 0 ? 0 : 912))
                        throw new AssertionError("clock responses altered order, grant, charge or rollback");
                    check(outcome, 17, -10, -1, 0, -10, -9, -2, -1, -3, -4, -4, 0, 0, 0, 17);
                    frame(outcome, FRAME);
                }
            }
            var noCap = replay(loan, PLAN, NORMAL, invocation(CalciteV1.Scope.GLOBAL, 0, false), SCRIPT, 0);
            check(noCap, 17, -10, -1, 0, -10, -9, -7, -7, -7, -7, -7, -7, -7, -7, 17);
            if (!noCap.proposals().isEmpty() || noCap.reservedBytes() != 0) throw new AssertionError("ungated clock proposal");
            rejectArgument(() -> replay(loan, PLAN, EARLY, invocation, SCRIPT, 0));
            rejectArgument(() -> replay(loan, PLAN, NORMAL, invocation(CalciteV1.Scope.REGION, 4, false), SCRIPT, 0));
            rejectArgument(() -> replay(loan, PLAN, NORMAL, invocation(CalciteV1.Scope.GLOBAL, 4, true), SCRIPT, 0));
            rejectArgument(() -> replay(loan, PLAN, NORMAL, invocation,
                    Collections.nCopies(513, new ReadInput()), 0));
            var blocked = new AtomicBoolean();
            var otherThread = Thread.ofPlatform().start(() -> {
                try { replay(loan, PLAN, NORMAL, invocation, SCRIPT, 0); }
                catch (IllegalStateException expected) { blocked.set(true); }
            });
            try { otherThread.join(); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            if (!blocked.get()) throw new AssertionError("loan usable from a foreign thread");
        }
        try { replay(loan, PLAN, NORMAL, invocation, SCRIPT, 0); throw new AssertionError("closed loan usable"); }
        catch (IllegalStateException expected) { /* expected */ }

        for (var view : new ClockView[]{null, new ClockView(VIEWS.support(), true)}) {
            try (var restricted = new Loan(layout, -2, view)) {
                var noPhase = replay(restricted, PLAN, NORMAL, invocation, SCRIPT, 0);
                check(noPhase, 17, -10, -1, 0, -10, -9, -2, -1, -6, -6, -6, -6, -6, -6, 17);
                frame(noPhase, SIGNED);
                if (noPhase.reservedBytes() != 0 || !noPhase.proposals().isEmpty())
                    throw new AssertionError("read-only/unavailable world view staged changes");
            }
        }
        try (var core = new CalciteV1Core(invocation, "fixture", new byte[0])) {
            if (core.dispatch(196, invocation.token(), new byte[0], WORLD, 1) != CalciteV1.UNSUPPORTED)
                throw new AssertionError("default core activated clock proposals");
        }
        var region = invocation(CalciteV1.Scope.REGION, 4, false);
        try (var core = new CalciteV1Core(region, "fixture", new byte[0])) {
            if (core.dispatch(196, region.token(), new byte[0], WORLD, 1) != CalciteV1.WRONG_SCOPE)
                throw new AssertionError("clock function accepted a REGION invocation");
        }
    }

    private static CalciteV1.Invocation invocation(CalciteV1.Scope scope, long granted, boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(scope, loading, 1, 0), granted, 1);
    }
    private static void check(Outcome out, int... values) {
        if (out.observations().size() != values.length) throw new AssertionError("unexpected observation count");
        for (int i = 0; i < values.length; i++)
            if (out.observations().get(i).result() != values[i]) throw new AssertionError("status at " + i
                    + ": " + out.observations().get(i).result() + " != " + values[i]);
    }
    private static void frame(Outcome out, byte[] expected) {
        for (int index : new int[]{0, 14}) {
            byte[] actual = out.observations().get(index).input();
            if (!Arrays.equals(expected, actual)) throw new AssertionError(HEX.formatHex(actual));
        }
    }
    private static void rejectArgument(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid tick-start role or scope accepted");
    }
}
