package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

/**
 * Real exclusive-save strict adapter proof. This is not a scheduler test:
 * the three test lanes simulate admitted same-snapshot permits only inside a
 * disposable stock fixture. No sealed sibling exemptions are used.
 */
public final class ActualFreshBatchSaveCheck {
    private static final String WORLD="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(-33,31), B=new ChunkPos(-32,31), C=new ChunkPos(-31,31);
    private static final SavedChunkTicks TICKS=RankPrefixBatchBench.codec();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);

    public static void main(String[] args)throws Exception {
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:keys)if(System.getenv(key)==null)throw new IllegalArgumentException("set "+key);
        var root=Files.createTempDirectory("calcite-real-strict-fresh-batch");
        try {
            SavedWorldStartTest.setUp(root);
            configureNoiseOverworld(root);
            checkSave(root,keys);
        } finally {
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void checkSave(Path root,String[] keys)throws Exception {
        var surfaces=SurfaceAssets.open(asset(keys[0]));
        var carvers=CarverAssets.open(asset(keys[1]));
        var facts=asset(keys[2]);var bundle=asset(keys[4]);
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(asset(keys[3]),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var realm=root.resolve("dimensions/minecraft/overworld");
        var laneA=new DetachedFreshBatchAdapter.Lane(A,new AtomicBoolean(true),612L);
        var laneB=new DetachedFreshBatchAdapter.Lane(B,new AtomicBoolean(true),731L);
        var laneC=new DetachedFreshBatchAdapter.Lane(C,new AtomicBoolean(true),845L);
        var lanes=List.of(laneA,laneB,laneC);
        FreshStockLighting.Generated expectedA,expectedB;
        try(var world=SavedWorldStart.open(root)) {
            // Same actual save owner's stock generator/settings and exact tick codec
            // used by the real registered exclusive-lease storage adapter.
            var owner=world.stockGeneration(WORLD,surfaces,carvers,facts,structures);
            check(owner.freshBatchInputs().isPresent(),"fixture did not expose exact stock Overworld inputs");
            var storage=world.openStockChunkStorage(owner.dimension(),owner.settings(),TICKS,FreshStockLighting::project);

            for(var lane:lanes) {
                absent(realm,lane.position());
                check(storage.load(lane.position(),lane.permitted(),owner).isEmpty(),"lane already saved");
                check(storage.neighbors(lane.position()).isEmpty(),"lane did not begin with absent terrain closure");
            }
            // Independently generate the anchor with its actual initially empty
            // saved-neighbor observation; no write before atomic capture.
            expectedA=ordinary(owner,storage,laneA);
            var before=disk(realm);
            var prepared=DetachedFreshBatchAdapter.prepare(owner,storage,TICKS,lanes,(generation,actual,ticks,requested)->{
                check(generation==owner&&actual==storage&&ticks==TICKS&&requested.equals(lanes),
                        "atomic provider was handed a foreign owner, storage, codec or lane");
                var captured=storage.captureFreshReadSets(requested.stream()
                        .map(l->new Storage.FreshLane(l.position(),l.permitted())).toList());
                var stamps=captured.orElseThrow(()->new AssertionError("real atomic read set refused fresh lanes"));
                // White-box confirmation of one actual owner epoch and original permits.
                var first=(StockFreshReadVersions.Read)stamps.getFirst();
                for(int i=0;i<stamps.size();i++){
                    var read=(StockFreshReadVersions.Read)stamps.get(i);
                    check(read.owner()==first.owner()&&read.revision()==first.revision()
                            &&read.permit()==lanes.get(i).permitted()&&read.position().equals(lanes.get(i).position()),
                            "atomic capture did not preserve one owner observation");
                }
                return captured;
            }).orElseThrow(()->new AssertionError("detached actual-save grant refused"));
            check(before.equals(disk(realm)),"atomic capture wrote Anvil bytes");

            var outcomes=new ArrayList<DetachedFreshBatchAdapter.Outcome>();
            var anchorReference=expectedA;
            prepared.execute(outcome->{
                outcomes.add(outcome);
                if(outcome.position().equals(A)){
                    check(outcome.disposition()==DetachedFreshBatchAdapter.Disposition.READY,"anchor did not publish");
                    // Withdraw C only AFTER the real atomic capture and first durable
                    // receipt, i.e. while generation may still be working on it.
                    laneC.permitted().set(false);
                    try {
                        same(anchorReference,outcome.body().orElseThrow());
                        same(anchorReference,storage.load(A).orElseThrow());
                        physical(realm,anchorReference);
                        absent(realm,B);absent(realm,C);
                    }catch(IOException failed){throw new UncheckedIOException(failed);}
                }
            });
            check(outcomes.stream().map(DetachedFreshBatchAdapter.Outcome::position).toList().equals(List.of(A,B,C)),
                    "adapter changed chosen receipt order");
            check(outcomes.stream().map(DetachedFreshBatchAdapter.Outcome::disposition).toList().equals(List.of(
                    DetachedFreshBatchAdapter.Disposition.READY,DetachedFreshBatchAdapter.Disposition.ORDINARY_REQUERY,
                    DetachedFreshBatchAdapter.Disposition.WITHDRAWN)),"wrong real strict outcomes");
            check(outcomes.get(1).body().isEmpty()&&outcomes.get(2).body().isEmpty(),"refused lane leaked speculative body");
            absent(realm,B);absent(realm,C);
            check(storage.load(B,laneB.permitted(),owner).isEmpty(),"stale speculative B was published");
            // Real ordinary restart: reacquire the saved-neighbor observation AFTER
            // the earlier durable A. The previous speculative B is inaccessible.
            var savedNeighbors=storage.neighbors(B);
            var observed=savedNeighbors.stream().filter(d->d.position().equals(A)).findFirst().orElseThrow(
                    ()->new AssertionError("ordinary requery did not observe the new saved A"));
            check(Arrays.equals(observed.bytes(),expectedA.document().bytes()),"ordinary requery saw wrong saved A");
            expectedB=generate(owner.begin(B,savedNeighbors),owner,laneB);
            var published=storage.publishIfAbsent(B,expectedB,laneB.permitted()).orElseThrow();
            same(expectedB,published);same(expectedB,storage.load(B).orElseThrow());
            physical(realm,expectedB);physical(realm,expectedA);absent(realm,C);
            check(storage.load(C).isEmpty(),"withdrawn lane loaded");
        }
        // Reopen the real save under a new exclusive lease, not an in-memory fake.
        try(var world=SavedWorldStart.open(root)){
            var owner=world.stockGeneration(WORLD,surfaces,carvers,facts,structures);
            var storage=world.openStockChunkStorage(owner.dimension(),owner.settings(),TICKS,FreshStockLighting::project);
            same(expectedA,storage.load(A).orElseThrow());same(expectedB,storage.load(B).orElseThrow());
            physical(realm,expectedA);physical(realm,expectedB);absent(realm,C);
            check(storage.load(C).isEmpty(),"withdrawn lane survived reopen");
        }
        System.out.println("Real exclusive save: atomic 3-lane capture read-only, A READY raw exact; B strict ORDINARY_REQUERY observed saved A and regenerated/reopened raw exact; canceled C absent in terrain/entities/poi after reopen");
        System.out.printf("A generated entities=%d POI sections=%d; B generated entities=%d POI sections=%d%n",
                expectedA.entities().size(),expectedA.pois().size(),expectedB.entities().size(),expectedB.pois().size());
        for(var g:List.of(expectedA,expectedB)) {
            var p=g.document().position();
            System.out.printf("ordinary pre-save packet==saved packet for %s: %s; generated ticks==saved ticks: %s%n",p,
                    Arrays.equals(g.full().packet().encode(),SavedChunkFeed.decodeStock(g.document(),BOUNDS).packet().encode()),
                    g.full().ticks().equals(TICKS.read(p,g.document().tag())));
        }
    }

    private static FreshStockLighting.Generated ordinary(StockWorldGeneration owner,Storage storage,
                                                          DetachedFreshBatchAdapter.Lane lane)throws IOException {
        return generate(owner.begin(lane.position(),storage.neighbors(lane.position())),owner,lane);
    }

    private static FreshStockLighting.Generated generate(StockWorldGeneration.Cohort cohort,StockWorldGeneration owner,
                                                          DetachedFreshBatchAdapter.Lane lane)throws IOException {
        while(lane.permitted().get()&&cohort.advance()){}
        check(lane.permitted().get(),"ordinary lane canceled");
        return FreshStockLighting.finish(lane.position(),cohort.take().orElseThrow(),owner.sky(),TICKS,lane.gameTime());
    }

    private static void same(FreshStockLighting.Generated expected,FreshStockLighting.Full actual)throws IOException {
        var at=expected.document().position();
        check(Arrays.equals(expected.document().bytes(),actual.document().bytes()),"durable terrain NBT differs from independent ordinary generation at "+at);
        // The ordinary storage path encodes the packet from the saved document,
        // not from the generator's pre-save in-memory section representation.
        var ordinaryReload=SavedChunkFeed.decodeStock(expected.document(),BOUNDS).packet();
        check(Arrays.equals(ordinaryReload.encode(),actual.packet().encode()),"durable/reloaded packet differs from ordinary persisted representation at "+at);
        check(TICKS.read(at,expected.document().tag()).equals(actual.ticks()),"durable/reloaded saved ticks differ at "+at);
    }

    private static void physical(Path realm,FreshStockLighting.Generated expected)throws IOException {
        var at=expected.document().position();
        check(Arrays.equals(VoidChunkFrontier.read(realm.resolve("region"),at).orElseThrow(),expected.document().bytes()),
                "physical terrain NBT differs at "+at);
        var entityBytes=VoidChunkFrontier.read(realm.resolve("entities"),at);
        if(expected.entities().isEmpty())check(entityBytes.isEmpty(),"unexpected empty entity sidecar "+at);
        else {
            var data=ChunkSidecarNbt.read(entityBytes.orElseThrow());
            var entities=EntityChunkData.readCurrent(at,data);
            check(entities.diagnostics().isEmpty()&&entities.entities().equals(expected.entities()),
                    "physical entity sidecar differs at "+at);
        }
        var poiBytes=VoidChunkFrontier.read(realm.resolve("poi"),at);
        if(expected.pois().isEmpty())check(poiBytes.isEmpty(),"unexpected empty POI sidecar "+at);
        else check(Arrays.equals(poiBytes.orElseThrow(),ChunkSidecarNbt.write(PoiChunkData.writeCurrent(
                new PoiChunkData.Chunk(-4,24,expected.pois())))),"physical POI sidecar differs at "+at);
    }

    private static void absent(Path realm,ChunkPos at)throws IOException {
        for(var dir:List.of("region","entities","poi"))check(VoidChunkFrontier.read(realm.resolve(dir),at).isEmpty(),
                "unexpected physical "+dir+" slot "+at);
    }

    private static Map<String,String> disk(Path realm)throws Exception {
        var hashes=new TreeMap<String,String>();
        try(var files=Files.walk(realm)){
            for(var file:files.filter(Files::isRegularFile).toList())
                hashes.put(realm.relativize(file).toString(),HexFormat.of().formatHex(
                        MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
        }
        return hashes;
    }

    /** Only alter fixture metadata before taking a real exclusive save lease. */
    private static void configureNoiseOverworld(Path root)throws Exception {
        var settingsFile=root.resolve("data/minecraft/world_gen_settings.dat");
        var named=WorldTimeFiles.document(WorldTimeFiles.Image.capture(settingsFile));
        var metadata=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)metadata.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(WORLD)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(WORLD),"biome_source",source));
        dimensions.put(WORLD,new CompoundTag(Map.of("type",new StringTag(WORLD),"generator",generator)));
        data.put("dimensions",new CompoundTag(dimensions));data.put("generate_structures",new ByteTag((byte)0));
        metadata.put("data",new CompoundTag(data));
        try(var stream=new GZIPOutputStream(Files.newOutputStream(settingsFile))){
            stream.write(calcite.wire.NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(metadata))));
        }
    }

    private static Path asset(String key){return Path.of(System.getenv(key));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
