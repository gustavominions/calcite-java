package calcite.world;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.runtime.TicketedStockChunks;
import calcite.runtime.TicketedStockChunks.Storage;
import calcite.runtime.TicketedStockChunks.Storage.RegionSave;
import calcite.runtime.TicketedStockChunks.Storage.RegionWrite;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Actual periodic ticket checkpoint queues independent inhabited runs,
 * while preserving the separate explicit asynchronous/live-accrual API. */
public final class StockInhabitedRegionPipelineTest {
    private static final String DIM="fixture:deep",FOLDER="dimensions/fixture/deep/region";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos A=new ChunkPos(100,100),B=new ChunkPos(101,100),C=new ChunkPos(140,100),
            D=new ChunkPos(141,100),TAIL=new ChunkPos(170,100),INDEPENDENT=new ChunkPos(175,100);
    private static final List<ChunkPos> FIRST=List.of(B,A),SECOND=List.of(D,C);
    private static final Map<ChunkPos,Integer> BASE=Map.of(A,10,B,20,C,30,D,40,TAIL,50,INDEPENDENT,60);
    private static final Map<ChunkPos,Integer> DELTA=Map.of(A,1,B,2,C,2,D,3,TAIL,1);
    private enum Mode{HEALTHY,SECOND_UNSUPPORTED,FIRST_SUPERSEDED,SECOND_STAGE_ERROR}

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("calcite-inhabited-region-pipeline");
        try{
            var healthy=trial(Files.createDirectory(root.resolve("healthy")),Mode.HEALTHY);
            for(var mode:List.of(Mode.SECOND_UNSUPPORTED,Mode.FIRST_SUPERSEDED,Mode.SECOND_STAGE_ERROR)){
                var actual=trial(Files.createDirectory(root.resolve(mode.name())),mode);
                require(healthy.keySet().equals(actual.keySet()),"fixture positions changed");
                for(var row:healthy.entrySet())require(Arrays.equals(row.getValue(),actual.get(row.getKey())),
                        "inhabited checkpoint changed physical output under "+mode+" at "+row.getKey());
            }
            System.out.println("StockInhabitedRegionPipelineTest: periodic B->A,D->C disjoint ticket runs submitted before wait, healthy tail preserved on stale/stage refusal, retained exact deltas and five cold bodies");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static Map<ChunkPos,byte[]> trial(Path root,Mode mode)throws Exception{
        Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        Path region=Files.createDirectories(world.resolve(FOLDER));
        var positions=List.of(A,B,C,D,TAIL);
        for(var at:List.of(A,B,C,D,TAIL,INDEPENDENT))try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
            var doc=ChunkNbtDocument.createFull(at,0);var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));fields.put("InhabitedTime",new LongTag(BASE.get(at)));
            fields.put("fixture",new IntTag(1811));
            doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,12);
        }
        var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
        var finalImages=new LinkedHashMap<ChunkPos,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var base= disk.load(INDEPENDENT).orElseThrow().document();
            var tags=new LinkedHashMap<>(base.tag().children());tags.put("LastUpdate",new LongTag(91));
            var independent=new SaveRequest(INDEPENDENT,base,base.withTag(new CompoundTag(tags)),new AtomicBoolean(true));
            var gate=new CountDownLatch(1);
            var submitted=new AtomicInteger();var serial=new AtomicInteger();
            var direct=new ArrayList<ChunkPos>();var firstAwaited=new AtomicBoolean();var successorAccepted=new AtomicBoolean();
            var storage=new Storage(){
                public boolean groupsOrdinaryRegion(){return true;}
                public boolean pipelinesOrdinaryInhabitedRegion(){return true;}
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return disk.load(at);}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,
                        AtomicBoolean permit){throw new AssertionError("saved column regenerated");}
                public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
                    direct.add(at);disk.save(at,before,after,permit);
                }
                public boolean saveOrdinaryRegion(List<SaveRequest> requests)throws IOException{
                    serial.incrementAndGet();
                    require(mode==Mode.SECOND_UNSUPPORTED&&firstAwaited.get()&&keys(requests).equals(SECOND),
                            "unexpected serial group or fallback before first");
                    return disk.saveOrdinaryRegion(requests);
                }
                public Optional<RegionSave> beginOrdinaryRegion(List<SaveRequest> requests)throws IOException{
                    int ordinal=submitted.incrementAndGet();
                    if(ordinal==1){
                        require(keys(requests).equals(FIRST),"first dirty order changed");
                        var captured=disk.stageOrdinaryRegion(requests).orElseThrow();
                        var pending=owner.stockRegionInbox.submit(new StockRegionInbox.Region(DIM,A.regionX(),A.regionZ()),8,
                                new RegionWrite(){
                                    public void publish()throws IOException{
                                        try{
                                            if(!gate.await(5,TimeUnit.SECONDS))throw new IOException("next run not submitted");
                                        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                                        captured.publish();
                                    }
                                    public void close(){captured.close();}
                                });
                        return Optional.of(new RegionSave(){
                            public boolean done(){return pending.done();}
                            public boolean await()throws IOException{
                                require(submitted.get()>=2,"periodic checkpoint waited before second capture");
                                firstAwaited.set(true);
                                try{pending.await();return true;}
                                catch(IOException refusal){
                                    if(mode==Mode.FIRST_SUPERSEDED&&refusal.getMessage().contains("superseded"))return false;
                                    throw refusal;
                                }
                            }
                        });
                    }
                    if(ordinal==2){
                        require(keys(requests).equals(SECOND),"second dirty order changed");
                        try{
                            if(mode==Mode.SECOND_UNSUPPORTED)return Optional.empty();
                            if(mode==Mode.SECOND_STAGE_ERROR)throw new IOException("fixture second preflight refused");
                            if(mode==Mode.FIRST_SUPERSEDED)
                                disk.save(independent.position(),independent.expected(),independent.updated(),independent.permit());
                            var receipt=disk.beginOrdinaryRegion(requests).orElseThrow();
                            return Optional.of(new RegionSave(){
                                public boolean done(){return receipt.done();}
                                public boolean await()throws IOException{
                                    require(firstAwaited.get(),"periodic receipts accepted out of order");
                                    boolean ok=receipt.await();if(ok)successorAccepted.set(true);return ok;
                                }
                            });
                        }finally{gate.countDown();}
                    }
                    require(ordinal==3,"unexpected extra region capture");
                    if(mode==Mode.SECOND_UNSUPPORTED){
                        require(firstAwaited.get()&&keys(requests).equals(SECOND),"unordered serial attempt");
                        return Optional.empty(); // normal single-pass begin is also unsupported
                    }
                    require((mode==Mode.FIRST_SUPERSEDED&&keys(requests).equals(FIRST)&&successorAccepted.get())
                            ||mode==Mode.SECOND_STAGE_ERROR&&keys(requests).equals(SECOND)&&firstAwaited.get(),
                            "failed run retried in same checkpoint or wrong order");
                    return disk.beginOrdinaryRegion(requests);
                }
            };

            var graph=new ChunkDistanceManager();
            for(var at:positions)graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
            while(graph.update()){}
            var ctor=TicketedStockChunks.class.getDeclaredConstructor(ChunkDistanceManager.class,Storage.class,
                    TicketedStockChunks.Generate.class,ExecutorService.class,boolean.class,SavedChunkTicks.class,
                    LongSupplier.class,SavedChunkFeed.Dimension.class,Consumer.class,Consumer.class);
            ctor.setAccessible(true);
            TicketedStockChunks.Generate noGen=p->{throw new AssertionError("saved body regenerated");};
            LongSupplier time=()->77L;Consumer<ChunkPos> loaded=p->{};Consumer<LiveChunkEditor.Edit> published=e->{};
            try(var chunks=ctor.newInstance(graph,storage,noGen,new Immediate(),false,TICKS,time,BOUNDS,loaded,published)){
                var advance=method("advance",ChunkPos.class,boolean.class);
                for(var at:positions){
                    for(int i=0;i<16&&chunks.ready(at).isEmpty();i++)invoke(advance,chunks,at,true);
                    require(chunks.ready(at).isPresent(),"ticket owner not loaded");
                }
                direct.clear();owner.rescueTick(77);
                var inhabit=method("inhabit",ChunkPos.class);
                for(var at:List.of(B,A,D,C,TAIL))for(int i=0;i<DELTA.get(at);i++)invoke(inhabit,chunks,at);
                var live=method("inhabitedTime",ChunkPos.class);
                for(var at:positions){
                    require(((OptionalLong)invoke(live,chunks,at)).orElseThrow()==BASE.get(at)+DELTA.get(at),"live age differs");
                    require(diskAge(region,at)==BASE.get(at),"age written before checkpoint");
                }
                var checkpoint=method("checkpointInhabited",long.class);
                boolean failed=mode==Mode.FIRST_SUPERSEDED||mode==Mode.SECOND_STAGE_ERROR;
                if(failed){
                    try{invoke(checkpoint,chunks,77L);throw new AssertionError("failed queue acknowledged");}
                    catch(IOException refused){
                        require(refused.getMessage().contains(mode==Mode.FIRST_SUPERSEDED?"ordered queue":"second preflight"),"wrong refusal");
                    }
                    require(submitted.get()==2&&direct.equals(List.of(TAIL))&&serial.get()==0,
                            "queued refusal retried early or healthy tail skipped");
                    var refused=mode==Mode.FIRST_SUPERSEDED?FIRST:SECOND;
                    var accepted=mode==Mode.FIRST_SUPERSEDED?SECOND:FIRST;
                    for(var at:refused){
                        require(diskAge(region,at)==BASE.get(at),"refused capture wrote disk");
                        require(((OptionalLong)invoke(live,chunks,at)).orElseThrow()==BASE.get(at)+DELTA.get(at),"dirty delta lost");
                    }
                    for(var at:accepted)require(diskAge(region,at)==BASE.get(at)+DELTA.get(at),"healthy accepted region lost");
                    require(diskAge(region,TAIL)==BASE.get(TAIL)+DELTA.get(TAIL),"healthy direct owner skipped");
                    owner.rescueTick(78);invoke(checkpoint,chunks,77L);
                    require(submitted.get()==3,"refused region not retried in next checkpoint");
                }else{
                    invoke(checkpoint,chunks,77L);
                    require(submitted.get()==(mode==Mode.SECOND_UNSUPPORTED?3:2)&&firstAwaited.get(),
                            "periodic ticket producer did not stage both runs");
                    require(direct.equals(List.of(TAIL))&&serial.get()==(mode==Mode.SECOND_UNSUPPORTED?1:0),
                            "wrong periodic fallback");
                }
                for(var at:positions){
                    var bytes=read(region,at);finalImages.put(at,bytes);
                    require(diskAge(region,at)==BASE.get(at)+DELTA.get(at),"checkpoint age differs");
                    require(Arrays.equals(chunks.full(at).orElseThrow().document().bytes(),bytes),"holder differs from disk");
                }
                var log=logs.resolve("journal-1.bin");
                byte[] before=Files.readAllBytes(log);
                invoke(checkpoint,chunks,77L);
                require(Arrays.equals(before,Files.readAllBytes(log)),"empty checkpoint duplicated accepted deltas");
                var journal=RescueJournalFrames.read(before);
                List<List<ChunkPos>> order=switch(mode){
                    case HEALTHY,SECOND_UNSUPPORTED->List.of(FIRST,SECOND,List.of(TAIL));
                    case FIRST_SUPERSEDED->List.of(List.of(INDEPENDENT),SECOND,List.of(TAIL),FIRST);
                    case SECOND_STAGE_ERROR->List.of(FIRST,List.of(TAIL),SECOND);
                };
                require(journal.problem()==null&&journal.torn()==0&&journal.batches().size()==order.size(),"journal extent differs");
                for(int i=0;i<order.size();i++){
                    var batch=journal.batches().get(i);var want=order.get(i);
                    require(batch.tick()==(failed&&i==order.size()-1?78:77)&&batch.records().size()==want.size(),
                            "journal pass/tick changed");
                    for(int j=0;j<want.size();j++){
                        var at=want.get(j);var row=batch.records().get(j);
                        require(row.key().equals(key(at))&&Arrays.equals(AnvilCompression.DEFLATE.decompress(
                                Arrays.copyOfRange(row.payload(),5,row.payload().length)),
                                at.equals(INDEPENDENT)?independent.updated().bytes():finalImages.get(at)),
                                "journal order or physical bytes differ");
                    }
                }
            }finally{gate.countDown();}
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            for(var row:finalImages.entrySet())require(Arrays.equals(disk.load(row.getKey()).orElseThrow().document().bytes(),row.getValue()),
                    "cold body changed");
        }
        return finalImages;
    }

    private static List<ChunkPos> keys(List<SaveRequest> requests){return requests.stream().map(SaveRequest::position).toList();}
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static long diskAge(Path folder,ChunkPos at)throws IOException{return ChunkNbtDocument.read(read(folder,at)).inhabitedTime();}
    private static String key(ChunkPos at){return FOLDER+"/c."+at.x()+"."+at.z()+".chunk";}
    private static java.lang.reflect.Method method(String name,Class<?>... parameters)throws Exception{
        var m=TicketedStockChunks.class.getDeclaredMethod(name,parameters);m.setAccessible(true);return m;
    }
    private static Object invoke(java.lang.reflect.Method m,Object owner,Object...args)throws Exception{
        try{return m.invoke(owner,args);}catch(InvocationTargetException e){
            if(e.getCause() instanceof Exception ex)throw ex;
            if(e.getCause() instanceof Error ex)throw ex;
            throw e;
        }
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
