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

/** Actual saved stock FULL beacon/vault loaded metadata; no beacon effects or vault execution. */
public final class StockBeaconVaultFieldsTest {
    private static final String DIM="minecraft:overworld";
    private static final String BEACON="minecraft:beacon",VAULT="minecraft:vault";
    private static final ChunkPos A=new ChunkPos(138,138),B=new ChunkPos(145,138);
    private static final int SY=4,Y=72;
    private static final IntTag EXTRA=new IntTag(372);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos EDIT=new BlockPos(A.x()*16+8,Y,A.z()*16+9);
    private static final List<String> BEACON_FIELDS=List.of("Levels","primary_effect","secondary_effect");
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static int block(String name){return REG.blockStates().decode(new StringTag(name));}
    private static StringTag text(String name){return new StringTag(name);}
    private static CompoundTag tags(Object... pairs){
        var fields=new LinkedHashMap<String,Tag>();
        for(int i=0;i<pairs.length;i+=2)fields.put((String)pairs[i],(Tag)pairs[i+1]);
        return new CompoundTag(fields);
    }
    private static CompoundTag beacon(Tag levels,Tag primary,Tag secondary){
        var fields=new LinkedHashMap<String,Tag>();
        if(levels!=null)fields.put("Levels",levels);
        if(primary!=null)fields.put("primary_effect",primary);
        if(secondary!=null)fields.put("secondary_effect",secondary);
        return new CompoundTag(fields);
    }
    private static final CompoundTag SHARED=tags("connected_players",EMPTY,"display_item",
            tags("id",text("minecraft:stone"),"count",new IntTag(1)));
    private static CompoundTag vault(Tag server,boolean shared){
        var fields=new LinkedHashMap<String,Tag>();
        if(server!=null)fields.put("server_data",server);
        if(shared)fields.put("shared_data",SHARED);
        return new CompoundTag(fields);
    }
    private static final CompoundTag SERVER=tags("rewarded_players",EMPTY,"state_updating_resumes_at",new LongTag(42),
            "total_ejections_needed",new IntTag(5),"fixture:server",EXTRA,"items_to_eject",EMPTY);
    private static final CompoundTag SERVER_KEPT=tags("rewarded_players",EMPTY,"state_updating_resumes_at",new LongTag(42),
            "fixture:server",EXTRA,"items_to_eject",EMPTY);
    private static final CompoundTag SERVER_NO_TRANSIENT=tags("state_updating_resumes_at",new LongTag(42),"fixture:server",EXTRA);
    private record Case(String id,int x,int z,CompoundTag original,CompoundTag result){}
    private static final List<Case> CASES=List.of(
            new Case(BEACON,1,1,beacon(new IntTag(4),text("speed"),text("minecraft:regeneration")),
                    beacon(new IntTag(0),text("minecraft:speed"),text("minecraft:regeneration"))),
            new Case(BEACON,3,1,beacon(new LongTag(-3),text("minecraft:water_breathing"),new ByteTag((byte)6)),
                    beacon(new IntTag(0),null,null)),
            new Case(BEACON,5,1,beacon(text("bad"),text(":speed"),text("strength")),
                    beacon(new IntTag(0),null,text("minecraft:strength"))),
            new Case(BEACON,7,1,beacon(null,text("haste"),text("fixture:resistance")),
                    beacon(null,text("minecraft:haste"),null)),
            new Case(BEACON,9,1,beacon(new IntTag(0),text("minecraft:jump_boost"),text("minecraft:resistance")),
                    beacon(new IntTag(0),text("minecraft:jump_boost"),text("minecraft:resistance"))),
            new Case(BEACON,11,1,beacon(null,null,null),beacon(null,null,null)),
            new Case(VAULT,1,3,vault(SERVER,true),vault(SERVER_KEPT,true)),
            new Case(VAULT,3,3,vault(tags("total_ejections_needed",new IntTag(3)),false),vault(tags(),false)),
            new Case(VAULT,5,3,vault(text("bad"),true),vault(text("bad"),true)),
            new Case(VAULT,7,3,vault(SERVER_NO_TRANSIENT,true),vault(SERVER_NO_TRANSIENT,true)),
            new Case(VAULT,9,3,vault(null,true),vault(null,true)),
            new Case(VAULT,11,3,vault(tags("fixture:server",EXTRA,"total_ejections_needed",text("bad")),true),
                    vault(tags("fixture:server",EXTRA),true)));
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static CompoundTag row(ChunkPos at,String id,int x,int z,CompoundTag metadata){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",text(id));fields.put("x",new IntTag(at.x()*16+x));fields.put("y",new IntTag(Y));
        fields.put("z",new IntTag(at.z()*16+z));fields.put("keepPacked",new ByteTag((byte)0));
        fields.put("fixture:row",EXTRA);fields.putAll(metadata.children());
        return new CompoundTag(fields);
    }
    private static CompoundTag replace(CompoundTag row,String key,Tag value){
        var fields=new LinkedHashMap<>(row.children());fields.put(key,value);return new CompoundTag(fields);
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
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var rows=new ArrayList<Tag>();
        for(var c:CASES){
            palette.set(c.x(),Y&15,c.z(),block(c.id()));
            rows.add(row(A,c.id(),c.x(),c.z(),c.original()));
        }
        palette.set(EDIT.x()&15,Y&15,EDIT.z()&15,block("minecraft:stone"));
        return body(A,palette,rows);
    }
    private static ChunkNbtDocument controls(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        palette.set(1,8,1,block("minecraft:stone"));palette.set(3,8,1,block("minecraft:stone"));
        palette.set(5,8,1,block(BEACON));palette.set(7,8,1,block(VAULT));palette.set(9,8,1,block(BEACON));
        var rows=new ArrayList<Tag>();var badBeacon=beacon(new IntTag(4),text("speed"),text("bad"));
        rows.add(row(B,BEACON,1,1,badBeacon)); // mismatched blocks
        rows.add(row(B,VAULT,3,1,vault(SERVER,true)));
        rows.add(row(B,BEACON,5,1,badBeacon)); // ambiguous duplicate
        rows.add(row(B,BEACON,5,1,beacon(new IntTag(3),text("strength"),text("bad"))));
        rows.add(replace(row(B,VAULT,7,1,vault(SERVER,true)),"keepPacked",new ByteTag((byte)1)));
        rows.add(replace(row(B,BEACON,9,1,badBeacon),"x",new LongTag(B.x()*16+9)));
        rows.add(row(B,VAULT,16,1,vault(SERVER,true))); // outside slot
        rows.add(replace(row(B,BEACON,11,1,badBeacon),"y",new IntTag(320)));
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
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert EXTRA.equals(doc.section(SY).orElseThrow().tag().children().get("fixture:section"));
        var rows=((ListTag)doc.tag().children().get("block_entities")).elements();
        assert rows.size()==CASES.size();
        var states=doc.section(SY).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        for(int i=0;i<rows.size();i++){
            var c=CASES.get(i);var actual=(CompoundTag)rows.get(i);var want=row(A,c.id(),c.x(),c.z(),c.result());
            assert actual.equals(want):actual;
            assert new ArrayList<>(actual.children().keySet()).equals(new ArrayList<>(want.children().keySet()));
            if(want.children().get("server_data") instanceof CompoundTag kept){
                var actualServer=(CompoundTag)actual.children().get("server_data");
                assert new ArrayList<>(actualServer.children().keySet()).equals(new ArrayList<>(kept.children().keySet()));
            }
            assert states.get(c.x(),Y&15,c.z())==block(c.id());
        }
        assert states.get(EDIT.x()&15,Y&15,EDIT.z()&15)==block(edit);
    }
    private static CompoundTag update(ChunkPacket packet,String id,int x,int z){
        var found=packet.blockEntities().stream().filter(b->b.kind()==REG.blockEntityType(id)&&b.x()==x&&b.z()==z&&b.y()==Y)
                .findFirst().orElseThrow();
        return (CompoundTag)found.data();
    }
    private static void verifyPackets(ChunkPacket packet){
        for(var c:CASES){
            var data=update(packet,c.id(),c.x(),c.z());
            if(c.id().equals(BEACON)){
                for(var key:BEACON_FIELDS)assert Objects.equals(data.children().get(key),c.result().children().get(key)):c;
                assert data.children().get("fixture:row").equals(EXTRA);
            }else{
                // Only the pre-existing shared-data projection is observable;
                // none of the server's persisted reward/ejection data leaves storage.
                assert data.children().keySet().equals(Set.of("shared_data"));
                assert data.children().get("shared_data").equals(c.result().children().getOrDefault("shared_data",tags()));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-beacon-vault-fields");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var original=known();var untouched=controls();write(folder,original);write(folder,untouched);
            var path=folder.resolve(A.regionFilename());byte[] before,after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var initial=Files.readAllBytes(path);var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                var preview=SavedChunkFeed.decodeStock(original,bounds);
                assert update(preview.packet(),BEACON,1,1).children().get("Levels").equals(new IntTag(4));
                assert update(preview.packet(),BEACON,1,1).children().get("primary_effect").equals(text("speed"));
                assert update(preview.packet(),VAULT,1,3).children().keySet().equals(Set.of("shared_data"));
                assert preview.originalDocument().tag().equals(original.tag());
                var loaded=storage.load(A).orElseThrow();verify(loaded.document(),"minecraft:stone");verifyPackets(loaded.packet());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
                assert Arrays.equals(initial,Files.readAllBytes(path))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                var foreignFields=new LinkedHashMap<>(original.tag().children());foreignFields.put("fixture:foreign",new IntTag(7));
                var foreign=original.withTag(new CompoundTag(foreignFields));write(folder,foreign);
                var updatedFields=new LinkedHashMap<>(loaded.document().tag().children());updatedFields.put("LastUpdate",new LongTag(1239));
                try{storage.save(A,loaded.document(),loaded.document().withTag(new CompoundTag(updatedFields)),new AtomicBoolean(true));
                    throw new AssertionError("stale normalized receipt overwrote physical bytes");}
                catch(IOException expected){assert expected.getMessage().contains("changed after loading"):expected;}
                assert Arrays.equals(foreign.bytes(),raw(folder,A))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                write(folder,original);before=Files.readAllBytes(path);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1240L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,A);
                    assert !level.blocksTicking(A)&&!level.entitiesTicking(A);
                    var admitted=level.full(A).orElseThrow();verify(admitted.document(),"minecraft:stone");verifyPackets(admitted.packet());
                    owner.rescueTick(1240);
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(EDIT,block("minecraft:glass"));
                    var committed=ChunkNbtDocument.read(raw(folder,A));verify(committed,"minecraft:glass");
                    assert committed.tag().children().get("LastUpdate").equals(new LongTag(1240));
                    after=committed.bytes();StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(committed));
                }
                assert Arrays.equals(untouched.bytes(),raw(folder,B));
            }
            Files.write(path,before);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(after,raw(folder,A))&&Arrays.equals(untouched.bytes(),raw(folder,B));
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var loaded=storage.load(A).orElseThrow();verify(loaded.document(),"minecraft:glass");verifyPackets(loaded.packet());
                assert Arrays.equals(untouched.bytes(),storage.load(B).orElseThrow().document().bytes());
            }
            System.out.println("stock beacon/vault: 12 native matched metadata cases, 8 untouched ownership controls, existing public projection, no ticking/effects/rewards; ordered raw receipt, unrelated edit + journal/cold replay");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
