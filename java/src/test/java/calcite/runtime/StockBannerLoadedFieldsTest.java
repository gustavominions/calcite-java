package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.StockItemOrnaments;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native named stock banner patterns and literal name in actual FULL and its existing projection. */
public final class StockBannerLoadedFieldsTest {
    private static final String DIM="minecraft:overworld",BANNER="minecraft:banner";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138),C=new ChunkPos(150,138);
    private static final int SY=4,Y=72;
    private static final IntTag MARKER=new IntTag(491);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final TicketedStockChunks.Generate NO_GENERATION=p->{throw new AssertionError("unexpected generation");};
    private static final BlockPos EDIT=new BlockPos(A.x()*16+1,Y,A.z()*16+9);
    private static final List<String> DYES=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
            "light_gray","cyan","purple","blue","brown","green","red","black");
    private static final List<String> PATTERNS=List.of("base","border","bricks","circle","creeper","cross","curly_border",
            "diagonal_left","diagonal_right","diagonal_up_left","diagonal_up_right","flow","flower","globe","gradient","gradient_up",
            "guster","half_horizontal","half_horizontal_bottom","half_vertical","half_vertical_right","mojang","piglin","rhombus","skull",
            "small_stripes","square_bottom_left","square_bottom_right","square_top_left","square_top_right","straight_cross",
            "stripe_bottom","stripe_center","stripe_downleft","stripe_downright","stripe_left","stripe_middle","stripe_right",
            "stripe_top","triangle_bottom","triangle_top","triangles_bottom","triangles_top");
    private static int block(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Map<String,Tag> fields(Object... pairs){
        var f=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)f.put((String)pairs[i],(Tag)pairs[i+1]);return f;
    }
    private static Tag i(int v){return new IntTag(v);}
    private static Tag b(int v){return new ByteTag((byte)v);}
    private static CompoundTag layer(String pattern,String color,boolean reverse){
        var p=new StringTag(pattern);var c=new StringTag(color);
        return new CompoundTag(reverse?fields("color",c,"pattern",p):fields("pattern",p,"color",c));
    }
    private static ListTag list(Tag... tags){return new ListTag(tags.length==0?0:10,List.of(tags));}
    private static CompoundTag wrapped(String literal){return new CompoundTag(Map.of("text",new StringTag(literal)));}
    private record Case(String block,Tag name,Tag patterns,Tag expectedName,Tag expectedPatterns){}
    private static final List<Case> CASES=cases();
    private static List<Case> cases(){
        var out=new ArrayList<Case>();int at=0;
        for(int n=0;n<32;n++){
            String kind=DYES.get(n/2)+(n%2==0?"_banner":"_wall_banner");
            Tag name=null,expectedName=null,patterns=null,expectedPatterns=null;
            if(n==1){name=wrapped("fixture banner");expectedName=new StringTag("fixture banner");patterns=list();}
            else if(n>=2&&at<PATTERNS.size()){
                var rows=new ArrayList<Tag>();var want=new ArrayList<Tag>();
                for(int k=0;k<2&&at<PATTERNS.size();k++,at++){
                    String pattern=PATTERNS.get(at),dye=DYES.get(at%DYES.size());
                    String raw=at%3==0?pattern:at%3==1?":"+pattern:"minecraft:"+pattern;
                    rows.add(layer(raw,dye,(at&1)!=0));want.add(layer("minecraft:"+pattern,dye,(at&1)!=0));
                }
                patterns=new ListTag(10,rows);expectedPatterns=new ListTag(10,want);
                if(n%3==0){name=wrapped("fixture "+n);expectedName=new StringTag("fixture "+n);}
                else if(n%3==1){name=new StringTag("fixture "+n);expectedName=name;}
            }else if(n>=2&&n%2==0){
                patterns=list(layer("minecraft:base",DYES.get(n/2),false));expectedPatterns=patterns;
            }
            out.add(new Case(kind,name,patterns,expectedName,expectedPatterns));
        }
        assert at==PATTERNS.size();return List.copyOf(out);
    }
    private static int x(int n){return 1+2*(n%8);}
    private static int z(int n){return 1+2*(n/8);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static CompoundTag row(ChunkPos at,int x,int z,Tag name,Tag patterns){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(BANNER));
        f.put("x",i(at.x()*16+x));f.put("y",i(Y));f.put("z",i(at.z()*16+z));f.put("keepPacked",b(0));
        f.put("fixture:row",MARKER);if(name!=null)f.put("CustomName",name);if(patterns!=null)f.put("patterns",patterns);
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
            var c=CASES.get(n);palette.set(x(n),8,z(n),block(c.block()));rows.add(row(at,x(n),z(n),c.name(),c.patterns()));
        }
        palette.set(1,8,9,block("stone"));return body(at,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=1;x<=15;x+=2){palette.set(x,8,1,block("white_banner"));palette.set(x,8,3,block("red_wall_banner"));}
        palette.set(1,8,1,block("stone"));
        var rows=new ArrayList<Tag>();var alias=list(layer("base","red",false));var name=wrapped("fixture");
        rows.add(row(B,1,1,name,alias));
        rows.add(row(B,3,1,name,alias));rows.add(row(B,3,1,null,null));
        rows.add(set(row(B,5,1,name,alias),"keepPacked",b(1)));
        rows.add(row(B,7,1,name,list(new CompoundTag(fields("pattern",new CompoundTag(Map.of("asset_id",new StringTag("fixture:inline"))),"color",new StringTag("red"))))));
        rows.add(row(B,9,1,name,list(layer("fixture:unknown","red",false))));
        rows.add(row(B,11,1,name,list(layer("base","not_a_dye",false))));
        rows.add(row(B,13,1,name,list(new CompoundTag(Map.of("pattern",new StringTag("base"))))));
        rows.add(row(B,15,1,name,new StringTag("not a list")));
        rows.add(row(B,1,3,name,new ListTag(10,Collections.nCopies(33,layer("base","red",false)))));
        rows.add(row(B,3,3,name,list(set(layer("base","red",false),"fixture:layer",MARKER))));
        rows.add(row(B,5,3,set(name,"color",new StringTag("red")),alias));
        rows.add(row(B,7,3,i(3),alias));
        rows.add(set(row(B,9,3,name,alias),"components",new CompoundTag(Map.of("fixture:block",MARKER))));
        rows.add(set(row(B,11,3,name,alias),"x",new LongTag(B.x()*16+11)));
        rows.add(set(row(B,13,3,name,alias),"LootTable",new StringTag("qa:container")));
        rows.add(set(row(B,15,3,name,alias),"id",new StringTag("minecraft:comparator")));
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
    private static void verify(ChunkNbtDocument doc,String edit){
        assert MARKER.equals(doc.tag().children().get("fixture:root"));
        assert MARKER.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();assert rows.size()==CASES.size();
        var palette=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        var names=new HashSet<String>();
        for(int n=0;n<CASES.size();n++){
            var c=CASES.get(n);var actual=(CompoundTag)rows.get(n);
            var want=row(A,x(n),z(n),c.expectedName(),c.expectedPatterns());assert actual.equals(want):"banner "+n+": "+actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(want.children().keySet()));
            if(c.expectedPatterns() instanceof ListTag expected){
                var actualLayers=(ListTag)actual.children().get("patterns");
                for(int k=0;k<expected.elements().size();k++){
                    var layer=(CompoundTag)actualLayers.elements().get(k);
                    assert new ArrayList<>(layer.children().keySet()).equals(new ArrayList<>(((CompoundTag)expected.elements().get(k)).children().keySet()));
                    names.add(((StringTag)layer.children().get("pattern")).value());
                }
                // Existing stock saved-item component reader used by loot copying.
                var stack=new CompoundTag(fields("id",new StringTag("minecraft:"+DYES.get(n/2)+"_banner"),"count",i(1),
                        "components",new CompoundTag(Map.of("minecraft:banner_patterns",actualLayers))));
                var read=StockItemData.fromSavedPlay(stack);
                assert read.status()==StockItemData.Read.DecodedStatus.OK&&read.stack()!=null;
                var component=read.stack().patch().stream().filter(change->change.component()==ScalarItemStacks.Component.BANNER_PATTERNS).findFirst().orElseThrow();
                assert component.value() instanceof StockItemOrnaments.Banner banner&&banner.namedLayers()&&banner.layers().size()==expected.elements().size();
            }
            assert palette.get(x(n),8,z(n))==block(c.block());
        }
        assert names.size()==PATTERNS.size()&&PATTERNS.stream().allMatch(name->names.contains("minecraft:"+name));
        assert palette.get(1,8,9)==block(edit);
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
        var tmp=Files.createTempDirectory("stock-banner-loaded-fields");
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
                try(var chunks=new TicketedStockChunks(graph,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1350L,BOUNDS,p->{},e->{})){
                    graph.addTicket(C.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
                    assert chunks.advance(C,true)&&chunks.ready(C).isEmpty();graph.removeTicket(C.pack(),Type.PREGEN,33);while(graph.update()){}chunks.reap();
                    assert Arrays.equals(stale.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                }
                var source=storage.load(C).orElseThrow().document();
                var planned=SavedPendingBlockEntity.normalizeActive(source,SavedChunkFeed.decodeStock(source,BOUNDS).world()).orElseThrow();
                write(folder,changed);
                try{storage.save(C,source,planned,new java.util.concurrent.atomic.AtomicBoolean(true));throw new AssertionError("stale banner plan saved");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(changed.bytes(),raw(folder,C))&&Arrays.equals(oldLog,Files.readAllBytes(log));
                before=Files.readAllBytes(path);var time=new AtomicLong(1350);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,time::get,BOUNDS)){
                    owner.rescueTick(1350);level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33)),
                            new TicketSavedData.Restored(B,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var active=level.full(A).orElseThrow();verify(active.document(),"stone");verifyPacket(active.packet(),active.document());
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"stone");
                    assert !loaded.packet().blockEntities().equals(active.packet().blockEntities());
                    assert loaded.packet().blockEntities().getFirst().equals(active.packet().blockEntities().getFirst());
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1350));
                    StockRegionPassTest.verifyCheckpoint(log,List.of(committed));
                    TicketedStockReadinessTest.install(level,B);assert !level.blocksTicking(B);
                    afterB=raw(folder,B);
                    assert ChunkNbtDocument.read(afterB).tag().children().get("block_entities").equals(untouched.tag().children().get("block_entities"));
                    var live=new LivePlayWorld(level,true,published->{});
                    time.set(1351);owner.rescueTick(1351);assert live.replace(EDIT,block("glass")).isPresent();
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
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->1352L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);assert !level.blocksTicking(A);
                    verifyPacket(level.full(A).orElseThrow().packet(),level.full(A).orElseThrow().document());
                }
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(log));
            }
            System.out.println("stock banner loaded fields: 32 real standing/wall types, all 43 named stock patterns, 17 preserved controls, item codec/public packet, physical withdrawal/stale/journal/cold; no interaction or drop execution");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
