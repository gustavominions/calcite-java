package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.*;

/** Actual ordinary physical FULL tick-list decoder, not proto/new-save validator. */
public final class StockPartialChunkTicksTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(128,128),UNSUPPORTED=new ChunkPos(256,256),ONLYBLOCK=new ChunkPos(320,320);
    private static final int X=AT.x()*16,Z=AT.z()*16;
    private static final BlockPos EDIT=new BlockPos(X+8,64,Z+8);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final IntTag EXTRA=new IntTag(733);
    private static int block(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static CompoundTag row(String name,Tag x,Tag y,Tag z,Tag t,Tag p){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("i",new StringTag(name));fields.put("x",x);fields.put("y",y);fields.put("z",z);
        fields.put("t",t);fields.put("p",p);return new CompoundTag(fields);
    }
    private static CompoundTag row(String name,int x,int z,int delay,int priority){
        return row(name,new IntTag(x),new IntTag(64),new IntTag(z),new IntTag(delay),new IntTag(priority));
    }
    private static ChunkNbtDocument full(ChunkPos at,Tag blocks,Tag fluids){
        var doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture:root",EXTRA);
        fields.put("block_ticks",blocks);fields.put("fluid_ticks",fluids);
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument authored(){
        var missing=new LinkedHashMap<>(row("stone",X+3,Z+2,1,2).children());
        missing.remove("y");missing.remove("p");
        var blocks=new ListTag(10,List.of(
                row("stone",new DoubleTag(X+1.9),new FloatTag(64.9f),new IntTag(Z+2),new DoubleTag(-2.9),new LongTag(99)),
                row("minecraft:dirt",X+2,Z+2,7,-9),
                row("fixture:missing_block",X+3,Z+2,1,2),
                new CompoundTag(missing),
                new CompoundTag(Map.of("",new IntTag(5))), // vanilla mixed list wrapper
                row("stone",X+16,Z+2,8,0)));
        var fluids=new ListTag(10,List.of(
                row("water",new IntTag(X+4),new IntTag(64),new IntTag(Z+2),new FloatTag(3.9f),new DoubleTag(-8.9)),
                row("minecraft:water",new IntTag(X+5),new IntTag(64),new IntTag(Z+2),new StringTag("x"),new IntTag(0)),
                row("fixture:missing_fluid",X+6,Z+2,2,0)));
        return full(AT,blocks,fluids);
    }
    private static SavedChunkTicks.Queues expected(){
        return new SavedChunkTicks.Queues(List.of(
                new Saved(block("stone"),new BlockPos(X+1,64,Z+2),-2,3),
                new Saved(block("dirt"),new BlockPos(X+2,64,Z+2),7,-3)),
                List.of(new Saved(1,new BlockPos(X+4,64,Z+2),3,-3)));
    }
    private static void check(ChunkNbtDocument document){
        assert document.position().equals(AT);
        assert EXTRA.equals(document.tag().children().get("fixture:root"));
        assert TICKS.read(AT,document.tag()).equals(expected());
        var canonical=TICKS.pack(0,expected()).children();
        for(var key:List.of("block_ticks","fluid_ticks"))assert canonical.get(key).equals(document.tag().children().get(key));
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument document)throws IOException{
        var at=document.position();
        try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            document.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-partial-ticks");
        var logger=Logger.getLogger(SavedWorldStart.class.getName());
        var records=new CopyOnWriteArrayList<String>();
        var handler=new Handler(){
            public void publish(LogRecord record){records.add(record.getMessage());}
            public void flush(){}public void close(){}
        };logger.addHandler(handler);
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=authored();write(folder,original);
            var unsupported=full(UNSUPPORTED,new ListTag(0,List.of()),new ListTag(10,List.of(
                    row("minecraft:empty",UNSUPPORTED.x()*16+1,UNSUPPORTED.z()*16+1,4,0))));
            write(folder,unsupported);
            var untouchedFluid=new ListTag(10,List.of(row("minecraft:flowing_water",ONLYBLOCK.x()*16+1,ONLYBLOCK.z()*16+1,4,0)));
            var oneBad=full(ONLYBLOCK,new IntArrayTag(new int[]{1,2}),untouchedFluid);
            write(folder,oneBad);
            var file=folder.resolve(AT.regionFilename());var unsupportedFile=folder.resolve(UNSUPPORTED.regionFilename());
            byte[] before=Files.readAllBytes(file),other=Files.readAllBytes(unsupportedFile),after;
            // New/generated and explicit validation still use the strict codec.
            try{TICKS.read(AT,original.tag());throw new AssertionError("strict decoder was relaxed");}
            catch(IllegalArgumentException expected){}
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var settings=StockLocalBlockCommandOwnerTest.settings(root);
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                byte[] oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var loaded=storage.load(AT).orElseThrow();check(loaded.document());
                assert loaded.ticks().equals(expected());
                assert Arrays.equals(before,Files.readAllBytes(file))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                var blockError=records.stream().filter(m->m.startsWith("Failed to read field (block_ticks=")).findFirst().orElseThrow();
                int nonMap=blockError.indexOf("Not a map: 5"),priority=blockError.indexOf("No key p in MapLike"),
                        y=blockError.indexOf("No key y in MapLike"),unknown=blockError.indexOf("Unknown registry key in ResourceKey[minecraft:root / minecraft:block]: fixture:missing_block");
                assert nonMap>=0&&priority>nonMap&&y>priority&&unknown>y:blockError;
                assert records.stream().anyMatch(m->m.startsWith("Failed to read field (fluid_ticks=")&&m.endsWith(
                        "Unknown registry key in ResourceKey[minecraft:root / minecraft:fluid]: fixture:missing_fluid; Not a number"));
                // Native supported-empty fluid type is not implemented by
                // this stock tick executor: retain old refusal, don't drop it.
                try{storage.load(UNSUPPORTED);throw new AssertionError("unsupported tick execution admitted");}
                catch(IllegalArgumentException|IOException expected){}
                assert Arrays.equals(other,Files.readAllBytes(unsupportedFile));
                // Arrays are native list input with non-map row errors. A
                // successfully decoded sibling list keeps its existing
                // stock alias/representation untouched by this recovery.
                var partial=storage.load(ONLYBLOCK).orElseThrow();
                assert partial.ticks().blocks().isEmpty()&&partial.ticks().fluids().size()==1;
                assert partial.document().tag().children().get("fluid_ticks").equals(untouchedFluid);
                assert Arrays.equals(raw(folder,ONLYBLOCK),oneBad.bytes());
                // An owner must not publish malformed replacement data just
                // because existing physical input has a detached recovery.
                try{storage.save(AT,loaded.document(),original,new AtomicBoolean(true));
                    throw new AssertionError("malformed replacement accepted");}
                catch(IllegalArgumentException|IOException expected){}
                assert Arrays.equals(before,Files.readAllBytes(file))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try(var level=new TicketedStockLevel(1,1,storage,at->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1200L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,AT);
                    var receipt=level.full(AT).orElseThrow();check(receipt.document());assert receipt.ticks().equals(expected());
                    assert Arrays.equals(before,Files.readAllBytes(file));
                    owner.rescueTick(1200);
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(EDIT,block("glass"));
                    var actual=ChunkNbtDocument.read(raw(folder,AT));check(actual);
                    assert actual.tag().children().get("LastUpdate").equals(new LongTag(1200));
                    assert level.block(EDIT).orElseThrow()==block("glass");
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(actual));
                    after=actual.bytes();
                }
                assert Arrays.equals(after,raw(folder,AT))&&Arrays.equals(other,Files.readAllBytes(unsupportedFile));
            }
            Files.write(file,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,AT))&&Arrays.equals(other,Files.readAllBytes(unsupportedFile));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var loaded=storage.load(AT).orElseThrow();check(loaded.document());assert loaded.ticks().equals(expected());
            }
            System.out.println("stock partial FULL ticks: native mixed-row order/diagnostics/coercions, strict new-write and unsupported kind refusal, actual ticket admission + block edit raw CAS/journal/cold replay");
        }finally{
            logger.removeHandler(handler);
            try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
