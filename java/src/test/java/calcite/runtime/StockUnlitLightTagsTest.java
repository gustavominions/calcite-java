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

/** Native wrong-typed light fields on a real unlit stock FULL, never on a lit one. */
public final class StockUnlitLightTagsTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(138,138);
    private static final int SY=4;
    private static final IntTag EXTRA=new IntTag(371);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ByteArrayTag VALID_BLOCK=new ByteArrayTag(new NibbleLayer(0).toBytes());
    private static final ByteArrayTag VALID_SKY=new ByteArrayTag(new NibbleLayer(15).toBytes());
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
    private static ChunkNbtDocument body(ChunkPos at,Tag flag){return body(at,flag,-4);}
    private static ChunkNbtDocument body(ChunkPos at,Tag flag,int minSection){
        var doc=ChunkNbtDocument.createFull(at,minSection);
        var fields=new LinkedHashMap<>(doc.tag().children());
        if(flag!=null)fields.put("isLightOn",flag);
        fields.put("fixture:root",EXTRA);
        return doc.withTag(new CompoundTag(fields));
    }
    private static CompoundTag row(int y,Tag blockLight,Tag skyLight,boolean torch){
        var section=ChunkSectionNbt.create(y);
        if(torch){
            var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),block("air"));
            states.set(15,8,8,block("torch"));
            section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),states);
        }
        var fields=new LinkedHashMap<>(section.tag().children());
        fields.put("fixture:section",EXTRA);
        if(blockLight!=null)fields.put("BlockLight",blockLight);
        if(skyLight!=null)fields.put("SkyLight",skyLight);
        return new CompoundTag(fields);
    }
    private static ChunkNbtDocument withRows(ChunkNbtDocument body,List<Tag> rows){
        var fields=new LinkedHashMap<>(body.tag().children());fields.put("sections",new ListTag(10,rows));
        return body.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument authored(ChunkPos at,Tag flag){
        return withRows(body(at,flag),List.of(
                row(4,new StringTag("not light"),new IntArrayTag(new int[]{1,2}),true),
                row(5,VALID_BLOCK,new CompoundTag(Map.of("bad",new IntTag(1))),false),
                row(6,new LongArrayTag(new long[]{5}),VALID_SKY,false),
                row(-5,new ListTag(1,List.of(new ByteTag((byte)0))),null,false),
                row(20,null,new ShortTag((short)8),false)));
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static ChunkNbtDocument disk(Path folder,ChunkPos at)throws IOException{return ChunkNbtDocument.read(raw(folder,at));}
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static final List<Integer> ORIGINAL_Y=List.of(4,5,6,-5,20);
    private static void checkCommon(ChunkNbtDocument doc){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert doc.sections().stream().map(ChunkSectionNbt::y).filter(ORIGINAL_Y::contains).toList().equals(ORIGINAL_Y);
        for(int y:ORIGINAL_Y)assert EXTRA.equals(doc.section(y).orElseThrow().tag().children().get("fixture:section"));
        var blocks=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        assert blocks.get(15,8,8)==block("torch");
    }
    private static void checkDetached(ChunkNbtDocument doc){
        checkCommon(doc);assert doc.tag().children().get("isLightOn")==null;
        assert doc.sections().size()==5;
        var four=doc.section(4).orElseThrow();
        assert four.light(false).isEmpty()&&four.light(true).isEmpty();
        var five=doc.section(5).orElseThrow();
        assert five.tag().children().get("BlockLight").equals(VALID_BLOCK)&&five.light(true).isEmpty();
        var six=doc.section(6).orElseThrow();
        assert six.tag().children().get("SkyLight").equals(VALID_SKY)&&six.light(false).isEmpty();
        assert doc.section(-5).orElseThrow().light(false).isEmpty()&&doc.section(20).orElseThrow().light(true).isEmpty();
    }
    private static void checkRelit(ChunkNbtDocument doc){
        checkCommon(doc);assert new ByteTag((byte)1).equals(doc.tag().children().get("isLightOn"));
        for(var row:doc.sections())for(boolean sky:List.of(false,true))
            row.light(sky).ifPresent(layer->{assert layer.toBytes().length==NibbleLayer.BYTE_SIZE;});
        assert doc.section(SY).orElseThrow().light(false).orElseThrow().get(15,8,8)==14;
    }
    private static void noSky(Path root,Path logs)throws Exception{
        String dim="fixture:deep";
        var folder=root.resolve("dimensions/fixture/deep/region");
        var source=withRows(body(AT,null,0),List.of(row(4,new StringTag("bad"),new IntTag(8),true)));
        var badAt=new ChunkPos(145,138);
        var malformed=withRows(body(badAt,null,0),List.of(row(4,new StringTag("bad"),new ByteArrayTag(new byte[]{1}),true)));
        write(folder,source);write(folder,malformed);
        var halo=new ArrayList<ChunkPos>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var p=new ChunkPos(AT.x()+x,AT.z()+z);halo.add(p);
            if(!p.equals(AT))write(folder,body(p,new ByteTag((byte)1),0));
        }
        var path=folder.resolve(AT.regionFilename());byte[] before=Files.readAllBytes(path);
        var after=new LinkedHashMap<ChunkPos,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            var bounds=owner.realms().stream().filter(r->r.name().equals(dim)).findFirst().orElseThrow().bounds();
            assert !bounds.hasSky()&&bounds.minY()==0;
            var storage=owner.openStockChunkStorage(dim,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
            try{storage.load(badAt);throw new AssertionError("malformed no-sky sibling array hidden");}catch(IOException expected){}
            var loaded=storage.load(AT).orElseThrow().document().section(4).orElseThrow();
            assert loaded.light(false).isEmpty()&&loaded.light(true).isEmpty();
            assert Arrays.equals(before,Files.readAllBytes(path));
            try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected deep generation");},
                    new Immediate(),false,TICKS,()->1235L,bounds)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                owner.rescueTick(1235);TicketedStockReadinessTest.install(level,AT);
                var torch=new BlockPos(AT.x()*16+15,72,AT.z()*16+8);
                assert level.light(torch,false)==14&&level.light(new BlockPos(torch.x()+1,torch.y(),torch.z()),false)==13;
                var actual=disk(folder,AT);
                assert new ByteTag((byte)1).equals(actual.tag().children().get("isLightOn"));
                assert actual.section(4).orElseThrow().light(true).isEmpty();
                assert EXTRA.equals(actual.section(4).orElseThrow().tag().children().get("fixture:section"));
                assert actual.section(4).orElseThrow().light(false).orElseThrow().get(15,8,8)==14;
            }
            for(var p:halo)after.put(p,raw(folder,p));
            assert Arrays.equals(malformed.bytes(),raw(folder,badAt));
        }
        Files.write(path,before);
        try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
            for(var p:halo)assert Arrays.equals(after.get(p),raw(folder,p));
            assert Arrays.equals(malformed.bytes(),raw(folder,badAt));
        }
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-unlit-light-tags");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=authored(AT,new ByteTag((byte)0));write(folder,original);
            var halo=new ArrayList<ChunkPos>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                var p=new ChunkPos(AT.x()+x,AT.z()+z);halo.add(p);
                if(!p.equals(AT))write(folder,body(p,new ByteTag((byte)1)));
            }
            var invalid=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
            var lit=new ChunkPos(145,138);var shortBlock=new ChunkPos(146,138);var shortSky=new ChunkPos(147,138);
            invalid.put(lit,authored(lit,new ByteTag((byte)1)));
            invalid.put(shortBlock,withRows(body(shortBlock,null),List.of(row(4,new ByteArrayTag(new byte[]{1}),new StringTag("bad"),true))));
            invalid.put(shortSky,withRows(body(shortSky,null),List.of(row(4,new StringTag("bad"),new ByteArrayTag(new byte[]{1,2}),true))));
            var duplicate=new ChunkPos(148,138);var repeated=row(4,new StringTag("bad"),null,true);
            invalid.put(duplicate,withRows(body(duplicate,null),List.of(repeated,repeated)));
            var malformedY=new ChunkPos(149,138);
            var rowFields=new LinkedHashMap<>(row(4,new StringTag("bad"),null,true).children());rowFields.put("Y",new StringTag("4"));
            invalid.put(malformedY,withRows(body(malformedY,null),List.of(new CompoundTag(rowFields))));
            var outside=new ChunkPos(150,138);
            invalid.put(outside,withRows(body(outside,null),List.of(row(4,new StringTag("bad"),null,true),row(21,new StringTag("other"),null,false))));
            for(var doc:invalid.values())write(folder,doc);
            var path=folder.resolve(AT.regionFilename());byte[] before=Files.readAllBytes(path);
            var beforeHalo=new LinkedHashMap<ChunkPos,byte[]>();for(var p:halo)beforeHalo.put(p,raw(folder,p));
            var after=new LinkedHashMap<ChunkPos,byte[]>();
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                try{SavedChunkFeed.decodeStockForLighting(original,bounds);throw new AssertionError("strict unlit preview decoder widened");}
                catch(IOException expected){}
                var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                for(var pos:invalid.keySet())try{storage.load(pos);throw new AssertionError("invalid light source admitted: "+pos);}
                catch(IOException|IllegalArgumentException expected){}
                var loaded=storage.load(AT).orElseThrow();checkDetached(loaded.document());
                assert Arrays.equals(before,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                // A new lit replacement must still have correctly typed light arrays.
                var fields=new LinkedHashMap<>(original.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                try{storage.save(AT,loaded.document(),original.withTag(new CompoundTag(fields)),new AtomicBoolean(true));
                    throw new AssertionError("wrong-typed light replacement accepted");}
                catch(IOException expected){}
                assert Arrays.equals(before,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1234L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    owner.rescueTick(1234);TicketedStockReadinessTest.install(level,AT);
                    checkRelit(level.full(AT).orElseThrow().document());checkRelit(disk(folder,AT));
                    var torch=new BlockPos(AT.x()*16+15,72,AT.z()*16+8);
                    var over=new BlockPos(torch.x()+1,torch.y(),torch.z());
                    assert level.light(torch,false)==14&&level.light(over,false)==13;
                    var neighbor=new ChunkPos(AT.x()+1,AT.z());
                    assert disk(folder,neighbor).section(SY).orElseThrow().light(false).orElseThrow().get(0,8,8)==13;
                }
                for(var p:halo)if(!Arrays.equals(beforeHalo.get(p),raw(folder,p)))after.put(p,raw(folder,p));
                assert after.containsKey(AT)&&after.containsKey(new ChunkPos(AT.x()+1,AT.z()));
                for(var p:after.keySet())StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(disk(folder,p)));
                for(var entry:invalid.entrySet())assert Arrays.equals(entry.getValue().bytes(),raw(folder,entry.getKey()));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                checkRelit(storage.load(AT).orElseThrow().document());
                for(var p:halo)assert Arrays.equals(after.getOrDefault(p,beforeHalo.get(p)),raw(folder,p)):p;
                for(var entry:invalid.entrySet())assert Arrays.equals(entry.getValue().bytes(),raw(folder,entry.getKey()));
            }
            noSky(root,logs);
            System.out.println("stock unlit wrong-type light: 6 native absent fields incl halos, valid arrays preserved detached; 7 strict refusals, actual 14/13 halo relight in both sky/no-sky worlds, "+after.size()+" Overworld journaled physical slots and both cold replays");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
