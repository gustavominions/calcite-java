package calcite.runtime;

import calcite.game.ScheduledBlockTicks;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedWorldClocks;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** Local prepared-world lifecycle without a listener, login, or command-line admission route. */
public final class PreparedLocalService {
    private PreparedLocalService() {}

    public enum Access { POSE, EDITABLE }

    @FunctionalInterface public interface Prepare {
        /** The trusted local caller supplies its already admitted owner, on this service's storage lane. */
        PreparedWorldPlay world(SavedWorldStart save) throws IOException;
    }

    @FunctionalInterface public interface AfterTick {
        /** Owner-thread local control; false requests an orderly stop. */
        boolean continuePlaying(PreparedWorldPlay play) throws IOException;
    }

    public record WorldTimeTurn(long serverTick,long gameTime,SavedWorldClocks clocks,boolean runsNormally) {}

    /** One post-drain authorization minted only by the single local owner service. */
    public static final class ClockSavePermit {
        private final PreparedWorldPlay owner;
        private final WorldTimeTurn turn;
        private final long lastPlayed;

        private ClockSavePermit(PreparedWorldPlay owner,WorldTimeTurn turn,long lastPlayed){
            this.owner=owner;this.turn=turn;this.lastPlayed=lastPlayed;
        }
        public boolean belongsTo(SavedWorldStart world){return owner.belongsTo(world);}
        public long gameTime(){return turn.gameTime();}
        public SavedWorldClocks clocks(){return turn.clocks();}
        public long lastPlayed(){return lastPlayed;}
        public void flushPose()throws IOException{owner.flush();}
    }

    @FunctionalInterface public interface AfterWorldTimeTick {
        boolean continuePlaying(PreparedWorldPlay play, WorldTimeTurn time) throws IOException;
    }

    /** Pose-only local preview; clocks start at admitted Play and are never written to disk. */
    public static long runWithWorldTime(Path path, Prepare prepare, PreparedWorldPlay.LocalPeer peer,
            int tickBudget, TickRate rate, AfterWorldTimeTick step) throws IOException, InterruptedException {
        return run(path, Access.POSE, prepare, peer, tickBudget, null,
                Objects.requireNonNull(rate), Objects.requireNonNull(step), null);
    }

    /** Explicit continuation for one prepared local peer. Writes the final clock state only after clean drain. */
    public static long runWithSavedWorldTime(Path path, Prepare prepare, PreparedWorldPlay.LocalPeer peer,
            int tickBudget, TickRate rate, AfterWorldTimeTick step, Clock wallClock)
            throws IOException, InterruptedException {
        return run(path, Access.POSE, prepare, peer, tickBudget, null,
                Objects.requireNonNull(rate), Objects.requireNonNull(step), Objects.requireNonNull(wallClock));
    }

    /** Start only through a local caller. Flush only after the owner and peer have stopped cleanly. */
    public static long run(Path path, Access access, Prepare prepare, PreparedWorldPlay.LocalPeer peer,
                           int tickBudget, AfterTick step) throws IOException, InterruptedException {
        return run(path, access, prepare, peer, tickBudget, Objects.requireNonNull(step), new TickRate(), null, null);
    }

    private static long run(Path path, Access access, Prepare prepare, PreparedWorldPlay.LocalPeer peer,
            int tickBudget, AfterTick step, TickRate rate, AfterWorldTimeTick timedStep, Clock saveClock)
            throws IOException, InterruptedException {
        Objects.requireNonNull(access); Objects.requireNonNull(prepare);
        Objects.requireNonNull(peer);
        if (tickBudget < 1) throw new IllegalArgumentException("prepared local tick budget must be positive");
        try (var world = access == Access.EDITABLE ? SavedWorldStart.openWithEditablePlayerContinuity(path)
                                                  : SavedWorldStart.openWithPlayerPoseContinuity(path);
             var storage = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-local-storage").factory());
             var localPeer = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-local-peer").factory())) {
            var save = saveClock == null ? null : await(storage.submit(world::prepareLocalClockSave), "clock save preparation");
            var time = timedStep == null ? null : save != null ? save.start()
                    : await(storage.submit(world::localClockStart), "clock preparation");
            var owner = await(storage.submit(() -> {
                var prepared = prepare.world(world);
                if (prepared == null || !prepared.belongsTo(world))
                    throw new IOException("prepared local owner does not belong to this saved-world lease");
                if (time != null) prepared.requireLocalClockCohort();
                return prepared;
            }), "prepare");
            var exchange = localPeer.submit(() -> { owner.runLocal(peer); return null; });
            var failed = new AtomicReference<IOException>();
            var loop = new AtomicReference<TickLoop>();
            var last = new AtomicReference<WorldTimeTurn>();
            try (var ticks = time == null ? new TickLoop(rate, nanos -> {
                var current = loop.get();
                if (exchange.isDone()) {
                    current.requestStop();
                    return false;
                }
                try {
                    owner.tick(TimeUnit.NANOSECONDS.toMillis(nanos));
                    if (!step.continuePlaying(owner) || exchange.isDone()) current.requestStop();
                    else if (current.completedTicks() + 1 >= tickBudget)
                        throw new IOException("prepared local owner exhausted its tick budget");
                    return true;
                } catch (IOException | RuntimeException error) {
                    failed.set(error instanceof IOException io ? io : new IOException("prepared local tick failed", error));
                    current.requestStop();
                    return false;
                }
            }, ignored -> {}, owner::close) : timedLoop(rate, time, owner, exchange, loop, failed, tickBudget, timedStep, last)) {
                loop.set(ticks);
                ticks.start();
                ticks.awaitStopped();
                if (ticks.failure().isPresent()) throw new IOException("prepared local owner could not stop", ticks.failure().orElseThrow());
                try { await(exchange, "peer drain"); }
                catch (IOException peerFailure) {
                    if (failed.get() == null) throw peerFailure;
                    failed.get().addSuppressed(peerFailure);
                }
                if (failed.get() != null) throw failed.get();
                var snapshot = last.get();
                awaitStorageWrite(storage.submit(() -> {
                    if (save == null || snapshot == null) owner.flush();
                    else save.flush(new ClockSavePermit(owner,snapshot,saveClock.millis()));
                    return null;
                }));
                return ticks.completedTicks();
            } finally {
                if (!exchange.isDone()) exchange.cancel(true);
            }
        }
    }

    private static TickLoop timedLoop(TickRate rate, SavedWorldStart.LocalClockStart start, PreparedWorldPlay owner,
            Future<?> exchange, AtomicReference<TickLoop> loop, AtomicReference<IOException> failed,
            int budget, AfterWorldTimeTick step, AtomicReference<WorldTimeTurn> last) {
        var world = new PreparedOverworldTick(start.metadata(), start.clocks(), new ScheduledBlockTicks(), new ScheduledBlockTicks());
        return new TickLoop(rate, new TickLoop.Phases() {
            private long attempts, serverTick;
            private void fail(Throwable error) {
                failed.set(error instanceof IOException io ? io : new IOException("prepared local clock owner failed", error));
                loop.get().requestStop();
            }
            @Override public boolean packets(long now) {
                if (exchange.isDone()) { loop.get().requestStop(); return false; }
                if (++attempts > budget) { fail(new IOException("prepared local owner exhausted its tick budget")); return false; }
                try {
                    owner.tick(TimeUnit.NANOSECONDS.toMillis(now));
                    return owner.hasActiveLocalPlay();
                } catch (RuntimeException error) { fail(error); return false; }
            }
            @Override public void global(long now) {
                ++serverTick;
                world.advanceClocks(rate.runs(), start.advanceTime());
                try {
                    var age = PlayWorldAgeSync.packet(serverTick, world);
                    if (age.isPresent()) owner.emitLocalWorldAge(age.orElseThrow());
                } catch (IOException | RuntimeException error) { fail(error); }
            }
            @Override public void world(long now) {
                if (failed.get() == null) world.tickTime(rate.runs(), ignored -> {});
            }
            @Override public void barrier() {}
            @Override public void finish(long now) {
                if (failed.get() != null) return;
                try {
                    var snapshot = new WorldTimeTurn(serverTick, world.gameTime(), world.clocks(), rate.runs());
                    if (!step.continuePlaying(owner, snapshot) || exchange.isDone()) loop.get().requestStop();
                    last.set(snapshot);
                } catch (IOException | RuntimeException error) { fail(error); }
            }
        }, ignored -> {}, owner::close);
    }

    /** Once submitted, a write may publish even after interruption. Wait under the world lease. */
    static void awaitStorageWrite(Future<?> task) throws IOException {
        boolean interrupted = false;
        try {
            for (;;) {
                try { task.get(); return; }
                catch (InterruptedException stop) { interrupted = true; }
                catch (ExecutionException failed) {
                    if (failed.getCause() instanceof IOException io) throw io;
                    throw new IOException("prepared local storage flush failed", failed.getCause());
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static <T> T await(Future<T> task, String stage) throws IOException, InterruptedException {
        try { return task.get(10, TimeUnit.SECONDS); }
        catch (TimeoutException timeout) {
            task.cancel(true);
            throw new IOException("prepared local " + stage + " timed out", timeout);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof IOException io) throw io;
            throw new IOException("prepared local " + stage + " failed", failed.getCause());
        }
    }
}
