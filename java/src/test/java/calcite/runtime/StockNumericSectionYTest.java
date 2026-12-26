package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native section byte_or on existing physical stock FULL only; strict new writes remain strict. */
public final class StockNumericSectionYTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(128,128);
    private static final int X=AT.x()*16,Z=AT.z()*16;
    private static final IntTag EXTRA=new IntTag(733);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int block(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static CompoundTag section(Tag y,int canonical,String state,int x,int z){
        var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),block("air"));
        cells.set(x,8,z,block(state));
        var row=ChunkSectionNbt.create(canonical).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),cells);
        var fields=new LinkedHashMap<>(row.tag().children());fields.put("fixture:section",EXTRA);
        if(y==null)fields.remove("Y");else fields.put("Y",y);
        return new CompoundTag(fields);
    }
    private static CompoundTag halo(){
        var row=ChunkSectionNbt.create(-5).withLight(false,new NibbleLayer(0));
        var fields=new LinkedHashMap<>(row.tag().children());fields.put("Y",new IntTag(-5));fields.put("fixture:section",EXTRA);
        return new CompoundTag(fields);
    }
    private static ChunkNbtDocument full(ChunkPos at,List<Tag> rows){
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("fixture:root",EXTRA);fields.put("sections",new ListTag(10,rows));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument authored(){
        return full(AT,List.of(
                section(new FloatTag(4.9f),4,"stone",8,8),halo(),
                section(new LongTag(-259L),-3,"glass",3,2),
                section(new IntTag(261),5,"dirt",9,8),
                section(new ShortTag((short)-4),-4,"white_stained_glass",1,1)));
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void check(ChunkNbtDocument doc,String edited,boolean detached){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        var originalYs=List.of(4,-5,-3,5,-4);
        var actualYs=doc.sections().stream().map(ChunkSectionNbt::y).toList();
        assert actualYs.stream().filter(originalYs::contains).toList().equals(originalYs):actualYs;
        if(detached)assert actualYs.equals(originalYs);
        for(int y:originalYs)assert EXTRA.equals(doc.section(y).orElseThrow().tag().children().get("fixture:section"));
        assert Set.copyOf(actualYs).size()==actualYs.size();
        var states=REG.blockStates();
        assert doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow().get(8,8,8)==block(edited);
        assert doc.section(5).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow().get(9,8,8)==block("dirt");
        assert doc.section(-3).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow().get(3,8,2)==block("glass");
        assert doc.section(-4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,states).orElseThrow().get(1,8,1)==block("white_stained_glass");
        if(detached)assert doc.section(-5).orElseThrow().light(false).isPresent();
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-section-y");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=authored();write(folder,original);
            var invalid=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
            // Duplicate after native low-eight-bit conversion, missing and
            // nonnumeric identity, nonfinite, outside supported dimension.
            var duplicate=new ChunkPos(129,128);
            invalid.put(duplicate,full(duplicate,List.of(section(new IntTag(260),4,"stone",1,1),section(new ByteTag((byte)4),4,"dirt",1,1))));
            var missing=new ChunkPos(130,128);
            invalid.put(missing,full(missing,List.of(section(null,4,"stone",1,1))));
            var text=new ChunkPos(131,128);
            invalid.put(text,full(text,List.of(section(new StringTag("4"),4,"stone",1,1))));
            var nan=new ChunkPos(132,128);
            invalid.put(nan,full(nan,List.of(section(new FloatTag(Float.NaN),4,"stone",1,1))));
            var outside=new ChunkPos(133,128);
            invalid.put(outside,full(outside,List.of(section(new IntTag(127),4,"stone",1,1))));
            for(var doc:invalid.values())write(folder,doc);
            var file=folder.resolve(AT.regionFilename());byte[] before=Files.readAllBytes(file),after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var settings=StockLocalBlockCommandOwnerTest.settings(root);
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                try{SavedChunkFeed.decodeStock(original,bounds);throw new AssertionError("strict new-save/preview codec widened");}
                catch(IOException expected){}
                byte[] oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                for(var pos:invalid.keySet())try{
                    storage.load(pos);throw new AssertionError("malformed section identity admitted: "+pos);
                }catch(IOException|IllegalArgumentException expected){}
                var loaded=storage.load(AT).orElseThrow();check(loaded.document(),"stone",true);
                assert Arrays.equals(before,Files.readAllBytes(file))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try{storage.save(AT,loaded.document(),original,new AtomicBoolean(true));throw new AssertionError("untyped new replacement accepted");}
                catch(IOException expected){}
                assert Arrays.equals(before,Files.readAllBytes(file))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try(var level=new TicketedStockLevel(1,1,storage,pos->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1200L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    owner.rescueTick(1199);
                    TicketedStockReadinessTest.install(level,AT);
                    check(level.full(AT).orElseThrow().document(),"stone",false);
                    assert level.block(new BlockPos(X+8,72,Z+8)).orElseThrow()==block("stone");
                    assert level.block(new BlockPos(X+9,88,Z+8)).orElseThrow()==block("dirt");
                    assert level.block(new BlockPos(X+3,-40,Z+2)).orElseThrow()==block("glass");
                    assert level.block(new BlockPos(X+1,-56,Z+1)).orElseThrow()==block("white_stained_glass");
                    // Actual light admission can append light-only sections
                    // and publish through the owner. The detached read above
                    // did not; if admission wrote, verify that queued cut.
                    if(!Arrays.equals(before,Files.readAllBytes(file))){
                        var admitted=ChunkNbtDocument.read(raw(folder,AT));check(admitted,"stone",false);
                        StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(admitted));
                    }
                    owner.rescueTick(1200);
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(new BlockPos(X+8,72,Z+8),block("glass"));
                    var committed=ChunkNbtDocument.read(raw(folder,AT));check(committed,"glass",false);
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1200));
                    after=committed.bytes();
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committed));
                }
                for(var entry:invalid.entrySet())assert Arrays.equals(entry.getValue().bytes(),raw(folder,entry.getKey()));
            }
            Files.write(file,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,AT));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                check(storage.load(AT).orElseThrow().document(),"glass",false);
                for(var entry:invalid.entrySet())assert Arrays.equals(entry.getValue().bytes(),raw(folder,entry.getKey()));
            }
            System.out.println("stock numeric section Y: 5 finite native byte_value identities incl halo; actual block positions, five ambiguity refusals and strict replacement, canonical region CAS/journal/cold replay");
        }finally{try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
