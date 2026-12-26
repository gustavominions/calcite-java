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

/** Existing stock FULL typed container defaults on the ordinary physical owner. */
public final class StockPaletteFieldDefaultsTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(128,128);
    private static final int X=AT.x()*16,Z=AT.z()*16;
    private static final IntTag EXTRA=new IntTag(391);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int block(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int biome(String name){return REG.biomes().decode(new StringTag("minecraft:"+name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static Tag blockPalette(String state){
        return ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),
                new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),block(state)))
                .tag().children().get("block_states");
    }
    private static Tag biomePalette(String name){
        return ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),
                new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),biome(name)))
                .tag().children().get("biomes");
    }
    private static CompoundTag row(int y,Tag blocks,Tag biomes,Tag noise){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("Y",new ByteTag((byte)y));fields.put("fixture:section",EXTRA);
        if(blocks!=null)fields.put("block_states",blocks);
        if(biomes!=null)fields.put("biomes",biomes);
        if(noise!=null)fields.put("noise_biomes",noise);
        return new CompoundTag(fields);
    }
    private static Tag missingPalette(){
        return new CompoundTag(Map.of("fixture:container",EXTRA));
    }
    private static Tag brokenWords(){
        return new CompoundTag(Map.of("palette",new ListTag(8,List.of(new StringTag("minecraft:air"),new StringTag("minecraft:stone"))),
                "data",new LongArrayTag(new long[]{1})));
    }
    private static final Tag DESERT=biomePalette("desert"),STONY=blockPalette("stone");
    private static final Tag SAVED_NOISE=biomePalette("forest");
    private static ChunkNbtDocument full(ChunkPos at,List<Tag> rows){
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("fixture:root",EXTRA);fields.put("sections",new ListTag(10,rows));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument authored(){
        return full(AT,List.of(row(4,new IntTag(18),DESERT,SAVED_NOISE),
                row(5,STONY,new StringTag("not a compound"),SAVED_NOISE),
                row(6,STONY,DESERT,new ListTag(3,List.of(new IntTag(0)))),
                row(-3,new ByteArrayTag(new byte[]{1}),new LongArrayTag(new long[]{2}),new ShortTag((short)4))));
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
        var originalYs=List.of(4,5,6,-3);
        var ys=doc.sections().stream().map(ChunkSectionNbt::y).toList();
        assert ys.stream().filter(originalYs::contains).toList().equals(originalYs):ys;
        if(detached)assert ys.equals(originalYs);
        for(int y:originalYs)assert EXTRA.equals(doc.section(y).orElseThrow().tag().children().get("fixture:section"));
        var a=doc.section(4).orElseThrow();
        var b=doc.section(5).orElseThrow();
        var c=doc.section(6).orElseThrow();
        var d=doc.section(-3).orElseThrow();
        var air=block("air");var stone=block("stone");
        var blocks=a.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert blocks.get(8,8,8)==block(edited)&&blocks.get(9,8,8)==air;
        assert b.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow().get(0)==stone;
        assert c.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow().get(0)==stone;
        assert d.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow().get(0)==air;
        assert a.palette(RuntimePalette.Kind.BIOMES,REG.biomes()).orElseThrow().get(0)==biome("desert");
        assert b.palette(RuntimePalette.Kind.BIOMES,REG.biomes()).orElseThrow().get(0)==biome("plains");
        assert c.palette(RuntimePalette.Kind.BIOMES,REG.biomes()).orElseThrow().get(0)==biome("desert");
        assert d.palette(RuntimePalette.Kind.BIOMES,REG.biomes()).orElseThrow().get(0)==biome("plains");
        assert a.tag().children().get("noise_biomes").equals(SAVED_NOISE)&&b.tag().children().get("noise_biomes").equals(SAVED_NOISE);
        assert c.palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).isEmpty();
        assert d.palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).isEmpty();
        if(detached){
            assert a.tag().children().get("biomes").equals(DESERT);
            assert b.tag().children().get("block_states").equals(STONY);
            assert c.tag().children().get("block_states").equals(STONY)&&c.tag().children().get("biomes").equals(DESERT);
        }
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-palette-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=authored();write(folder,original);
            var invalid=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
            // Wrong outer field type must not hide a malformed real compound
            // in its sibling, invalid packed length, duplicate Y or proto status.
            var missing=new ChunkPos(129,128);
            invalid.put(missing,full(missing,List.of(row(4,new IntTag(1),missingPalette(),null))));
            var packed=new ChunkPos(130,128);
            invalid.put(packed,full(packed,List.of(row(4,brokenWords(),new IntTag(1),null))));
            var duplicate=new ChunkPos(131,128);
            invalid.put(duplicate,full(duplicate,List.of(row(4,new IntTag(1),DESERT,null),row(4,STONY,DESERT,null))));
            var proto=new ChunkPos(132,128);
            var protoDoc=full(proto,List.of(row(4,new IntTag(1),DESERT,null)));
            var protoFields=new LinkedHashMap<>(protoDoc.tag().children());protoFields.put("status",new StringTag("minecraft:noise"));
            invalid.put(proto,protoDoc.withTag(new CompoundTag(protoFields)));
            for(var doc:invalid.values())write(folder,doc);
            var file=folder.resolve(AT.regionFilename());byte[] before=Files.readAllBytes(file),after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                try{SavedChunkFeed.decodeStock(original,bounds);throw new AssertionError("strict generated/preview codec widened");}
                catch(IOException expected){}
                byte[] oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                for(var pos:invalid.keySet())try{
                    storage.load(pos);throw new AssertionError("malformed or unsupported column admitted: "+pos);
                }catch(IOException|IllegalArgumentException expected){}
                var loaded=storage.load(AT).orElseThrow();check(loaded.document(),"air",true);
                assert Arrays.equals(before,Files.readAllBytes(file))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try{storage.save(AT,loaded.document(),original,new AtomicBoolean(true));throw new AssertionError("wrong typed new replacement accepted");}
                catch(IOException expected){}
                assert Arrays.equals(before,Files.readAllBytes(file))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try(var level=new TicketedStockLevel(1,1,storage,pos->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1200L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    owner.rescueTick(1199);TicketedStockReadinessTest.install(level,AT);
                    check(level.full(AT).orElseThrow().document(),"air",false);
                    assert level.block(new BlockPos(X+8,72,Z+8)).orElseThrow()==block("air");
                    assert level.block(new BlockPos(X+8,88,Z+8)).orElseThrow()==block("stone");
                    if(!Arrays.equals(before,Files.readAllBytes(file))){
                        var admitted=ChunkNbtDocument.read(raw(folder,AT));check(admitted,"air",false);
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
            System.out.println("stock FULL palette field defaults: six noncompound fields, air/plains/absent noise; valid sibling retention, four strict refusals, detached raw CAS, actual block edit/journal/cold replay");
        }finally{try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
