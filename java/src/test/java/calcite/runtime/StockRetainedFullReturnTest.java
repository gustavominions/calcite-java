package calcite.runtime;

import calcite.game.ChunkTickets;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** CAL-1362 return of the actual previously published body retained for a neighbor's light. */
public final class StockRetainedFullReturnTest {
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-retained-full-return");
        var west=StockPregenTasksTest.WEST;var east=StockPregenTasksTest.EAST;
        var missing=new ChunkPos(east.x()+1,east.z()+1);
        try{
            SavedWorldStartTest.setUp(root);
            var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
            for(int z=-1;z<=1;z++)for(int x=-1;x<=2;x++){
                var at=new ChunkPos(west.x()+x,west.z()+z);
                if(!at.equals(missing))StockPregenTasksTest.write(folder,at,!at.equals(east));
            }
            var settings=StockPregenTasksTest.payload(root.resolve("data/minecraft/world_gen_settings.dat"));
            byte[] before;
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(StockPregenTasksTest.DIM,settings,StockPregenTasksTest.TICKS,FreshStockLighting::project);
                var workers=new StockPregenTasksTest.Queued();
                try(var level=new TicketedStockLevel(2,2,storage,p->{throw new AssertionError("regenerated "+p);},
                        workers,false,StockPregenTasksTest.TICKS,()->0L,StockPregenTasksTest.BOUNDS)){
                    level.bindPlayerLoads(4);
                    check(level.holdPregen(west),"initial west hold");level.settleBetweenTicks();
                    for(int i=0;i<20&&!level.fullResident(west);i++){level.startWork(west,true);workers.runAll();}
                    level.settleBetweenTicks();
                    var previous=level.fullEntityReceipt(west);
                    check(previous!=null,"initial physical FULL not shown");
                    var body=level.lighting().column(west).orElseThrow().world();
                    before=storage.load(west).orElseThrow().document().bytes();
                    check(level.holdPregen(east),"east hold");level.settleBetweenTicks();
                    for(int i=0;i<20&&level.lighting().column(east).isEmpty();i++){
                        level.startWork(east,true);workers.runAll();
                    }
                    check(level.lighting().column(east).isPresent()&&!level.fullResident(east),"east must await missing halo");
                    check(level.unholdPregen(west),"withdraw current FULL");level.settleBetweenTicks();
                    check(level.fullEntityReceipt(west)==null&&level.lighting().column(west).orElseThrow().world()==body,
                            "physical retained body was not withdrawn logically");
                    // Restore it as a stronger block-level ticket without completing the 3x3 future:
                    // native confirm_at recognizes an already FULL body at promotion.
                    var pending=new ChunkPos(west.x()+32,west.z()+32);
                    try(var spawn=level.holdSpawn(pending)){
                    level.settleBetweenTicks();
                    check(level.loadingLevel(pending)==31&&!level.fullResident(pending),"missing stronger pending FULL");
                    var type=ChunkTickets.Type.ENDER_PEARL;
                    level.restoreTickets(List.of(new TicketSavedData.Restored(west,new ChunkTickets.Ticket(type,32))));
                    level.settleBetweenTicks();
                    for(int i=0;i<20&&!level.fullResident(west);i++)level.startWork(west,true);
                    level.settleBetweenTicks();
                    check(level.fullResident(west)&&level.lighting().column(west).orElseThrow().world()==body,"successor did not reuse exact physical FULL");
                    var returned=level.fullEntityReceipt(west);
                    check(returned!=null&&level.playerWaveVisibility(west)==2&&!level.entitiesListed(west),
                            "retained FULL return waited on fresh block confirmation");
                    check(!returned.demand().equals(previous.demand())&&returned.publication()>previous.publication(),
                            "retained old holder receipt escaped");
                    check(!level.fullResident(east),"unlit neighbor accidentally became ready");
                    check(Arrays.equals(before,storage.load(west).orElseThrow().document().bytes()),"return changed physical document");
                    }
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(StockPregenTasksTest.DIM,settings,StockPregenTasksTest.TICKS,FreshStockLighting::project);
                check(Arrays.equals(before,storage.load(west).orElseThrow().document().bytes()),"cold retained FULL changed");
            }
            System.out.println("retained FULL returns Shown under new demand without fresh block confirmation; exact cold MCA");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
