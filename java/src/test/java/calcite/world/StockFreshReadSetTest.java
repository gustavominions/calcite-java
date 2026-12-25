package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual exclusive save read-set capture, version fences and normal durable publication. */
public final class StockFreshReadSetTest {
    private static final String DIM="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final ChunkPos A=new ChunkPos(-33,31), B=new ChunkPos(-32,31),
            DISJOINT=new ChunkPos(320,320), CANCELED=new ChunkPos(256,64), EDIT=new ChunkPos(512,512),
            SIDECAR=new ChunkPos(640,640);

    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-stock-fresh-readset");
        try { actual(root); eviction(); }
        finally {
            try(var files=Files.walk(root)) {
                for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("Stock fresh read set: unchanged read-only capture, adjacent and edited stale, canceled, disjoint, legacy, sidecar race and bounded eviction");
    }

    private static void actual(Path root)throws Exception {
        SavedWorldStartTest.setUp(root);
        var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                root.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
        var ticks=ticks();
        var region=root.resolve("dimensions/minecraft/overworld/region");
        FreshStockLighting.Generated genA=generated(A,ticks), genB=generated(B,ticks), genD=generated(DISJOINT,ticks),
                genC=generated(CANCELED,ticks), genE=generated(EDIT,ticks);
        Storage.FreshReadSet foreign;
        try(var world=SavedWorldStart.open(root)) {
            var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
            var unsupported=world.openStockChunkStorage("fixture:deep",settings,ticks,FreshStockLighting::project);
            check(unsupported.captureFreshReadSet(A,new AtomicBoolean(true)).isEmpty(),"foreign realm fresh capability");
            var before=disk(region);
            Storage.FreshReadSet ra=capture(storage,A), rb=capture(storage,B), rd=capture(storage,DISJOINT);
            var cancel=new AtomicBoolean(true);
            var rc=storage.captureFreshReadSet(CANCELED,cancel).orElseThrow();
            foreign=rc;
            check(before.equals(disk(region)),"capture wrote region data or created a region file");
            check(storage.neighbors(A).isEmpty()&&storage.neighbors(B).isEmpty(),"fresh fixture had neighbors");
            var got=storage.publishFresh(ra,genA);
            ready(got,genA);
            var afterA=disk(region);
            check(storage.publishFresh(rb,genB).status()==Storage.FreshStatus.STALE,"adjacent batch lane did not go stale");
            check(afterA.equals(disk(region))&&storage.load(B).isEmpty(),"stale adjacent lane wrote a chunk");
            check(storage.captureFreshReadSet(B,new AtomicBoolean(true)).isEmpty(),"saved terrain neighbor was admitted");
            check(storage.publishFresh(ra,genA).status()==Storage.FreshStatus.STALE,"used read set was still current");
            ready(storage.publishFresh(rd,genD),genD);
            check(storage.captureFreshReadSet(CANCELED,new AtomicBoolean(false)).isEmpty(),"withdrawn read returned");
            cancel.set(false);
            var afterD=disk(region);
            check(storage.publishFresh(rc,genC).status()==Storage.FreshStatus.WITHDRAWN,"withdrawn lane published");
            check(afterD.equals(disk(region))&&storage.load(CANCELED).isEmpty(),"withdrawn lane modified save");

            // Current full terrain outside the dependency plan is not a blending input.
            // It is within the four-region read footprint, so a later ordinary edit invalidates.
            var footprint=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(EDIT,1));
            ChunkPos edited=new ChunkPos(EDIT.x()+15,EDIT.z()+15);
            check(!footprint.contains(edited),"edit fixture unexpectedly lies in terrain dependencies");
            var original=storage.publishIfAbsent(edited,generated(edited,ticks),new AtomicBoolean(true)).orElseThrow().document();
            check(storage.neighbors(EDIT).isEmpty(),"unrelated current column appeared in saved dependencies");
            var re=capture(storage,EDIT);
            var changed=with(original,"LastUpdate",new LongTag(1234));
            storage.save(edited,original,changed,new AtomicBoolean(true));
            var afterEdit=disk(region);
            check(storage.publishFresh(re,genE).status()==Storage.FreshStatus.STALE,"ordinary save did not invalidate witness");
            check(afterEdit.equals(disk(region))&&storage.load(EDIT).isEmpty(),"stale edit lane wrote a chunk");

            // Normal current-version edits can introduce blending metadata. The proof must
            // not depend on a cached old-area classification from an earlier neighbor read.
            var freshAgain=capture(storage,EDIT);
            var blended=with(changed,"blending_data",new CompoundTag(Map.of("min_section",new IntTag(-4),
                    "max_section",new IntTag(20))));
            storage.save(edited,changed,blended,new AtomicBoolean(true));
            var afterBlend=disk(region);
            check(storage.publishFresh(freshAgain,genE).status()==Storage.FreshStatus.STALE,"blending edit did not invalidate");
            check(storage.captureFreshReadSet(EDIT,new AtomicBoolean(true)).isEmpty(),"legacy/blend input was admitted");
            check(afterBlend.equals(disk(region)),"refused capture modified land");

            // Sidecar writes have their own owner. They do not advance the terrain
            // revision, so the ordinary publication must still reject an occupied slot.
            var sideRead=capture(storage,SIDECAR);
            var poi=root.resolve("dimensions/minecraft/overworld/poi");
            check(new GeneratedPoiAnvil(poi).initializeIfAbsent(SIDECAR,-4,24,Map.of(),17,()->{}),
                    "fixture sidecar was not installed");
            var beforeSide=disk(region); var poiBytes=disk(poi);
            try {
                storage.publishFresh(sideRead,generated(SIDECAR,ticks));
                throw new AssertionError("sidecar conflict accepted");
            } catch(java.io.IOException occupied) {
                check(occupied.getMessage().contains("existing entity or POI sidecar"),"unexpected sidecar refusal");
            }
            check(storage.captureFreshReadSet(SIDECAR,new AtomicBoolean(true)).isEmpty(),"existing sidecar accepted at capture");
            check(beforeSide.equals(disk(region))&&poiBytes.equals(disk(poi)),"sidecar conflict changed save");
        }
        try(var world=SavedWorldStart.open(root)) {
            var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
            check(Arrays.equals(storage.load(A).orElseThrow().document().bytes(),genA.document().bytes()),"A did not survive reopen");
            check(Arrays.equals(storage.load(DISJOINT).orElseThrow().document().bytes(),genD.document().bytes()),"disjoint did not survive reopen");
            check(storage.load(B).isEmpty()&&storage.load(CANCELED).isEmpty()&&storage.load(EDIT).isEmpty()
                    &&storage.load(SIDECAR).isEmpty(),"refused lane appeared after reopen");
            check(storage.publishFresh(foreign,genC).status()==Storage.FreshStatus.STALE,"foreign storage witness accepted");
        }
    }

    private static void eviction() {
        var versions=new StockFreshReadVersions(2);
        var permit=new AtomicBoolean(true);
        var pos=new ChunkPos(0,0); var regions=List.of(pos);
        versions.written(new ChunkPos(1,1)); // before capability use, no history required
        var read=(StockFreshReadVersions.Read)versions.capture(pos,regions,permit).orElseThrow();
        versions.written(new ChunkPos(32,32)); versions.written(new ChunkPos(64,64));
        check(versions.current(read),"disjoint writes unexpectedly stale without eviction");
        versions.written(new ChunkPos(96,96));
        check(!versions.current(read),"old read survived version-log eviction");
        var fresh=(StockFreshReadVersions.Read)versions.capture(pos,regions,permit).orElseThrow();
        check(versions.current(fresh),"new snapshot invalid after conservative eviction");
        versions.written(pos);
        check(!versions.current(fresh),"same region write failed to invalidate");
    }

    private static Storage.FreshReadSet capture(Storage storage,ChunkPos pos)throws Exception {
        return storage.captureFreshReadSet(pos,new AtomicBoolean(true)).orElseThrow(()->new AssertionError("fresh refused at "+pos));
    }

    private static void ready(Storage.FreshPublication published,FreshStockLighting.Generated expected)throws Exception {
        check(published.status()==Storage.FreshStatus.READY,"unchanged fresh read was not accepted");
        var row=published.body().orElseThrow();
        check(Arrays.equals(row.document().bytes(),expected.document().bytes())
                &&Arrays.equals(row.packet().encode(),expected.full().packet().encode())
                &&row.ticks().equals(expected.full().ticks()),"normal publication changed output");
    }

    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value) {
        var fields=new LinkedHashMap<>(doc.tag().children()); fields.put(key,value);
        return doc.withTag(new CompoundTag(fields));
    }

    private static FreshStockLighting.Generated generated(ChunkPos pos,SavedChunkTicks ticks)throws Exception {
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:stone")));
        var document=with(ChunkNbtDocument.createFull(pos,-4).withSection(ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,blocks)),"isLightOn",new ByteTag((byte)1));
        var loaded=SavedChunkFeed.decodeStock(document,BOUNDS);
        var full=new FreshStockLighting.Full(loaded.packet(),ticks.read(pos,document.tag()),document);
        return new FreshStockLighting.Generated(full,document,List.of(),Map.of());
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
        try(var files=Files.list(region)) {
            for(var p:files.toList()) if(Files.isRegularFile(p))
                result.put(p.getFileName().toString(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
        }
        return result;
    }

    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
