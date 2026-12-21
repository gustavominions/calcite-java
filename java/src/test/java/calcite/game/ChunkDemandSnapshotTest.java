package calcite.game;

import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.world.ChunkPos;
import java.util.List;

public final class ChunkDemandSnapshotTest {
    public static void main(String[] args) {
        var graph = new ChunkDistanceManager();
        var left = new ChunkPos(2, -3);
        var right = new ChunkPos(-167, 26);
        graph.addTicket(left.pack(), new Ticket(Type.PREGEN, 33));
        graph.addTicket(right.pack(), new Ticket(Type.PREGEN, 32));
        settle(graph);
        var first = compare(graph);
        check(first.contains(left) && first.contains(right), "initial FULL membership");
        var full = graph.fullDemand(right.pack()).orElseThrow();
        var block = graph.tickingDemand(right.pack()).orElseThrow();
        graph.removeTicket(right.pack(), Type.PREGEN, 32);
        graph.addTicket(right.pack(), new Ticket(Type.PREGEN, 33));
        settle(graph);
        check(!compare(graph).equals(first), "FULL neighborhood did not shrink");
        check(graph.fullDemand(right.pack()).orElseThrow().equals(full), "continuous FULL epoch changed");
        check(graph.tickingDemand(right.pack()).isEmpty(), "block demand was not demoted");
        graph.addTicket(right.pack(), new Ticket(Type.PREGEN, 32));
        settle(graph);
        compare(graph);
        check(graph.fullDemand(right.pack()).orElseThrow().equals(full), "block promotion reset FULL");
        check(!graph.tickingDemand(right.pack()).orElseThrow().equals(block), "block promotion reused stale epoch");
        graph.removeTicket(right.pack(), Type.PREGEN, 32);
        graph.removeTicket(right.pack(), Type.PREGEN, 33);
        settle(graph);
        check(!compare(graph).contains(right) && first.contains(right), "unload altered old snapshot");
        graph.addTicket(right.pack(), new Ticket(Type.PREGEN, 33));
        settle(graph);
        check(compare(graph).contains(right) && !graph.fullDemand(right.pack()).orElseThrow().equals(full),
                "reload did not get a new FULL epoch");
        System.out.println("FULL-demand snapshots: insertion order, immutability, demotion, promotion and holder reload");
    }

    private static List<ChunkPos> compare(ChunkDistanceManager graph) {
        var expected = graph.activeChunks().stream()
                .filter(k -> graph.loadingLevel(k) <= ChunkDistanceManager.FULL_LEVEL).map(ChunkPos::unpack).toList();
        var observed = graph.fullDemandPositions();
        check(observed.equals(expected), "changed holder order or membership");
        return observed;
    }
    private static void settle(ChunkDistanceManager graph) {
        while (graph.update()) compare(graph);
        graph.dropUnloaded();
        while (graph.unload()) compare(graph);
        graph.promote();
    }
    private static void check(boolean assertion, String message) {
        if (!assertion) throw new AssertionError(message);
    }
}
