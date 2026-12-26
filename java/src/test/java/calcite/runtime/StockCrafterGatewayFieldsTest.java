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

/** CAL-747: actual stock saved FULL crafter/gateway fields before projection and durable save. */
public final class StockCrafterGatewayFieldsTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138);
    private static final int SY=4,Y=72;
    private static final IntTag EXTRA=new IntTag(371);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final String CRAFTER="minecraft:crafter",GATEWAY="minecraft:end_gateway";
    private static final BlockPos EDIT=new BlockPos(A.x()*16+8,Y,A.z()*16+9);
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private record Case(String id,int x,int z,String key,Tag original,Tag result,Tag items){}
    private static IntArrayTag ints(int...n){return new IntArrayTag(n);}
    private static CompoundTag item(Tag slot,String id){
        var fields=new LinkedHashMap<String,Tag>();if(slot!=null)fields.put("Slot",slot);
        fields.put("id",new StringTag(id));fields.put("count",new IntTag(1));return new CompoundTag(fields);
    }
    private static final ListTag ITEMS=new ListTag(10,List.of(item(new ByteTag((byte)1),"minecraft:stone"),
            item(new IntTag(258),"minecraft:glass"),item(new FloatTag(3.9f),"minecraft:dirt"),
            item(null,"minecraft:stone"),item(new StringTag("bad"),"minecraft:dirt")));
    private static final ListTag WRONG_DISABLED=new ListTag(3,List.of(new IntTag(2),new IntTag(1),new IntTag(1)));
    private static final List<Case> CASES=List.of(
            new Case(CRAFTER,1,1,"disabled_slots",ints(8,1,1,-1,0,2,3,4,7,9),ints(4,7,8),ITEMS),
            new Case(CRAFTER,3,1,"disabled_slots",ints(8,2,2,-1,9,0),ints(0,2,8),null),
            new Case(CRAFTER,5,1,"disabled_slots",WRONG_DISABLED,WRONG_DISABLED,null),
            new Case(CRAFTER,7,1,"disabled_slots",null,null,new ListTag(0,List.of())),
            new Case(GATEWAY,1,3,"exit_portal",new LongArrayTag(new long[]{4324967295L,-20000000L,-30000000L,12L}),
                    ints(29999999,-20000000,-30000000),null),
            new Case(GATEWAY,3,3,"exit_portal",ints(30000000,0,0),null,null),
            new Case(GATEWAY,5,3,"exit_portal",new ListTag(6,List.of(new DoubleTag(-0.9),new DoubleTag(9.8),new DoubleTag(10.5))),ints(0,9,10),null),
            new Case(GATEWAY,7,3,"exit_portal",new StringTag("bad"),null,null),
            new Case(GATEWAY,9,3,"exit_portal",ints(0,20000000,0),null,null),
            new Case(GATEWAY,11,3,"exit_portal",ints(1,2),null,null),
            new Case(GATEWAY,13,3,"exit_portal",ints(3,4,5),ints(3,4,5),null),
            new Case(GATEWAY,15,3,"exit_portal",null,null,null),
            new Case("minecraft:chest",1,5,"Items",new ListTag(0,List.of()),new ListTag(0,List.of()),null));
    private static CompoundTag row(ChunkPos at,String id,int x,int z,String key,Tag value,Tag items){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag(id));fields.put("x",new IntTag(at.x()*16+x));fields.put("y",new IntTag(Y));
        fields.put("z",new IntTag(at.z()*16+z));fields.put("keepPacked",new ByteTag((byte)0));
        fields.put("fixture:row",EXTRA);
        if(id.equals(GATEWAY)){fields.put("Age",new LongTag(12));fields.put("exact_teleport",new ByteTag((byte)0));}
        if(items!=null)fields.put("Items",items);
        if(value!=null)fields.put(key,value);
        return new CompoundTag(fields);
    }
    private static CompoundTag replace(CompoundTag row,String key,Tag value){
        var fields=new LinkedHashMap<>(row.children());
        if(value==null)fields.remove(key);else fields.put(key,value);
        return new CompoundTag(fields);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",EXTRA);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture:root",EXTRA);
        fields.put("block_entities",new ListTag(10,rows));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument known(){
        var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();
        for(var c:CASES){
            states.set(c.x(),Y&15,c.z(),block(c.id()));
            rows.add(row(A,c.id(),c.x(),c.z(),c.key(),c.original(),c.items()));
        }
        states.set(EDIT.x()&15,Y&15,EDIT.z()&15,block("minecraft:stone"));
        return body(A,states,rows);
    }
    private static ChunkNbtDocument controls(){
        var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        states.set(1,8,1,block("minecraft:stone"));states.set(3,8,1,block("minecraft:stone"));
        states.set(5,8,1,block(CRAFTER));states.set(7,8,1,block(GATEWAY));states.set(9,8,1,block(CRAFTER));
        var rows=new ArrayList<Tag>();
        rows.add(row(B,CRAFTER,1,1,"disabled_slots",ints(5,1,1),null)); // mismatched actual block
        rows.add(row(B,GATEWAY,3,1,"exit_portal",new StringTag("bad"),null));
        rows.add(row(B,CRAFTER,5,1,"disabled_slots",ints(5,1,1),null)); // ambiguous duplicate
        rows.add(row(B,CRAFTER,5,1,"disabled_slots",ints(7,2,2),null));
        rows.add(replace(row(B,GATEWAY,7,1,"exit_portal",new StringTag("bad"),null),"keepPacked",new ByteTag((byte)1)));
        rows.add(replace(row(B,CRAFTER,9,1,"disabled_slots",ints(3,2,2),null),"x",new LongTag(B.x()*16+9)));
        rows.add(row(B,GATEWAY,16,1,"exit_portal",new StringTag("bad"),null)); // outside slot
        rows.add(replace(row(B,GATEWAY,11,1,"exit_portal",new StringTag("bad"),null),"y",new IntTag(320)));
        return body(B,states,rows);
    }
    private static List<Tag> expected(ChunkNbtDocument original){
        var rows=new ArrayList<>(((ListTag)original.tag().children().get("block_entities")).elements());
        for(int i=0;i<rows.size();i++){
            var c=CASES.get(i);rows.set(i,replace((CompoundTag)rows.get(i),c.key(),c.result()));
        }
        return List.copyOf(rows);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void verify(ChunkNbtDocument doc,List<Tag> expected,String edit){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert EXTRA.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert rows.equals(expected):rows;
        for(int i=0;i<rows.size();i++){
            var row=(CompoundTag)rows.get(i);var want=(CompoundTag)expected.get(i);
            assert new ArrayList<>(row.children().keySet()).equals(new ArrayList<>(want.children().keySet()));
        }
        var states=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(var c:CASES)assert states.get(c.x(),Y&15,c.z())==block(c.id());
        assert states.get(EDIT.x()&15,Y&15,EDIT.z()&15)==block(edit);
    }
    private static Tag exit(ChunkPacket p,int x,int z){
        var row=p.blockEntities().stream().filter(b->b.kind()==REG.blockEntityType(GATEWAY)&&b.x()==x&&b.z()==z&&b.y()==Y)
                .findFirst().orElseThrow();
        return row.data() instanceof CompoundTag data?data.children().get("exit_portal"):null;
    }
    private static void verifyPacket(ChunkPacket p){
        for(var c:CASES)if(c.id().equals(GATEWAY))
            assert Objects.equals(exit(p,c.x(),c.z()),c.result()):c;
        for(var row:p.blockEntities())if(row.kind()==REG.blockEntityType(CRAFTER))assert row.data()==null;
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-crafter-gateway-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known();var untouched=controls();write(folder,original);write(folder,untouched);
            var expected=expected(original);var path=folder.resolve(A.regionFilename());byte[] before,after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var preview=SavedChunkFeed.decodeStock(original,bounds);
                assert exit(preview.packet(),1,3) instanceof LongArrayTag;
                assert exit(preview.packet(),7,3) instanceof StringTag;
                assert preview.originalDocument().tag().equals(original.tag()); // strict preview remains unchanged
                var loaded=storage.load(A).orElseThrow();verify(loaded.document(),expected,"minecraft:stone");verifyPacket(loaded.packet());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                // The normalized receipt is still compared to the actual old bytes.
                var foreignFields=new LinkedHashMap<>(original.tag().children());foreignFields.put("fixture:foreign",new IntTag(7));
                var foreign=original.withTag(new CompoundTag(foreignFields));write(folder,foreign);
                var updatedFields=new LinkedHashMap<>(loaded.document().tag().children());updatedFields.put("LastUpdate",new LongTag(1229));
                try{storage.save(A,loaded.document(),loaded.document().withTag(new CompoundTag(updatedFields)),new AtomicBoolean(true));
                    throw new AssertionError("stale normalized receipt overwrote physical data");}
                catch(IOException expectedFailure){assert expectedFailure.getMessage().contains("changed after loading"):expectedFailure;}
                assert Arrays.equals(foreign.bytes(),raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                write(folder,original);before=Files.readAllBytes(path);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1230L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);
                    var admitted=level.full(A).orElseThrow();verify(admitted.document(),expected,"minecraft:stone");verifyPacket(admitted.packet());
                    owner.rescueTick(1230);
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(EDIT,block("minecraft:glass"));
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,expected,"minecraft:glass");
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1230));
                    after=committed.bytes();StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committed));
                }
                assert Arrays.equals(untouched.bytes(),raw(folder,B));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(untouched.bytes(),raw(folder,B));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var loaded=storage.load(A).orElseThrow();verify(loaded.document(),expected,"minecraft:glass");verifyPacket(loaded.packet());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
            }
            System.out.println("stock CAL-747 crafter/gateway: 12 actual native field cases, 8 untouched ownership controls, exact detached gateway projection; stale raw CAS, ordinary physical edit + journal/cold replay; no activation/teleport");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
