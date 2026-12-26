package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public final class StockLocateCommandOwnerTest {
    private static final String DIM="minecraft:the_nether",TARGET="minecraft:bastion_remnant",FORT="minecraft:fortress";
    private static final BlockPos FROM=new BlockPos(415,64,415);
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(-15,-17),K=new ChunkPos(-5,12),
            MAP=new ChunkPos(-21,47),NEAREST=new ChunkPos(19,30),D=new ChunkPos(13,-18);
    private static final Map<ChunkPos,String> HASH=Map.of(
            A,"b1017cc971a5b82ba29d92ce07774f6366414ea09067f497f5904b4d44b545e4",
            B,"cc4b4342638b3a8e029845bf5fb00c21258c2d8158f53a4ebd8944d94d629b4a",
            K,"bc479bde38410a79172088cdd18660b8b7186aafa61830a7b5b235d5267bb3ca",
            MAP,"1daef45810b018efc3c271d47715377d920096c2341a5659511f4b0de4135ac3",
            NEAREST,"6f180746ab7926ee286bd02e216a0707f96f32e9915de24db309c6ec6e6913ba",
            D,"a2c01b7d89c195a63245ac67ad3bf8ee6794ce161d8c1d8643298748fd36bba1");
    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("stock locate command assets");
        Path root=Files.createTempDirectory("locate-command-owner");
        try{
            SavedWorldStartTest.setUp(root);var settings=netherSettings(root);
            Path region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var ticks=SavedChunkTicks.stockOwner();
            var source=player(DIM);String command="locate structure bastion_remnant";
            try(var world=SavedWorldStart.open(root)){
                var gen=world.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var storage=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                // Six exact native starts, including both actual weighted types;
                // the nearest set-only probe must find precisely the same valid member.
                for(var at:List.of(A,B,K,MAP,NEAREST,D)){
                    var doc=gen.freshLocateStarts(at).orElseThrow();hash(at,doc);
                    var wanted=at.equals(MAP)||at.equals(NEAREST)?TARGET:FORT;
                    if(!gen.probeLocateStarts(at).equals(Optional.of(Set.of(wanted))))throw new AssertionError("probe differs "+at);
                    if(List.of(A,B,K).contains(at)){
                        if(at.equals(K)){var f=new LinkedHashMap<>(doc.tag().children());f.put("status",new StringTag("minecraft:structure_references"));doc=doc.withTag(new CompoundTag(f));}
                        write(region,doc);
                    }
                }
                if(!gen.probeLocateStarts(new ChunkPos(1,1)).equals(Optional.of(Set.of())))throw new AssertionError("non-placement probe");
                byte[] a=raw(region,A).orElseThrow(),b=raw(region,B).orElseThrow(),k=raw(region,K).orElseThrow();
                var mapGate=new GateStorage(storage);
                try(var scan=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,mapGate,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    if(level.submitLocateCommand(command,1,source,scan).isPresent()||
                            level.submitLocateCommand(command,4,player("minecraft:overworld"),scan).isPresent()||
                            level.submitLocateCommand("execute run "+command,4,source,scan).isPresent()||
                            level.submitLocateCommand("locate structure village",4,source,scan).isPresent())
                        throw new AssertionError("unverified command source admitted");
                    var gate=new CountDownLatch(1);scan.submit(()->{gate.await();return null;});
                    try(var phase=level.submitLocateCommand(command,4,source,scan).orElseThrow()){
                        try{
                            if(phase.pollAnswer().isPresent()||!phase.receipts().isEmpty()||
                                    level.loadingLevel(A)<=44||level.submitMapReads(TARGET,FROM,scan).isPresent())
                                throw new AssertionError("pending command accepted or stage launched early");
                            boolean refused=false;try{phase.pollReads();}catch(IllegalStateException expected){refused=true;}
                            if(!refused)throw new AssertionError("reads before answer");
                        }finally{gate.countDown();}
                        StockLocateCommand.Located got=null;long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                        while(got==null){
                            got=phase.pollAnswer().orElse(null);
                            if(got==null&&System.nanoTime()>=until)throw new AssertionError("nearest worker did not complete");
                            if(got==null)Thread.sleep(2);
                        }
                        if(!got.from().equals(FROM)||!got.found().at().equals(Optional.of(new BlockPos(304,0,480)))||
                                !got.found().structure().equals(TARGET)||!got.found().reads().isEmpty()||
                                !phase.receipts().isEmpty()||level.loadingLevel(MAP)<=44||level.loadingLevel(NEAREST)<=44)
                            throw new AssertionError("nearest probe answer not distinct from map reads "+got);
                        // Worker is now in a real physical lookup reached only by the
                        // map pass. The answer is already available while that read waits.
                        if(!mapGate.entered.await(10,TimeUnit.SECONDS))throw new AssertionError("did not reach real map-only lookup");
                        try{
                            if(phase.pollReads()||!phase.receipts().isEmpty()||
                                    level.loadingLevel(A)<=44||level.loadingLevel(MAP)<=44)
                                throw new AssertionError("map stage accepted before second arrival");
                            var msg=PlayChatPresentation.decodeSystem(StockLocateCommand.response(got));
                            var content=(CompoundTag)msg.content();var with=(ListTag)content.children().get("with");
                            if(!((CompoundTag)with.elements().getFirst()).children().get("").equals(new StringTag(TARGET))||
                                    !((CompoundTag)with.elements().getLast()).children().get("").equals(new IntTag(128))||
                                    !content.children().get("translate").equals(new StringTag("commands.locate.structure.success")))
                                throw new AssertionError("actual command component differs "+msg);
                            boolean repeated=false;try{phase.pollAnswer();}catch(IllegalStateException expected){repeated=true;}
                            if(!repeated)throw new AssertionError("nearest answer consumed twice");
                        }finally{mapGate.release.countDown();}
                        await(phase::pollReads);
                        var receipts=phase.receipts();
                        if(!receipts.equals(List.of(
                                new TicketedStockLevel.MapReadReceipt(A,TicketedStockLevel.MapReadOutcome.ACCEPTED_STAGE),
                                new TicketedStockLevel.MapReadReceipt(B,TicketedStockLevel.MapReadOutcome.ACCEPTED_STAGE),
                                new TicketedStockLevel.MapReadReceipt(MAP,TicketedStockLevel.MapReadOutcome.ACCEPTED_STAGE))))
                            throw new AssertionError("actual deferred source read order "+receipts);
                        hash(MAP,level.structureStarts(MAP).orElseThrow());
                        if(level.loadingLevel(NEAREST)<=44||level.available(MAP)||raw(region,NEAREST).isPresent()||raw(region,MAP).isPresent())
                            throw new AssertionError("nearest probe or held stage produced an output save");
                        for(int i=0;i<2;i++)level.ageTickets(true);
                        hash(MAP,ChunkNbtDocument.read(raw(region,MAP).orElseThrow()));
                    }
                    if(!Arrays.equals(a,raw(region,A).orElseThrow())||!Arrays.equals(b,raw(region,B).orElseThrow())||
                            !Arrays.equals(k,raw(region,K).orElseThrow())||raw(region,NEAREST).isPresent())
                        throw new AssertionError("private command modified saved row/probe");
                }
                // Retiring another actual starts holder changes the source epoch
                // after its nearest answer, while its second worker arrival is blocked.
                var staleGate=new GateStorage(storage);
                try(var scan=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,staleGate,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var phase=level.submitLocateCommand(command,4,source,scan).orElseThrow()){
                    await(()->phase.pollAnswer().isPresent());
                    if(!staleGate.entered.await(10,TimeUnit.SECONDS))throw new AssertionError("stale map lookup not blocked");
                    level.requestStructureStarts(D);await(()->level.pollStructureStarts(D));
                    for(int i=0;i<2;i++)level.ageTickets(true);
                    if(level.loadingLevel(D)<=44)throw new AssertionError("fixture did not retire actual stage");
                    boolean refused=false;try{phase.pollReads();}catch(IOException expected){refused=true;}
                    if(!refused||!staleGate.cancelled.await(10,TimeUnit.SECONDS)||!phase.receipts().isEmpty()||
                            level.loadingLevel(MAP)<=44||level.loadingLevel(A)<=44)
                        throw new AssertionError("stale second arrival was admitted or worker not cancelled");
                }
                var cancelGate=new GateStorage(storage);
                try(var scan=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,cancelGate,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    var phase=level.submitLocateCommand(command,4,source,scan).orElseThrow();
                    await(()->phase.pollAnswer().isPresent());
                    if(!cancelGate.entered.await(10,TimeUnit.SECONDS))throw new AssertionError("cancel map lookup not blocked");
                    phase.close();
                    if(!cancelGate.cancelled.await(10,TimeUnit.SECONDS)||!phase.receipts().isEmpty()||
                            level.loadingLevel(MAP)<=44||level.loadingLevel(A)<=44)
                        throw new AssertionError("closing command accepted reads or left worker running");
                }
                // The actual nearest result still arrives independently when a
                // map-only physical row is outside this bounded implementation.
                var mapBody=ChunkNbtDocument.read(raw(region,MAP).orElseThrow());
                var mapFields=new LinkedHashMap<>(mapBody.tag().children());mapFields.put("status",new StringTag("minecraft:empty"));
                write(region,mapBody.withTag(new CompoundTag(mapFields)));byte[] unsupportedMap=raw(region,MAP).orElseThrow();
                try(var scan=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var phase=level.submitLocateCommand(command,4,source,scan).orElseThrow()){
                    await(()->phase.pollAnswer().isPresent());scan.submit(()->{}).get(20,TimeUnit.SECONDS);
                    boolean refused=false;try{phase.pollReads();}catch(IOException expected){refused=true;}
                    if(!refused||!phase.receipts().isEmpty()||level.loadingLevel(A)<=44||level.loadingLevel(MAP)<=44||
                            !Arrays.equals(unsupportedMap,raw(region,MAP).orElseThrow()))
                        throw new AssertionError("unsupported second arrival invented/installed reads");
                }
                // An unsupported early save must prevent the source answer itself,
                // not become an invented negative or generate a replacement.
                var old=ChunkNbtDocument.read(raw(region,A).orElseThrow());var fields=new LinkedHashMap<>(old.tag().children());
                fields.put("status",new StringTag("minecraft:empty"));write(region,old.withTag(new CompoundTag(fields)));
                byte[] early=raw(region,A).orElseThrow();
                try(var scan=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
                    var phase=level.submitLocateCommand(command,4,source,scan).orElseThrow()){
                    scan.submit(()->{}).get(20,TimeUnit.SECONDS);
                    boolean refused=false;try{phase.pollAnswer();}catch(IOException expected){refused=true;}
                    if(!refused||!phase.receipts().isEmpty()||level.loadingLevel(A)<=44||!Arrays.equals(early,raw(region,A).orElseThrow()))
                        throw new AssertionError("unsupported row produced a command result");
                }
                try(var tape=ReplayInputTape.recordStockViewAudit(root.resolve("audit.input"));
                    var scan=Executors.newSingleThreadExecutor();var chunks=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    level.bindStockReadyAudit(tape,DIM);
                    if(level.submitLocateCommand(command,4,source,scan).isPresent())throw new AssertionError("unrecorded locate admitted");
                }
            }
            System.out.println("private actual operator locate: six exact native start witnesses, set probe and distinct nearest/map targets, native response formatter, 3 ordered actual stage admissions, separate real answer/map arrival, stale/retire/cancel and early/audit/permission refused");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class GateStorage implements TicketedStockChunks.Storage {
        final TicketedStockChunks.Storage actual;
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),cancelled=new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicBoolean armed=new java.util.concurrent.atomic.AtomicBoolean(true);
        GateStorage(TicketedStockChunks.Storage actual){this.actual=actual;}
        @Override public StockLocateStarts locateStarts(ChunkPos at)throws IOException{
            if(at.equals(MAP)&&armed.compareAndSet(true,false)){
                entered.countDown();
                try{release.await();}catch(InterruptedException stop){
                    cancelled.countDown();Thread.currentThread().interrupt();throw new InterruptedIOException("actual map lookup cancelled");
                }
            }
            return actual.locateStarts(at);
        }
        @Override public boolean supportsStartsStage()throws IOException{return actual.supportsStartsStage();}
        @Override public boolean stockLocateUnkeyed()throws IOException{return actual.stockLocateUnkeyed();}
        @Override public TicketedStockChunks.StartsRead readStartsStage(ChunkPos at)throws IOException{return actual.readStartsStage(at);}
        @Override public Optional<TicketedStockChunks.StartsAcceptance> prepareStartsAcceptance(ChunkPos at,ChunkNbtDocument doc,
                boolean generated,java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
            return actual.prepareStartsAcceptance(at,doc,generated,permitted);
        }
        @Override public boolean parkStartsStage(ChunkPos at,ChunkNbtDocument doc,java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
            return actual.parkStartsStage(at,doc,permitted);
        }
        @Override public SavedStructureIndex structureIndex(ChunkNbtDocument document){return actual.structureIndex(document);}
        @Override public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{throw new AssertionError("map proof promoted FULL");}
        @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated data,
                java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{throw new AssertionError("map proof published FULL");}
    }
    private static PreparedCohortService.Player player(String dim){
        var zeros=new Vec3(0,0,0);var position=new Vec3(415.5,64,415.75);
        var motion=new AuthoritativeMovement.Snapshot(
                new AuthoritativeMovement.Physics(position,zeros,false,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,
                position,position,zeros,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(819,1),"fixture",17,dim,motion);
    }
    @FunctionalInterface private interface Condition{boolean ready()throws Exception;}
    private static void await(Condition test)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!test.ready()){if(System.nanoTime()>=end)throw new AssertionError("command map read timed out");Thread.sleep(2);}
    }
    private static void hash(ChunkPos at,ChunkNbtDocument doc)throws Exception{
        var root=(CompoundTag)doc.tag().children().get("structures");byte[] bytes=NbtCodec.writeNetwork((CompoundTag)root.children().get("starts"));
        var got=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!got.equals(HASH.get(at)))throw new AssertionError("native starts differ "+at+" "+got);
        System.out.println(at+" "+bytes.length+" native starts "+got);
    }
    private static CompoundTag netherSettings(Path root)throws IOException{
        Path p=root.resolve("data/minecraft/world_gen_settings.dat");CompoundTag meta;
        try(var in=new GZIPInputStream(Files.newInputStream(p))){meta=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();}
        var data=new LinkedHashMap<>(((CompoundTag)meta.children().get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:nether"),
                "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:nether_wastes"))))))));
        data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)1));
        var settings=new CompoundTag(data);var f=new LinkedHashMap<>(meta.children());f.put("data",settings);
        try(var out=new GZIPOutputStream(Files.newOutputStream(p))){out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(f))));}
        return settings;
    }
    private static void write(Path region,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){doc.writeTo(file,AnvilCompression.DEFLATE,17);}
    }
    private static Optional<byte[]> raw(Path region,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return f.read(at);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }
}
