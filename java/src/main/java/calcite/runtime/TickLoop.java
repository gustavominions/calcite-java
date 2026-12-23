package calcite.runtime;

import java.time.Duration;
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
 * is frozen: check rate.runs() inside the world phase. The phased entry advances the rate
 * manager only after packets let the tick through. requestStop wakes pacing, without
 * interrupting a commit/save in progress. close waits for the final tick and owner stop action.
 */
public final class TickLoop implements AutoCloseable {
    public record OverloadWarning(long behindMillis,long skippedTicks,long windowSeconds,long averageMillis,long ticks) {
        public OverloadWarning(long behindMillis,long skippedTicks,long windowSeconds,long averageMillis) {
            this(behindMillis,skippedTicks,windowSeconds,averageMillis,0);
        }
    }
    /** The off-owner reporter must not wait for the tick thread. */
    public record WatchPolicy(Duration maxLate, Consumer<TickWatchdog.Hang> report) {
        public WatchPolicy {
            if(maxLate.isNegative()||maxLate.isZero())throw new IllegalArgumentException("max lateness must be positive");
            Objects.requireNonNull(report);
        }
    }

    private final TickRate rate;
    /** The owning server's phases; false from packets leaves its work done but stops the tick. */
    public interface Phases {
        boolean packets(long now);
        void global(long now);
        void world(long now);
        void barrier();
        default void finish(long now) {}
    }

    private final LongPredicate tick;
    private final boolean phased;
    private final Runnable stopOnOwner;
    private final Consumer<OverloadWarning> overload;
    private final WatchPolicy watchPolicy;
    private final LongSupplier nanoTime;
    private final LongConsumer park;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private volatile boolean stop;
    private volatile long completed;
    private long previousWorkNanos;
    private volatile Throwable failure;
    private Thread owner;
    public TickLoop(TickRate rate, LongPredicate tick) {
        this(rate, tick, ignored -> {});
    }

    public TickLoop(TickRate rate, LongPredicate tick, Consumer<OverloadWarning> overload) {
        this(rate, tick, overload, System::nanoTime, LockSupport::parkNanos);
    }

    /** Runs the stop action once on the owner after the last tick on orderly shutdown. */
    public TickLoop(TickRate rate, LongPredicate tick, Consumer<OverloadWarning> overload,
                    Runnable stopOnOwner) {
        this(rate,tick,overload,stopOnOwner,null);
    }

    public TickLoop(TickRate rate,LongPredicate tick,Consumer<OverloadWarning> overload,Runnable stopOnOwner,
                    WatchPolicy watchPolicy) {
        this(rate,tick,overload,System::nanoTime,LockSupport::parkNanos,false,stopOnOwner,watchPolicy);
    }

    TickLoop(TickRate rate, LongPredicate tick, Consumer<OverloadWarning> overload,
             LongSupplier nanoTime, LongConsumer park) {
        this(rate, tick, overload, nanoTime, park, false, () -> {}, null);
    }

    public TickLoop(TickRate rate, Phases phases, Consumer<OverloadWarning> overload) {
        this(rate, phases, overload, System::nanoTime, LockSupport::parkNanos);
    }

    public TickLoop(TickRate rate, Phases phases, Consumer<OverloadWarning> overload,
                    Runnable stopOnOwner) {
        this(rate, afterPackets(rate, phases), overload, System::nanoTime, LockSupport::parkNanos, true, stopOnOwner, null);
    }

    TickLoop(TickRate rate, Phases phases, Consumer<OverloadWarning> overload,
             LongSupplier nanoTime, LongConsumer park) {
        this(rate, afterPackets(rate, phases), overload, nanoTime, park, true, () -> {}, null);
    }

    private TickLoop(TickRate rate, LongPredicate tick, Consumer<OverloadWarning> overload,
                     LongSupplier nanoTime, LongConsumer park, boolean phased, Runnable stopOnOwner,
                     WatchPolicy watchPolicy) {
        this.rate = Objects.requireNonNull(rate);
        this.tick = Objects.requireNonNull(tick);
        this.phased = phased;
        this.stopOnOwner = Objects.requireNonNull(stopOnOwner);
        this.watchPolicy = watchPolicy;
        this.overload = Objects.requireNonNull(overload);
        this.nanoTime = Objects.requireNonNull(nanoTime);
        this.park = Objects.requireNonNull(park);
    }
    private static LongPredicate afterPackets(TickRate rate, Phases phases) {
        Objects.requireNonNull(phases);
        return now -> {
            if (!phases.packets(now)) return false;
            rate.tick();
            phases.global(now);
            phases.world(now);
            phases.barrier();
            phases.finish(now);
            return true;
        };
    }

    public void start() { start(() -> {}); }

    /** Run the already-prepared server's start notification on the owner, before pacing. */
    public synchronized void start(Runnable startOnOwner) {
        if (owner != null || stop) throw new IllegalStateException("tick loop already started or stopped");
        Objects.requireNonNull(startOnOwner);
        owner = Thread.ofPlatform().name("calcite-tick").unstarted(() -> run(startOnOwner));
        owner.start();
    }
    public synchronized void requestStop() {
        stop = true;
        if (owner != null) LockSupport.unpark(owner);
        else stopped.countDown();
    }
    public long completedTicks() { return completed; }
    long previousWorkNanos() {return previousWorkNanos;}
    public Optional<Throwable> failure() { return Optional.ofNullable(failure); }
    public void awaitStopped() throws InterruptedException { stopped.await(); }
    private void run(Runnable startOnOwner) {
        try {
            startOnOwner.run();
            try(var watch=watchPolicy==null?null:new TickWatchdog(watchPolicy.maxLate(),Thread.currentThread(),hang->{
                failure=new IllegalStateException("watchdog: tick passed its deadline by "+hang.lateNanos()/1_000_000+"ms");
                requestStop();
                watchPolicy.report().accept(hang);
            })){
                runTicks(watch);
            }
            stopOnOwner.run();
        } catch (Throwable err) {
            failure = err;
        } finally {
            stopped.countDown();
        }
    }

    private void runTicks(TickWatchdog watch) {
        var pacing = new TickPacing(nanoTime.getAsLong() + rate.nanos());
        while (!stop) {
            long now = nanoTime.getAsLong();
            long left = pacing.deadline() - now;
            if (left > 0) {
                park.accept(left);
                continue;
            }
            boolean sprint;
            long generation, interval, step;
            synchronized (rate) {
                generation = rate.generation();
                var state = rate.sprinting() ? rate.sprintTick(now) : TickRate.Sprinting.WAITS;
                if (state == TickRate.Sprinting.DONE) rate.completeTimedSprint();
                sprint = state == TickRate.Sprinting.NOW;
                interval = rate.nanos();
                step = sprint ? 0 : interval;
                if (!phased) rate.tick();
            }
            pacing.start(now, step, sprint, overload);
            if(watch!=null)watch.tick(now,pacing.deadline(),interval);
            boolean accepted=false;
            long done;
            var profile=TickWorkEvent.start();
            try {
                accepted=tick.test(now);
                done=nanoTime.getAsLong();
            } finally {
                if(profile!=null)profile.complete(accepted);
            }
            if(accepted){
                previousWorkNanos=done-now;
                rate.recordWork(previousWorkNanos);
                completed++;
            }
            if (sprint) {
                synchronized (rate) {
                    if (generation == rate.generation() && rate.sprinting()) rate.endTickWork(done);
                }
            }
            pacing.done(done, step);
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
