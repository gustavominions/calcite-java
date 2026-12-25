package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Atomic all-or-none snapshot capture under the real stock storage monitor. */
public final class StockAtomicFreshReadSetTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=ticks();
    private static final CompoundTag BLENDING=new CompoundTag(Map.of("min_section",new IntTag(-4),
            "max_section",new IntTag(20)));

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-atomic-fresh-readset");
        try {
            SavedWorldStartTest.setUp(root);
            var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                    root.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
            try(var world=SavedWorldStart.open(root)) {
                var storage=world.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var foreign=world.openStockChunkStorage("fixture:deep",settings,TICKS,FreshStockLighting::project);
                var region=root.resolve("dimensions/minecraft/overworld/region");
                sharedAndDisjoint(storage,foreign,region);
                refusal(storage,root);
                gap(storage);
                fullFootprint(storage,region);
                race(world,storage);
            }
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("Atomic fresh capture: same epochs, strict siblings, disjoint reads, all-or-none permit/shape/legacy/sidecar checks, exact union and real writer race");
    }

    private static void sharedAndDisjoint(Storage storage,Storage foreign,Path region)throws Exception {
        var a=lane(-33,31);var b=lane(-32,31);var d=lane(320,320);var e=lane(321,320);
        var original=disk(region);
        check(foreign.captureFreshReadSets(List.of(a,b)).isEmpty(),"foreign dimension exposed grouped capability");
        var pairs=capture(storage,List.of(a,b));
        var distant=capture(storage,List.of(d,e));
        check(disk(region).equals(original),"group capture modified region files");
        verifyWitnesses(pairs,List.of(a,b)); verifyWitnesses(distant,List.of(d,e));
        for(int i=0;i<2;i++) {
            var lane=List.of(a,b).get(i);
            var single=(StockFreshReadVersions.Read)storage.captureFreshReadSet(lane.position(),lane.permitted()).orElseThrow();
            var group=(StockFreshReadVersions.Read)pairs.get(i);
            check(single.regions().equals(group.regions())&&single.revision()==group.revision(),"group did not retain lane-specific read footprint");
        }
        try{pairs.add(distant.getFirst());throw new AssertionError("group list mutable");}
        catch(UnsupportedOperationException expected){}
        ready(storage.publishFresh(pairs.getFirst(),generated(a.position(),false)),a.position());
        var after=disk(region);
        check(storage.publishFresh(pairs.getLast(),generated(b.position(),false)).status()==Storage.FreshStatus.STALE,
                "first sibling publication unexpectedly exempted the second");
        check(disk(region).equals(after)&&storage.load(b.position()).isEmpty(),"strict stale token wrote terrain");
        check(storage.captureFreshReadSets(List.of(a,b)).isEmpty(),"existing terrain accepted in group");
        // A distant group remains at the same witnessed input even though a foreign region changed.
        e.permitted().set(false);
        check(storage.publishFresh(distant.getLast(),generated(e.position(),false)).status()==Storage.FreshStatus.WITHDRAWN,
                "withdrawn member published");
        ready(storage.publishFresh(distant.getFirst(),generated(d.position(),false)),d.position());
        check(storage.load(e.position()).isEmpty(),"withdrawn member reached save");
    }

    private static void refusal(Storage storage,Path root)throws Exception {
        var free=lane(640,640);var blocked=lane(644,644);
        check(storage.captureFreshReadSets(List.of()).isEmpty(),"empty group accepted");
        check(storage.captureFreshReadSets(List.of(free,free)).isEmpty(),"duplicate center accepted");
        check(storage.captureFreshReadSets(List.of(free,new Storage.FreshLane(blocked.position(),free.permitted()))).isEmpty(),
                "duplicate lane permit accepted");
        check(storage.captureFreshReadSets(List.of(free,lane(645,640))).isEmpty(),"oversized cluster accepted");
        var entries=new ArrayList<Storage.FreshLane>();
        for(int i=0;i<26;i++)entries.add(lane(640+i/5,640+i%5));
        check(storage.captureFreshReadSets(entries).isEmpty(),"too many members accepted");
        check(storage.captureFreshReadSets(List.of(free,lane(1_875_000,640))).isEmpty(),"out-of-world member accepted");
        var canceled=lane(641,640);canceled.permitted().set(false);
        check(storage.captureFreshReadSets(List.of(free,canceled)).isEmpty(),"group returned partial withdrawn witness");

        var side=root.resolve("dimensions/minecraft/overworld/poi");
        check(new GeneratedPoiAnvil(side).initializeIfAbsent(blocked.position(),-4,24,Map.of(),18,()->{}),
                "fixture sidecar absent");
        var before=disk(side);
        check(storage.captureFreshReadSets(List.of(free,blocked)).isEmpty(),"occupied POI lane returned partial group");
        check(storage.captureFreshReadSet(free.position(),free.permitted()).isPresent(),"valid lone lane was refused");
        check(disk(side).equals(before),"atomic refusal changed existing POI");
    }

    private static void gap(Storage storage)throws Exception {
        // A(1024,1028), B(1028,1024): (1008,1008) is in their bounding box but
        // outside BOTH radius-16 rectangles; do not inspect it as a legacy input.
        var a=lane(1024,1028);var b=lane(1028,1024);
        var outside=new ChunkPos(1008,1008);
        storage.publishIfAbsent(outside,generated(outside,true),new AtomicBoolean(true)).orElseThrow();
        verifyWitnesses(capture(storage,List.of(a,b)),List.of(a,b));
        // A different legacy input lies in only A's rectangle, not B's.
        var old=new ChunkPos(1008,1028);
        check(!FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(a.position(),1)).contains(old),
                "legacy fixture unexpectedly inside terrain closure");
        storage.publishIfAbsent(old,generated(old,true),new AtomicBoolean(true)).orElseThrow();
        check(storage.captureFreshReadSet(a.position(),a.permitted()).isEmpty(),"legacy input not refused");
        check(storage.captureFreshReadSet(b.position(),b.permitted()).isPresent(),"unrelated legacy input refused lane B");
        check(storage.captureFreshReadSets(List.of(b,a)).isEmpty(),"one legacy lane yielded partial group");
        check(storage.neighbors(a.position()).stream().anyMatch(doc->doc.position().equals(old)),"ordinary fallback omitted legacy input");
        check(storage.neighbors(b.position()).isEmpty(),"ordinary fallback selected bounding-box gap");
    }

    private static void fullFootprint(Storage storage,Path region)throws Exception {
        var lanes=new ArrayList<Storage.FreshLane>();
        // 15..19 mod 32: the union of radius-16 rectangles spans 3x3
        // Anvil regions, even though each lane individually touches only four.
        for(int x=1551;x<1556;x++)for(int z=1551;z<1556;z++)lanes.add(lane(x,z));
        var before=disk(region);
        var bulk=capture(storage,lanes);
        verifyWitnesses(bulk,lanes);
        var union=new HashSet<ChunkPos>();
        for(int i=0;i<lanes.size();i++) {
            var observed=(StockFreshReadVersions.Read)bulk.get(i);
            var lane=lanes.get(i);
            union.addAll(observed.regions());
            check(observed.regions().size()==4,"individual read footprint enlarged to batch footprint");
        }
        check(union.size()==9,"fixture did not exercise maximal batch region footprint");
        check(disk(region).equals(before),"25-lane capture wrote to storage");
    }

    private static void race(SavedWorldStart world,Storage storage)throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        try {
            for(int i=0;i<3;i++) {
                var a=lane(2048+i*96,2048);var b=lane(2049+i*96,2048);
                var generated=generated(a.position(),false);
                Future<Optional<List<Storage.FreshReadSet>>> captured;
                Future<Optional<FreshStockLighting.Full>> written;
                var started=new CountDownLatch(2);
                // Both operations enter the existing owner monitor; either whole read
                // precedes the write or the whole read refuses. No timer-dependent order.
                synchronized(world) {
                    captured=pool.submit(()->{started.countDown();return storage.captureFreshReadSets(List.of(a,b));});
                    written=pool.submit(()->{started.countDown();return storage.publishIfAbsent(a.position(),generated,new AtomicBoolean(true));});
                    check(started.await(15,TimeUnit.SECONDS),"race workers unavailable");
                }
                var result=captured.get(15,TimeUnit.SECONDS);
                check(written.get(15,TimeUnit.SECONDS).isPresent(),"ordinary concurrent writer failed");
                if(result.isPresent()) {
                    var tokens=result.orElseThrow();
                    verifyWitnesses(tokens,List.of(a,b));
                    check(storage.publishFresh(tokens.getLast(),generated(b.position(),false)).status()==Storage.FreshStatus.STALE,
                            "group captured after an interleaved write");
                }
                check(storage.load(b.position()).isEmpty(),"failed race lane wrote terrain");
            }
        }finally{
            pool.shutdownNow();pool.awaitTermination(15,TimeUnit.SECONDS);
        }
    }

    private static List<Storage.FreshReadSet> capture(Storage storage,List<Storage.FreshLane> lanes)throws Exception {
        return storage.captureFreshReadSets(lanes).orElseThrow(()->new AssertionError("fresh group refused"));
    }

    private static void verifyWitnesses(List<Storage.FreshReadSet> tokens,List<Storage.FreshLane> lanes) {
        check(tokens.size()==lanes.size(),"partial group");
        long revision=((StockFreshReadVersions.Read)tokens.getFirst()).revision();
        for(int i=0;i<lanes.size();i++) {
            var token=(StockFreshReadVersions.Read)tokens.get(i);var lane=lanes.get(i);
            check(token.position().equals(lane.position())&&token.permit()==lane.permitted()
                    &&token.revision()==revision&&token.regions().size()<=4,"group returned mixed input/permit/version");
        }
    }

    private static Storage.FreshLane lane(int x,int z){return new Storage.FreshLane(new ChunkPos(x,z),new AtomicBoolean(true));}
    private static void ready(Storage.FreshPublication result,ChunkPos at){
        check(result.status()==Storage.FreshStatus.READY&&result.body().orElseThrow().document().position().equals(at),
                "valid lane did not publish");
    }

    private static FreshStockLighting.Generated generated(ChunkPos at,boolean old)throws Exception {
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:stone")));
        var doc=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,blocks));
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));
        if(old)fields.put("blending_data",BLENDING);
        doc=doc.withTag(new CompoundTag(fields));
        var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);
        return new FreshStockLighting.Generated(new FreshStockLighting.Full(loaded.packet(),TICKS.read(at,doc.tag()),doc),doc,List.of(),Map.of());
    }

    private static SavedChunkTicks ticks() {
        var names=new SavedChunkTicks.Names() {
            public String name(int kind){throw new AssertionError("fixture has no ticks");}
            public int id(String name){throw new AssertionError("fixture has no ticks");}
        };
        return new SavedChunkTicks(names,names);
    }

    private static Map<String,String> disk(Path region)throws Exception {
        var result=new TreeMap<String,String>();
        try(var files=Files.list(region)){
            for(var p:files.toList())if(Files.isRegularFile(p))result.put(p.getFileName().toString(),
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
        }
        return result;
    }

    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
