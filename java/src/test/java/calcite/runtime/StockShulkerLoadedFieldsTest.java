package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native plain active shulker Items normalization and ordinary empty-menu save omission. */
public final class StockShulkerLoadedFieldsTest {
    private static final String DIM="minecraft:overworld",SHULKER="minecraft:shulker_box";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag EXTRA=new IntTag(374);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static final BlockPos CHEST=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static CompoundTag stack(Tag slot,String id,Tag count){
        var fields=new LinkedHashMap<String,Tag>();if(slot!=null)fields.put("Slot",slot);
        if(count!=null)fields.put("count",count);fields.put("id",new StringTag(id));return new CompoundTag(fields);
    }
    private static CompoundTag canonical(int slot,String id,int count){return stack(new ByteTag((byte)slot),"minecraft:"+id,new IntTag(count));}
    private static ListTag items(CompoundTag...stacks){return new ListTag(stacks.length==0?0:10,List.of(stacks));}
    private static final ListTag ALIASES=items(stack(new LongTag(26),"stone",new IntTag(2)),
            stack(new FloatTag(1.9f),"dirt",new IntTag(1)),stack(new ByteTag((byte)1),"glass",new IntTag(3)),
            stack(null,"apple",null),stack(new ByteTag((byte)27),"stick",new IntTag(7)),stack(new ByteTag((byte)-1),"torch",null));
    private static final ListTag ALIASES_NATIVE=items(canonical(0,"apple",1),canonical(1,"glass",3),canonical(26,"stone",2));
    private static final ListTag SINGLE=items(canonical(2,"stone",1));
    private record Case(String block,int x,int z,Tag input,Tag expected){}
    private static final List<Case> CASES=cases();
    private static List<Case> cases(){
        var result=new ArrayList<Case>();
        var colors=List.of("","white_","orange_","magenta_","light_blue_","yellow_","lime_","pink_","gray_",
                "light_gray_","cyan_","purple_","blue_","brown_","green_","red_","black_");
        for(int i=0;i<colors.size();i++){
            Tag input,expected;
            switch(i){
                case 0 -> {input=ALIASES;expected=ALIASES_NATIVE;}
                case 1 -> {input=EMPTY;expected=null;}
                case 2 -> {input=null;expected=null;}
                case 3 -> {input=items(stack(new ByteTag((byte)27),"stone",null));expected=null;}
                case 4 -> {input=SINGLE;expected=SINGLE;}
                case 5 -> {input=items(stack(new ByteTag((byte)-1),"stone",null));expected=null;}
                default -> {
                    input=i%2==0?items(stack(new LongTag(2),"stone",new IntTag(1))):EMPTY;
                    expected=i%2==0?SINGLE:null;
                }
            }
            result.add(new Case("minecraft:"+colors.get(i)+"shulker_box",1+2*(i%8),1+2*(i/8),input,expected));
        }
        return List.copyOf(result);
    }
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static CompoundTag row(ChunkPos at,String id,int x,int z,Tag items){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag(id));
        fields.put("x",new IntTag(at.x()*16+x));fields.put("y",new IntTag(Y));fields.put("z",new IntTag(at.z()*16+z));
        fields.put("keepPacked",new ByteTag((byte)0));fields.put("fixture:row",EXTRA);
        if(items!=null)fields.put("Items",items);
        return new CompoundTag(fields);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var fields=new LinkedHashMap<>(row.children());fields.put(key,value);return new CompoundTag(fields);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",EXTRA);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture:root",EXTRA);
        fields.put("block_entities",new ListTag(10,rows));return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();for(var c:CASES){
            palette.set(c.x(),8,c.z(),block(c.block()));rows.add(row(at,SHULKER,c.x(),c.z(),c.input()));
        }
        palette.set(1,8,7,block("minecraft:chest"));rows.add(row(at,"minecraft:chest",1,7,items(canonical(0,"stone",1))));
        return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=13;x+=2){palette.set(x,8,1,block("minecraft:red_shulker_box"));palette.set(x,8,3,block("minecraft:blue_shulker_box"));}
        palette.set(1,8,1,block("minecraft:stone"));palette.set(11,8,3,block("minecraft:hopper"));
        var rows=new ArrayList<Tag>();
        rows.add(row(B,SHULKER,1,1,ALIASES)); // wrong block
        rows.add(row(B,SHULKER,3,1,ALIASES));rows.add(row(B,SHULKER,3,1,EMPTY)); // duplicate positions
        rows.add(set(row(B,SHULKER,5,1,ALIASES),"keepPacked",new ByteTag((byte)1)));
        rows.add(set(row(B,SHULKER,7,1,ALIASES),"LootTable",new StringTag("qa:storage")));
        rows.add(set(row(B,SHULKER,9,1,ALIASES),"lock",new CompoundTag(Map.of("items",new StringTag("minecraft:stone")))));
        rows.add(row(B,SHULKER,11,1,items(stack(new ByteTag((byte)1),"fixture:unknown",new IntTag(2)))));
        rows.add(row(B,SHULKER,13,1,new StringTag("invalid Items")));
        rows.add(row(B,SHULKER,1,3,items(set(canonical(1,"stone",2),"components",new CompoundTag(Map.of("fixture:item",EXTRA))))));
        rows.add(set(row(B,SHULKER,3,3,ALIASES),"x",new LongTag(B.x()*16+3)));
        rows.add(set(row(B,SHULKER,5,3,ALIASES),"CustomName",new StringTag("unsupported")));
        rows.add(set(row(B,SHULKER,7,3,ALIASES),"components",new CompoundTag(Map.of("fixture:block",EXTRA))));
        rows.add(row(B,SHULKER,11,3,ALIASES)); // wrong actual hopper owner
        return body(B,palette,rows);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static BlockPos pos(Case c){return new BlockPos(A.x()*16+c.x(),Y,A.z()*16+c.z());}
    private static void verify(ChunkNbtDocument doc,boolean ordinaryEmpty,boolean commandEmpty,boolean chestEmpty){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert EXTRA.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert rows.size()==CASES.size()+1;
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int i=0;i<CASES.size();i++){
            var c=CASES.get(i);var actual=(CompoundTag)rows.get(i);
            var expected=i==0&&ordinaryEmpty||i==4&&commandEmpty?null:c.expected();
            var want=row(A,SHULKER,c.x(),c.z(),expected);
            assert actual.equals(want):actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(want.children().keySet()));
            assert palette.get(c.x(),8,c.z())==block(c.block());
        }
        var chest=(CompoundTag)rows.getLast();
        assert chest.equals(row(A,"minecraft:chest",1,7,chestEmpty?EMPTY:items(canonical(0,"stone",1))));
    }
    private static void add(ChunkDistanceManager graph,ChunkPos p){
        graph.addTicket(p.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
    }
    private static void withdraw(ChunkDistanceManager graph,ChunkPos p){
        graph.removeTicket(p.pack(),Type.PREGEN,33);while(graph.update()){}
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("fixture:foreign",new IntTag(7));return doc.withTag(new CompoundTag(fields));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-shulker-loaded-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);write(folder,original);write(folder,untouched);write(folder,stale);
            var path=folder.resolve(A.regionFilename());byte[] before,after,afterB;var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);
                var loaded=storage.load(A).orElseThrow();
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                var proto=new LinkedHashMap<>(original.tag().children());proto.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.normalizeActive(original.withTag(new CompoundTag(proto)),preview.world()).isEmpty();
                assert !SavedPendingBlockEntity.waiting(untouched);
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1260L,BOUNDS,p->{},e->{})){
                    add(graph,C);assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();
                    withdraw(graph,C);chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale shulker plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                before=Files.readAllBytes(path);
                var time=new AtomicLong(1260);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1260);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),false,false,false);
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,false,false,false);
                    assert loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);var controlBody=ChunkNbtDocument.read(afterB);
                    assert controlBody.tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});
                    // Ordinary existing menu save (no lid open/tick, no new user rights).
                    var first=pos(CASES.getFirst());
                    var menu=new StockStorageMenu(live,List.of(first),StockStorageMenu.Kind.SHULKER,null);
                    assert menu.slot(0)!=null&&menu.slot(1)!=null&&menu.slot(26)!=null;
                    menu.set(0,null);menu.set(1,null);menu.set(26,null);time.set(1261);owner.rescueTick(1261);menu.save();
                    var empty=ChunkNbtDocument.read(raw(folder,A));verify(empty,true,false,false);
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(empty));
                    // The already supported command path still omits the empty field.
                    var command=new StockStorageMenu(live,List.of(pos(CASES.get(4))),StockStorageMenu.Kind.SHULKER,null,true);
                    assert command.admitsCommandItems()&&command.slot(2)!=null;
                    time.set(1262);owner.rescueTick(1262);assert command.writeCommandItem(2,null);
                    var commandSaved=ChunkNbtDocument.read(raw(folder,A));verify(commandSaved,true,true,false);
                    StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(commandSaved));
                    // No shulker omission on an unrelated / wrong actual container.
                    var mismatch=new StockStorageMenu(live,List.of(CHEST),StockStorageMenu.Kind.SHULKER,null);
                    mismatch.set(0,null);
                    try{mismatch.save();throw new AssertionError("wrong shulker owner saved");}catch(ProtocolException expected){}
                    assert Arrays.equals(commandSaved.bytes(),raw(folder,A));
                    var chest=new StockStorageMenu(live,List.of(CHEST),StockStorageMenu.Kind.CHEST,null);
                    assert chest.slot(0)!=null;chest.set(0,null);time.set(1263);owner.rescueTick(1263);chest.save();
                    var finalBody=ChunkNbtDocument.read(raw(folder,A));verify(finalBody,true,true,true);
                    after=finalBody.bytes();StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(finalBody));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                verify(storage.load(A).orElseThrow().document(),true,true,true);
                var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1264L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
            }
            System.out.println("stock shulker loaded fields: 17 stock colors/types, 13 untouched controls, native absent empty Items, actual FULL and ordinary/command menu save, mismatched owner refused, chest retains empty list; withdrawal/stale/cold journal exact");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
