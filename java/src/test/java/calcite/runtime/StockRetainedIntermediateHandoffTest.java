package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets;
import calcite.test.StandaloneSkip;
import calcite.world.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static calcite.runtime.StockRetainedSectionReceiverTest.*;

/** Native actual completed decoration order over the production worker queue
 * and owner barrier. The center remains a private FINISH result; existing
 * FULL publication and default generator admission are not changed. */
public final class StockRetainedIntermediateHandoffTest {
    private static final ChunkTickets.Type TYPE=ChunkTickets.Type.FAR_VIEW;
    private record NativeEvents(List<ChunkPos> decorations,Map<ChunkPos,List<String>> sets){}
    private static NativeEvents nativeEvents()throws Exception{
        var path=Path.of("java/docs/evidence/native-retained-stage-trace.txt");
        if(!Files.exists(path))path=Path.of("docs/evidence/native-retained-stage-trace.txt");
        var decorations=new ArrayList<ChunkPos>();var sets=new LinkedHashMap<ChunkPos,List<String>>();
        for(String row:Files.readAllLines(path))if(row.startsWith("D|")){
            var r=row.split("\\|");decorations.add(new ChunkPos(Integer.parseInt(r[1]),Integer.parseInt(r[2])));
        }
        for(String row:new String(resource("retained-stock-section-sets.tsv.gz"),StandardCharsets.UTF_8).split("\n")){
            var r=row.split("\\|");var p=new ChunkPos(Integer.parseInt(r[1]),Integer.parseInt(r[2]));
            sets.computeIfAbsent(p,unused->new ArrayList<>()).add(row);
        }
        need(decorations.size()==93&&sets.size()==6,"actual native completion fixture");
        return new NativeEvents(List.copyOf(decorations),Map.copyOf(sets));
    }
    private static void setupSparse(Path root,byte[] original)throws Exception{
        setup(root,original);
        // The generic saved-world fixture seeds the spawn square. This
        // source owns exactly one saved exterior holder, not those other
        // physical chunks. Remove them in the private test world only.
        for(int rx=-1;rx<=0;rx++)for(int rz=-1;rz<=0;rz++){
            try(var file=AnvilRegionFile.open(region(root),rx,rz,false)){
                for(int x=Math.max(-3,rx<<5);x<=Math.min(3,(rx<<5)+31);x++)
                    for(int z=Math.max(-3,rz<<5);z<=Math.min(3,(rz<<5)+31);z++){
                        var at=new ChunkPos(x,z);if(!at.equals(OLD))file.clear(at,1);
                    }
            }
        }
    }
    private static void occupiedCutRefusal(Path root,StockWorldGeneration stock,byte[] original)throws Exception{
        setup(root,original);var graph=new ChunkDistanceManager();
        try(var workers=Executors.newSingleThreadExecutor();var world=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(graph,world.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                stock,workers,true,TICKS,()->42L,BOUNDS,p->{},e->{})){
            demand(graph,CENTER);
            need(chunks.beginRetainedSectionJob(CENTER,ChunkNbtDocument.read(original)).isEmpty()&&chunks.buffered()==0,
                    "another saved slot acquired single-retained work");
            need(Arrays.equals(disk(root),original),"occupied cut mutated physical neighbor");
        }
    }
    private static void demand(ChunkDistanceManager graph,ChunkPos at){
        graph.addTicket(at.pack(),new ChunkTickets.Ticket(TYPE,33));while(graph.update()){}
    }
    private static StockWorldGeneration.RetainedDecorationCompletion awaitEvent(LiveDecorationJobs.RetainedJob job)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        for(;;){
            var event=job.completion();if(event!=null)return event;
            if(job.workerDone().isDone())throw new AssertionError("missing next actual decoration");
            if(System.nanoTime()>until)throw new AssertionError("retained worker did not arrive at barrier");
            Thread.sleep(1);
        }
    }
    private static void loadActual(TicketedStockChunks chunks,ChunkDistanceManager graph)throws Exception{
        demand(graph,OLD);long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        do{chunks.advance(OLD,true);if(chunks.ready(OLD).isPresent())return;Thread.sleep(1);}
        while(System.nanoTime()<until);
        throw new AssertionError("ordinary stock source did not arrive");
    }
    private static List<String> rows(StockWorldGeneration.RetainedDecorationCompletion event){
        var p=event.decoration().decoration();
        return event.decoration().sets().stream().map(s->"E|"+p.x()+"|"+p.z()+"|"+s.x()+"|"+s.y()+"|"+s.z()+"|"+s.state()).toList();
    }
    private static void checkPrefix(TicketedStockChunks chunks,WorldChunk expected,
            Map<calcite.world.BlockPos,Integer> written)throws Exception{
        var actual=chunks.editable(OLD).orElseThrow().world();
        need(actual.blockVersion()==expected.blockVersion(),"prefix version "+actual.blockVersion()+" vs "+expected.blockVersion());
        for(var row:written.entrySet()){
            var p=row.getKey();
            need(actual.block(p.x()&15,p.y(),p.z()&15)==row.getValue(),"prefix changed or reordered");
        }
    }
    private static void finishCheck(TicketedStockChunks chunks,LiveDecorationJobs.RetainedJob job)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(!job.finished().isDone()&&System.nanoTime()<until){chunks.pollRetainedSectionJobs();Thread.sleep(1);}
        var result=job.finished().get(1,TimeUnit.SECONDS);
        need(result!=null&&result.stream()==job.stream()&&result.completedDecorations()==93&&result.columns().size()==9,
                "FINISH did not follow all actual completions");
        var lit=FreshStockLighting.finish(CENTER,result.columns(),true,TICKS,42);
        need(
            sha(lit.document().bytes()).equals("6a8022ae81ea9e561299375672b09a3fe2af3dfabf0cb712e0ae25c9812715d9")&&
            sha(lit.full().packet().encode()).equals("e78fbfe945c44fd87aeb4a7a53b61838b5742927fd77f1c01a87a3489d08611d"),
            "native center FINISH differs");
    }
    private static void run(Path root,StockWorldGeneration src,byte[] original,NativeEvents nativeEvents,
                            boolean midArrival,boolean withdraw)throws Exception{
        setupSparse(root,original);var graph=new ChunkDistanceManager();var notices=new ArrayList<LiveChunkEditor.Edit>();
        Path regionPath=region(root).resolve("r.0.0.mca");var stamp=Files.getLastModifiedTime(regionPath);
        var expected=SavedChunkFeed.decodeStock(ChunkNbtDocument.read(original),BOUNDS).world();
        var changed=new LinkedHashMap<calcite.world.BlockPos,Integer>();
        var written=new ArrayList<String>();
        try(var workers=Executors.newSingleThreadExecutor();
            var world=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(graph,world.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                    src,workers,true,TICKS,()->42L,BOUNDS,p->{},notices::add)){
            if(!midArrival&&!withdraw)loadActual(chunks,graph);
            demand(graph,CENTER);
            var job=chunks.beginRetainedSectionJob(CENTER,ChunkNbtDocument.read(original)).orElseThrow();
            need(chunks.beginRetainedSectionJob(CENTER,ChunkNbtDocument.read(original)).isEmpty(),"duplicate source owner");
            int loading=midArrival||withdraw?0:2;int accepted=0;int empty=0;
            boolean sawIntermediateChange=false;
            while(accepted<nativeEvents.decorations().size()){
                var event=awaitEvent(job);
                if(accepted==0){
                    // A genuinely separate single worker can run independent
                    // work while its generation pass awaits the level.
                    var caller=Thread.currentThread();
                    need(workers.submit(()->Thread.currentThread()!=caller).get(2,TimeUnit.SECONDS),"worker blocked on its owner");
                    need(job.completion()==event,"worker continued without acknowledging its prior event");
                }
                need(!job.finished().isDone()&&event.ordinal()==accepted+1&&
                        event.stream()==job.stream()&&!event.claimed(),"missing or premature worker completion");
                need(event.decoration().decoration().equals(nativeEvents.decorations().get(accepted)),"native decoration order "+accepted);
                var lines=rows(event);need(lines.equals(nativeEvents.sets().getOrDefault(event.decoration().decoration(),List.of())),"native ordered section stream");
                if(lines.isEmpty())empty++;
                for(var r:event.decoration().sets()){
                    var pos=new calcite.world.BlockPos(r.x(),r.y(),r.z());
                    expected.setBlock(pos.x()&15,pos.y(),pos.z()&15,r.state());changed.put(pos,r.state());
                }
                written.addAll(lines);
                // Exercise the actual normal owner advance's event poll at the
                // body-load edge, not a test-only reconstruction at FINISH.
                if(midArrival&&!withdraw&&loading==0&&!lines.isEmpty()){
                    demand(graph,OLD);chunks.advance(OLD,true);loading=1;
                    need(chunks.ready(OLD).isEmpty()&&chunks.retainedWaitingSets(job)>0,"pending receipt acquired its own body");
                }else if(midArrival&&!withdraw&&loading==1){
                    chunks.advance(OLD,false);
                    if(chunks.ready(OLD).isPresent()){
                        loading=2;need(chunks.retainedWaitingSets(job)==0,"pending-to-held barrier order");
                    }
                }else chunks.pollRetainedSectionJobs();
                need(event.claimed()&&!event.claimFor(src),"duplicate event claim");
                accepted++;
                if(loading==2)checkPrefix(chunks,expected,changed);
                else need(chunks.ready(OLD).isEmpty(),"unasked retained body promoted");
                if(loading==2&&expected.blockVersion()>0&&accepted<93)sawIntermediateChange=true;
                if(withdraw&&!lines.isEmpty()){
                    // The next real event is already queued but unaccepted.
                    // Withdrawing its center revokes only that barrier, not
                    // prior accepted pending effects for the retained holder.
                    var unaccepted=awaitEvent(job);need(!unaccepted.claimed(),"withdrawal had no outstanding barrier");
                    graph.removeTicket(CENTER.pack(),TYPE,33);while(graph.update()){}
                    chunks.pollRetainedSectionJobs();
                    need(job.finished().get(1,TimeUnit.SECONDS)==null&&!unaccepted.claimed(),"withdrawn worker retained FINISH authority");
                    need(chunks.retainedWaitingSets(job)==written.size(),"accepted prefix lost on withdrawal");
                    loadActual(chunks,graph);checkPrefix(chunks,expected,changed);
                    need(chunks.retainedWaitingSets(job)==0,"accepted pending prefix did not drain on arrival");
                    break;
                }
            }
            need(notices.isEmpty()&&Arrays.equals(disk(root),original)&&Files.getLastModifiedTime(regionPath).equals(stamp),
                    "premature neighbor save or block/light publication");
            if(!withdraw){
                need(accepted==93&&empty==87&&written.size()==900&&changed.size()==881&&expected.blockVersion()==32&&sawIntermediateChange,
                        "intermediate effect visibility or native totals");
                finishCheck(chunks,job);chunks.pollRetainedSectionJobs();
                need(!chunks.ready(CENTER).isPresent(),"private FINISH fabricated center publication");
                var live=chunks.full(OLD).orElseThrow();
                need(sectionPacket(live.packet()).equals("41cd614c43d6ff8590161c7b0179668a90c729f2453366ef6adb64b75c0b9946"),"native live packet terrain/light");
                chunks.inhabit(OLD);chunks.checkpointInhabited(42);
                need(sha(disk(root)).equals("bb4ec6fa71e269b7660cc5011fc057dcc31c8d27c51b76034cd2357fc9789d54"),"actual native later FULL");
                var cold=SavedChunkFeed.decodeStock(ChunkNbtDocument.read(disk(root)),BOUNDS);
                need(sectionPacket(cold.packet()).equals("0cd54b7830551c7cba7f780fbf8f0974056cb6cabab464af6e26fa0182daf282"),"native cold packet terrain/light");
            }else {
                need(accepted<93&&written.size()>0,"not a real withdrawn prefix");
                System.out.println("withdrawn after "+accepted+" accepted decorations / "+written.size()+" pending section sets; accepted prefix drained, successor refused");
            }
        }
        if(withdraw)need(Arrays.equals(disk(root),original),"close wrote withdrawn clean body");
    }
    private static void staleSource(Path root,StockWorldGeneration stock,byte[] original)throws Exception{
        setupSparse(root,original);var graph=new ChunkDistanceManager();var notices=new ArrayList<LiveChunkEditor.Edit>();
        try(var workers=Executors.newSingleThreadExecutor();
            var world=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(graph,world.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                    stock,workers,true,TICKS,()->42L,BOUNDS,p->{},notices::add)){
            demand(graph,CENTER);
            var job=chunks.beginRetainedSectionJob(CENTER,ChunkNbtDocument.read(original)).orElseThrow();
            int accepted=0;
            while(chunks.retainedWaitingSets(job)==0){awaitEvent(job);chunks.pollRetainedSectionJobs();accepted++;}
            int waiting=chunks.retainedWaitingSets(job);
            var next=awaitEvent(job);
            // A valid but newer physical body must not accept either the
            // outstanding event or the already accepted waiting prefix.
            var doc=ChunkNbtDocument.read(original);
            var tags=new LinkedHashMap<>(doc.tag().children());
            tags.put("LastUpdate",new calcite.wire.NbtCodec.LongTag(12345));
            byte[] changed=doc.withTag(new calcite.wire.NbtCodec.CompoundTag(tags)).bytes();
            try(var file=AnvilRegionFile.open(region(root),0,0,true)){
                file.write(OLD,changed,AnvilCompression.DEFLATE,43);
            }
            try{chunks.pollRetainedSectionJobs();throw new AssertionError("stale source completion accepted");}
            catch(IOException expected){need(expected.getMessage().contains("source/owner changed"),"wrong stale completion refusal");}
            need(!next.claimed()&&job.finished().get(1,TimeUnit.SECONDS)==null&&chunks.retainedWaitingSets(job)==waiting,
                    "stale source consumed or discarded accepted pending prefix early");
            demand(graph,OLD);
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);boolean refused=false;
            while(System.nanoTime()<until&&!refused){
                try{chunks.advance(OLD,true);}
                catch(IOException expected){need(expected.getMessage().contains("lost physical source"),"wrong stale arrival refusal");refused=true;}
                if(!refused)Thread.sleep(1);
            }
            need(refused&&chunks.retainedWaitingSets(job)==0,"stale pending source not retired");
            loadActual(chunks,graph);
            need(chunks.editable(OLD).orElseThrow().world().blockVersion()==0&&Arrays.equals(disk(root),changed)&&notices.isEmpty(),
                    "stale receipt modified its successor");
            System.out.println("stale physical replacement refused next completion after "+accepted+" turns and refused "+waiting+" older queued sets at arrival");
        }
    }
    public static void main(String[] args)throws Exception{
        var asset=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var src=source(Path.of(asset));var raw=positiveInput();var reference=nativeEvents();
        var dir=Files.createTempDirectory("stock-retained-intermediate");
        try{
            occupiedCutRefusal(Files.createDirectory(dir.resolve("occupied")),src,raw);
            run(Files.createDirectory(dir.resolve("held")),src,raw,reference,false,false);
            run(Files.createDirectory(dir.resolve("mid-arrival")),src,raw,reference,true,false);
            run(Files.createDirectory(dir.resolve("withdrawn")),src,raw,reference,false,true);
            staleSource(Files.createDirectory(dir.resolve("stale")),src,raw);
            System.out.println("2 full native 93-event actual worker streams (87 empty and 6 nonempty each), held and mid-arrival; exact 900 tuples, 32 changes, native center FINISH 50357/44324 B, native cold neighbour 62144 B; withdrawn accepted prefix retained");
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
