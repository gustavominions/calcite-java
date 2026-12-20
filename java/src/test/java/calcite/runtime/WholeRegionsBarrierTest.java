package calcite.runtime;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone checks for whole-owner phase and placement boundaries. */
public final class WholeRegionsBarrierTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("condition failed");
    }

    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }

    private static void rejected(Action action) throws Exception {
        try {
            action.run();
            throw new AssertionError("invalid operation was accepted");
        } catch (IllegalStateException expected) {
            // The scheduler rejected the operation.
        }
    }

    private static final class Work implements WholeRegions.Work<Object> {
        int attempts;
        boolean duplicatePlayer;
        boolean failGlobal;

        @Override public boolean packets(Object live, long now) {
            return ++attempts > 1;
        }

        @Override public void global(Object live, long now) throws IOException {
            if (failGlobal) throw new IOException("global phase failed");
        }

        @Override public void world(Object live, long now) {}

        @Override public RegionScheduler.Placement barrier(Object live) {
            var player = new RegionLayout.Player(3, 0, -20, 4, 5, 1);
            return new RegionScheduler.Placement(
                    duplicatePlayer ? List.of(player, player) : List.of(player),
                    List.of(new RegionLayout.Ticket(0, 200, 0, 1),
                            new RegionLayout.Ticket(0, 200, 0, 4)));
        }
    }

    public static void main(String[] args) throws Exception {
        var work = new Work();
        var regions = new WholeRegions<>(new Object(), work);
        rejected(() -> regions.global(0));
        check(!regions.tick(0));
        check(regions.view().players().isEmpty());
        check(regions.tick(1));
        var published = regions.view();
        check(published.players().size() == 1);
        check(published.tickets().size() == 1);
        check(published.tickets().getFirst().radius() == 4);
        check(published.layout().regionOfPlayer(3) != RegionLayout.GLOBAL);
        check(published.layout().regionOfTicket(0, 200, 0) != RegionLayout.GLOBAL);
        check(published.ownership().owner(0, 200, 0) == RegionLayout.WHOLE);

        var threadFailure = new AtomicReference<Throwable>();
        Thread.ofPlatform().start(() -> {
            try {
                rejected(() -> regions.tick(2));
            } catch (Throwable failure) {
                threadFailure.set(failure);
            }
        }).join();
        if (threadFailure.get() != null) throw new AssertionError(threadFailure.get());

        work.duplicatePlayer = true;
        try {
            regions.tick(3);
            throw new AssertionError("duplicate player accepted");
        } catch (IllegalArgumentException expected) {
            // An invalid placement must leave the previous view published.
        }
        check(regions.view() == published);
        rejected(() -> regions.tick(4));

        var failingWork = new Work();
        failingWork.attempts = 1;
        failingWork.failGlobal = true;
        var failingRegions = new WholeRegions<>(new Object(), failingWork);
        try {
            failingRegions.tick(0);
            throw new AssertionError("global failure was swallowed");
        } catch (IOException expected) {
            check(expected.getMessage().equals("global phase failed"));
        }
        rejected(() -> failingRegions.tick(1));
    }
}
