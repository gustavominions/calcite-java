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
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,StockPregenTasksTest.TICKS,FreshStockLighting::project);
                for(var e:physical.entrySet())check(Arrays.equals(e.getValue(),storage.load(e.getKey()).orElseThrow().document().bytes()),
                        "logical publication changed physical cold FULL "+e.getKey());
            }
            System.out.println("max4 real player-distance wave: out-of-order physical FULL held from entity selector, earlier/later ranked release, exact 20-tick deadline, rehold generation invalidation, 3 cold FULL documents identical");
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
