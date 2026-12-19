package calcite.runtime;

import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.nio.file.Path;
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

    /** Start only through a local caller. Flush only after the owner and peer have stopped cleanly. */
    public static long run(Path path, Access access, Prepare prepare, PreparedWorldPlay.LocalPeer peer,
                           int tickBudget, AfterTick step) throws IOException, InterruptedException {
        Objects.requireNonNull(access); Objects.requireNonNull(prepare);
        Objects.requireNonNull(peer); Objects.requireNonNull(step);
        if (tickBudget < 1) throw new IllegalArgumentException("prepared local tick budget must be positive");
        try (var world = access == Access.EDITABLE ? SavedWorldStart.openWithEditablePlayerContinuity(path)
                                                  : SavedWorldStart.openWithPlayerPoseContinuity(path);
             var storage = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-local-storage").factory());
             var localPeer = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("calcite-local-peer").factory())) {
            var owner = await(storage.submit(() -> prepare.world(world)), "prepare");
            if (owner == null || !owner.belongsTo(world))
                throw new IOException("prepared local owner does not belong to this saved-world lease");
            var exchange = localPeer.submit(() -> { owner.runLocal(peer); return null; });
            var failed = new AtomicReference<IOException>();
            var loop = new AtomicReference<TickLoop>();
            try (var ticks = new TickLoop(new TickRate(), nanos -> {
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
            }, ignored -> {}, owner::close)) {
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
                awaitStorageWrite(storage.submit(() -> { owner.flush(); return null; }));
                return ticks.completedTicks();
            } finally {
                if (!exchange.isDone()) exchange.cancel(true);
            }
        }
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
