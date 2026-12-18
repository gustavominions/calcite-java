package calcite.runtime;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongPredicate;

/**
 * Single-owner paced server loop. The callback still advances network/console when simulation
 * is frozen: check rate.runs() inside the world phase. requestStop wakes pacing, without
 * interrupting a commit/save in progress. close waits for the final callback.
 */
public final class TickLoop implements AutoCloseable {
    private final TickRate rate;
    private final LongPredicate tick;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean stop;
    private volatile long completed;
    private volatile Throwable failure;
    private Thread owner;
    public TickLoop(TickRate rate, LongPredicate tick) {
        this.rate = Objects.requireNonNull(rate);
        this.tick = Objects.requireNonNull(tick);
    }
    public synchronized void start() {
        if (owner != null || stop) throw new IllegalStateException("tick loop already started or stopped");
        owner = Thread.ofPlatform().name("calcite-tick").unstarted(this::run);
        owner.start();
    }
    public synchronized void requestStop() {
        stop = true;
        if (owner != null) LockSupport.unpark(owner);
        else stopped.countDown();
    }
    public long completedTicks() { return completed; }
    public Optional<Throwable> failure() { return Optional.ofNullable(failure); }
    public void awaitStopped() throws InterruptedException { stopped.await(); }
    private void run() {
        long deadline = System.nanoTime();
        try {
            while (!stop) {
                long now = System.nanoTime();
                boolean sprint;
                long generation;
                synchronized (rate) {
                    generation = rate.generation();
                    var state = rate.sprinting() ? rate.sprintTick(now) : TickRate.Sprinting.WAITS;
                    if (state == TickRate.Sprinting.DONE) rate.finishSprint();
                    sprint = state == TickRate.Sprinting.NOW;
                    rate.tick();
                }
                if (tick.test(now)) completed++;
                if (sprint) {
                    synchronized (rate) {
                        if (generation == rate.generation() && rate.sprinting()) rate.endTickWork(System.nanoTime());
                    }
                    deadline = System.nanoTime();
                } else {
                    long duration = rate.nanos();
                    deadline += duration;
                    // Discard large historical debt rather than running thousands of catch-up ticks.
                    long end = System.nanoTime();
                    if (end - deadline > 1_000_000_000L) deadline = end;
                    while (!stop) {
                        long left = deadline - System.nanoTime();
                        if (left <= 0) break;
                        LockSupport.parkNanos(this, left);
                    }
                }
            }
        } catch (Throwable err) {
            failure = err;
        } finally {
            stopped.countDown();
        }
    }
    @Override public void close() {
        requestStop();
        if (Thread.currentThread() == owner) return;
        boolean interrupted = false;
        for (;;) {
            try { awaitStopped(); break; }
            catch (InterruptedException ex) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
