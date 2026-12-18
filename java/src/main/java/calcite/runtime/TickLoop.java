package calcite.runtime;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;

/**
 * Single-owner paced server loop. The callback still advances network/console when simulation
 * is frozen: check rate.runs() inside the world phase. requestStop wakes pacing, without
 * interrupting a commit/save in progress. close waits for the final callback.
 */
public final class TickLoop implements AutoCloseable {
    public record OverloadWarning(long behindMillis, long skippedTicks, long windowSeconds, long averageMillis) {}

    private final TickRate rate;
    private final LongPredicate tick;
    private final Consumer<OverloadWarning> overload;
    private final LongSupplier nanoTime;
    private final LongConsumer park;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean stop;
    private volatile long completed;
    private volatile Throwable failure;
    private Thread owner;
    public TickLoop(TickRate rate, LongPredicate tick) {
        this(rate, tick, ignored -> {});
    }

    public TickLoop(TickRate rate, LongPredicate tick, Consumer<OverloadWarning> overload) {
        this(rate, tick, overload, System::nanoTime, LockSupport::parkNanos);
    }

    TickLoop(TickRate rate, LongPredicate tick, Consumer<OverloadWarning> overload,
             LongSupplier nanoTime, LongConsumer park) {
        this.rate = Objects.requireNonNull(rate);
        this.tick = Objects.requireNonNull(tick);
        this.overload = Objects.requireNonNull(overload);
        this.nanoTime = Objects.requireNonNull(nanoTime);
        this.park = Objects.requireNonNull(park);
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
        try {
            var pacing = new TickPacing(nanoTime.getAsLong() + rate.nanos());
            while (!stop) {
                long now = nanoTime.getAsLong();
                long left = pacing.deadline() - now;
                if (left > 0) {
                    park.accept(left);
                    continue;
                }
                boolean sprint;
                long generation, step;
                synchronized (rate) {
                    generation = rate.generation();
                    var state = rate.sprinting() ? rate.sprintTick(now) : TickRate.Sprinting.WAITS;
                    if (state == TickRate.Sprinting.DONE) rate.finishSprint();
                    sprint = state == TickRate.Sprinting.NOW;
                    step = sprint ? 0 : rate.nanos();
                    rate.tick();
                }
                pacing.start(now, step, sprint, overload);
                if (tick.test(now)) completed++;
                long done = nanoTime.getAsLong();
                if (sprint) {
                    synchronized (rate) {
                        if (generation == rate.generation() && rate.sprinting()) rate.endTickWork(done);
                    }
                }
                pacing.done(done, step);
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
