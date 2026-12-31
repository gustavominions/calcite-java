package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Original native saved jigsaw metadata on the matching current stock FULL palette. */
public final class StockJigsawLoadedFieldsTest {
    private static final String DIM="minecraft:overworld",ID="minecraft:jigsaw";
    private static final ChunkPos A=new ChunkPos(-19,138),B=new ChunkPos(-11,138);
    private static final int SY=4,Y=72;
    private static final IntTag EXTRA=new IntTag(373);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos EDIT=new BlockPos(A.x()*16+15,Y,A.z()*16+15);
    private static final List<String> KEYS=List.of("name","target","pool","final_state","joint","placement_priority","selection_priority","components");
    private static int state(String name){return REG.blockStates().decode(new StringTag(name));}
    private static StringTag text(String name){return new StringTag(name);}
    private static CompoundTag parse(String snbt){
        var got=CommandSnbtPrefix.read(snbt,0).orElseThrow();
        assert got.translation()==null&&got.end()==snbt.length():snbt;
        return (CompoundTag)got.value();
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
    private record Case(int state,int kind,int x,int z,CompoundTag input,CompoundTag saved){}
    private static List<Case> cases()throws IOException{
        var out=new ArrayList<Case>();var orientations=new HashSet<Integer>();
        try(var input=StockJigsawLoadedFieldsTest.class.getResourceAsStream("stock-jigsaw-fields-native.tsv");
            var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(input),StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;){
                if(line.isBlank())continue;
                var cols=line.split("\\|",4);assert cols.length==4:line;
                int n=out.size(),state=Integer.parseInt(cols[0]),kind=Integer.parseInt(cols[1]);
                assert REG.commandText(state).startsWith("minecraft:jigsaw[orientation="):state;
                orientations.add(state);
                var saved=parse(cols[3]);assert saved.children().keySet().equals(Set.copyOf(KEYS)):saved;
                out.add(new Case(state,kind,n%12,n/12,parse(cols[2]),saved));
            }
        }
        assert out.size()==60&&orientations.size()==12;
        assert out.stream().filter(c->c.kind()==0&&c.saved().children().get("joint").equals(text("rollable"))).count()==8;
        assert out.stream().filter(c->c.kind()==0&&c.saved().children().get("joint").equals(text("aligned"))).count()==4;
        return List.copyOf(out);
    }
    private static CompoundTag row(ChunkPos at,int x,int z,CompoundTag source){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",text(ID));fields.put("x",new IntTag(at.x()*16+x));fields.put("y",new IntTag(Y));
        fields.put("z",new IntTag(at.z()*16+z));fields.put("keepPacked",new ByteTag((byte)0));
        fields.putAll(source.children());return new CompoundTag(fields);
    }
    private static CompoundTag replace(CompoundTag row,String key,Tag value){
        var fields=new LinkedHashMap<>(row.children());fields.put(key,value);return new CompoundTag(fields);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette palette,List<Tag> rows){
        var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette);
        var tags=new LinkedHashMap<>(section.tag().children());tags.put("fixture:section",EXTRA);
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(new ChunkSectionNbt(new CompoundTag(tags)));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("fixture:root",EXTRA);
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(10,rows));
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument known(List<Case> cases){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);var rows=new ArrayList<Tag>();
        for(var c:cases){palette.set(c.x(),Y&15,c.z(),c.state());rows.add(row(A,c.x(),c.z(),c.input()));}
        palette.set(EDIT.x()&15,Y&15,EDIT.z()&15,state("minecraft:stone"));
        // An actual jigsaw block with no saved row must not acquire one.
        palette.set(14,Y&15,13,cases.getFirst().state());
        return body(A,palette,rows);
    }
    private static ChunkNbtDocument controls(int jigsaw){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();int n=0;
        for(String data:List.of("{'fixture:opaque':7}","{components:{'fixture:unknown':4}}",
                "{pool:'fixture:pool'}","{final_state:'fixture:block'}","{joint:'unknown'}",
                "{placement_priority:'bad'}","{name:4}","{final_state:'minecraft:missing_block'}","{name:'INVALID'}")){
            palette.set(n,Y&15,1,jigsaw);rows.add(row(B,n++,1,parse(data)));
        }
        palette.set(n,Y&15,1,state("minecraft:stone"));rows.add(row(B,n++,1,parse("{}")));
        palette.set(n,Y&15,1,jigsaw);rows.add(row(B,n,1,parse("{}")));rows.add(row(B,n++,1,parse("{joint:'aligned'}")));
        palette.set(n,Y&15,1,jigsaw);rows.add(replace(row(B,n++,1,parse("{}")),"keepPacked",new ByteTag((byte)1)));
        palette.set(n,Y&15,1,jigsaw);rows.add(replace(row(B,n++,1,parse("{}")),"x",new LongTag(B.x()*16+n-1)));
        assert rows.size()==14;
        return body(B,palette,rows);
    }
    private static List<Tag> rows(ChunkNbtDocument doc){return ((ListTag)doc.tag().children().get("block_entities")).elements();}
    private static CompoundTag result(Case c){
        var prior=row(A,c.x(),c.z(),c.input());var fields=new LinkedHashMap<>(prior.children());
        for(String key:KEYS)fields.put(key,c.saved().children().get(key));
        return new CompoundTag(fields);
    }
    private static void verify(ChunkNbtDocument doc,List<Case> cases,String edit){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert EXTRA.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=rows(doc);assert rows.size()==cases.size();
        var states=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int i=0;i<cases.size();i++){
            var c=cases.get(i);var expected=result(c);var actual=(CompoundTag)rows.get(i);
            assert actual.equals(expected):i+" actual="+actual+" expected="+expected;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(expected.children().keySet())):i;
            assert states.get(c.x(),Y&15,c.z())==c.state();
        }
        assert states.get(14,Y&15,13)==cases.getFirst().state();
        assert states.get(EDIT.x()&15,Y&15,EDIT.z()&15)==state(edit);
    }
    private static CompoundTag update(ChunkPacket packet,Case c){
        var info=packet.blockEntities().stream().filter(b->b.kind()==REG.blockEntityType(ID)&&b.x()==c.x()&&b.z()==c.z()&&b.y()==Y)
                .findFirst().orElseThrow();return (CompoundTag)info.data();
    }
    private static void verifyPacket(ChunkPacket p,List<Case> cases){
        assert p.blockEntities().size()==cases.size();
        for(var c:cases){
            var data=update(p,c);
            var expected=new HashMap<>(c.saved().children());expected.remove("components");
            assert data.children().equals(expected):c+" update="+data;
        }
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    public static void main(String[] args)throws Exception{
        var cases=cases();var tmp=Files.createTempDirectory("stock-jigsaw-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known(cases);var untouched=controls(cases.getFirst().state());write(folder,original);write(folder,untouched);
            var path=folder.resolve(A.regionFilename());byte[] before,after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var log=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var preview=SavedChunkFeed.decodeStock(original,bounds);
                assert preview.originalDocument().tag().equals(original.tag());
                var unnormalized=update(preview.packet(),cases.getFirst());assert unnormalized==null||unnormalized.children().isEmpty();
                var loaded=storage.load(A).orElseThrow();verify(loaded.document(),cases,"minecraft:stone");verifyPacket(loaded.packet(),cases);
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(log,Files.readAllBytes(logs.resolve("journal-1.bin")));
                // The normalized read receipt still checks the exact original physical before-image.
                var foreign=new LinkedHashMap<>(original.tag().children());foreign.put("fixture:foreign",new IntTag(7));
                var different=original.withTag(new CompoundTag(foreign));write(folder,different);
                var changed=new LinkedHashMap<>(loaded.document().tag().children());changed.put("LastUpdate",new LongTag(1229));
                try{storage.save(A,loaded.document(),loaded.document().withTag(new CompoundTag(changed)),new AtomicBoolean(true));
                    throw new AssertionError("stale receipt overwrote physical data");}
                catch(IOException e){assert e.getMessage().contains("changed after loading"):e;}
                assert Arrays.equals(different.bytes(),raw(folder,A));
                assert Arrays.equals(log,Files.readAllBytes(logs.resolve("journal-1.bin")));
                write(folder,original);before=Files.readAllBytes(path);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1230L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);
                    var admitted=level.full(A).orElseThrow();verify(admitted.document(),cases,"minecraft:stone");verifyPacket(admitted.packet(),cases);
                    owner.rescueTick(1230);
                    // An unrelated ordinary stone edit checkpoints the held body. No jigsaw action.
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(EDIT,state("minecraft:glass"));
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,cases,"minecraft:glass");
                    after=committed.bytes();StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committed));
                }
                assert Arrays.equals(untouched.bytes(),raw(folder,B));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(untouched.bytes(),raw(folder,B));
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var cold=storage.load(A).orElseThrow();verify(cold.document(),cases,"minecraft:glass");verifyPacket(cold.packet(),cases);
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
            }
            System.out.println("60 actual native saved jigsaw field bodies across all 12 orientations; 14 opaque/ownership refusals; exact held FULL/packet, stale raw receipt and physical journal/cold replay; no jigsaw action");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
