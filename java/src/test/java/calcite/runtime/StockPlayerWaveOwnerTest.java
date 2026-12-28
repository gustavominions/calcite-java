package calcite.runtime;

import calcite.world.*;
import calcite.wire.NbtCodec.CompoundTag;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Actual max-four player throttler, rank barrier and physical-versus-entity FULL receipt. */
public final class StockPlayerWaveOwnerTest {
    private static final String DIM=StockPregenTasksTest.DIM;
    private static final ChunkPos CENTER=StockPregenTasksTest.WEST;
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-player-wave-real");
        try{
            SavedWorldStartTest.setUp(root);
            var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
            for(int z=-6;z<=6;z++)for(int x=-6;x<=6;x++)StockPregenTasksTest.write(folder,new ChunkPos(CENTER.x()+x,CENTER.z()+z),true);
            CompoundTag settings=StockPregenTasksTest.payload(root.resolve("data/minecraft/world_gen_settings.dat"));
            Map<ChunkPos,byte[]> physical=new LinkedHashMap<>();var clock=new AtomicLong();
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,StockPregenTasksTest.TICKS,FreshStockLighting::project);
                var workers=new StockPregenTasksTest.Queued();
                try(var level=new TicketedStockLevel(2,2,storage,p->{throw new AssertionError("physical saved wave regenerated "+p);},
                        workers,false,StockPregenTasksTest.TICKS,clock::get,StockPregenTasksTest.BOUNDS)){
                    level.bindPlayerLoads(4);
                    try(var hold=level.holdSpawn(CENTER)){
                        level.settleBetweenTicks();
                        // A real level31 physical center can finish before its confirmations:
                        // native FULL Hidden is not entity-accessible until the 5x5 future.
                        complete(level,workers,CENTER);level.settleBetweenTicks();
                        check(level.fullResident(CENTER)&&level.playerWaveVisibility(CENTER)==1&&level.fullEntityReceipt(CENTER)==null,
                                "physical center was not FULL Hidden");
                        var physics=new LiveItemPhysics(level,calcite.game.MovementShapeCatalog.builtin(),0,256);
                        check(!physics.residentSearchAccessible(CENTER)&&!level.entitiesListed(CENTER),
                                "hidden physical center leaked to resident/search owner");
                        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)
                            complete(level,workers,new ChunkPos(CENTER.x()+x,CENTER.z()+z));
                        level.promoteWaitingBodies();level.settleBetweenTicks();
                        check(level.playerWaveVisibility(CENTER)==1&&level.fullEntityReceipt(CENTER)==null,
                                "3x3 block confirmation incorrectly satisfied level31");
                        // Complete the real center's 5x5 entity-ready future. Its waiting
                        // player ticket releases at quiescence, assigning the first wave's ranks.
                        for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++)
                            complete(level,workers,new ChunkPos(CENTER.x()+x,CENTER.z()+z));
                        // Capture native nearer comparator while the wave's old tickets still own the graph.
                        var graphField=TicketedStockLevel.class.getDeclaredField("graph");graphField.setAccessible(true);
                        var graph=(calcite.game.ChunkDistanceManager)graphField.get(level);
                        var expected=level.fullDemand().stream().filter(at->!level.fullResident(at))
                                .sorted(Comparator.comparingInt((ChunkPos at)->level.loadingLevel(at))
                                        .thenComparingInt(at->graph.queuedPlayerLevel(at.pack()))
                                        .thenComparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x)).toList();
                        level.promoteWaitingBodies();level.settleBetweenTicks();
                        check(level.playerWaveVisibility(CENTER)==2&&level.fullEntityReceipt(CENTER)!=null&&
                                physics.residentSearchAccessible(CENTER)&&level.entitiesListed(CENTER),
                                "5x5 actual listing confirmation did not publish FULL Shown");
                        var pending=pending(level);check(pending.size()>=4,"native wave never ranked pending FULLs: "+pending.size());
                        check(pending.equals(expected),"wave ranks differ from native level/queue/z/x order");
                        var earlier=pending.get(0);var later=pending.get(1);
                        long rankEarlier=level.playerWaveRank(earlier),rankLater=level.playerWaveRank(later);
                        check(rankEarlier>0&&rankEarlier<rankLater,"rank order not assigned");
                        complete(level,workers,later);level.settleBetweenTicks();
                        check(level.fullResident(later)&&level.fullEntityReceipt(later)==null,
                                "later physical FULL bypassed preceding native entity publication");
                        check(!TicketedStockWorld.publishedFullEntityCut(level).contains(later),
                                "selector owner saw unpublished later FULL");
                        complete(level,workers,earlier);level.settleBetweenTicks();
                        var e=level.fullEntityReceipt(earlier);var l=level.fullEntityReceipt(later);
                        check(e!=null&&l!=null&&e.publication()<l.publication(),
                                "completed physical batches did not release in native rank order");
                        check(TicketedStockWorld.publishedFullEntityCut(level).containsAll(List.of(earlier,later)),
                                "selector owner never received published wave cut");
                        physical.put(earlier,storage.load(earlier).orElseThrow().document().bytes());
                        physical.put(later,storage.load(later).orElseThrow().document().bytes());
                        pending=pending(level);check(pending.size()>=2,"no native hold timeout candidates");
                        var blocked=pending.get(0);var timeout=pending.get(1);
                        complete(level,workers,timeout);level.settleBetweenTicks();
                        check(!level.fullResident(blocked)&&level.fullEntityReceipt(timeout)==null,"native timeout not held");
                        clock.set(19);level.settleBetweenTicks();
                        check(level.fullEntityReceipt(timeout)==null,"released before native 20-tick hold");
                        clock.set(20);level.settleBetweenTicks();
                        check(level.fullEntityReceipt(timeout)!=null&&!level.fullResident(blocked),"native hold did not time out");
                        var timed=level.fullEntityReceipt(timeout);
                        complete(level,workers,blocked);level.settleBetweenTicks();
                        check(level.fullEntityReceipt(blocked)!=null&&level.fullEntityReceipt(blocked).publication()<timed.publication(),
                                "timed-out later publication destroyed older assigned native place");
                        physical.put(timeout,storage.load(timeout).orElseThrow().document().bytes());
                    }
                    level.settleBetweenTicks();
                    for(var at:physical.keySet())check(level.fullEntityReceipt(at)==null&&level.playerWaveRank(at)==0,
                            "withdrawn physical generation retained logical rank");
                    try(var hold=level.holdSpawn(CENTER)){
                        level.settleBetweenTicks();
                        for(var at:physical.keySet())check(level.fullEntityReceipt(at)==null,
                                "old generation logical FULL escaped into rehold");
                    }
                    level.settleBetweenTicks();
                    var blockOnly=new ChunkPos(CENTER.x()+5,CENTER.z()+5);
                    var type=calcite.game.ChunkTickets.Type.ENDER_PEARL;
                    level.restoreTickets(List.of(new TicketSavedData.Restored(blockOnly,new calcite.game.ChunkTickets.Ticket(type,32))));
                    check(level.holdPregen(blockOnly),"retained physical FULL ticket");
                    level.settleBetweenTicks();complete(level,workers,blockOnly);level.settleBetweenTicks();
                    check(level.playerWaveVisibility(blockOnly)==1&&level.fullEntityReceipt(blockOnly)==null,
                            "level32 must await block confirmation");
                    for(int i=0;i<=type.timeout;i++)level.ageTickets(true);
                    level.settleBetweenTicks();
                    check(level.loadingLevel(blockOnly)==33&&level.fullResident(blockOnly)&&level.playerWaveVisibility(blockOnly)==2,
                            "demotion to retained FULL did not cancel earlier confirmation");
                    check(level.unholdPregen(blockOnly),"release retained FULL");
                    level.settleBetweenTicks();check(level.fullEntityReceipt(blockOnly)==null,"withdrawn Shown persisted");
                    var blockConfirmed=new ChunkPos(CENTER.x()+5,CENTER.z()-5);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(blockConfirmed,new calcite.game.ChunkTickets.Ticket(type,32))));
                    level.settleBetweenTicks();complete(level,workers,blockConfirmed);level.settleBetweenTicks();
                    check(level.playerWaveVisibility(blockConfirmed)==1,"level32 physical before 3x3 must stay Hidden");
                    for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)
                        complete(level,workers,new ChunkPos(blockConfirmed.x()+x,blockConfirmed.z()+z));
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    check(level.playerWaveVisibility(blockConfirmed)==2&&level.fullEntityReceipt(blockConfirmed)!=null&&
                            !level.entitiesListed(blockConfirmed),"3x3 confirmation should expose level32 without entity-ticking listing");

                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,StockPregenTasksTest.TICKS,FreshStockLighting::project);
                for(var e:physical.entrySet())check(Arrays.equals(e.getValue(),storage.load(e.getKey()).orElseThrow().document().bytes()),
                        "logical publication changed physical cold FULL "+e.getKey());
            }
            System.out.println("max4 real player-distance wave: 3x3/5x5 FULL Hidden/Shown and demotion, out-of-order physical FULL held from entity selector, earlier/later ranked release, exact 20-tick deadline, rehold generation invalidation, 3 cold FULL documents identical");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static List<ChunkPos> pending(TicketedStockLevel level){
        return level.fullDemand().stream().filter(at->!level.fullResident(at)&&level.playerWaveRank(at)>0)
                .sorted(Comparator.comparingLong(level::playerWaveRank)).toList();
    }
    private static void complete(TicketedStockLevel level,StockPregenTasksTest.Queued workers,ChunkPos at)throws Exception{
        check(level.fullDemand().contains(at),"not an existing FULL demand "+at);
        for(int i=0;i<20&&!level.fullResident(at);i++){level.startWork(at,true);workers.runAll();}
        check(level.fullResident(at),"physical FULL did not complete "+at);
    }
}
