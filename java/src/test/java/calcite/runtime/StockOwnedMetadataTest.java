package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Ordinary physical gameplay writes, not an inhabited-time checkpoint. */
public final class StockOwnedMetadataTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(128,128);
    private static final BlockPos BLOCK=new BlockPos(AT.x()*16+8,64,AT.z()*16+8);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static ChunkNbtDocument disk(Path folder)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(folder,AT.regionX(),AT.regionZ())){return ChunkNbtDocument.readFrom(f,AT).orElseThrow();}
    }
    private static void exactMetadata(ChunkNbtDocument doc,long time){
        assert doc.tag().children().get("LastUpdate").equals(new LongTag(time));
        assert doc.tag().children().get("InhabitedTime").equals(new LongTag(-2));
    }
    private static int block(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-owned-metadata");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var path=folder.resolve(AT.regionFilename());
            var doc=ChunkNbtDocument.createFull(AT,-4);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));fields.put("LastUpdate",new DoubleTag(-7.5));fields.put("InhabitedTime",new FloatTag(-1.25f));
            try(var region=AnvilRegionFile.open(folder,AT.regionX(),AT.regionZ(),true)){
                doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,1);
            }
            byte[] before=Files.readAllBytes(path),wanted;
            var clock=new AtomicLong(1200);
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var settings=StockLocalBlockCommandOwnerTest.settings(root);
                var bounds=save.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=save.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var published=new ArrayList<LiveChunkEditor.Edit>();
                try(var level=new TicketedStockLevel(1,1,storage,at->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,clock::get,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,AT);
                    assert level.inhabitedTime(AT).orElseThrow()==-2;
                    assert Arrays.equals(before,Files.readAllBytes(path)):"load rewrote original raw metadata";
                    var live=new LivePlayWorld(level,bounds.hasSky(),published::add);
                    save.rescueTick(clock.get());
                    live.replace(BLOCK,block("glass"));var first=disk(folder);
                    exactMetadata(first,1200);assert level.block(BLOCK).orElseThrow()==block("glass");
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(first));
                    clock.incrementAndGet();save.rescueTick(clock.get());
                    live.replace(BLOCK,block("white_stained_glass"));var next=disk(folder);
                    exactMetadata(next,1201);assert level.block(BLOCK).orElseThrow()==block("white_stained_glass");
                    assert level.inhabitedTime(AT).orElseThrow()==-2&&!published.isEmpty();
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(next));
                    // A saved scheduled queue carries its own captured save
                    // time; do not relabel its relative delays with another clock.
                    var tickCut=new SavedChunkTicks.Queues(List.of(new calcite.game.ScheduledBlockTicks.Saved(
                            block("white_stained_glass"),BLOCK,7,1)),List.of());
                    save.rescueTick(1202);
                    live.saveTicks(new BlockPos.ChunkPos(AT.x(),AT.z()),tickCut,1202,TICKS);
                    var last=disk(folder);exactMetadata(last,1202);assert TICKS.read(AT,last.tag()).equals(tickCut);
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(last));
                    clock.set(1202);wanted=last.bytes();
                }
                assert Arrays.equals(wanted,disk(folder).bytes());
            }
            Files.write(path,before); // restore a real pre-save region header then run cold journal recovery
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(wanted,disk(folder).bytes());
                var storage=save.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                exactMetadata(storage.load(AT).orElseThrow().document(),1202);
            }
            System.out.println("stock owned metadata: two real ordinary block edits and scheduled queue stamp correct owner cut and parsed Long age; raw original load unchanged; exact journals and cold replay");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
