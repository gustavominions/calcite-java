package calcite.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class TickLoopStopBoundaryTest {
    private enum Exit { CLEAN, WORLD_FAILED, FINISH_FAILED, TICK_FAILED, STOP_FAILED }
    private record Result(List<String> trace, long completed, Optional<Throwable> failure) {}

    private static void eq(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) throw new AssertionError(actual + " != " + expected);
    }

    private static Result phased(Exit exit, RuntimeException problem) throws InterruptedException {
        var trace = new ArrayList<String>();
        var rate = new TickRate();
        var loop = new TickLoop[1];
        long[] nano = {0};
        var phases = new TickLoop.Phases() {
            int attempt;
            Thread owner;

            private void row(String stage) {
                eq(Thread.currentThread(), owner);
                trace.add(stage + attempt);
            }

            @Override public boolean packets(long now) {
                if (++attempt == 1) owner = Thread.currentThread();
                if (attempt > 3) throw new AssertionError("owner ran another tick");
                eq(now, attempt * rate.nanos());
                row("packets ");
                return attempt != 1;
            }

            @Override public void global(long now) { row("global "); }

            @Override public void world(long now) {
                row("world ");
                if (attempt == 3 && exit == Exit.WORLD_FAILED) {
                    loop[0].requestStop();
                    row("stop requested ");
                    throw problem;
                }
            }

            @Override public void barrier() {
                row("barrier ");
                if (attempt == 3) {
                    loop[0].requestStop();
                    row("stop requested ");
                }
            }

            @Override public void finish(long now) {
                row("finish ");
                if (attempt == 3 && exit == Exit.FINISH_FAILED) throw problem;
            }
        };
        loop[0] = new TickLoop(rate, phases, ignored -> { throw new AssertionError("unexpected pacing warning"); },
                () -> nano[0], duration -> nano[0] += duration);
        return run(loop[0], trace);
    }

    private static Result withOwnerHook(Exit exit, RuntimeException problem) throws InterruptedException {
        var trace = new ArrayList<String>();
        var owner = new Thread[1];
        var loop = new TickLoop[1];
        var rate = new TickRate();
        rate.setRate(1000);
        loop[0] = new TickLoop(rate, ignored -> {
            if (owner[0] != null) throw new AssertionError("owner ran another tick");
            owner[0] = Thread.currentThread();
            trace.add("tick began");
            loop[0].requestStop();
            trace.add("stop requested");
            if (exit == Exit.TICK_FAILED) throw problem;
            eq(Thread.currentThread().isInterrupted(), false);
            trace.add("tick returned");
            return true;
        }, ignored -> {}, () -> {
            eq(Thread.currentThread(), owner[0]);
            trace.add("stop hook sees " + loop[0].completedTicks());
            if (exit == Exit.STOP_FAILED) throw problem;
            trace.add("stop hook returned");
        });
        return run(loop[0], trace);
    }

    private static Result run(TickLoop loop, List<String> trace) throws InterruptedException {
        try (loop) {
            loop.start();
            loop.awaitStopped();
        }
        // Asking to close again must not rerun teardown or overwrite the first failure.
        loop.close();
        return new Result(List.copyOf(trace), loop.completedTicks(), loop.failure());
    }

    private static List<String> phasedTrace(String... tail) {
        var trace = new ArrayList<>(List.of("packets 1", "packets 2", "global 2", "world 2", "barrier 2", "finish 2",
                "packets 3", "global 3", "world 3"));
        trace.addAll(List.of(tail));
        return trace;
    }

    private static void stopBeforeFirstTick() throws InterruptedException {
        var owner = new Thread[1];
        var order = new ArrayList<String>();
        try (var loop = new TickLoop(new TickRate(), ignored -> {
            throw new AssertionError("owner started pacing after stop");
        }, ignored -> {}, () -> {
            eq(Thread.currentThread(), owner[0]);
            order.add("stop");
        })) {
            loop.start(() -> {
                owner[0] = Thread.currentThread();
                order.add("start");
                loop.requestStop();
            });
            loop.awaitStopped();
            eq(loop.completedTicks(), 0L);
            eq(loop.failure(), Optional.empty());
            eq(order, List.of("start", "stop"));
        }
    }

    public static void main(String[] args) throws Exception {
        var worldError = new IllegalStateException("world callback");
        var finishError = new IllegalStateException("finish callback");
        var tickError = new IllegalStateException("tick callback");
        var stopError = new IllegalStateException("stop callback");

        eq(phased(Exit.CLEAN, null), new Result(phasedTrace("barrier 3", "stop requested 3", "finish 3"), 2, Optional.empty()));
        eq(phased(Exit.WORLD_FAILED, worldError), new Result(phasedTrace("stop requested 3"), 1, Optional.of(worldError)));
        eq(phased(Exit.FINISH_FAILED, finishError),
                new Result(phasedTrace("barrier 3", "stop requested 3", "finish 3"), 1, Optional.of(finishError)));

        eq(withOwnerHook(Exit.CLEAN, null), new Result(
                List.of("tick began", "stop requested", "tick returned", "stop hook sees 1", "stop hook returned"), 1, Optional.empty()));
        eq(withOwnerHook(Exit.TICK_FAILED, tickError), new Result(
                List.of("tick began", "stop requested"), 0, Optional.of(tickError)));
        eq(withOwnerHook(Exit.STOP_FAILED, stopError), new Result(
                List.of("tick began", "stop requested", "tick returned", "stop hook sees 1"), 1, Optional.of(stopError)));
        stopBeforeFirstTick();
    }
}
