package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import java.util.concurrent.atomic.AtomicInteger;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;

/** Actual native resolved precipitation source on generated, saved and live
 * stock FULL holders, real writes and cold reopen. */
public final class StockPrecipitationResolvedTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String DIM="minecraft:overworld";
    private static CompoundTag layer(int count,String state){
        return new CompoundTag(Map.of("height",new IntTag(count),"block",new StringTag("minecraft:"+state)));
    }
    private static StockWorldGeneration source(String profile)throws Exception{
        var layers=new ListTag(10,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"stone")));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                new CompoundTag(Map.of("layers",layers,"biome",new StringTag("minecraft:"+profile)))));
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

    private static final ChunkPos FLAT=new ChunkPos(-1,0),SAVED=new ChunkPos(0,-1),LIVE=new ChunkPos(0,0);
    private static final List<ChunkPos> COLS=List.of(FLAT,SAVED,LIVE);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final String[] STATES={"water","stone","cauldron","water_cauldron","powder_snow_cauldron","lava_cauldron","ice"};
    private record Row(String profile,boolean wet,int cx,int cz,int x,int z,int top,int before,int beforeAbove,int after,int above,long seed,long terminal){
        static Row parse(String text){
            String[] a=text.split("\\t");
            return new Row(a[0],Boolean.parseBoolean(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]),
                    Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6]),Integer.parseInt(a[7]),
                    Integer.parseInt(a[8]),Integer.parseInt(a[9]),Integer.parseInt(a[10]),Long.parseLong(a[11]),Long.parseLong(a[12]));
        }
        ChunkPos chunk(){return new ChunkPos(cx,cz);}
        BlockPos below(){return new BlockPos(x,top-1,z);}
        BlockPos abovePos(){return new BlockPos(x,top,z);}
    }
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void hold(TicketedStockLevel level,ChunkPos at)throws Exception{
        eq(level.holdPregen(at),true);level.settleBetweenTicks();
        StockLocalBlockCommandOwnerTest.load(level,at);level.promoteWaitingBodies();level.settleBetweenTicks();
        eq(level.fullResident(at),true);
    }
    private static void modify(LivePlayWorld play,ChunkPos at)throws Exception{
        for(int i=0;i<STATES.length;i++)if(i!=1){
            var pos=new BlockPos(at.x()*16+2+2*i,-61,at.z()*16+2);
            eq(play.replace(pos,id(STATES[i]),2).isPresent(),true);
        }
    }
    private static LiveFluidWorld fluids(LivePlayWorld world,StockWorldGeneration source)throws Exception{
        return new LiveFluidWorld(world,MovementShapeCatalog.builtin(),source.stockFluidFacts(),new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected drop");}
            public void event(BlockPos p,int id,int data){throw new AssertionError("unexpected event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected feedback");}
        },new WorldgenRandom.Legacy(19),1,2,false,true,false);
    }
    public static void main(String[] args)throws Exception{
        for(String input:List.of("CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_FEATURE_FACTS","CALCITE_TEST_JIGSAW_BUNDLE"))
            if(System.getenv(input)==null)calcite.test.StandaloneSkip.missing(input);
        var root=Files.createTempDirectory("stock-resolved-precipitation");
        List<Row> rows;
        if(args.length>0)rows=Files.readAllLines(Path.of(args[0])).stream().map(Row::parse).toList();
        else try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockPrecipitationResolvedTest.class.getResourceAsStream("/calcite/runtime/precipitation-resolved-native.tsv")),java.nio.charset.StandardCharsets.UTF_8))){
            rows=in.lines().map(Row::parse).toList();
        }
        var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_JIGSAW_BUNDLE")));
        int cold=0,changed=0,callbacks=0,flatReceipts=0,clearWarm=0,actual=0;
        try{
            for(String profile:List.of("plains","snowy_plains","desert")){
                var cases=rows.stream().filter(r->r.profile().equals(profile)).toList();eq(cases.size(),42);
                var source=source(profile);Path dir=root.resolve(profile);
                var store=new Store(dir,source);
                // Actual saved body before the test's ordinary cut (as native Body.Saved).
                try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                    hold(level,SAVED);modify(new LivePlayWorld(level,true,e->{}),SAVED);
                }
                store=new Store(dir,source);
                var finalCells=new LinkedHashMap<BlockPos,Integer>();
                var faceReceipts=new AtomicInteger();var rainReads=new AtomicInteger();
                AtomicBoolean wet=new AtomicBoolean();
                try(var level=new TicketedStockLevel(2,1,store,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                    for(var c:COLS)hold(level,c);
                    List<String> writes=new ArrayList<>();
                    var play=new LivePlayWorld(level,true,e->{
                        if(e.block()!=null){var p=calcite.world.BlockPos.unpack(e.block().packedPosition());writes.add(p.x()+","+p.y()+","+p.z());}
                    });
                    modify(play,LIVE);writes.clear();
                    var physical=store;
                    var weather=new LivePrecipitation(level,play,fluids(play,source),climate,63,()->{rainReads.incrementAndGet();return wet.get();},()->1);
                    weather.stockReadReceipts();
                    weather.cauldronVibrations((p,b,a)->{
                        try{
                            var doc=physical.read(new ChunkPos(p.x()>>4,p.z()>>4)).orElseThrow();
                            eq(SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15),a);
                            eq(LivePrecipitation.validFill(b,a),true);faceReceipts.incrementAndGet();
                        }catch(IOException e){throw new UncheckedIOException(e);}
                    });
                    for(var q:cases){
                        wet.set(q.wet());
                        var full=level.editable(q.chunk()).orElseThrow().world();
                        eq(full.height(WorldChunk.Heightmap.MOTION_BLOCKING,q.x()&15,q.z()&15),q.top());
                        eq(play.state(q.below()).orElseThrow(),q.before());eq(play.state(q.abovePos()).orElseThrow(),q.beforeAbove());
                        long stamp=level.fullResidencyOrder(q.chunk()),prior=level.precipitationResolved();int beforeReads=rainReads.get(),beforeWrites=writes.size();
                        level.clearResidentReadSlots();
                        var r=new StockLevelRandom(q.seed());weather.tick(q.x(),q.z(),r);
                        eq(r.snapshot().seed(),q.terminal());eq(rainReads.get(),beforeReads+1);
                        eq(level.precipitationResolved(),prior+1);eq(level.fullResidencyOrder(q.chunk()),stamp);
                        eq(play.state(q.below()).orElseThrow(),q.after());eq(play.state(q.abovePos()).orElseThrow(),q.above());
                        eq(level.residentReadStatusSlots().stream().map(s->(s.biome()?"b":"f")+ChunkPos.unpack(s.key())).toList(),
                                List.of("b"+q.chunk(),"f"+q.chunk()));
                        boolean differs=q.before()!=q.after()||q.beforeAbove()!=q.above();
                        if(differs){if(writes.size()==beforeWrites)throw new AssertionError("missing actual physical publication");changed++;}
                        else eq(writes.size(),beforeWrites);
                        finalCells.put(q.below(),q.after());finalCells.put(q.abovePos(),q.above());actual++;
                    }
                    eq(level.precipitationResolved(),42L);
                    eq(rainReads.get(),42);
                    long c=level.precipitationClearWarm();
                    eq(c,profile.equals("snowy_plains")?0L:21L);clearWarm+=c;
                    long f=level.precipitationFlatResolved();eq(f>=7&&f<=14,true);flatReceipts+=f;
                    // Never create missing FULL/BIOMES or draw on fallback.
                    int loads=store.loads;var absent=new StockLevelRandom(7);long absentSeed=absent.snapshot().seed();
                    weather.tick(20000,-30000,absent);
                    eq(absent.snapshot().seed(),absentSeed);eq(store.loads,loads);eq(rainReads.get(),42);eq(level.precipitationResolved(),42L);
                    if(profile.equals("plains")){
                        // Native CF_LIVE is sticky even when same uniform rows restored.
                        var p=new BlockPos(FLAT.x()*16+1,-61,1);int original=play.state(p).orElseThrow();
                        play.replace(p,id("glass"),2);play.replace(p,original,2);
                        wet.set(false);weather.tick(FLAT.x()*16+1,1,new StockLevelRandom(13));
                        eq(level.precipitationFlatResolved(),f);eq(level.precipitationResolved(),43L);
                    }
                    callbacks+=faceReceipts.get();
                    for(var cell:finalCells.entrySet()){
                        var p=cell.getKey();var doc=store.read(new ChunkPos(p.x()>>4,p.z()>>4)).orElseThrow();
                        eq(SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15),cell.getValue());
                    }
                }
                var reopened=new Store(dir,source);
                try(var level=new TicketedStockLevel(2,1,reopened,source,new Immediate(),true,TICKS,()->0L,BOUNDS)){
                    for(var c:COLS)hold(level,c);
                    var play=new LivePlayWorld(level,true,e->{});
                    for(var cell:finalCells.entrySet()){eq(play.state(cell.getKey()).orElseThrow(),cell.getValue());cold++;}
                    eq(reopened.loads,3);eq(reopened.saves,0);
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(actual,126);eq(clearWarm,42);eq(callbacks,8);eq(changed,19);
        System.out.println(actual+" native resolved weather turns, "+flatReceipts+" unchanged flat receipts, "+clearWarm+
                " warm-clear early exits, "+changed+" physical writes, "+callbacks+" post-commit fill callbacks, "+cold+" cold cells; signed current holders, untouched RNG");
    }
}
