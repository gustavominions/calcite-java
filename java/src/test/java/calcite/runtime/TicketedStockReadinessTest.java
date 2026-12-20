package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.Vec3;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TicketedStockReadinessTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0),VIEW_ONLY=new ChunkPos(40,-40);
    private static final ChunkPacket.Light LIGHT=ChunkPacket.Light.fromLayers(List.of(),List.of());
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names() {
        public String name(int kind){return "minecraft:air";}
        public int id(String name){return 0;}
    };

    public static void main(String[] args)throws Exception {
        blockAndEntityPhasesNeedSeparateReadiness();
        bodyCompletionReleasesTheExistingDispatcher();
        System.out.println("Stock readiness: 3x3 blocks, 5x5 entities, view-only exclusion and owner dispatcher release");
    }

    private static void blockAndEntityPhasesNeedSeparateReadiness()throws Exception {
        try(var level=level()) {
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31)),
                    new TicketSavedData.Restored(VIEW_ONLY,new Ticket(Type.PLAYER_LOADING,31))));
            var missingBlock=new ChunkPos(1,1);
            var missingEntity=new ChunkPos(2,2);
            for(var pos:level.fullDemand())if(!pos.equals(missingBlock)&&!pos.equals(missingEntity))install(level,pos);
            level.promoteWaitingBodies();
            assert level.available(CENTER)&&!level.blocksTicking(CENTER)&&!level.entitiesTicking(CENTER);
            assert level.available(VIEW_ONLY)&&!level.blocksTicking(VIEW_ONLY)&&!level.entitiesTicking(VIEW_ONLY);
            install(level,missingBlock);
            level.promoteWaitingBodies();
            assert level.blocksTicking(CENTER)&&!level.entitiesTicking(CENTER);
            install(level,missingEntity);
            level.promoteWaitingBodies();
            assert !level.entitiesTicking(CENTER);
            level.settleBetweenTicks();
            assert level.blocksTicking(CENTER)&&level.entitiesTicking(CENTER);
            assert level.blocksTicking(new ChunkPos(1,0))&&!level.entitiesTicking(new ChunkPos(1,0));
        }
    }

    private static void bodyCompletionReleasesTheExistingDispatcher()throws Exception {
        try(var level=level()) {
            var zero=new Vec3(0,0,0);
            var pos=new Vec3(8,64,8);
            var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
            level.enter(7,new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                    AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false));
            level.settleBetweenTicks();
            var wave=Set.copyOf(level.fullDemand());
            assert wave.contains(CENTER);
            for(var chunk:wave)install(level,chunk);
            level.promoteWaitingBodies();
            assert Set.copyOf(level.fullDemand()).equals(wave);
            level.settleBetweenTicks();
            assert level.fullDemand().stream().anyMatch(next->!wave.contains(next));
        }
    }

    private static void install(TicketedStockLevel level,ChunkPos pos)throws IOException {
        assert level.startWork(pos,true);
        assert !level.available(pos);
        assert !level.startWork(pos,false);
        assert level.available(pos);
    }

    private static TicketedStockLevel level() {
        var source=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos) {
                return Optional.of(new FreshStockLighting.Full(new ChunkPacket(pos,List.of(),new byte[0],List.of(),LIGHT),EMPTY));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit) {
                throw new AssertionError("readiness proof must not publish");
            }
        };
        return new TicketedStockLevel(4,1,source,at->{throw new AssertionError("readiness proof must not generate");},
                new Immediate(),true,new SavedChunkTicks(NAMES,NAMES),()->0L);
    }

    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
