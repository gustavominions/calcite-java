package calcite.world;

import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/** Adapter state-machine test; the fake owner is not an actual Anvil atomic capture. */
public final class DetachedFreshBatchAdapterCheck {
    private static final String WORLD="minecraft:overworld";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=codec();
    private static final class FakeStorage implements Storage {
        private long version;
        private record Stamp(FakeStorage owner,ChunkPos position,long version,AtomicBoolean permit) implements FreshReadSet {}
        final List<ChunkPos> attempted=new ArrayList<>();
        final List<FreshStockLighting.Generated> generated=new ArrayList<>();
        boolean cancelUnderLock;
        @Override public Optional<FreshStockLighting.Full> load(ChunkPos position){throw new AssertionError("adapter attempted ordinary reload");}
        @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permitted){
            throw new AssertionError("speculative output bypassed strict publication");
        }
        synchronized List<FreshReadSet> capture(List<DetachedFreshBatchAdapter.Lane> lanes){
            return lanes.stream().map(l->(FreshReadSet)new Stamp(this,l.position(),version,l.permitted())).toList();
        }
        @Override public synchronized FreshPublication publishFresh(FreshReadSet read,FreshStockLighting.Generated g)throws IOException {
            attempted.add(read.position());
            generated.add(g);
            if(!(read instanceof Stamp s)||s.owner()!=this||s.version()!=version)
                return new FreshPublication(FreshStatus.STALE,Optional.empty());
            if(cancelUnderLock){s.permit().set(false);cancelUnderLock=false;}
            if(!s.permit().get())return new FreshPublication(FreshStatus.WITHDRAWN,Optional.empty());
            if(!g.document().position().equals(s.position()))throw new IOException("wrong fake slot");
            version++;
            return new FreshPublication(FreshStatus.READY,Optional.of(
                    new FreshStockLighting.Full(g.full().packet(),g.full().ticks(),g.document())));
        }
    }

    public static void main(String[] args)throws Exception {
        var lanes=List.of(lane(0),lane(1),lane(2),lane(3));
        check(DetachedFreshBatchAdapter.compatibleLanes(lanes),"compatible adjacent lanes refused");
        check(!DetachedFreshBatchAdapter.compatibleLanes(List.of(lane(0))),"singleton accepted");
        check(!DetachedFreshBatchAdapter.compatibleLanes(List.of(lane(0),lane(6))),"scattered lanes accepted");
        check(!DetachedFreshBatchAdapter.compatibleLanes(List.of(lane(0),lane(0))),"duplicate center accepted");
        check(!DetachedFreshBatchAdapter.compatibleLanes(List.of(lanes.getFirst(),new DetachedFreshBatchAdapter.Lane(
                new ChunkPos(1,0),lanes.getFirst().permitted(),1L))),"duplicate permit accepted");
        var withdrawn=lane(1);withdrawn.permitted().set(false);
        check(!DetachedFreshBatchAdapter.compatibleLanes(List.of(lane(0),withdrawn)),"withdrawn capture accepted");
        check(!DetachedFreshBatchAdapter.compatibleLanes(List.of(lane((30_000_000>>4)-2),lane((30_000_000>>4)-1))),
                "border-crossing closure accepted");
        var storage=new FakeStorage();
        var outcomes=new ArrayList<DetachedFreshBatchAdapter.Outcome>();
        var reads=storage.capture(lanes);
        var publisher=new DetachedFreshBatchAdapter.OrderedPublisher(storage,lanes,reads,outcomes::add);
        var a=lanes.get(0).position();var b=lanes.get(1).position();var c=lanes.get(2).position();var d=lanes.get(3).position();
        publisher.accept(c,generated(c));publisher.accept(b,generated(b));
        check(storage.attempted.isEmpty()&&outcomes.isEmpty(),"out of order publication");
        publisher.accept(a,generated(a));lanes.get(3).permitted().set(false);
        publisher.accept(d,generated(d));publisher.finish();
        check(storage.attempted.equals(List.of(a,b)),"speculation overtook stale lane");
        check(outcomes.stream().map(DetachedFreshBatchAdapter.Outcome::disposition).toList().equals(List.of(
                DetachedFreshBatchAdapter.Disposition.READY,DetachedFreshBatchAdapter.Disposition.ORDINARY_REQUERY,
                DetachedFreshBatchAdapter.Disposition.ORDINARY_REQUERY,DetachedFreshBatchAdapter.Disposition.WITHDRAWN)),
                "wrong strict dispositions: "+outcomes);

        var next=List.of(lane(0),lane(1));var race=new FakeStorage();race.cancelUnderLock=true;
        var raceResults=new ArrayList<DetachedFreshBatchAdapter.Outcome>();
        var racing=new DetachedFreshBatchAdapter.OrderedPublisher(race,next,race.capture(next),raceResults::add);
        racing.accept(next.get(1).position(),generated(next.get(1).position()));
        racing.accept(next.get(0).position(),generated(next.get(0).position()));racing.finish();
        check(raceResults.get(0).disposition()==DetachedFreshBatchAdapter.Disposition.WITHDRAWN
                &&raceResults.get(1).disposition()==DetachedFreshBatchAdapter.Disposition.READY,
                "lost storage-lock permit recheck");

        var wrong=new FakeStorage();
        try {
            new DetachedFreshBatchAdapter.OrderedPublisher(wrong,next,wrong.capture(next).reversed(),r->{});
            throw new AssertionError("reordered stamps accepted");
        }catch(IOException expected){}
        var invalid=new DetachedFreshBatchAdapter.OrderedPublisher(wrong,next,wrong.capture(next),r->{});
        try {
            invalid.accept(next.get(0).position(),generated(next.get(1).position()));
            throw new AssertionError("foreign generated position accepted");
        }catch(IOException expected){}
        check(wrong.attempted.isEmpty(),"bad lane write attempted");

        // Actual verified generator assets: preserve owner and immutable source
        // identity, then exercise absent and compatible atomic capture grants.
        if(System.getenv("CALCITE_TEST_VANILLA_BUNDLE")!=null)checkOwner();
        System.out.println("Lane compatibility, strict READY/STALE/WITHDRAWN, order, races, and capture grants exact (fake atomic owner)");
    }

    private static void checkOwner()throws Exception {
        var surfaces=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var carvers=CarverAssets.open(Path.of(System.getenv("CALCITE_TEST_CARVER_ASSETS")));
        var facts=Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS"));
        var bundle=Path.of(System.getenv("CALCITE_TEST_VANILLA_BUNDLE"));
        var structures=StructureAssets.open(Path.of(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS")));
        var templates=StockStructureTemplates.open(bundle);
        var b=new StockWorldGeneration.Structures(structures,JigsawPools.openStock(bundle),templates);
        var owner=StockWorldGeneration.open(settings(),WORLD,surfaces,carvers,facts,b);
        var i=owner.freshBatchInputs().orElseThrow();
        var j=owner.freshBatchInputs().orElseThrow();
        check(i.owner()==owner&&i.source()==j.source()&&i.source().stockOverworldSource()
                &&i.templates()==templates&&i.facts()==j.facts(),"owner input identity changed");
        try {
            new StockWorldGeneration.FreshBatchInputs(owner,
                    ClimateBiomeSource.read(Map.of("type","multi_noise","preset",WORLD)),
                    i.surfaces(),i.carvers(),i.facts(),i.templates());
            throw new AssertionError("foreign but equivalent source accepted");
        }catch(IllegalArgumentException expected){}
        var storage=new FakeStorage();var lanes=List.of(lane(0),lane(1));
        var worldTicks=RankPrefixBatchBench.codec();
        var absent=DetachedFreshBatchAdapter.prepare(owner,storage,worldTicks,lanes,(o,s,t,l)->Optional.empty());
        check(absent.isEmpty(),"unsupported atomic capture not refused");
        var valid=DetachedFreshBatchAdapter.prepare(owner,storage,worldTicks,lanes,(o,s,t,l)->{
            check(o==owner&&s==storage&&t==worldTicks&&l.equals(lanes),"capture lost owner context");
            return Optional.of(storage.capture(l));
        });
        check(valid.isPresent(),"matching stock owner and capture grant refused");
        var outcomes=new ArrayList<DetachedFreshBatchAdapter.Outcome>();
        var prepared=valid.orElseThrow();
        prepared.execute(outcomes::add);
        check(outcomes.size()==2&&outcomes.get(0).disposition()==DetachedFreshBatchAdapter.Disposition.READY
                &&outcomes.get(1).disposition()==DetachedFreshBatchAdapter.Disposition.ORDINARY_REQUERY,
                "generated adapter sibling did not become strictly stale");
        for(int k=0;k<lanes.size();k++){
            var l=lanes.get(k);var ordinary=owner.begin(l.position());
            while(ordinary.advance()){}
            var expected=FreshStockLighting.finish(l.position(),ordinary.take().orElseThrow(),owner.sky(),worldTicks,l.gameTime());
            RankPrefixBatchBench.check(l.position(),owner.level(),expected,storage.generated.get(k));
        }
        try {
            prepared.execute(r->{});
            throw new AssertionError("atomic grant reused");
        }catch(IllegalStateException expected){}
        System.out.println("2/2 full-height stock adapter outputs raw exact; one fake READY and one strict ordinary-requery");
        var withoutTemplates=StockWorldGeneration.open(settings(),WORLD,surfaces,carvers,facts,null);
        check(DetachedFreshBatchAdapter.prepare(withoutTemplates,storage,TICKS,lanes,(o,s,t,l)->{
            throw new AssertionError("unsupported generator reached capture");}).isEmpty(),"missing templates not refused");
    }

    private static CompoundTag settings(){
        var source=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(WORLD)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(WORLD),"biome_source",source));
        var stem=new CompoundTag(Map.of("type",new StringTag(WORLD),"generator",generator));
        return new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(WORLD,stem))));
    }

    private static DetachedFreshBatchAdapter.Lane lane(int x){
        return new DetachedFreshBatchAdapter.Lane(new ChunkPos(x,0),new AtomicBoolean(true),50L+x);
    }

    private static FreshStockLighting.Generated generated(ChunkPos pos)throws Exception {
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:stone")));
        var doc=ChunkNbtDocument.createFull(pos,-4).withSection(ChunkSectionNbt.create(-4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,blocks));
        var fields=new java.util.HashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(fields));
        var loaded=SavedChunkFeed.decodeStock(doc,BOUNDS);
        return new FreshStockLighting.Generated(new FreshStockLighting.Full(loaded.packet(),TICKS.read(pos,doc.tag()),doc),
                doc,List.of(),Map.of());
    }
    private static SavedChunkTicks codec(){
        var names=new SavedChunkTicks.Names(){
            public String name(int kind){throw new AssertionError("fixture has no ticks");}
            public int id(String name){throw new AssertionError("fixture has no ticks");}
        };
        return new SavedChunkTicks(names,names);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
