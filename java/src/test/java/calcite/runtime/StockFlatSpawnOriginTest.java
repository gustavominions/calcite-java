package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;

/** Initial spawn origin stays on the actual current FULL body. Native flat
 * layer reads and scalar category draws, physical writes/reopen and negative
 * controls with no new holder or ticket. */
public final class StockFlatSpawnOriginTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String DIM="minecraft:overworld";
    private static CompoundTag layer(int count,String state){
        return new CompoundTag(Map.of("height",new IntTag(count),"block",new StringTag("minecraft:"+state)));
    }
    private static StockWorldGeneration source(String profile)throws Exception{
        ListTag layers=new ListTag(10,switch(profile){
            case "classic" -> List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block"));
            case "elevated" -> List.of(layer(127,"air"),layer(1,"stone"));
            case "mixed" -> List.of(layer(1,"bedrock"),layer(1,"air"),layer(1,"glass"),layer(1,"stone"),layer(1,"air"),layer(1,"glass"));
            case "empty" -> List.of(layer(1,"air"));
            default -> throw new AssertionError(profile);
        });
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                new CompoundTag(Map.of("layers",layers,"biome",new StringTag("minecraft:plains")))));
        var stem=new CompoundTag(Map.of("type",new StringTag(DIM),"generator",generator));
        var settings=new CompoundTag(Map.of("seed",new LongTag(155),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(DIM,stem))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                null,Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final StockWorldGeneration source;int saves,loads;
        Store(Path dir,StockWorldGeneration source)throws IOException{this.dir=Files.createDirectories(dir);this.source=source;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            loads++;var doc=read(p).orElse(null);
            if(doc==null){
                var cohort=source.begin(p);while(cohort.advance()){}
                var generated=FreshStockLighting.finish(p,cohort.take().orElseThrow(),true,TICKS,0);
                write(generated.document());return Optional.of(generated.full());
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            if(!permit.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("physical stale save");
            write(after);saves++;
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){
            throw new AssertionError("must load physical store");
        }
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,java.util.concurrent.TimeUnit unit){return false;}
    }

    private record Row(String profile,long seed,int x,int z,int height,int y,boolean open,long initial,long category) {
        static Row parse(String text){
            String[] a=text.split("\\t");
            return new Row(a[0],Long.parseLong(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]),Integer.parseInt(a[4]),
                    Integer.parseInt(a[5]),Boolean.parseBoolean(a[6]),Long.parseLong(a[7]),Long.parseLong(a[8]));
        }
        ChunkPos chunk(){return new ChunkPos(x>>4,z>>4);}
    }
    private static final List<ChunkPos> COLS=List.of(new ChunkPos(0,0),new ChunkPos(-1,-1));
    private static void hold(TicketedStockLevel level,ChunkPos at)throws Exception{
        eq(level.holdPregen(at),true);level.settleBetweenTicks();
        StockLocalBlockCommandOwnerTest.load(level,at);level.promoteWaitingBodies();level.settleBetweenTicks();
        eq(level.fullResident(at),true);
    }
    private static Optional<BlockPos> scalar(LiveItemPhysics w,int x,int z,java.util.random.RandomGenerator rng){
        var h=w.surface(x,z);if(h.isEmpty()||h.getAsInt()<w.minY())return Optional.empty();
        int y=w.minY()+rng.nextInt(h.getAsInt()-w.minY()+1);
        var p=new BlockPos(x,y,z);return y>w.minY()&&w.spawnOriginOpen(p)?Optional.of(p):Optional.empty();
    }
    private static void row(Row row,LiveItemPhysics w,boolean nativeExpected){
        var old=new WorldgenRandom.Legacy(row.seed());var next=new WorldgenRandom.Legacy(row.seed());
        eq(row.chunk().x()*16+old.nextInt(16),row.x());eq(row.chunk().z()*16+old.nextInt(16),row.z());
        eq(row.chunk().x()*16+next.nextInt(16),row.x());eq(row.chunk().z()*16+next.nextInt(16),row.z());
        var want=scalar(w,row.x(),row.z(),old);var got=w.initialSpawnOrigin(row.x(),row.z(),next);
        eq(got,want);eq(next.rawSeed(),old.rawSeed());
        if(nativeExpected){
            eq(w.surface(row.x(),row.z()).orElseThrow(),row.height());
            eq(got,row.open()?Optional.of(new BlockPos(row.x(),row.y(),row.z())):Optional.empty());
            eq(next.rawSeed(),row.initial());
        }
    }
    private static final class CallbackRandom extends Random{
        int calls;
        CallbackRandom(long seed){super(seed);}
        @Override public int nextInt(int bound){calls++;return super.nextInt(bound);}
    }
    public static void main(String[] args)throws Exception{
        for(String input:List.of("CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_FEATURE_FACTS","CALCITE_TEST_JIGSAW_BUNDLE"))
            if(System.getenv(input)==null)calcite.test.StandaloneSkip.missing(input);
        var root=Files.createTempDirectory("stock-flat-spawn-origin");
        List<Row> rows;
        if(args.length>0)rows=Files.readAllLines(Path.of(args[0])).stream().map(Row::parse).toList();
        else try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockFlatSpawnOriginTest.class.getResourceAsStream("/calcite/runtime/flat-spawn-origin-native.tsv")),java.nio.charset.StandardCharsets.UTF_8))){
            rows=in.lines().map(Row::parse).toList();
        }
        int cold=0,negative=0,actual=0;
        try{
            for(String profile:List.of("classic","elevated","mixed","empty")){
                var cases=rows.stream().filter(r->r.profile().equals(profile)).toList();eq(cases.size(),192);
                var source=source(profile);var store=new Store(root.resolve(profile),source);
                var bounds=new SavedChunkFeed.Dimension(-64,24,true);
                var images=new HashMap<ChunkPos,byte[]>();
                try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,bounds)){
                    for(var c:COLS){hold(level,c);images.put(c,store.read(c).orElseThrow().bytes());}
                    var w=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
                    for(var r:cases)row(r,w,true);
                    eq(level.spawnOriginProbes(),192L);eq(level.flatSpawnOriginProbes(),192L);
                    for(var c:COLS)eq(Arrays.equals(images.get(c),store.read(c).orElseThrow().bytes()),true);
                    eq(store.saves,0);
                    var custom=new CallbackRandom(9982);
                    eq(w.initialSpawnOrigin(8,8,custom),scalar(w,8,8,new Random(9982)));eq(custom.calls,1);
                    eq(level.spawnOriginProbes(),192L);
                    int priorLoads=store.loads;var unheld=new WorldgenRandom.Legacy(771);long seed=unheld.rawSeed();
                    eq(w.initialSpawnOrigin(20000,-30000,unheld),Optional.empty());eq(unheld.rawSeed(),seed);
                    eq(store.loads,priorLoads);eq(level.spawnOriginProbes(),192L);negative+=2;
                    if(profile.equals("elevated")){
                        // Real edit and exact restore: even restored rows remain CF_LIVE on this holder.
                        var r=cases.stream().filter(q->q.chunk().equals(CENTER)).findFirst().orElseThrow();
                        var p=new BlockPos(r.x(),63,r.z());
                        var play=new LivePlayWorld(level,true,e->{});int stone=level.block(p).orElseThrow();
                        long stamp=level.fullResidencyOrder(CENTER);
                        play.replace(p,0,2);
                        for(var q:cases)if(q.chunk().equals(CENTER))row(q,w,false);
                        eq(level.flatSpawnOriginProbes(),192L);
                        play.replace(p,stone,2);
                        for(var q:cases)if(q.chunk().equals(CENTER))row(q,w,true);
                        eq(level.flatSpawnOriginProbes(),192L);eq(level.fullResidencyOrder(CENTER),stamp);
                        eq(level.spawnOriginProbes(),384L);eq(store.saves>=2,true);
                        eq(source.matchesDryFlatGround(SavedChunkFeed.decodeStock(store.read(CENTER).orElseThrow(),bounds).world()),true);
                    }
                    // Actual existing category dispatch flows through the owner with a closed native pick.
                    var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
                    if(bundle!=null){
                        var mobs=new LiveResidentMobs(w,()->{throw new AssertionError("closed origin constructed mob");},UUID::randomUUID,new HashSet<>());
                        var spawner=new LiveNaturalSpawning(w,mobs,StockSpawnSettings.load(Path.of(bundle)));
                        for(var q:cases)if(!q.open()){
                            var rand=new StockLevelRandom(q.seed());
                            eq(spawner.attempt(q.chunk(),"monster",List.of(new Vec3(64,0,8)),Set.copyOf(COLS),0,1,rand,c->{},new int[1]),0);
                            eq(rand.snapshot().seed(),q.initial());actual++;
                        }
                    }
                }
                // Fresh owner, actual saved Anvil body and cold probe.
                Store reopened=new Store(root.resolve(profile),source);
                try(var level=new TicketedStockLevel(2,1,reopened,source,new Immediate(),true,TICKS,()->0L,bounds)){
                    for(var c:COLS)hold(level,c);
                    var w=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
                    for(var r:cases){row(r,w,true);cold++;}
                    eq(level.spawnOriginProbes(),192L);eq(level.flatSpawnOriginProbes(),192L);
                    eq(reopened.loads,2);eq(reopened.saves,0);
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(rows.size(),768);eq(cold,768);eq(actual,399);eq(negative,8);
        System.out.println(rows.size()+" native origin rows; "+cold+" physical cold rows, "+actual+" production closed category dispatches, "+negative+
                " unsupported/unheld controls, 192 mixed-live reads across actual edits/restoration; no extra load or draw");
    }
}
