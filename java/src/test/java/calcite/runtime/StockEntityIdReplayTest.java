package calcite.runtime;

import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntSupplier;

public final class StockEntityIdReplayTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args)throws Exception{
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){calcite.test.StandaloneSkip.missing("registry snapshot");return;}
        var root=Files.createTempDirectory("stock-entity-id-replay");
        try{
            var log=root.resolve("plays.log");var snapshot=Files.createDirectory(ReplayWorldSnapshot.beside(log));
            SavedWorldStartTest.setUp(snapshot);
            try(var tape=ReplayInputTape.record(log)){tape.tick(1);tape.tick(2);}
            var drawn=new ArrayList<Integer>();
            var report=ReplayDriver.run(log,root.resolve("private"),PinnedVanillaRegistrySnapshot.load(Path.of(registry)),(path,tape)->new ReplayDriver.Environment(){
                public PreparedCohortService.TicketedWorld openWorld(SavedWorldStart save){
                    return new PreparedCohortService.TicketedWorld(){
                        IntSupplier ids;
                        public void bindEntityIds(IntSupplier allocator){if(!(allocator instanceof StockEntityIds)||ids!=null)throw new AssertionError("incorrect shared replay allocator");ids=allocator;}
                        public TicketedStockLevel level(){throw new AssertionError("no terrain work");}
                        public void settleBeforeGlobalPhase(){}
                        public void tick(){drawn.add(ids.getAsInt());}
                        public void close(){}
                    };
                }
                public PreparedWorldPlay.JoinPackets presentation(PinnedVanillaRegistrySnapshot r,PreparedCohortService.TicketedWorld w){return null;}
            });
            eq(report.ticks(),2L);eq(drawn,List.of(1,2));eq(report.differences(),0L);
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("actual ReplayDriver binds cohort entity allocator before the first world tick");
    }
}
