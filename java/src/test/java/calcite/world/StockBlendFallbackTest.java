package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Keep ordinary saved-neighbor reads coherent with changes to old-area index membership. */
public final class StockBlendFallbackTest {
    private static final ChunkPos CENTER=new ChunkPos(512,512), EDITED=new ChunkPos(527,527),
            CREATED=new ChunkPos(526,526);
    private static final ChunkPos REGION=new ChunkPos(EDITED.regionX(),EDITED.regionZ());
    private static final CompoundTag BLENDING=new CompoundTag(Map.of("min_section",new IntTag(-4),
            "max_section",new IntTag(20)));

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-stock-blend-fallback");
        try {
            SavedWorldStartTest.setUp(root);
            var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    root.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
            var ticks=ticks();
            var terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
            check(!terrain.contains(EDITED)&&!terrain.contains(CREATED),"fixture lies inside terrain plan");
            try(var world=SavedWorldStart.open(root)) {
                var storage=world.openStockChunkStorage("minecraft:overworld",settings,ticks,FreshStockLighting::project);
                var permit=new AtomicBoolean(true);
                var prior=storage.publishIfAbsent(EDITED,generated(EDITED,false,ticks),permit).orElseThrow().document();
                check(storage.neighbors(CENTER).isEmpty(),"current FULL unexpectedly selected"); // prime oldAreas
                var before=index(storage);
                check(before.containsKey(REGION)&&before.size()>1,"could not prime multiple old-area region entries");
                var unchanged=with(prior,"LastUpdate",new LongTag(123));
                storage.save(EDITED,prior,unchanged,permit);
                sameIndex(before,index(storage)); // ordinary current->current save leaves index intact

                var witness=storage.captureFreshReadSet(CENTER,permit).orElseThrow();
                var blended=with(unchanged,"blending_data",BLENDING);
                storage.save(EDITED,unchanged,blended,permit);
                check(storage.captureFreshReadSet(CENTER,permit).isEmpty(),"strict fresh guard accepted newly blended input");
                check(storage.publishFresh(witness,generated(CENTER,false,ticks)).status()==Storage.FreshStatus.STALE
                        &&storage.load(CENTER).isEmpty(),"stale witness reached storage");
                changedOne(before,index(storage)); // unrelated known-empty regions remain cached
                exactInput(storage,EDITED,blended);
                var indexed=index(storage);
                check(indexed.get(REGION).contains(EDITED),"changed region did not rediscover blending");

                var stillBlended=with(blended,"LastUpdate",new LongTag(124));
                storage.save(EDITED,blended,stillBlended,permit);
                sameIndex(indexed,index(storage)); // old->old save leaves index intact
                var cleaned=without(stillBlended,"blending_data");
                storage.save(EDITED,stillBlended,cleaned,permit);
                changedOne(indexed,index(storage));
                check(storage.neighbors(CENTER).isEmpty(),"removed classification still appeared as legacy");
                check(storage.captureFreshReadSet(CENTER,permit).isPresent(),"clean input failed fresh proof");

                var beforeCreate=index(storage);
                var created=generated(CREATED,true,ticks);
                storage.publishIfAbsent(CREATED,created,permit).orElseThrow();
                changedOne(beforeCreate,index(storage)); // absent->blended creation must invalidate too
                exactInput(storage,CREATED,created.document());
                check(storage.captureFreshReadSet(CENTER,permit).isEmpty(),"created old input not refused");
                var beforeNoop=index(storage);
                var existing=storage.publishIfAbsent(CREATED,generated(CREATED,false,ticks),permit).orElseThrow();
                check(Arrays.equals(existing.document().bytes(),created.document().bytes()),"existing winner replaced by no-op");
                sameIndex(beforeNoop,index(storage));
            }
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("Stock old-area index: exact ordinary fallback after new blending, removal and creation; unchanged classifications retain cache");
    }

    private static void exactInput(Storage storage,ChunkPos at,ChunkNbtDocument expected)throws Exception {
        var docs=storage.neighbors(CENTER);
        check(docs.size()==1&&docs.getFirst().position().equals(at)
                &&Arrays.equals(docs.getFirst().bytes(),expected.bytes()),"ordinary fallback ignored or changed newly blended neighbor");
    }

    /** Observe identity of existing immutable cached membership sets; never mutate the cache. */
    @SuppressWarnings("unchecked") private static Map<ChunkPos,Set<ChunkPos>> index(Storage storage)throws Exception {
        var f=storage.getClass().getDeclaredField("oldAreas");f.setAccessible(true);
        return new LinkedHashMap<>((Map<ChunkPos,Set<ChunkPos>>)f.get(storage));
    }

    private static void sameIndex(Map<ChunkPos,Set<ChunkPos>> before,Map<ChunkPos,Set<ChunkPos>> after) {
        check(before.keySet().equals(after.keySet()),"unchanged membership invalidated cache");
        before.forEach((k,v)->check(v==after.get(k),"unchanged membership replaced index"));
    }

    private static void changedOne(Map<ChunkPos,Set<ChunkPos>> before,Map<ChunkPos,Set<ChunkPos>> after) {
        check(!after.containsKey(REGION)&&after.size()==before.size()-1,"changed classification failed targeted invalidation");
        before.forEach((k,v)->{if(!k.equals(REGION))check(v==after.get(k),"unrelated cached region invalidated");});
    }

    private static FreshStockLighting.Generated generated(ChunkPos at,boolean blending,SavedChunkTicks ticks)throws Exception {
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:stone")));
        var doc=with(ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,blocks)),"isLightOn",new ByteTag((byte)1));
        if(blending)doc=with(doc,"blending_data",BLENDING);
        var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
        return new FreshStockLighting.Generated(new FreshStockLighting.Full(loaded.packet(),ticks.read(at,doc.tag()),doc),doc,List.of(),Map.of());
    }
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag val){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,val);return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument without(ChunkNbtDocument doc,String key){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.remove(key);return doc.withTag(new CompoundTag(fields));
    }
    private static SavedChunkTicks ticks() {
        var names=new SavedChunkTicks.Names(){
            public String name(int kind){throw new AssertionError("no ticks");}
            public int id(String name){throw new AssertionError("no ticks");}
        };
        return new SavedChunkTicks(names,names);
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
