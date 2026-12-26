package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;

public final class RecordedManagedStartsOwnerTest {
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos P1=new ChunkPos(40,40),P2=new ChunkPos(45,45),P3=new ChunkPos(50,50),
            TARGET=new ChunkPos(0,0),TARGET2=new ChunkPos(19,30),BORDER=new ChunkPos(41,40);
    private record Inputs(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,CompoundTag settings){}
    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE"),play=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null||play==null)StandaloneSkip.missing("recorded managed assets");
        Path root=Files.createTempDirectory("actual-managed-pass");
        try{
            Path live=Files.createDirectory(root.resolve("live")),copy=root.resolve("copy"),bad=root.resolve("bad"),badTerrain=root.resolve("bad-terrain"),badTerminal=root.resolve("bad-terminal"),log=root.resolve("managed.input");
            SavedWorldStartTest.setUp(live);var settings=netherSettings(live);
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var config=new Inputs(SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets,settings);
            Path region=Files.createDirectories(live.resolve("dimensions/minecraft/the_nether/region"));
            for(var center:List.of(P1,P2,P3))for(int x=center.x()-1;x<=center.x()+1;x++)
                for(int z=center.z()-1;z<=center.z()+1;z++)write(region,full(new ChunkPos(x,z)));
            var before=new HashMap<ChunkPos,byte[]>();for(var p:List.of(P1,P2,P3,BORDER))before.put(p,raw(region,p).orElseThrow());
            var snapshot=ReplayWorldSnapshot.beside(log);ReplayWorldSnapshot.capture(live,snapshot);
            ReplayWorldSnapshot.materialize(snapshot,copy);ReplayWorldSnapshot.materialize(snapshot,bad);ReplayWorldSnapshot.materialize(snapshot,badTerrain);ReplayWorldSnapshot.materialize(snapshot,badTerminal);
            int[] recordSteps=new int[2],replaySteps=new int[2];
            try(var tape=ReplayInputTape.recordStockViewAudit(log);var owner=new Owner(live,config)){
                tape.enableStockLocateAudit();owner.bind(tape);
                tape.tick(1);recordSteps[0]=owner.first(false);
                tape.tick(2);recordSteps[1]=owner.second(false);
                tape.tick(3);owner.level.ageTickets(true);
                tape.tick(4);owner.level.ageTickets(true);
                tape.stockShutdown(true,List.of());
            }
            var inputs=CalciteInputLog.decode(Files.readAllBytes(log));
            int passes=0,ends=0,startsIssued=0,startsAdmitted=0,terminal=0,borders=0;
            var jobs=new HashSet<Long>();
            for(var raw:inputs.records()){
                if(raw.tag()==ReplayInputTape.PASS){eq(raw.body().length,0);passes++;}
                if(raw.tag()==ReplayInputTape.PASSED){eq(raw.body().length,0);ends++;}
                if(raw.tag()==StockCompletionReceipt.TAG){
                    var r=StockCompletionReceipt.decode(raw.body());
                    if(r.kind()==StockWorkReceipt.JobKind.STARTS){
                        if(!List.of(TARGET,TARGET2).contains(r.position())||r.holder()<=0||r.epoch()<=0)throw new AssertionError("wrong starts job identity");
                        if(r.state()==StockCompletionReceipt.State.ISSUED){startsIssued++;jobs.add(r.serial());}
                        if(r.state()==StockCompletionReceipt.State.ADMITTED)startsAdmitted++;
                        if(r.state()==StockCompletionReceipt.State.SUCCEEDED)terminal++;
                    }
                }
                if(raw.tag()==StockWorkReceipt.TAG){
                    var r=StockWorkReceipt.decode(raw.body());
                    if(r.cut() instanceof StockWorkReceipt.Attempt a&&a.stage()==StockWorkReceipt.Stage.POLL_BORDER)borders++;
                }
            }
            if(passes==0||ends!=2||startsIssued!=2||startsAdmitted!=2||jobs.size()!=2||terminal<2||borders==0)
                throw new AssertionError("actual managed cuts incomplete "+passes+"/"+ends+" jobs "+startsIssued+"/"+startsAdmitted+" borders "+borders);
            try(var tape=ReplayInputTape.replay(log);var owner=new Owner(copy,config)){
                if(!tape.recordedManagedPasses())throw new AssertionError("managed pass guard cannot see native tags");
                tape.enableStockAuditReplay();tape.enableStockLocateAudit();owner.bind(tape);
                tape.replayTicks((now,input)->{
                    try{
                        if(now==1)replaySteps[0]=owner.first(true);
                        else if(now==2)replaySteps[1]=owner.second(true);
                        else if(now==3||now==4)owner.level.ageTickets(true);
                        else throw new AssertionError("wrong managed fixture tick");
                    }catch(IOException failure){throw failure;}catch(Exception failure){throw new IOException(failure);}
                },receipt->{if(!receipt.peers().isEmpty())throw new AssertionError("invented managed peers");owner.closeLevel();});
                if(tape.differences()!=0)throw new AssertionError("managed tape differences");
            }
            if(!Arrays.equals(recordSteps,replaySteps))throw new AssertionError("managed step counts differ");
            var copyRegion=copy.resolve("dimensions/minecraft/the_nether/region");
            for(var p:List.of(P1,P2,P3,BORDER)){eqBytes(before.get(p),raw(region,p).orElseThrow());eqBytes(before.get(p),raw(copyRegion,p).orElseThrow());}
            int parked=0;for(var p:List.of(TARGET,TARGET2)){
                var a=raw(region,p).orElseThrow();eqBytes(a,raw(copyRegion,p).orElseThrow());
                nativeHash(ChunkNbtDocument.read(a));parked+=a.length;
            }
            // Input alteration only: a terminal marker cannot stand in for the
            // real pending step, even if the actual replay workers are eager.
            for(int tamper=0;tamper<3;tamper++){
                var damaged=new CalciteInputLog.Recording();boolean changed=false;
                int badTag=tamper==2?ReplayInputTape.PASSED:ReplayInputTape.PASS;
                for(var r:inputs.records()){
                    if(!changed&&r.tag()==badTag){
                        damaged.add(tamper==0?new CalciteInputLog.Record(ReplayInputTape.PASSED,r.body()):
                                new CalciteInputLog.Record(badTag,new byte[]{1}));changed=true;
                    }else damaged.add(r);
                }
                Path badLog=root.resolve("bad-pass-"+tamper+".input");
                Path privateWorld=List.of(bad,badTerrain,badTerminal).get(tamper);Files.write(badLog,damaged.take());
                boolean rejected=false;
                try(var tape=ReplayInputTape.replay(badLog);var owner=new Owner(privateWorld,config)){
                    tape.enableStockAuditReplay();tape.enableStockLocateAudit();owner.bind(tape);
                    try{tape.replayTicks((now,input)->{
                        try{owner.first(true);}catch(IOException failure){throw failure;}catch(Exception failure){throw new IOException(failure);}
                    },receipt->{throw new AssertionError("bad pass drained successfully");});}
                    catch(ProtocolException expected){rejected=expected.getMessage().contains("different actual managed locate pass "+(tamper==2?"end":"step"));}
                    if(owner.level.structureStarts(TARGET).isPresent()||owner.level.available(TARGET))
                        throw new AssertionError("bad pass accepted target");
                }
                if(!rejected||raw(privateWorld.resolve("dimensions/minecraft/the_nether/region"),TARGET).isPresent())
                    throw new AssertionError("tampered pass accepted or parked");
            }
            var registry=PinnedVanillaRegistrySnapshot.load(Path.of(play).resolve("registry-wire-779.bin"));
            var unopened=root.resolve("unopened");
            try{ReplayDriver.runStockAudit(log,unopened,registry,(w,t)->{throw new AssertionError("ordinary private runner opened managed pass");});
                throw new AssertionError("ordinary private runner accepted managed pass");}
            catch(IOException expected){if(!expected.getMessage().contains("managed pass replay requires"))throw expected;}
            if(Files.exists(unopened))throw new AssertionError("ordinary private runner copied managed world");
            System.out.printf("private native PASS/PASSED: %d actual steps/2 ends, 2 exact STARTS jobs/holder epochs (%d terminal observations), %d existing border polls, %d equal parked bytes, eager actual replay, early-end and nonempty step/end refusal%n",
                    passes,terminal,borders,parked);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Owner implements AutoCloseable {
        final SavedWorldStart world;final ExecutorService pool=Executors.newSingleThreadExecutor();
        final Gate storage;final TicketedStockLevel level;final AtomicLong gameTime=new AtomicLong(777);
        boolean closed;
        Owner(Path path,Inputs config)throws IOException{
            world=SavedWorldStart.open(path);var ticks=SavedChunkTicks.stockOwner();
            var gen=world.stockGeneration(DIM,config.surfaces(),config.carvers(),config.facts(),config.assets());
            storage=new Gate(world.openStockChunkStorage(DIM,config.settings(),ticks,FreshStockLighting::project));
            level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,gameTime::get,new SavedChunkFeed.Dimension(0,16,false));
        }
        void bind(ReplayInputTape tape){level.bindStockReadyAudit(tape,DIM);level.bindStockCompletionAudit();}
        int first(boolean eager)throws Exception{
            level.restoreTickets(List.of(new TicketSavedData.Restored(P1,new Ticket(Type.PREGEN,33)),
                    new TicketSavedData.Restored(P2,new Ticket(Type.PREGEN,33)),new TicketSavedData.Restored(P3,new Ticket(Type.PREGEN,33))));
            try{
                if(!level.startWork(P1,true)||!level.startWork(P2,true)||!storage.entered.await(10,TimeUnit.SECONDS))
                    throw new AssertionError("real FULL flights absent");
                if(eager){storage.release.countDown();pool.submit(()->{}).get(20,TimeUnit.SECONDS);}
                try(var managed=level.beginRecordedManagedStarts(TARGET).orElseThrow()){
                    if(managed.pump()||level.structureStarts(TARGET).isPresent()||level.hasWork(P3))
                        throw new AssertionError("actual pending managed pass escaped its first step");
                    storage.release.countDown();
                    int count=finish(managed,eager);
                    if(!level.available(P1)&&!level.available(P2)||level.hasWork(P3)||level.available(TARGET)||gameTime.get()!=777)
                        throw new AssertionError("actual managed acceptance changed unrelated work/time");
                    nativeHash(level.structureStarts(TARGET).orElseThrow());return count;
                }
            }finally{storage.release.countDown();}
        }
        int second(boolean eager)throws Exception{
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while(!level.available(P2)){
                level.startWork(P2,false);level.settleBetweenTicks();
                if(System.nanoTime()>=until)throw new AssertionError("actual second FULL not ready");
                if(!eager)Thread.sleep(2);
            }
            storage.armBorder.set(true);
            try{
                if(!level.startWork(BORDER,true)||!storage.borderEntered.await(10,TimeUnit.SECONDS)||!level.startWork(P3,true))
                    throw new AssertionError("real mixed border/FULL flights absent");
                if(eager){storage.borderRelease.countDown();pool.submit(()->{}).get(20,TimeUnit.SECONDS);}
                try(var managed=level.beginRecordedManagedStarts(TARGET2).orElseThrow()){
                    if(managed.pump()||level.structureStarts(TARGET2).isPresent())throw new AssertionError("eager mixed stage accepted");
                    storage.borderRelease.countDown();
                    int count=finish(managed,eager);
                    if(level.hasBorderWork(BORDER)||level.available(BORDER)||level.available(TARGET2)||gameTime.get()!=777)
                        throw new AssertionError("managed border or stage became FULL/time");
                    nativeHash(level.structureStarts(TARGET2).orElseThrow());return count;
                }
            }finally{storage.borderRelease.countDown();}
        }
        private int finish(TicketedStockLevel.ManagedStartsRead managed,boolean eager)throws Exception{
            int count=1;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while(!managed.pump()){count++;if(System.nanoTime()>=end)throw new AssertionError("managed pass timed out");if(!eager)Thread.sleep(2);}
            return count;
        }
        void closeLevel(){if(!closed){closed=true;level.close();}}
        @Override public void close()throws IOException{storage.release.countDown();storage.borderRelease.countDown();try{closeLevel();}finally{try{pool.close();}finally{world.close();}}}
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError("not equal "+a+" / "+b);}
    private static void eqBytes(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("physical bytes differ");}
    private static ChunkNbtDocument full(ChunkPos at){
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.size(),reg.decode(new StringTag("minecraft:air")));
        int stone=reg.decode(new StringTag("minecraft:netherrack"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)states.set(x,15,z,stone);
        var doc=ChunkNbtDocument.createFull(at,0).withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,states));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));return doc.withTag(new CompoundTag(fields));
    }
    private static void nativeHash(ChunkNbtDocument doc)throws Exception{
        var tag=(CompoundTag)doc.tag().children().get("structures");
        byte[] bytes=NbtCodec.writeNetwork((CompoundTag)tag.children().get("starts"));
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        var expected=doc.position().equals(TARGET)?"b1017cc971a5b82ba29d92ce07774f6366414ea09067f497f5904b4d44b545e4":
                "6f180746ab7926ee286bd02e216a0707f96f32e9915de24db309c6ec6e6913ba";
        if(bytes.length!=(doc.position().equals(TARGET)?6872:42790)||!hash.equals(expected))
            throw new AssertionError("actual native starts differ "+hash);
    }
    private static final class Gate implements TicketedStockChunks.Storage {
        final TicketedStockChunks.Storage actual;final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),
                borderEntered=new CountDownLatch(1),borderRelease=new CountDownLatch(1);
        final AtomicBoolean armBorder=new AtomicBoolean();
        Gate(TicketedStockChunks.Storage actual){this.actual=actual;}
        @Override public TicketedStockChunks.SavedRead readForTicket(ChunkPos at,AtomicBoolean permit,
                TicketedStockChunks.Generate generation,TicketedStockChunks.SavedBorder held)throws IOException{
            if(at.equals(P1)){entered.countDown();try{release.await();}catch(InterruptedException stop){
                Thread.currentThread().interrupt();throw new InterruptedIOException("normal FULL cancelled");}}
            return actual.readForTicket(at,permit,generation,held);
        }
        @Override public boolean supportsStartsStage()throws IOException{return actual.supportsStartsStage();}
        @Override public TicketedStockChunks.StartsRead readStartsStage(ChunkPos at)throws IOException{return actual.readStartsStage(at);}
        @Override public Optional<TicketedStockChunks.StartsAcceptance> prepareStartsAcceptance(ChunkPos at,ChunkNbtDocument doc,boolean generated,AtomicBoolean permit)throws IOException{
            return actual.prepareStartsAcceptance(at,doc,generated,permit);
        }
        @Override public boolean parkStartsStage(ChunkPos at,ChunkNbtDocument doc,AtomicBoolean permit)throws IOException{return actual.parkStartsStage(at,doc,permit);}
        @Override public SavedStructureIndex structureIndex(ChunkNbtDocument doc){return actual.structureIndex(doc);}
        @Override public Optional<TicketedStockChunks.BorderProbe> borderProbe(){
            return actual.borderProbe().map(probe->new TicketedStockChunks.BorderProbe(){
                @Override public boolean missing(ChunkPos at)throws IOException{return inspect(at)==TicketedStockChunks.BorderSlot.MISSING;}
                @Override public TicketedStockChunks.BorderInput inspect(ChunkPos at)throws IOException{
                    if(at.equals(BORDER)&&armBorder.compareAndSet(true,false)){
                        borderEntered.countDown();try{borderRelease.await();}catch(InterruptedException stop){
                            Thread.currentThread().interrupt();throw new InterruptedIOException("actual border cancelled");}
                    }
                    return probe.inspect(at);
                }
            });
        }
        @Override public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{return actual.load(at);}
        @Override public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated doc,AtomicBoolean permit)throws IOException{
            throw new AssertionError("managed pump generated unrelated FULL");
        }
        @Override public void save(ChunkPos at,ChunkNbtDocument expected,ChunkNbtDocument updated,AtomicBoolean permit)throws IOException{
            actual.save(at,expected,updated,permit);
        }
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
