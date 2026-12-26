package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native plain literal sign text/defaults in actual stock FULL and its existing client packet. */
public final class StockSignLoadedTextTest {
    private static final String DIM="minecraft:overworld",SIGN="sign",HANGING="hanging_sign";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(487);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+7);
    private static int block(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static ListTag lines(boolean wrapper,String... text){
        var rows=new ArrayList<Tag>();for(String s:text){var raw=new StringTag(s);rows.add(wrapper?new CompoundTag(Map.of("text",raw)):raw);}
        return new ListTag(text.length==0?0:wrapper?10:8,rows);
    }
    private static final ListTag WORDS=lines(false,"fixture one","fixture two","fixture three","fixture four");
    private static final ListTag WRAPPED=lines(true,"fixture one","fixture two","fixture three","fixture four");
    private static final ListTag FILTERED=lines(false,"fixture one","filtered","fixture three","fixture four");
    private static final ListTag FILTERED_WRAPPED=lines(true,"fixture one","filtered","fixture three","fixture four");
    private static final ListTag BLANK=lines(false,"","","","");
    private static CompoundTag side(Tag messages,Tag filtered,Tag color,Tag glow){
        var f=new LinkedHashMap<String,Tag>();if(messages!=null)f.put("messages",messages);
        if(filtered!=null)f.put("filtered_messages",filtered);if(color!=null)f.put("color",color);if(glow!=null)f.put("has_glowing_text",glow);
        return new CompoundTag(f);
    }
    private static CompoundTag canonical(Tag messages,Tag filtered,String color,boolean glow){
        return side(messages,filtered,new StringTag(color),b(glow?1:0));
    }
    private static final CompoundTag EMPTY=canonical(BLANK,null,"black",false);
    private record Case(String block,String id,Tag front,Tag back,Tag wax,Tag expectedFront,Tag expectedBack,Tag expectedWax){}
    private static final List<Case> CASES=List.of(
            new Case("oak_sign",SIGN,null,null,null,EMPTY,EMPTY,b(0)),
            new Case("spruce_wall_sign",SIGN,side(WORDS,null,null,null),null,new FloatTag(.5f),canonical(WORDS,null,"black",false),EMPTY,b(0)),
            new Case("birch_sign",SIGN,side(WRAPPED,null,new StringTag("red"),new FloatTag(.5f)),null,new LongTag(256),canonical(WORDS,null,"red",true),EMPTY,b(0)),
            new Case("bamboo_hanging_sign",HANGING,null,side(WORDS,FILTERED,new StringTag("blue"),b(0)),b(2),EMPTY,canonical(WORDS,FILTERED,"blue",false),b(1)),
            new Case("crimson_wall_hanging_sign",HANGING,side(WRAPPED,WORDS,null,null),null,null,canonical(WORDS,null,"black",false),EMPTY,b(0)),
            new Case("cherry_sign",SIGN,side(WORDS,null,new StringTag("green"),new DoubleTag(-.1)),null,new FloatTag(256.1f),canonical(WORDS,null,"green",true),EMPTY,b(1)),
            new Case("dark_oak_hanging_sign",HANGING,side(WORDS,null,new StringTag("white"),new LongTag(256)),null,new LongTag(257),canonical(WORDS,null,"white",true),EMPTY,b(1)),
            new Case("acacia_sign",SIGN,canonical(WORDS,FILTERED,"yellow",false),EMPTY,b(1),canonical(WORDS,FILTERED,"yellow",false),EMPTY,b(1)),
            new Case("mangrove_hanging_sign",HANGING,side(WORDS,FILTERED_WRAPPED,new StringTag("purple"),new ShortTag((short)1)),null,new DoubleTag(-.1),canonical(WORDS,FILTERED,"purple",true),EMPTY,b(1)),
            new Case("jungle_wall_sign",SIGN,null,side(BLANK,null,null,null),new ShortTag((short)0),EMPTY,EMPTY,b(0)));
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,String id,int x,int z,Tag front,Tag back,Tag wax){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+id));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        f.put("fixture:row",MARKER);if(front!=null)f.put("front_text",front);if(back!=null)f.put("back_text",back);if(wax!=null)f.put("is_waxed",wax);
        return new CompoundTag(f);
    }
    private static CompoundTag set(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",MARKER);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",b(1));f.put("fixture:root",MARKER);
        f.put("block_entities",new ListTag(10,rows));return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument known(ChunkPos at){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);palette.set(x(n),8,z(n),block(c.block()));rows.add(row(at,c.id(),x(n),z(n),c.front(),c.back(),c.wax()));
        }
        palette.set(1,8,7,block("stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,block("oak_sign"));palette.set(x,8,3,block("oak_hanging_sign"));}
        palette.set(1,8,1,block("stone"));
        var rows=new ArrayList<Tag>();var simple=side(WORDS,null,null,null);var wax=new ShortTag((short)1);
        rows.add(row(B,SIGN,1,1,simple,null,wax));
        rows.add(row(B,SIGN,3,1,simple,null,wax));rows.add(row(B,SIGN,3,1,null,null,null));
        rows.add(set(row(B,SIGN,5,1,simple,null,wax),"keepPacked",b(1)));
        rows.add(row(B,HANGING,7,1,simple,null,wax)); // mismatch
        rows.add(set(row(B,SIGN,9,1,simple,null,wax),"allow_op_features",b(0)));
        rows.add(set(row(B,SIGN,11,1,simple,null,wax),"allow_op_features",b(1)));
        var rich=new ArrayList<Tag>(WRAPPED.elements());rich.set(0,new CompoundTag(fields("text",new StringTag("literal"),"color",new StringTag("red"))));
        rows.add(row(B,SIGN,13,1,side(new ListTag(10,rich),null,null,null),null,wax));
        rows.add(row(B,SIGN,15,1,side(lines(false,"one","two","three"),null,null,null),null,wax));
        rows.add(row(B,HANGING,1,3,side(WORDS,lines(false,"one","two","three"),null,null),null,wax));
        rows.add(row(B,HANGING,3,3,side(WORDS,null,new StringTag("not_a_dye"),null),null,wax));
        rows.add(row(B,HANGING,5,3,side(WORDS,null,null,new StringTag("bad glow")),null,wax));
        rows.add(row(B,HANGING,7,3,simple,null,new StringTag("bad wax")));
        rows.add(row(B,HANGING,9,3,simple,null,new FloatTag(Float.NaN)));
        rows.add(row(B,HANGING,11,3,set(simple,"fixture:face",MARKER),null,wax));
        rows.add(set(row(B,HANGING,13,3,simple,null,wax),"x",new LongTag(B.x()*16+13)));
        rows.add(set(row(B,HANGING,15,3,simple,null,wax),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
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
    private static void sideOrder(Tag input,CompoundTag actual){
        var order=new ArrayList<String>();
        if(input instanceof CompoundTag old)for(String field:old.children().keySet())if(actual.children().containsKey(field))order.add(field);
        for(String field:List.of("messages","filtered_messages","color","has_glowing_text"))
            if(actual.children().containsKey(field)&&!order.contains(field))order.add(field);
        assert new ArrayList<>(actual.children().keySet()).equals(order):actual;
    }
    private static void verify(ChunkNbtDocument doc,String edit){
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==CASES.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);var actual=(CompoundTag)rows.get(n);
            var want=row(A,c.id(),x(n),z(n),c.expectedFront(),c.expectedBack(),c.expectedWax());assert actual.equals(want):"sign "+n+": "+actual;
            var order=new ArrayList<>(row(A,c.id(),x(n),z(n),c.front(),c.back(),c.wax()).children().keySet());
            for(String key:List.of("front_text","back_text","is_waxed"))if(!order.contains(key))order.add(key);
            assert new ArrayList<>(actual.children().keySet()).equals(order);
            sideOrder(c.front(),(CompoundTag)actual.children().get("front_text"));sideOrder(c.back(),(CompoundTag)actual.children().get("back_text"));
            assert !actual.children().containsKey("allow_op_features");
            assert palette.get(x(n),8,z(n))==block(c.block());
        }
        assert palette.get(1,8,7)==block(edit);
    }
    private static void verifyPacket(ChunkPacket packet,ChunkNbtDocument doc){
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert packet.blockEntities().size()==rows.size();
        for(int n=0;n<rows.size();n++)assert packet.blockEntities().get(n).equals(
                FreshStockLighting.project(doc.position(),(CompoundTag)rows.get(n)).orElseThrow()):"projection "+n;
    }
    private static ChunkNbtDocument foreign(ChunkNbtDocument doc){
        var f=new LinkedHashMap<>(doc.tag().children());f.put("fixture:foreign",i(7));return doc.withTag(new CompoundTag(f));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-sign-loaded-text");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(A);var untouched=controls();var stale=known(C);write(folder,original);write(folder,untouched);write(folder,stale);
            var path=folder.resolve(A.regionFilename());var log=logs.resolve("journal-1.bin");byte[] before,after,afterB;var changed=foreign(stale);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(log);
                var preview=SavedChunkFeed.decodeStock(original,BOUNDS);var loaded=storage.load(A).orElseThrow();
                assert Arrays.equals(loaded.document().bytes(),original.bytes())&&Arrays.equals(preview.originalDocument().bytes(),original.bytes());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                var proto=new LinkedHashMap<>(original.tag().children());proto.put("status",new StringTag("minecraft:spawn"));
                assert SavedPendingBlockEntity.normalizeActive(original.withTag(new CompoundTag(proto)),preview.world()).isEmpty();
                var graph=new ChunkDistanceManager();
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1340L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale sign plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1340);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1340);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"stone");verifyPacket(active.packet(),active.document());
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"stone");
                    assert !loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert loaded.packet().blockEntities().get(7).equals(active.packet().blockEntities().get(7));
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1340));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});
                    time.set(1341);owner.rescueTick(1341);assert live.replace(EDIT,block("glass")).isPresent();
                    var edited=ChunkNbtDocument.read(raw(folder,A));verify(edited,"glass");
                    after=edited.bytes();StockRegionPassTest.verifyCheckpoint(log,List.of(edited));
                }
                assert Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(afterB,raw(folder,B))&&Arrays.equals(changed.bytes(),raw(folder,C));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var preview=storage.load(A).orElseThrow();verify(preview.document(),"glass");verifyPacket(preview.packet(),preview.document());
                var oldLog=Files.readAllBytes(log);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1342L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    verifyPacket(level.full(A).orElseThrow().packet(),level.full(A).orElseThrow().document());
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock sign loaded text: 10 native plain literal cases, 17 preserved controls, ordered public projection, physical withdrawal/stale/journal/cold; no editing, rich/dynamic text or operator-feature changes");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
