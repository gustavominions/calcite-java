package calcite.runtime;

import calcite.world.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.game.ChunkTickets;
import java.util.zip.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Real fresh flat worlds: completion observations own the publication launch, never recorded bytes. */
public final class StockGeneratedPublicationReplayTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(40,40),B=new ChunkPos(43,40),C=new ChunkPos(50,50);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    record Cut(long a,long b,String packetA,String packetB,List<ChunkPos> sent,List<String> transport){}
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null)StandaloneSkip.missing("stock play assets");
        var assets=Path.of(env);var root=Files.createTempDirectory("generated-publication-replay");
        try{
            if(args.length==1&&args[0].equals("proto-only")){stockSavedProto(root,assets);return;}
            var live=root.resolve("live");var copy=root.resolve("copy");var log=root.resolve("fresh.input");
            StockWorldInitializer.createFlat(live,assets,42);
            ReplayWorldSnapshot.capture(live,ReplayWorldSnapshot.beside(log));
            ReplayWorldSnapshot.materialize(ReplayWorldSnapshot.beside(log),copy);
            var record=new ArrayList<Cut>();var replay=new ArrayList<Cut>();
            try(var tape=ReplayInputTape.recordStockViewAudit(log);var owner=new Owner(live,assets,tape)){
                for(int t=1;t<=6;t++){tape.tick(t);owner.step(t,false);record.add(owner.cut());}
                tape.stockShutdown(true,List.of());
            }
            var issues=new ArrayList<StockCompletionReceipt>();
            for(var raw:CalciteInputLog.decode(Files.readAllBytes(log)).records())
                if(raw.tag()==StockCompletionReceipt.TAG){
                    var receipt=StockCompletionReceipt.decode(raw.body());
                    if(receipt.state()==StockCompletionReceipt.State.ISSUED)issues.add(receipt);
                }
            check(issues.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.FULL_PREPARED).map(StockCompletionReceipt::position).toList().equals(List.of(A,B,C)),
                    "fresh generation identity count");
            check(issues.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.PUBLISH_FULL).map(StockCompletionReceipt::position).toList().equals(List.of(A,B)),
                    "withdrawn generation launched publication or accepted order changed");
            for(var publish:issues)if(publish.kind()==StockWorkReceipt.JobKind.PUBLISH_FULL){
                var generation=issues.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.FULL_PREPARED&&r.position().equals(publish.position())).findFirst().orElseThrow();
                check(generation.serial()<publish.serial()&&generation.holder()==publish.holder()&&generation.epoch()==publish.epoch(),
                        "publication belongs to different generated holder");
            }
            try(var tape=ReplayInputTape.replay(log);var owner=new Owner(copy,assets,tape)){
                check(tape.recordedStagedFull(),"fresh pipeline marker missing");
                tape.enableStockAuditReplay();
                tape.replayTicks((time,input)->{owner.step((int)time,true);replay.add(owner.cut());},r->{});
                check(tape.differences()==0,"fresh actual replay differs");
            }
            check(record.equals(replay)&&record.get(2).a()!=0&&record.get(2).b()==0&&record.get(3).b()>record.get(2).a()&&
                    record.get(2).sent().equals(List.of(A))&&record.get(3).sent().equals(List.of(A,B)),
                    "physical FULL publication order differs");
            for(var pos:List.of(A,B)){
                var before=read(live,pos).orElseThrow();var after=read(copy,pos).orElseThrow();
                check(Arrays.equals(before,after),"cold generated MCA differs "+pos);
            }
            check(read(live,C).isEmpty()&&read(copy,C).isEmpty(),"withdrawn early generation wrote terrain");
            stockSavedProto(root,assets);
            System.out.printf("two real fresh generated FULLs / physical MCA exact, 3 staged jobs + 2 publication jobs, reversed early workers and retired generation, %d packet bytes identical%n",
                    (record.get(3).packetA().length()+record.get(3).packetB().length())/2);
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static final ChunkPos RESUME=emptySpawnAt(70),PROMOTE=emptySpawnAt(100);
    private static ChunkPos emptySpawnAt(int start){
        for(int x=start;x<start+10;x++){
            var random=WorldgenRandom.legacy(0);random.setDecorationSeed(42L,x<<4,40<<4);
            if(random.nextFloat()>=.1f)return new ChunkPos(x,40);
        }
        throw new AssertionError("no exact empty initial-spawn witness");
    }
    /** The same real terrain-stage fixture used by DecoratedBorderTest, with
     * disjoint dependency neighborhoods and no additional source families. */
    private static void stockSavedProto(Path root,Path assets)throws Exception{
        var live=Files.createDirectory(root.resolve("proto-live"));
        var copy=root.resolve("proto-copy");var log=root.resolve("proto.input");
        SavedWorldStartTest.setUp(live);
        var settings=live.resolve("data/minecraft/world_gen_settings.dat");
        NbtCodec.Named named;
        try(var in=new GZIPInputStream(Files.newInputStream(settings))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
        var wrap=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)wrap.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",
                new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),
                        "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void"))))))));
        data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)0));wrap.put("data",new CompoundTag(data));
        try(var out=new GZIPOutputStream(Files.newOutputStream(settings))){
            out.write(NbtCodec.writeNamed(new NbtCodec.Named(named.name(),new CompoundTag(wrap))));
        }
        var folder=live.resolve("dimensions/minecraft/overworld/region");
        var reg=VanillaWorldRegistries.v26_4_1();
        var quiet=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),reg.biomes().decode(new StringTag("minecraft:the_void")));
        var keep=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
        keep.set(3,6,5,reg.blockStates().decode(new StringTag("minecraft:gold_block")));
        var marker=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),keep);
        var neighbors=new LinkedHashMap<ChunkPos,byte[]>();
        for(var center:List.of(RESUME,PROMOTE)){
            for(var at:FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1))){
                var doc=ChunkNbtDocument.createFull(at,-4);
                var fields=new LinkedHashMap<>(doc.tag().children());
                if(at.equals(center)){
                    fields.put("status",new StringTag("minecraft:terrain"));fields.put("fixture:kept",new IntTag(73));
                    var heights=new BitStorage(9,256);heights.set(5,149);
                    fields.put("Heightmaps",new CompoundTag(Map.of("WORLD_SURFACE",new LongArrayTag(heights.words()))));
                }else fields.put("isLightOn",new ByteTag((byte)1));
                var layers=new ArrayList<Tag>();
                for(int y=-4;y<20;y++){
                    var layer=at.equals(center)&&y==4?marker:ChunkSectionNbt.create(y);
                    if(at.equals(center)){
                        var resolved=new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.biomes().size(),quiet.get(0));
                        if(y==4)resolved.set(3,6,5,reg.biomes().decode(new StringTag("minecraft:beach")));
                        layer=layer.withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),resolved);
                    }
                    layers.add(layer.withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes(),quiet).tag());
                }
                fields.put("sections",new ListTag(10,layers));var written=doc.withTag(new CompoundTag(fields));
                try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
                    written.writeTo(region,AnvilCompression.DEFLATE,12);
                }
                if(!at.equals(center))neighbors.put(at,read(live,at).orElseThrow());
            }
        }
        var original=new LinkedHashMap<ChunkPos,byte[]>();
        for(var at:List.of(RESUME,PROMOTE))original.put(at,read(live,at).orElseThrow());
        ReplayWorldSnapshot.capture(live,ReplayWorldSnapshot.beside(log));ReplayWorldSnapshot.materialize(ReplayWorldSnapshot.beside(log),copy);
        var first=new ArrayList<Cut>();var second=new ArrayList<Cut>();
        try(var tape=ReplayInputTape.recordStockViewAudit(log);var owner=new ProtoOwner(live,assets,tape,original)){
            for(int tick=1;tick<=5;tick++){tape.tick(tick);owner.step(tick,false);first.add(owner.cut());}
            tape.stockShutdown(true,List.of());
        }
        var jobs=new ArrayList<StockCompletionReceipt>();
        for(var raw:CalciteInputLog.decode(Files.readAllBytes(log)).records())if(raw.tag()==StockCompletionReceipt.TAG){
            var got=StockCompletionReceipt.decode(raw.body());if(got.state()==StockCompletionReceipt.State.ISSUED)jobs.add(got);
        }
        var sources=jobs.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.PUBLISH_RESUME||r.kind()==StockWorkReceipt.JobKind.PUBLISH_PROMOTE).toList();
        check(sources.size()==2&&sources.get(0).kind()==StockWorkReceipt.JobKind.PUBLISH_RESUME&&sources.get(0).position().equals(RESUME)&&
                sources.get(1).kind()==StockWorkReceipt.JobKind.PUBLISH_PROMOTE&&sources.get(1).position().equals(PROMOTE),"did not exercise actual saved resume and held decorated promotion: "+sources);
        for(var pub:sources){
            var prep=jobs.stream().filter(j->j.kind()==StockWorkReceipt.JobKind.FULL_PREPARED&&j.position().equals(pub.position())).findFirst().orElseThrow();
            check(prep.serial()<pub.serial()&&prep.holder()==pub.holder()&&prep.epoch()==pub.epoch(),"wrong saved preparation publication owner");
        }
        try(var tape=ReplayInputTape.replay(log);var owner=new ProtoOwner(copy,assets,tape,original)){
            check(tape.recordedPreparedFull(),"new saved publication marker absent");
            tape.enableStockAuditReplay();
            tape.replayTicks((tick,input)->{owner.step((int)tick,true);second.add(owner.cut());},r->{});
            check(tape.differences()==0,"saved proto replay differs");
        }
        check(first.equals(second)&&first.get(3).a()!=0&&first.get(3).b()==0&&first.get(4).b()>first.get(3).a(),"saved proto actual order differs");
        for(var at:List.of(RESUME,PROMOTE)){
            byte[] actual=read(live,at).orElseThrow();
            check(Arrays.equals(actual,read(copy,at).orElseThrow())&&!Arrays.equals(actual,original.get(at)),"saved proto physical result differs "+at);
            var doc=ChunkNbtDocument.read(actual);
            check(doc.status().orElseThrow().equals("minecraft:full")&&doc.tag().children().get("fixture:kept").equals(new IntTag(73)),"saved marker lost");
        }
        for(var e:neighbors.entrySet())check(Arrays.equals(e.getValue(),read(live,e.getKey()).orElseThrow())&&Arrays.equals(e.getValue(),read(copy,e.getKey()).orElseThrow()),"saved dependency was changed "+e.getKey());
        System.out.printf("actual saved terrain resume/held border promotion: two publication jobs ordered, two cold MCA exact, %d physical neighbors unchanged, %d packet bytes equal%n",
                neighbors.size(),(first.get(4).packetA().length()+first.get(4).packetB().length())/2);
    }
    private static final class ProtoOwner implements AutoCloseable{
        final Path root;final SavedWorldStart save;final TicketedStockLevel level;final Queued work=new Queued();
        final PlayerChunkWorkQueue queue;final Map<ChunkPos,byte[]> original;
        ProtoOwner(Path world,Path assets,ReplayInputTape tape,Map<ChunkPos,byte[]> original)throws IOException{
            root=world;this.original=original;save=SavedWorldStart.open(world);
            var generator=save.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
            var settings=StockPregenTasksTest.payload(root.resolve("data/minecraft/world_gen_settings.dat"));
            var storage=save.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            level=new TicketedStockLevel(2,2,storage,generator,work,true,TICKS,()->0L,BOUNDS);
            level.bindStockReadyAudit(tape,DIM);level.bindStockCompletionAudit();queue=new PlayerChunkWorkQueue(level);
        }
        void poll(){queue.advance(0,(at,failure)->{throw new UncheckedIOException(failure);});}
        void unchanged(ChunkPos at)throws IOException{
            check(Arrays.equals(original.get(at),read(root,at).orElseThrow()),"saved proto physically changed before publication owner "+at);
        }
        void step(int tick,boolean eager)throws IOException{
            switch(tick){
                case 1->{
                    level.restoreTickets(List.of(new TicketSavedData.Restored(PROMOTE,new ChunkTickets.Ticket(ChunkTickets.Type.PREGEN,34))));
                    level.settleBetweenTicks();check(level.startWork(PROMOTE,true),"actual decorated border not admitted");
                    if(eager)work.all();unchanged(PROMOTE);
                }
                case 2->{
                    if(!eager)work.all();level.startWork(PROMOTE,false);unchanged(PROMOTE);
                    check(level.holdPregen(RESUME)&&level.holdPregen(PROMOTE),"saved FULL holders not admitted");level.settleBetweenTicks();
                    check(level.startWork(RESUME,true)&&level.startWork(PROMOTE,true)&&work.jobs.size()==2,"actual saved preparations not admitted");
                    if(eager){work.last();work.first();}unchanged(RESUME);unchanged(PROMOTE);
                }
                case 3->{
                    if(!eager)work.first();unchanged(RESUME);unchanged(PROMOTE);
                    poll();check(!level.fullResident(RESUME)&&!level.fullResident(PROMOTE),"saved preparation leaked FULL");
                    if(eager)work.all();
                }
                case 4->{
                    if(!eager)work.all();poll();
                    check(level.fullResident(RESUME)&&!level.fullResident(PROMOTE),"later saved proto bypassed owner acceptance");
                    if(eager)work.all();
                }
                case 5->{if(!eager)work.all();poll();check(level.fullResident(RESUME)&&level.fullResident(PROMOTE),"saved publication failed");}
                default->throw new AssertionError();
            }
        }
        Cut cut(){return new Cut(level.fullResidencyOrder(RESUME),level.fullResidencyOrder(PROMOTE),packet(RESUME),packet(PROMOTE),List.of(),List.of());}
        String packet(ChunkPos at){return level.full(at).map(f->{try{return HexFormat.of().formatHex(f.packet().encode());}catch(IOException error){throw new UncheckedIOException(error);}}).orElse("");}
        @Override public void close()throws IOException{try{level.close();}finally{save.close();}}
    }
    private static Optional<byte[]> read(Path root,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ())){return file.read(at);}
        catch(NoSuchFileException missing){return Optional.empty();}
    }
    private static final class Queued extends AbstractExecutorService {
        final ArrayDeque<Runnable> jobs=new ArrayDeque<>();
        void first(){jobs.removeFirst().run();}
        void last(){jobs.removeLast().run();}
        void all(){while(!jobs.isEmpty())first();}
        public void execute(Runnable job){jobs.addLast(job);}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){var jobsLeft=List.copyOf(jobs);jobs.clear();return jobsLeft;}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
    private static final class Owner implements AutoCloseable{
        final Path root;final SavedWorldStart save;final TicketedStockLevel level;final Queued work=new Queued();
        final PlayerChunkWorkQueue queue;
        final SavedChunkViewSource source;final PlayerChunkView view;
        final ArrayList<ChunkPos> sent=new ArrayList<>();
        final ArrayList<String> transport=new ArrayList<>();
        Owner(Path world,Path assets,ReplayInputTape tape)throws IOException{
            root=world;save=SavedWorldStart.open(world);
            var generator=save.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
            var settings=StockPregenTasksTest.payload(root.resolve("data/minecraft/world_gen_settings.dat"));
            var storage=save.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            level=new TicketedStockLevel(2,2,storage,generator,work,true,TICKS,()->0L,BOUNDS);
            level.bindStockReadyAudit(tape,DIM);level.bindStockCompletionAudit();
            queue=new PlayerChunkWorkQueue(level);
            source=level.view();source.audit(new StockViewReceipt.Writer(tape,1,DIM));
            view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        }
        void poll(){queue.advance(0,(at,failure)->{throw new UncheckedIOException(failure);});}
        void step(int t,boolean eager)throws IOException{
            switch(t){
                case 1->{
                    view.track(new PlayerChunkView.View(A,2),true);
                    check(level.holdPregen(A)&&level.holdPregen(B),"fresh real holders");level.settleBetweenTicks();
                    check(level.startWork(A,true)&&level.startWork(B,true)&&work.jobs.size()==2,"missing actual real generation jobs");
                    if(eager){work.last();work.first();}
                    check(read(root,A).isEmpty()&&read(root,B).isEmpty(),"early generation wrote a physical body before owner acceptance");
                }
                case 2->{
                    if(!eager)work.first();
                    check(read(root,A).isEmpty()&&read(root,B).isEmpty(),"generation wrote before its actual observation");
                    poll();check(!level.fullResident(A)&&!level.fullResident(B),"immutable result sent before publish");
                    if(eager)work.all();
                    check(!level.fullResident(A)&&!level.fullResident(B),"early physical publication escaped observation");
                }
                case 3->{
                    if(!eager)work.all();poll();
                    check(level.fullResident(A)&&!level.fullResident(B),"later generated body bypassed recorded publication");
                    if(eager)work.all();
                }
                case 4->{
                    if(!eager)work.all();poll();check(level.fullResident(A)&&level.fullResident(B),"actual publication did not finish");
                }
                case 5->{
                    check(level.holdPregen(C),"retiring fresh demand");level.settleBetweenTicks();
                    check(level.startWork(C,true),"retiring generation not admitted");
                    if(eager)work.all();
                    check(read(root,C).isEmpty(),"withdrawn early generation wrote before owner acceptance");
                }
                case 6->{
                    check(level.unholdPregen(C),"fresh generation withdrawal");level.settleBetweenTicks();
                    if(!eager)work.all();
                    level.settleBetweenTicks();
                    check(!level.fullResident(C)&&read(root,C).isEmpty(),"withdrawn stage published");
                }
                default->throw new AssertionError();
            }
            source.pumpStock(view,1);
            final int before=sent.size();
            BoundedPlayTranscript.sendStockChunkBatches(view,A,()->true,batch->{
                // Same sender and accepted batch source as a live connection; an
                // accepted batch does not get any data from the recording.
                for(var bytes:batch.packets())transport.add(HexFormat.of().formatHex(bytes));
                sent.addAll(batch.chunks());source.acceptedBatch(batch.chunks());
            });
            if(sent.size()!=before)view.batchReceived(30);
        }
        Cut cut(){return new Cut(level.fullResidencyOrder(A),level.fullResidencyOrder(B),packet(A),packet(B),List.copyOf(sent),List.copyOf(transport));}
        String packet(ChunkPos at){return level.full(at).map(f->{try{return HexFormat.of().formatHex(f.packet().encode());}catch(IOException failure){throw new UncheckedIOException(failure);}}).orElse("");}
        @Override public void close()throws IOException{try{source.close();level.close();}finally{save.close();}}
    }
}
