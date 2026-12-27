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

/** Actual ticket light producer, two disjoint physical region passes. */
public final class StockLightRegionPipelineTest {
    private static final String DIM="fixture:deep",FOLDER="dimensions/fixture/deep/region";
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos FIRST=new ChunkPos(100,100),SECOND=new ChunkPos(140,100),INDEPENDENT=new ChunkPos(175,100);
    private static final int STONE=state("stone"),GLOW=state("glowstone");
    private enum Mode{HEALTHY,SECOND_UNSUPPORTED,FIRST_SUPERSEDED}

    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("calcite-stock-light-region-pipeline");
        try{
            var healthy=trial(Files.createDirectory(root.resolve("healthy")),Mode.HEALTHY);
            for(var mode:List.of(Mode.SECOND_UNSUPPORTED,Mode.FIRST_SUPERSEDED)){
                var result=trial(Files.createDirectory(root.resolve(mode.name())),mode);
                require(healthy.keySet().equals(result.keySet()),"fixture positions changed");
                for(var row:healthy.entrySet())require(Arrays.equals(row.getValue(),result.get(row.getKey())),
                        "physical output changed under "+mode+" at "+row.getKey());
            }
            System.out.println("StockLightRegionPipelineTest: 2 actual disjoint ticket passes submitted before wait; unsupported stage ordered fallback, stale receipt drains successor before retry, 18 exact cold bodies");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    private static Map<ChunkPos,byte[]> trial(Path root,Mode mode)throws Exception{
        Path world=Files.createDirectory(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        Path region=Files.createDirectories(world.resolve(FOLDER));
        var positions=new ArrayList<ChunkPos>();
        for(var center:List.of(FIRST,SECOND)){
            try(var file=AnvilRegionFile.open(region,center.regionX(),center.regionZ(),true)){
                for(int x=center.x()-1;x<=center.x()+1;x++)for(int z=center.z()-1;z<=center.z()+1;z++){
                    var at=new ChunkPos(x,z);positions.add(at);body(at).writeTo(file,AnvilCompression.DEFLATE,12);
                }
            }
        }
        try(var file=AnvilRegionFile.open(region,INDEPENDENT.regionX(),INDEPENDENT.regionZ(),true)){
            body(INDEPENDENT).writeTo(file,AnvilCompression.DEFLATE,12);
        }
        var original=new LinkedHashMap<ChunkPos,byte[]>();
        for(var pos:positions)original.put(pos,read(region,pos));
        byte[] independentBefore=read(region,INDEPENDENT);
        var settings=(CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(
                world.resolve("data/minecraft/world_gen_settings.dat"))).tag()).children().get("data");
        var finalImages=new LinkedHashMap<ChunkPos,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            var independent=editTime(disk,INDEPENDENT,88);
            var gate=new CountDownLatch(1);
            var submitted=new AtomicInteger();var serial=new AtomicInteger();var direct=new AtomicInteger();
            var firstAwaited=new AtomicBoolean();var successorAccepted=new AtomicBoolean();
            var storage=new Storage(){
                public boolean groupsOrdinaryRegion(){return true;}
                public boolean groupsOrdinaryLightRegion(){return true;}
                public boolean groupsOrdinaryTerrainRegion(){return true;}
                public boolean pipelinesOrdinaryLightRegion(){return true;}
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return disk.load(at);}
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,
                        AtomicBoolean permit){throw new AssertionError("already saved column regenerated");}
                public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
                    direct.incrementAndGet();disk.save(at,before,after,permit);
                }
                public boolean saveOrdinaryRegion(List<SaveRequest> requests)throws IOException{
                    serial.incrementAndGet();
                    if(mode==Mode.SECOND_UNSUPPORTED){
                        require(firstAwaited.get()&&requests.getFirst().position().regionX()==SECOND.regionX(),
                                "unsupported stage fallback overtook first accepted write");
                    }else if(mode==Mode.FIRST_SUPERSEDED){
                        require(successorAccepted.get()&&requests.getFirst().position().regionX()==FIRST.regionX(),
                                "superseded pass retried before successor receipt");
                    }
                    return disk.saveOrdinaryRegion(requests);
                }
                public Optional<RegionSave> beginOrdinaryRegion(List<SaveRequest> requests)throws IOException{
                    int ordinal=submitted.incrementAndGet();
                    if(ordinal==1){
                        require(requests.size()==4&&requests.getFirst().position().equals(FIRST),"bad first capture");
                        var captured=disk.stageOrdinaryRegion(requests).orElseThrow();
                        var pending=owner.stockRegionInbox.submit(new StockRegionInbox.Region(DIM,FIRST.regionX(),FIRST.regionZ()),8,
                            new RegionWrite(){
                                public void publish()throws IOException{
                                    try{
                                        if(!gate.await(5,TimeUnit.SECONDS))throw new IOException("second pass was not submitted before wait");
                                    }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                                    captured.publish();
                                }
                                public void close(){captured.close();}
                            });
                        return Optional.of(new RegionSave(){
                            public boolean done(){return pending.done();}
                            public boolean await()throws IOException{
                                require(submitted.get()>=2,"first receipt awaited before next capture");
                                firstAwaited.set(true);
                                try{pending.await();return true;}
                                catch(IOException refused){
                                    if(mode==Mode.FIRST_SUPERSEDED&&refused.getMessage().contains("superseded"))return false;
                                    throw refused;
                                }
                            }
                        });
                    }
                    require(ordinal==2&&requests.size()==4&&requests.getFirst().position().equals(SECOND),
                            "unexpected pipeline capture: "+ordinal);
                    try{
                        if(mode==Mode.SECOND_UNSUPPORTED)return Optional.empty();
                        if(mode==Mode.FIRST_SUPERSEDED)
                            // A real independent direct save changes the
                            // earlier capture's conservative owner epoch
                            // before the second is captured. Only the first
                            // is cleanly superseded.
                            disk.save(independent.position(),independent.expected(),independent.updated(),independent.permit());
                        var receipt=disk.beginOrdinaryRegion(requests).orElseThrow();
                        return Optional.of(new RegionSave(){
                            public boolean done(){return receipt.done();}
                            public boolean await()throws IOException{
                                require(firstAwaited.get(),"successor owner receipt accepted out of order");
                                boolean ok=receipt.await();if(ok)successorAccepted.set(true);return ok;
                            }
                        });
                    }finally{gate.countDown();}
                }
            };

            var graph=new ChunkDistanceManager();
            for(var at:positions)graph.addTicket(at.pack(),new Ticket(Type.PREGEN,33));
            while(graph.update()){}
            var ctor=TicketedStockChunks.class.getDeclaredConstructor(ChunkDistanceManager.class,Storage.class,
                    TicketedStockChunks.Generate.class,ExecutorService.class,boolean.class,SavedChunkTicks.class,
                    LongSupplier.class,SavedChunkFeed.Dimension.class,Consumer.class,Consumer.class);
            ctor.setAccessible(true);
            TicketedStockChunks.Generate noGeneration=p->{throw new AssertionError("saved column regenerated");};
            LongSupplier time=()->77L;Consumer<ChunkPos> loaded=p->{};
            var publications=new AtomicInteger();
            Consumer<LiveChunkEditor.Edit> published=e->publications.incrementAndGet();
            try(var chunks=ctor.newInstance(graph,storage,noGeneration,new Immediate(),false,TICKS,time,BOUNDS,loaded,published)){
                var advance=TicketedStockChunks.class.getDeclaredMethod("advance",ChunkPos.class,boolean.class);
                advance.setAccessible(true);
                for(var at:positions){
                    for(int i=0;i<16&&chunks.ready(at).isEmpty();i++)advance.invoke(chunks,at,true);
                    require(chunks.ready(at).isPresent(),"missing actual ticket owner");
                }
                publications.set(0);owner.rescueTick(77);
                var lighting=(LiveChunkLighting)invoke(chunks,"lighting");
                for(var source:List.of(FIRST,SECOND)){
                    require(lighting.editBlock(new BlockPos(source.x()*16+15,8,source.z()*16+15),GLOW)==0,"unexpected emitter");
                }
                invoke(chunks,"collectLighting");
                if(mode==Mode.FIRST_SUPERSEDED){
                    try{invoke(chunks,"flushLighting");throw new AssertionError("superseded queue accepted");}
                    catch(IOException refused){require(refused.getMessage().contains("ordered queue"),"wrong queue refusal: "+refused);}
                    require(submitted.get()==2&&serial.get()==0&&direct.get()==0&&successorAccepted.get(),
                            "stale capture skipped successor or retried out of order");
                    require(publications.get()==0,"unresolved light became externally published");
                    for(var at:affected(FIRST))require(Arrays.equals(read(region,at),original.get(at)),
                            "first refused region nevertheless changed");
                    for(var at:affected(SECOND))require(!Arrays.equals(read(region,at),original.get(at))
                            &&Arrays.equals(chunks.full(at).orElseThrow().document().bytes(),read(region,at)),
                            "successful successor receipt not accepted");
                    owner.rescueTick(78);invoke(chunks,"flushLighting");
                    require(serial.get()==1,"retained first pass did not retry on the next flush");
                }else{
                    invoke(chunks,"flushLighting");
                    require(submitted.get()==2&&firstAwaited.get()&&direct.get()==0,"ticket producer did not stage two runs");
                    require(serial.get()==(mode==Mode.SECOND_UNSUPPORTED?1:0),"unexpected serial fallback");
                    if(mode==Mode.HEALTHY)require(successorAccepted.get(),"successor receipt not accepted");
                }
                require(publications.get()>0,"completed light never published");
                for(var at:positions){
                    var bytes=read(region,at);finalImages.put(at,bytes);
                    require(Arrays.equals(chunks.full(at).orElseThrow().document().bytes(),bytes),"holder differs from disk");
                }
                for(var center:List.of(FIRST,SECOND)){
                    for(var at:affected(center))require(!Arrays.equals(finalImages.get(at),original.get(at)),"seam did not propagate");
                    var sibling=new ChunkPos(center.x()-1,center.z()-1);
                    require(Arrays.equals(finalImages.get(sibling),original.get(sibling)),"unaffected sibling changed");
                }
                var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
                require(journal.problem()==null&&journal.torn()==0,"journal incomplete");
                List<List<ChunkPos>> order=mode==Mode.FIRST_SUPERSEDED
                        ?List.of(List.of(INDEPENDENT),affected(SECOND),affected(FIRST))
                        :List.of(affected(FIRST),affected(SECOND));
                require(journal.batches().size()==order.size(),"journal batch count changed");
                for(int i=0;i<order.size();i++){
                    var batch=journal.batches().get(i);var expected=order.get(i);
                    require(batch.records().size()==expected.size(),"journal pass size differs");
                    require(batch.tick()==(mode==Mode.FIRST_SUPERSEDED&&i==2?78:77),"retry moved to wrong tick");
                    for(int j=0;j<expected.size();j++){
                        var at=expected.get(j);var row=batch.records().get(j);
                        require(row.key().equals(key(at))&&Arrays.equals(AnvilCompression.DEFLATE.decompress(
                                Arrays.copyOfRange(row.payload(),5,row.payload().length)),
                                at.equals(INDEPENDENT)?independent.updated().bytes():finalImages.get(at)),
                                "journal order/physical image differs");
                    }
                }
            }finally{gate.countDown();}
        }
        require(Arrays.equals(read(region,INDEPENDENT),mode==Mode.FIRST_SUPERSEDED
                ?ChunkNbtDocument.read(independentBefore).withTag(timeTag(independentBefore,88)).bytes():independentBefore),
                "independent direct image differs");
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            var disk=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            for(var row:finalImages.entrySet())require(Arrays.equals(disk.load(row.getKey()).orElseThrow().document().bytes(),row.getValue()),
                    "cold owner changed "+row.getKey());
        }
        return finalImages;
    }

    private static List<ChunkPos> affected(ChunkPos center){
        return List.of(center,new ChunkPos(center.x(),center.z()+1),new ChunkPos(center.x()+1,center.z()),
                new ChunkPos(center.x()+1,center.z()+1));
    }
    private static CompoundTag timeTag(byte[] bytes,long time)throws IOException{
        var fields=new LinkedHashMap<>(ChunkNbtDocument.read(bytes).tag().children());fields.put("LastUpdate",new LongTag(time));
        return new CompoundTag(fields);
    }
    private static SaveRequest editTime(Storage disk,ChunkPos at,long time)throws IOException{
        var doc=disk.load(at).orElseThrow().document();
        return new SaveRequest(at,doc,doc.withTag(timeTag(doc.bytes(),time)),new AtomicBoolean(true));
    }
    private static ChunkNbtDocument body(ChunkPos pos){
        var doc=ChunkNbtDocument.createFull(pos,0);
        var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,0,z,STONE);
        var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),ChunkProperties.vanilla26_4_1().plainsBiome());
        doc=doc.withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),floor)
                .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),biomes));
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("fixture",new IntTag(1811));
        return doc.withTag(new CompoundTag(fields));
    }
    private static byte[] read(Path dir,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static String key(ChunkPos at){return FOLDER+"/c."+at.x()+"."+at.z()+".chunk";}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Object invoke(TicketedStockChunks chunks,String name)throws Exception{
        var m=TicketedStockChunks.class.getDeclaredMethod(name);m.setAccessible(true);
        try{return m.invoke(chunks);}catch(InvocationTargetException e){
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
