package calcite.game;

import calcite.game.ChunkDistanceManager.EntityReadiness;
import calcite.game.ChunkDistanceManager.Proximity;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public final class ChunkDistanceManagerTest {
    public static void main(String[] args) throws IOException {
        livingHolderOutlastsQueuedUnload();
        pendingEntityFutureThrottlesUntilReady();
        assert DistanceOracle.run(Map.of("ops", List.of(
                List.of("promote"),List.of("spawn_count"),List.of("nearby",0,0)))).length==6;
        try {
            DistanceOracle.run(Map.of("ops",List.of(List.of("ticket","pregen",40,0,0))));
            throw new AssertionError("non-vanilla private ticket type accepted");
        } catch (IllegalArgumentException expected) { }
    }

    private static void livingHolderOutlastsQueuedUnload() {
        var manager=new ChunkDistanceManager();
        long key=ChunkDistanceManager.chunk(12,-4);
        assert manager.addTicket(key,new Ticket(Type.FORCED,44));
        assert manager.update();
        assert manager.loadingLevel(key)==44;
        assert manager.simulationLevel(key)==33;
        assert manager.promote();
        assert !manager.promote();
        long serial=manager.holder(key).serial();

        assert manager.removeTicket(key,Type.FORCED,44);
        assert manager.update();
        assert manager.loadingLevel(key)==45;
        assert manager.dropUnloaded().equals(List.of(key));
        assert manager.holder(key)==null && manager.pendingHolder(key).serial()==serial;

        assert manager.addTicket(key,new Ticket(Type.FORCED,44));
        assert manager.update();
        assert manager.holder(key).serial()==serial;
        assert manager.unload();  // The stale unload must not evict the resumed holder.
        assert manager.holder(key).serial()==serial && manager.pendingChunks().isEmpty();
        assert !manager.unload();

        assert manager.removeTicket(key,Type.FORCED,44);
        assert manager.update();
        assert manager.dropUnloaded().equals(List.of(key));
        assert manager.unload() && manager.pendingChunks().isEmpty();
        assert manager.addTicket(key,new Ticket(Type.FORCED,44));
        assert manager.update();
        assert manager.holder(key).serial()>serial;
    }

    private static void pendingEntityFutureThrottlesUntilReady() {
        var manager=new ChunkDistanceManager();
        long center=ChunkDistanceManager.chunk(0,0);
        manager.addPlayer(center,7);
        assert !manager.update();  // Simulation alone must not make a loading holder.
        assert manager.simulationLevel(center)==21;
        assert manager.spawnCount()==17*17;
        assert manager.nearby(ChunkDistanceManager.chunk(5,5))==Proximity.YES;
        assert manager.nearby(ChunkDistanceManager.chunk(8,8))==Proximity.CHECK;
        assert manager.nearby(ChunkDistanceManager.chunk(9,9))==Proximity.NO;
        assert manager.holder(center)==null;
        drain(manager::dispatch);
        drain(manager::main);
        assert manager.update();
        assert manager.holder(center).readiness()==EntityReadiness.WAITING;
        assert manager.holder(center).waiting()==0;
        assert manager.executingChunks().equals(List.of(center));
        assert !manager.update();
        assert manager.holder(center).waiting()==1;

        manager.holdReleases(true);
        assert manager.markEntityReady(center,false);
        assert !manager.markEntityReady(center,false);
        drain(manager::main);
        drain(manager::dispatch);
        assert manager.holder(center).waiting()==0;
        assert manager.executingChunks().equals(List.of(center));
        manager.flushHeldReleases();
        drain(manager::dispatch);
        assert manager.executingChunks().isEmpty();
        assert manager.holder(center).readiness()==EntityReadiness.READY;
    }

    private static void drain(java.util.function.BooleanSupplier tick) {
        for (int i=0;i<10000;i++) if (!tick.getAsBoolean()) return;
        throw new AssertionError("test work failed to settle");
    }
}
