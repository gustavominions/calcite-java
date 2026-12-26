package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.*;

public final class StockPaletteRecoveryTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(128,128),B=new ChunkPos(129,128),C=new ChunkPos(130,128),D=new ChunkPos(131,128);
    private static final int Y=4,X=8,Z=8,LOCAL_Y=8;
    private static final BlockPos EDIT=new BlockPos(A.x()*16+X,Y*16+LOCAL_Y,A.z()*16+Z);
    private static final IntTag EXTENSION=new IntTag(733);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static int biome(String name){return REG.biomes().decode(new StringTag(name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }

    private static CompoundTag palette(String first,String second,BitStorage bits){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("palette",new ListTag(8,List.of(new StringTag(first),new StringTag(second))));
        fields.put("data",new LongArrayTag(bits.words()));fields.put("fixture:container",EXTENSION);
        return new CompoundTag(fields);
    }
    private static ChunkNbtDocument authored(ChunkPos at,boolean broken){
        var states=new BitStorage(4,RuntimePalette.Kind.BLOCK_STATES.entries());
        int idx=LOCAL_Y*256+Z*16+X;
        states.set(idx,broken?15:1);states.set(idx+1,1);
        var biomes=new BitStorage(1,RuntimePalette.Kind.BIOMES.entries());biomes.set(0,1);
        var noise=new BitStorage(1,RuntimePalette.Kind.NOISE_BIOMES.entries());noise.set(0,1);
        var section=new LinkedHashMap<String,Tag>();section.put("Y",new ByteTag((byte)Y));
        section.put("block_states",palette("minecraft:stone","fixture:removed_block",states));
        section.put("biomes",palette("minecraft:desert","fixture:removed_biome",biomes));
        section.put("noise_biomes",palette("minecraft:plains","fixture:removed_noise_biome",noise));
        section.put("fixture:section",EXTENSION);
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("sections",new ListTag(10,List.of(new CompoundTag(section))));
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture:root",EXTENSION);
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument structural(ChunkPos at,Tag data){
        var doc=authored(at,false);var section=doc.section(Y).orElseThrow();
        var fields=new LinkedHashMap<>(section.tag().children());
        var block=new LinkedHashMap<>(((CompoundTag)fields.get("block_states")).children());block.put("data",data);
        fields.put("block_states",new CompoundTag(block));return doc.withSection(new ChunkSectionNbt(new CompoundTag(fields)));
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void checkRecovered(ChunkNbtDocument doc,int editState){
        var section=doc.section(Y).orElseThrow();
        assert EXTENSION.equals(doc.tag().children().get("fixture:root"));
        assert EXTENSION.equals(section.tag().children().get("fixture:section"));
        for(String key:List.of("block_states","biomes","noise_biomes"))
            assert EXTENSION.equals(((CompoundTag)section.tag().children().get(key)).children().get("fixture:container"));
        var states=section.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert states.get(X,LOCAL_Y,Z)==editState;
        assert states.get(X+1,LOCAL_Y,Z)==block("minecraft:air");
        assert states.get(X+2,LOCAL_Y,Z)==block("minecraft:stone");
        var biomes=section.palette(RuntimePalette.Kind.BIOMES,REG.biomes()).orElseThrow();
        assert biomes.get(0)==biome("minecraft:plains")&&biomes.get(1)==biome("minecraft:desert");
        var noise=section.palette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes()).orElseThrow();
        assert noise.get(0)==biome("minecraft:plains")&&noise.get(1)==biome("minecraft:plains");
    }

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("stock-palette-recovery");
        var logger=Logger.getLogger(SavedWorldStart.class.getName());var records=new CopyOnWriteArrayList<String>();
        var handler=new Handler(){
            public void publish(LogRecord record){records.add(record.getMessage());}
            public void flush(){} public void close(){}
        };logger.addHandler(handler);
        try{
            var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
            SavedWorldStartTest.setUp(root);var region=root.resolve("dimensions/minecraft/overworld/region");
            var file=region.resolve(A.regionFilename());var originalA=authored(A,false);var originalB=authored(B,true);
            var originalC=structural(C,new LongArrayTag(new long[]{0}));
            var originalD=structural(D,new ListTag(4,List.of(new LongTag(0))));
            try(var anvil=AnvilRegionFile.open(region,A.regionX(),A.regionZ(),true)){
                originalA.writeTo(anvil,AnvilCompression.DEFLATE,1);originalB.writeTo(anvil,AnvilCompression.DEFLATE,1);
                originalC.writeTo(anvil,AnvilCompression.DEFLATE,1);originalD.writeTo(anvil,AnvilCompression.DEFLATE,1);
            }
            var initialRegion=Files.readAllBytes(file);byte[] saved;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                byte[] oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                for(var invalid:List.of(B,C,D))try{storage.load(invalid);throw new AssertionError("invalid packed storage accepted: "+invalid);}
                catch(IOException expected){}
                assert Arrays.equals(initialRegion,Files.readAllBytes(file));
                assert Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                checkRecovered(storage.load(A).orElseThrow().document(),block("minecraft:air"));
                assert Arrays.equals(initialRegion,Files.readAllBytes(file)):"detached stock read rewrote original palette";
                assert Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try(var level=new TicketedStockLevel(1,1,storage,at->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->33L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A); // actual ticket/Full admission
                    checkRecovered(level.full(A).orElseThrow().document(),block("minecraft:air"));
                    assert level.block(EDIT).orElseThrow()==block("minecraft:air");
                    // Admission may save real initial light for this nonempty
                    // fixture. Its recovered document still has the raw CAS
                    // receipt; the detached load above did no disk writes.
                    assert records.stream().anyMatch(s->s.contains("Recoverable errors when loading section")
                            &&s.contains("fixture:removed_block")&&s.contains("using default"));
                    assert records.stream().anyMatch(s->s.contains("fixture:removed_biome")&&s.contains("using default"));
                    assert records.stream().anyMatch(s->s.contains("fixture:removed_noise_biome")&&s.contains("using default"));
                    // This CAS sees the actual raw source, not its recovered copy.
                    owner.rescueTick(33);var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(EDIT,block("minecraft:glass"));
                    var written=ChunkNbtDocument.read(raw(region,A));checkRecovered(written,block("minecraft:glass"));
                    saved=written.bytes();StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(written));
                    assert Arrays.equals(raw(region,B),originalB.bytes())&&Arrays.equals(raw(region,C),originalC.bytes())
                            &&Arrays.equals(raw(region,D),originalD.bytes()):"malformed neighbor changed";
                }
            }
            Files.write(file,initialRegion); // simulate cold header before valid owner edit
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(raw(region,A),saved)&&Arrays.equals(raw(region,B),originalB.bytes())
                        &&Arrays.equals(raw(region,C),originalC.bytes())&&Arrays.equals(raw(region,D),originalD.bytes());
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                checkRecovered(storage.load(A).orElseThrow().document(),block("minecraft:glass"));
            }
            System.out.println("stock FULL palette recovery: entry defaults on actual ticket admission, raw source CAS, extension preservation, three structural refusals and exact cold edit replay");
        }finally{
            logger.removeHandler(handler);
            try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
}
