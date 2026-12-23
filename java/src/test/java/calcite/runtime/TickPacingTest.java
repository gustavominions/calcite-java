package calcite.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static calcite.runtime.RuntimeTest.check;
import static calcite.runtime.RuntimeTest.eq;

public final class TickPacingTest {
    private static final long MS = 1_000_000;
    private static final long STEP = 50 * MS;

    // The one-hour healthy run, in-tick and between-tick stalls, and steady workload
    // from the original test/cal_898.calx test_overload_tracker.
    private static void stalls() {
        var warnings = new ArrayList<TickLoop.OverloadWarning>();
        var pacing = new TickPacing(STEP);
        for (int i = 0; i < 72_000; i++) healthy(pacing, warnings);
        long stall = pacing.deadline();
        pacing.start(stall, STEP, false, warnings::add);
        pacing.done(stall + 3050 * MS, STEP);
        pacing.start(stall + 3050 * MS, STEP, false, warnings::add);
        eq(pacing.deadline(), stall + 3100 * MS);
        eq(warnings, List.of(new TickLoop.OverloadWarning(3000, 60, 3, 3050,1)));
        pacing.done(stall + 3055 * MS, STEP);
        for (int i = 0; i < 400; i++) healthy(pacing, warnings);
        long between = pacing.deadline() + 3000 * MS;
        pacing.start(between, STEP, false, warnings::add);
        eq(pacing.deadline(), between + STEP);
        eq(warnings.getLast(), new TickLoop.OverloadWarning(3000, 60, 0, 0));
        eq(warnings.size(), 2);
    }

    private static void attribution() {
        var warnings=new ArrayList<TickLoop.OverloadWarning>();
        var pacing=new TickPacing(STEP);
        long start=pacing.deadline();
        pacing.start(start,STEP,false,warnings::add);
        pacing.done(start+52*MS,STEP);
        pacing.start(start+5052*MS,STEP,false,warnings::add);
        eq(warnings.getFirst(),new TickLoop.OverloadWarning(5002,100,0,0,0));
    }

    private static void healthy(TickPacing pacing, List<TickLoop.OverloadWarning> warnings) {
        long start = pacing.deadline();
        pacing.start(start, STEP, false, warnings::add);
        pacing.done(start + 5 * MS, STEP);
    }

    private static void sustainedOverload() {
        var warnings = new ArrayList<TickLoop.OverloadWarning>();
        var warningIndices = new ArrayList<Integer>();
        var pacing = new TickPacing(STEP);
        long now = STEP;
        for (int i = 0; i < 400; i++) {
            int before = warnings.size();
            pacing.start(now, STEP, false, warnings::add);
            if (warnings.size() > before) warningIndices.add(i);
            now += 85 * MS;
            pacing.done(now, STEP);
        }
        eq(warnings, List.of(new TickLoop.OverloadWarning(2030, 40, 5, 85,58),
                new TickLoop.OverloadWarning(10530, 210, 26, 85,300)));
        eq(warningIndices, List.of(58, 358));
    }

    private static void timingBoundaries() {
        var warnings = new ArrayList<TickLoop.OverloadWarning>();
        var exact = new TickPacing(STEP);
        exact.start(STEP + 2000 * MS, STEP, false, warnings::add);
        check(warnings.isEmpty());
        eq(exact.deadline(), STEP * 2);
        exact.start(exact.deadline() + 2000 * MS + 1, STEP, false, warnings::add);
        eq(warnings, List.of(new TickLoop.OverloadWarning(2000, 40, 0, 0)));

        long sprintBegan = 90_000 * MS;
        exact.start(sprintBegan, 0, true, warnings::add);
        exact.done(sprintBegan + 10 * MS, 0);
        eq(exact.deadline(), sprintBegan);
        exact.start(sprintBegan + 10 * MS, STEP, false, warnings::add);
        eq(exact.deadline(), sprintBegan + STEP);
        exact.start(exact.deadline() + 2500 * MS, STEP, false, warnings::add);
        eq(warnings.size(), 1); // the sprint reset the warning throttle

        // nanoTime is signed and may wrap across a difference we still need to measure.
        long first = Long.MAX_VALUE - 20 * MS;
        var wrap = new TickPacing(first);
        wrap.start(first + 2500 * MS, STEP, false, warnings::add);
        eq(warnings.getLast(), new TickLoop.OverloadWarning(2500, 50, 0, 0));
        eq(wrap.deadline(), first + 2550 * MS);
    }

    private static void ownerLoop() throws Exception {
        var warnings = new ArrayList<TickLoop.OverloadWarning>();
        var starts = new ArrayList<Long>();
        var rate = new TickRate();
        long[] clock = {0};
        var reached = new CountDownLatch(1);
        var owner = new TickLoop[1];
        owner[0] = new TickLoop(rate, now -> {
            starts.add(now);
            if (starts.size() == 1) rate.setRate(40);
            if (starts.size() == 2) clock[0] += 2525 * MS;
            if (starts.size() == 4) {
                owner[0].requestStop();
                reached.countDown();
            }
            return true;
        }, warnings::add, () -> clock[0], duration -> clock[0] += duration);
        try (var loop = owner[0]) {
            loop.start();
            check(reached.await(2, TimeUnit.SECONDS));
        }
        eq(starts, List.of(50 * MS, 100 * MS, 2625 * MS, 2650 * MS));
        eq(warnings, List.of(new TickLoop.OverloadWarning(2500, 100, 3, 2525,1)));
        check(owner[0].failure().isEmpty());
        eq(owner[0].completedTicks(), 4L);
    }

    private static void sprintLoop() throws Exception {
        var starts = new ArrayList<Long>();
        var simulated = new ArrayList<Boolean>();
        var rate = new TickRate();
        rate.setFrozen(true);
        rate.tick();
        rate.sprint(2);
        long[] clock = {0};
        var reached = new CountDownLatch(1);
        var owner = new TickLoop[1];
        owner[0] = new TickLoop(rate, now -> {
            starts.add(now);
            simulated.add(rate.runs());
            clock[0] += 5 * MS;
            if (starts.size() == 5) {
                owner[0].requestStop();
                reached.countDown();
            }
            return true;
        }, warning -> { throw new AssertionError(warning); },
                () -> clock[0], duration -> clock[0] += duration);
        try (var loop = owner[0]) {
            loop.start();
            check(reached.await(2, TimeUnit.SECONDS));
        }
        eq(starts, List.of(50 * MS, 100 * MS, 105 * MS, 110 * MS, 155 * MS));
        eq(simulated, List.of(true, true, true, false, false));
        check(owner[0].failure().isEmpty());
        check(!rate.sprinting() && rate.frozen());
    }

    public static void main(String[] args) throws Exception {
        stalls();attribution();
        sustainedOverload();
        timingBoundaries();
        ownerLoop();
        sprintLoop();
        System.out.println("Tick pacing: original overload vectors, sprint reset and owner loop passed");
    }
}
