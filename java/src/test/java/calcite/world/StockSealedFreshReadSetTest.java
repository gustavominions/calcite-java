package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Optional sealed receipt publication on real stock terrain/sidecar storage, not live scheduling. */
public final class StockSealedFreshReadSetTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=ticks();

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-sealed-readset");
        try {
            actual(root);
            uncertain(root.resolve("fenced"));
            highRevisionLedger();
            eviction();
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("Sealed fresh storage: both own sibling orders, strict unchanged, foreign region and edit, existing/no-op, cancellation, sidecar fence, lease, high revisions and eviction");
    }

    private static void actual(Path root)throws Exception {
        SavedWorldStartTest.setUp(root);
        var settings=settings(root);
        var realm=root.resolve("dimensions/minecraft/overworld");
        var region=realm.resolve("region");
        Storage.SealedFreshReadSet retired;
        Storage.FreshLane retiredLane;
        try(var world=SavedWorldStart.open(root)) {
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            check(storage.captureSealedFreshReadSets(List.of(lane(70,70)),1).isEmpty(),"single physical reservation accepted as sealed group");
            for(int i=0;i<2;i++) {
                var a=lane(-33+i*96,31);var b=lane(-32+i*96,31);
                var lanes=List.of(a,b);
                check(storage.captureSealedFreshReadSets(lanes,1).isEmpty(),"insufficient active slots accepted");
                check(storage.captureSealedFreshReadSets(lanes,3).isEmpty(),"reservation count not bound to lanes");
                var initial=disk(region);
                var strict=storage.captureFreshReadSets(lanes).orElseThrow();
                var group=seal(storage,lanes);
                check(disk(region).equals(initial),"group capture wrote terrain");
                var first=i==0?a:b;var second=i==0?b:a;
                // Equal-looking record with the same permit is NOT the captured lane object.
                var duplicate=new Storage.FreshLane(first.position(),first.permitted());
                check(storage.publishSealedFresh(group,duplicate,generated(first.position(),1)).status()==Storage.FreshStatus.STALE,
                        "lookalike lane got the group's receipt");
                var firstBody=generated(first.position(),100);
                ready(storage.publishSealedFresh(group,first,firstBody),firstBody);
                var afterFirst=disk(region);
                int index=second==a?0:1;
                check(storage.publishFresh(strict.get(index),generated(second.position(),2)).status()==Storage.FreshStatus.STALE,
                        "strict non-sealed sibling unexpectedly accepted");
                check(afterFirst.equals(disk(region))&&storage.load(second.position()).isEmpty(),"strict stale attempt wrote terrain");
                // Ordinary no-op on the already created first member must not record a new
                // revision, count as a receipt, or replace the saved body.
                var winner=storage.publishIfAbsent(first.position(),generated(first.position(),999),first.permitted()).orElseThrow();
                check(Arrays.equals(winner.document().bytes(),firstBody.document().bytes())&&afterFirst.equals(disk(region)),
                        "existing no-op modified save");
                check(storage.publishSealedFresh(group,first,firstBody).status()==Storage.FreshStatus.STALE,"receipt used twice");
                var secondBody=generated(second.position(),101);
                ready(storage.publishSealedFresh(group,second,secondBody),secondBody);
                check(storage.neighbors(second.position()).stream().anyMatch(d->d.position().equals(first.position())),
                        "ordinary later read missed committed sibling");
            }

            // A-only and B-only region versions are not collapsed to a refreshed
            // global observation. A legal own write may not hide a foreign B-region write.
            var a=lane(2575,2575);var b=lane(2579,2575);
            var other=seal(storage,List.of(a,b));
            var foreign=new ChunkPos(2594,2575);
            storage.publishIfAbsent(foreign,generated(foreign,1),new AtomicBoolean(true)).orElseThrow();
            var first=generated(a.position(),100);
            ready(storage.publishSealedFresh(other,a,first),first);
            var afterForeign=disk(region);
            check(storage.publishSealedFresh(other,b,generated(b.position(),101)).status()==Storage.FreshStatus.STALE,
                    "own creation laundered unrelated B-only mutation");
            check(afterForeign.equals(disk(region))&&storage.load(b.position()).isEmpty(),"stale B reached storage");

            a=lane(2816,2816);b=lane(2817,2816);
            var changed=seal(storage,List.of(a,b));
            first=generated(a.position(),100);
            var made=storage.publishSealedFresh(changed,a,first);
            ready(made,first);
            var original=made.body().orElseThrow().document();
            storage.save(a.position(),original,with(original,"LastUpdate",new LongTag(300)),new AtomicBoolean(true));
            check(storage.publishSealedFresh(changed,b,generated(b.position(),101)).status()==Storage.FreshStatus.STALE,
                    "later ordinary edit to own sibling was accepted");

            a=lane(3072,3072);b=lane(3073,3072);
            var competed=seal(storage,List.of(a,b));
            var existing=generated(b.position(),400);
            storage.publishIfAbsent(b.position(),existing,new AtomicBoolean(true)).orElseThrow();
            check(storage.publishSealedFresh(competed,b,generated(b.position(),401)).status()==Storage.FreshStatus.STALE,
                    "ordinary winner was treated as an own-group creation");
            check(Arrays.equals(storage.load(b.position()).orElseThrow().document().bytes(),existing.document().bytes()),
                    "ordinary winner was overwritten");
            check(storage.publishSealedFresh(competed,a,generated(a.position(),100)).status()==Storage.FreshStatus.STALE,
                    "group continued after stale competing receipt");
            check(storage.load(a.position()).isEmpty(),"aborted remaining lane published");

            a=lane(3328,3328);b=lane(3329,3328);
            var withdrawn=seal(storage,List.of(a,b));b.permitted().set(false);
            check(storage.publishSealedFresh(withdrawn,b,generated(b.position(),101)).status()==Storage.FreshStatus.WITHDRAWN,
                    "withdrawn lane published");
            check(storage.publishSealedFresh(withdrawn,new Storage.FreshLane(b.position(),new AtomicBoolean(true)),
                    generated(b.position(),102)).status()==Storage.FreshStatus.STALE,"reheld position stole old group reservation");
            first=generated(a.position(),100);
            ready(storage.publishSealedFresh(withdrawn,a,first),first);
            check(storage.load(b.position()).isEmpty(),"withdrawn lane persisted");

            a=lane(3584,3584);b=lane(3585,3584);
            var occupied=seal(storage,List.of(a,b));
            var poi=realm.resolve("poi");
            check(new GeneratedPoiAnvil(poi).initializeIfAbsent(b.position(),-4,24,Map.of(),19,()->{}),"fixture sidecar missing");
            var beforePoi=disk(poi);var beforeRegion=disk(region);
            try {
                storage.publishSealedFresh(occupied,b,generated(b.position(),101));
                throw new AssertionError("occupied sidecar passed sealed publication");
            }catch(IOException expected){check(expected.getMessage().contains("existing entity or POI sidecar"),"unexpected sidecar failure");}
            check(storage.publishSealedFresh(occupied,a,generated(a.position(),100)).status()==Storage.FreshStatus.STALE,
                    "group continued after sidecar conflict");
            check(beforePoi.equals(disk(poi))&&beforeRegion.equals(disk(region)),"sidecar conflict changed save");

            highRevisions(storage);

            retiredLane=lane(3840,3840);
            retired=seal(storage,List.of(retiredLane,lane(3841,3840)));
        }
        try(var world=SavedWorldStart.open(root)) {
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            check(storage.publishSealedFresh(retired,retiredLane,generated(retiredLane.position(),100)).status()==Storage.FreshStatus.STALE,
                    "old lease group survived reopening");
        }
    }

    /** Long boxing/cache range is not a version boundary. Exercise real repeated writes
     * to one region (no version-log eviction), then separately boxed own receipt epochs. */
    private static void highRevisions(Storage storage)throws Exception {
        var a=lane(4096,4096);var b=lane(4097,4096);
        var warm=new ChunkPos(4111,4111);
        check(!FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(a.position(),1)).contains(warm)
                &&!FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(b.position(),1)).contains(warm),
                "high revision fixture lies in terrain dependency");
        // Start revision recording, then repeatedly replace a current FULL column
        // outside both terrain closures but in their common region read footprint.
        storage.captureFreshReadSet(a.position(),a.permitted()).orElseThrow();
        var original=storage.publishIfAbsent(warm,generated(warm,1),new AtomicBoolean(true)).orElseThrow().document();
        for(int i=0;i<130;i++) {
            var edited=with(original,"LastUpdate",new LongTag(1000+i));
            storage.save(warm,original,edited,new AtomicBoolean(true));
            original=edited;
        }
        var stamp=(StockFreshReadVersions.Read)storage.captureFreshReadSet(a.position(),a.permitted()).orElseThrow();
        check(stamp.revision()>127,"did not exceed Long boxing cache range");
        var group=seal(storage,List.of(a,b));
        var ga=generated(a.position(),800);var gb=generated(b.position(),801);
        ready(storage.publishSealedFresh(group,a,ga),ga);
        ready(storage.publishSealedFresh(group,b,gb),gb);
        // After crossing the cache boundary, a genuine foreign write must still
        // invalidate a captured version. It cannot be accepted by value equality.
        var c=lane(4352,4352);var d=lane(4353,4352);
        var foreign=seal(storage,List.of(c,d));
        var changed=new ChunkPos(4367,4367);
        storage.publishIfAbsent(changed,generated(changed,802),new AtomicBoolean(true)).orElseThrow();
        check(storage.publishSealedFresh(foreign,c,generated(c.position(),803)).status()==Storage.FreshStatus.STALE,
                "foreign high revision did not invalidate sealed group");
        check(storage.load(c.position()).isEmpty()&&storage.load(d.position()).isEmpty(),"foreign high-revision group reached storage");
    }

    private static void uncertain(Path root)throws Exception {
        Files.createDirectories(root);
        SavedWorldStartTest.setUp(root);
        var settings=settings(root);
        var realm=root.resolve("dimensions/minecraft/overworld");
        var a=lane(70,70);var b=lane(71,70);
        try(var world=SavedWorldStart.open(root)) {
            var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var group=seal(storage,List.of(a,b));
            var base=generated(a.position(),100);
            var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
                    "Pos",new ListTag(6,List.of(new DoubleTag(a.position().x()*16+1.0),
                            new DoubleTag(64),new DoubleTag(a.position().z()*16+1.0))),
                    "UUID",new IntArrayTag(new int[]{1,2,3,4})));
            // Deliberately fail the POI preflight after a real entity sidecar commit.
            var invalid=new FreshStockLighting.Generated(base.full(),base.document(),List.of(entity),
                    Map.of(999,new PoiChunkData.Section(true,List.of())));
            try{storage.publishSealedFresh(group,a,invalid);throw new AssertionError("invalid POI accepted");}
            catch(SavedWorldStart.SaveWriteUncertain expected){}
            check(VoidChunkFrontier.read(realm.resolve("entities"),a.position()).isPresent(),"fixture didn't cross first durable sidecar boundary");
            check(VoidChunkFrontier.read(realm.resolve("region"),a.position()).isEmpty(),"uncertain fixture wrote terrain");
            try{storage.publishSealedFresh(group,b,generated(b.position(),101));throw new AssertionError("fenced sibling published");}
            catch(IOException blocked){check(blocked.getMessage().contains("fenced"),"unexpected fenced failure");}
            check(VoidChunkFrontier.read(realm.resolve("region"),b.position()).isEmpty(),"sibling written after uncertain save");
        }
    }

    private static void highRevisionLedger() {
        var versions=new StockFreshReadVersions(2);
        var a=lane(0,0);var b=lane(1,0);
        var footprint=List.of(new ChunkPos(0,0));
        versions.capture(a.position(),footprint,a.permitted()).orElseThrow();
        for(int i=0;i<130;i++)versions.written(new ChunkPos(2,0)); // one region, no eviction
        var ar=versions.capture(a.position(),footprint,a.permitted()).orElseThrow();
        var br=versions.capture(b.position(),footprint,b.permitted()).orElseThrow();
        var group=(StockFreshReadVersions.Sealed)versions.seal(List.of(a,b),List.of(ar,br)).orElseThrow();
        var read=versions.consume(group,a);
        check(read.revision()>127&&versions.current(group,read),"high initial revision not current");
        var before=versions.beforeCreation(read);versions.written(a.position());versions.created(group,before);
        read=versions.consume(group,b);
        check(versions.current(group,read),"equal high receipt revision compared by boxed identity");
        before=versions.beforeCreation(read);versions.written(b.position());versions.created(group,before);
        ar=versions.capture(a.position(),footprint,a.permitted()).orElseThrow();
        br=versions.capture(b.position(),footprint,b.permitted()).orElseThrow();
        group=(StockFreshReadVersions.Sealed)versions.seal(List.of(a,b),List.of(ar,br)).orElseThrow();
        versions.written(new ChunkPos(2,0));
        check(!versions.current(group,versions.consume(group,a)),"foreign high revision was treated as own receipt");
    }

    private static void eviction() {
        var versions=new StockFreshReadVersions(2);
        var a=lane(0,0);var b=lane(1,0);
        var region=List.of(new ChunkPos(0,0));
        var ar=versions.capture(a.position(),region,a.permitted()).orElseThrow();
        var br=versions.capture(b.position(),region,b.permitted()).orElseThrow();
        var group=(StockFreshReadVersions.Sealed)versions.seal(List.of(a,b),List.of(ar,br)).orElseThrow();
        var consumed=versions.consume(group,a);
        check(versions.current(group,consumed),"new group invalid");
        var before=versions.beforeCreation(consumed);versions.written(a.position());versions.created(group,before);
        check(versions.current(group,(StockFreshReadVersions.Read)br),"own-region receipt not acknowledged");
        versions.written(new ChunkPos(32,32));versions.written(new ChunkPos(64,64));
        check(!versions.current(group,versions.consume(group,b)),"evicted version evidence was forgiven");
    }

    private static Storage.SealedFreshReadSet seal(Storage storage,List<Storage.FreshLane> lanes)throws Exception {
        var group=storage.captureSealedFreshReadSets(lanes,lanes.size()).orElseThrow(()->new AssertionError("sealed group refused"));
        for(int i=0;i<lanes.size();i++)check(group.lanes().get(i)==lanes.get(i),"group did not bind actual lane identity");
        try{group.lanes().clear();throw new AssertionError("mutable group lane list");}
        catch(UnsupportedOperationException expected){}
        return group;
    }

    private static Storage.FreshLane lane(int x,int z){return new Storage.FreshLane(new ChunkPos(x,z),new AtomicBoolean(true));}
    private static void ready(Storage.FreshPublication published,FreshStockLighting.Generated expected)throws Exception {
        check(published.status()==Storage.FreshStatus.READY,"valid sealed member refused: "+published.status());
        var body=published.body().orElseThrow();
        check(Arrays.equals(body.document().bytes(),expected.document().bytes())
                &&Arrays.equals(body.packet().encode(),expected.full().packet().encode())&&body.ticks().equals(expected.full().ticks()),
                "ordinary publication changed sealed output");
    }
    private static FreshStockLighting.Generated generated(ChunkPos at,long time)throws Exception {
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:stone")));
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,blocks));
        doc=with(with(doc,"isLightOn",new ByteTag((byte)1)),"LastUpdate",new LongTag(time));
        var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);
        return new FreshStockLighting.Generated(new FreshStockLighting.Full(loaded.packet(),TICKS.read(at,doc.tag()),doc),doc,List.of(),Map.of());
    }
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children()); fields.put(key,value);
        return doc.withTag(new CompoundTag(fields));
    }
    private static CompoundTag settings(Path root)throws Exception {
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
    }
    private static SavedChunkTicks ticks(){
        var names=new SavedChunkTicks.Names(){
            public String name(int kind){throw new AssertionError("no fixture ticks");}
            public int id(String name){throw new AssertionError("no fixture ticks");}
        };
        return new SavedChunkTicks(names,names);
    }
    private static Map<String,String> disk(Path region)throws Exception {
        var result=new TreeMap<String,String>();
        try(var files=Files.list(region)) {
            for(var p:files.toList())if(Files.isRegularFile(p))result.put(p.getFileName().toString(),
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
        }
        return result;
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
