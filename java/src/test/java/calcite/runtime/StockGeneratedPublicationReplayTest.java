package calcite.runtime;

import calcite.world.*;
import calcite.test.StandaloneSkip;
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
            check(issues.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.FULL_STAGED).map(StockCompletionReceipt::position).toList().equals(List.of(A,B,C)),
                    "fresh generation identity count");
            check(issues.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.PUBLISH_FULL).map(StockCompletionReceipt::position).toList().equals(List.of(A,B)),
                    "withdrawn generation launched publication or accepted order changed");
            for(var publish:issues)if(publish.kind()==StockWorkReceipt.JobKind.PUBLISH_FULL){
                var generation=issues.stream().filter(r->r.kind()==StockWorkReceipt.JobKind.FULL_STAGED&&r.position().equals(publish.position())).findFirst().orElseThrow();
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
            System.out.printf("two real fresh generated FULLs / physical MCA exact, 3 staged jobs + 2 publication jobs, reversed early workers and retired generation, %d packet bytes identical%n",
                    (record.get(3).packetA().length()+record.get(3).packetB().length())/2);
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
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
