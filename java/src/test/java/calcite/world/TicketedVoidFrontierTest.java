package calcite.world;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.runtime.PlayerChunkView;
import calcite.runtime.TicketedVoidFrontier;
import calcite.test.StandaloneSkip;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

public final class TicketedVoidFrontierTest {
    private static final ChunkPos TARGET = new ChunkPos(-1, 0);
    private static final long SEED = 548373029;
    private static final int FULL = ChunkDistanceManager.FULL_LEVEL, TICKING = ChunkDistanceManager.BLOCK_LEVEL;
    private static final String NATIVE_REOPENED = "0309e51ad68718664e260aa64862fe157785fbeee27bdd11e98dc82263330467";

    public static void main(String[] args) throws Exception {
        reusedPendingHolder();
        String facts = System.getenv("CALCITE_TEST_FEATURE_FACTS"), surface = System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if (facts == null || surface == null) {
            StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS, CALCITE_TEST_SURFACE_ASSETS");
            return;
        }
        var root = Files.createTempDirectory("calcite-ticketed-void");
        try {
            var generator = VoidChunkGeneration.open(Path.of(facts), SurfaceAssets.open(Path.of(surface)), SEED);
            run(root, generator);
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Ticketed Void: same-holder stale generation and readback rejected; FULL and ticking epochs, saved light barrier and native packet");
    }

    private static void run(Path root, VoidChunkGeneration generator) throws Exception {
        var neighbors = seed(root, generator);
        try (var world = SavedWorldStart.open(root)) {
            var storage = world.openVoidFrontier(generator);
            var graph = new ChunkDistanceManager();
            for (var position : neighbors) graph.addTicket(position.pack(), new Ticket(Type.PLAYER_LOADING, FULL));
            settle(graph);
            try (var drive = new TicketedVoidFrontier(graph, storage, TARGET)) {
                var view = new PlayerChunkView(drive, PlayerChunkView.Rate.vanilla(), PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                view.track(new PlayerChunkView.View(TARGET, 1), true);
                assert storage.reopenSaved(TARGET).isEmpty() && !drive.stageWanted();
                assert view.next(TARGET, false).isEmpty();
                for (var neighbor : neighbors) assert drive.attachSavedNeighbor(neighbor);

                graph.addTicket(TARGET.pack(), new Ticket(Type.PLAYER_LOADING, FULL));
                settle(graph);
                var old = graph.fullDemand(TARGET.pack()).orElseThrow();
                assert drive.stageWanted();
                assert !drive.stageWanted();
                renewFull(graph);
                assertChangedDemand(old, graph.fullDemand(TARGET.pack()).orElseThrow());
                assert drive.commitWanted(10).isEmpty();
                assert storage.reopenSaved(TARGET).isEmpty();

                assert drive.stageWanted();
                assert drive.commitWanted(20).orElseThrow() == VoidChunkFrontier.Completion.GENERATED;
                var stale = drive.reopenCommitted().orElseThrow();
                renewFull(graph);
                assert !drive.acceptReopened(stale);
                assert storage.reopenSaved(TARGET).isPresent();
                drive.betweenTicks(0, view);
                assert view.next(TARGET, false).isEmpty();

                assert drive.stageWanted();
                assert drive.commitWanted(30).orElseThrow() == VoidChunkFrontier.Completion.EXISTING;
                var saved = drive.reopenCommitted().orElseThrow();
                assert !drive.acceptReopened(stale) && drive.acceptReopened(saved);
                drive.betweenTicks(1, view);
                assert drive.ready(TARGET).isEmpty() && view.next(TARGET, false).isEmpty();

                // The neighboring save is still present, but its old owner attachment isn't.
                var lostNeighbor = neighbors.get(7);
                var oldNeighbor = graph.fullDemand(lostNeighbor.pack()).orElseThrow();
                graph.removeTicket(lostNeighbor.pack(), Type.PLAYER_LOADING, FULL);
                settle(graph);
                assert graph.fullDemand(lostNeighbor.pack()).isEmpty();
                graph.addTicket(lostNeighbor.pack(), new Ticket(Type.PLAYER_LOADING, FULL));
                graph.addTicket(TARGET.pack(), new Ticket(Type.PREGEN, TICKING));
                settle(graph);
                assertChangedDemand(oldNeighbor, graph.fullDemand(lostNeighbor.pack()).orElseThrow());
                drive.betweenTicks(2, view);
                assert drive.ready(TARGET).isEmpty();
                assert drive.attachSavedNeighbor(lostNeighbor);
                drive.betweenTicks(3, view);
                assert drive.ready(TARGET).isEmpty() && view.next(TARGET, false).isEmpty();
                var oldTick = graph.tickingDemand(TARGET.pack()).orElseThrow();
                var stillFull = graph.fullDemand(TARGET.pack()).orElseThrow();
                graph.removeTicket(TARGET.pack(), Type.PREGEN, TICKING);
                settle(graph);
                graph.addTicket(TARGET.pack(), new Ticket(Type.PREGEN, TICKING));
                settle(graph);
                assertChangedDemand(oldTick, graph.tickingDemand(TARGET.pack()).orElseThrow());
                assert stillFull.equals(graph.fullDemand(TARGET.pack()).orElseThrow());
                drive.betweenTicks(4, view);
                assert drive.ready(TARGET).isEmpty() && view.next(TARGET, false).isEmpty();
                try {
                    drive.betweenTicks(4, view);
                    throw new AssertionError("promoted on a duplicate owner boundary");
                } catch (IllegalArgumentException expected) {}
                drive.betweenTicks(5, view);
                var batch = view.next(TARGET, false).getFirst();
                assert batch.chunks().equals(List.of(TARGET)) && batch.packets().size() == 3;
                assert SavedWorldWritePlan.digest(batch.packets().get(1)).equals(NATIVE_REOPENED);
                assert ChunkPacket.decode(batch.packets().get(1)).position().equals(TARGET);
                assert graph.holder(TARGET.pack()).readiness() != ChunkDistanceManager.EntityReadiness.READY;
                drive.betweenTicks(6, view);
                assert view.next(TARGET, false).isEmpty();

                // The sender still holds an unsent cached candidate when the save lease closes.
                // Leave its graph unchanged, so the ticket check alone would pass.
                var waitingView = new PlayerChunkView(drive, PlayerChunkView.Rate.vanilla(),
                        PlayerChunkView.DEFAULT_BYTES_PER_TICK);
                waitingView.track(new PlayerChunkView.View(TARGET, 1), true);
                assert waitingView.pending(TARGET) && drive.ready(TARGET).isPresent();
                var held = graph.fullDemand(TARGET.pack()).orElseThrow();
                world.close();
                assert held.equals(graph.fullDemand(TARGET.pack()).orElseThrow());
                assert drive.ready(TARGET).isEmpty() && waitingView.next(TARGET, false).isEmpty();
                drive.betweenTicks(7, waitingView);
                assert waitingView.next(TARGET, false).isEmpty();
                assert !drive.stageWanted() && drive.commitWanted(60).isEmpty() && drive.reopenCommitted().isEmpty();
            }
        }

        var graph = new ChunkDistanceManager();
        graph.addTicket(TARGET.pack(), new Ticket(Type.PREGEN, TICKING));
        settle(graph);
        try (var world = SavedWorldStart.open(root);
             var drive = new TicketedVoidFrontier(graph, world.openVoidFrontier(generator), TARGET)) {
            assert drive.stageWanted();
            assert drive.commitWanted(70).orElseThrow() == VoidChunkFrontier.Completion.EXISTING;
            var delayed = drive.reopenCommitted().orElseThrow();
            var held = graph.fullDemand(TARGET.pack()).orElseThrow();
            world.close();
            // A new lock on the same folder does not renew the source lease of this packet.
            try (var replacement = SavedWorldStart.open(root)) {
                assert held.equals(graph.fullDemand(TARGET.pack()).orElseThrow());
                assert !drive.acceptReopened(delayed);
                var renewed = replacement.openVoidFrontier(generator);
                assert SavedWorldWritePlan.digest(renewed.reopenSaved(TARGET).orElseThrow().encode()).equals(NATIVE_REOPENED);
            }
        }
    }

    private static void renewFull(ChunkDistanceManager graph) {
        graph.removeTicket(TARGET.pack(), Type.PLAYER_LOADING, FULL);
        settle(graph);
        assert graph.fullDemand(TARGET.pack()).isEmpty();
        graph.addTicket(TARGET.pack(), new Ticket(Type.PLAYER_LOADING, FULL));
        settle(graph);
    }

    private static void assertChangedDemand(ChunkDistanceManager.Demand old, ChunkDistanceManager.Demand current) {
        assert old.holderSerial() == current.holderSerial() && old.epoch() != current.epoch();
    }

    private static void reusedPendingHolder() {
        var graph = new ChunkDistanceManager();
        long position = new ChunkPos(32, 32).pack();
        graph.addTicket(position, new Ticket(Type.PLAYER_LOADING, FULL));
        settle(graph);
        var old = graph.fullDemand(position).orElseThrow();
        graph.removeTicket(position, Type.PLAYER_LOADING, FULL);
        settle(graph);
        assert graph.dropUnloaded().contains(position);
        assert graph.holder(position) == null && graph.fullDemand(position).isEmpty();
        graph.addTicket(position, new Ticket(Type.PLAYER_LOADING, FULL));
        settle(graph);
        assertChangedDemand(old, graph.fullDemand(position).orElseThrow());
    }

    private static void settle(ChunkDistanceManager graph) {
        while (graph.update()) { /* flush graph transitions, including reused holders */ }
    }

    private static List<ChunkPos> seed(Path world, VoidChunkGeneration generator) throws IOException {
        generator.writeNewWorldSettings(world);
        var level = new LevelData("Ticketed Void", 0, new LevelData.Difficulty("normal", false, false), false, 0,
                new LevelData.Spawn("minecraft:overworld", new BlockPos(8, -60, 8), 0, 0), true, List.of(), false,
                List.of(), List.of(), Optional.empty(), Optional.of(new LevelData.DataPacks(List.of("vanilla"), List.of())),
                LevelData.VANILLA_FEATURES);
        LevelDatFile.saveCurrent(world, level, 123456789);
        var parked = new HashMap<ChunkPos, ChunkNbtDocument>();
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            var position = new ChunkPos(TARGET.x() + dx, TARGET.z() + dz);
            parked.put(position, generator.park(position));
        }
        var saved = world.resolve("dimensions/minecraft/overworld/region");
        var neighbors = new ArrayList<ChunkPos>();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var p = new ChunkPos(TARGET.x() + dx, TARGET.z() + dz);
            if (p.equals(TARGET)) continue;
            try (var region = AnvilRegionFile.open(saved, p.regionX(), p.regionZ(), true)) {
                VoidChunkFinalization.finish(p, parked::get).writeTo(region, AnvilCompression.DEFLATE, 0);
            }
            neighbors.add(p);
        }
        return neighbors;
    }
}
