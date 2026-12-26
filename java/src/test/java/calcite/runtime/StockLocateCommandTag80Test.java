package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import static calcite.runtime.LocateSearchTape.*;

public final class StockLocateCommandTag80Test {
    private static final String DIM="minecraft:the_nether",COMMAND="locate structure bastion_remnant";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(-15,-17),K=new ChunkPos(-5,12),
            MAP=new ChunkPos(-21,47),NEAR=new ChunkPos(19,30);
    private static final List<ChunkPos> ORDER=List.of(A,B,MAP);
    private static final List<TicketedStockLevel.MapReadReceipt> RECEIPTS=ORDER.stream()
            .map(p->new TicketedStockLevel.MapReadReceipt(p,TicketedStockLevel.MapReadOutcome.ACCEPTED_STAGE)).toList();
    private record Inputs(SurfaceAssets surfaces,CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets,CompoundTag settings){}
    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("stock locate tag80 assets");
        Path root=Files.createTempDirectory("actual-locate-tag80");
        try{
            Path live=Files.createDirectory(root.resolve("live")),copy=root.resolve("copy"),slow=root.resolve("slow"),badAnswer=root.resolve("bad-answer"),
                    badReads=root.resolve("bad-reads"),log=root.resolve("actual.input");
            SavedWorldStartTest.setUp(live);var settings=netherSettings(live);
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var config=new Inputs(SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets,settings);
            Path region=Files.createDirectories(live.resolve("dimensions/minecraft/the_nether/region"));
            try(var world=SavedWorldStart.open(live)){
                var gen=world.stockGeneration(DIM,config.surfaces(),config.carvers(),config.facts(),assets);
                for(var at:List.of(A,B,K)){
                    var doc=gen.freshLocateStarts(at).orElseThrow();
                    if(at.equals(K)){var f=new LinkedHashMap<>(doc.tag().children());f.put("status",new StringTag("minecraft:structure_references"));doc=doc.withTag(new CompoundTag(f));}
                    write(region,doc);
                }
            }
            var before=new HashMap<ChunkPos,byte[]>();for(var p:List.of(A,B,K))before.put(p,raw(region,p).orElseThrow());
            var snapshot=ReplayWorldSnapshot.beside(log);ReplayWorldSnapshot.capture(live,snapshot);
            for(var path:List.of(copy,slow,badAnswer,badReads))ReplayWorldSnapshot.materialize(snapshot,path);
            byte[] packet;
            try(var tape=ReplayInputTape.record(log);var owner=new Owner(live,config)){
                tape.tick(1);owner.ask(tape);owner.noTickets();
                tape.tick(2);packet=owner.answer(tape);owner.noTickets();
                tape.tick(3);await(owner.phase::pollReads);
                eq(owner.phase.receipts(),RECEIPTS);owner.checkAccepted();
                tape.tick(4);owner.expire();
            }
            var rows=CalciteInputLog.decode(Files.readAllBytes(log)).records().stream()
                    .filter(r->r.tag()==ReplayInputTape.LOCATED).toList();
            if(rows.size()!=3||!rows.get(0).startsWith(key(Stage.ASKED,1))||
                    !rows.get(1).startsWith(key(Stage.ANSWERED,0))||!rows.get(2).startsWith(key(Stage.READS,0)))
                throw new AssertionError("wrong actual tag80 stage order");
            eq(decode(rows.getFirst().body(),key(Stage.ASKED,1).length),Late.INSTANCE);
            var answer=(Found)decode(rows.get(1).body(),key(Stage.ANSWERED,0).length);
            var reads=(Found)decode(rows.get(2).body(),key(Stage.READS,0).length);
            eq(answer.at(),Optional.of(new BlockPos(304,0,480)));eq(reads.reads(),ORDER);
            eq(answer.reads(),List.of());eq(reads.at(),Optional.empty());
            // Actual independent replay computation. Eager worker completion must
            // not make a later recorded answer/read cut visible in an earlier tick.
            try(var tape=ReplayInputTape.replay(log);var owner=new Owner(copy,config)){
                if(!tape.recordedLocateAnswers())throw new AssertionError("public guard no longer sees generated locate tags");
                tape.replayTicks((now,input)->{
                    try{
                        if(now==1){owner.ask(input);owner.waitWorker();if(owner.phase.pollAnswer().isPresent())throw new AssertionError("eager answer escaped tape cut");owner.noTickets();}
                        else if(now==2){eqBytes(packet,owner.answer(input));if(owner.phase.pollReads())throw new AssertionError("eager map escaped tape cut");owner.noTickets();}
                        else if(now==3){await(owner.phase::pollReads);eq(owner.phase.receipts(),RECEIPTS);owner.checkAccepted();}
                        else if(now==4)owner.expire();else throw new AssertionError("unexpected tick");
                    }catch(IOException failure){throw failure;}catch(Exception failure){throw new IOException(failure);}
                });
                eq(tape.differences(),0L);
            }
            // On a second independent replay both actual arrivals are deliberately
            // held until their already-recorded cut. The owner waits only on the
            // submitted real worker; no stage work is synthesized from the tag.
            try(var release=Executors.newSingleThreadScheduledExecutor();
                var tape=ReplayInputTape.replay(log);var owner=new Owner(slow,config,true)){
                var answerGate=new CountDownLatch(1);
                owner.scans.submit(()->{answerGate.await();return null;});
                try{tape.replayTicks((now,input)->{
                    try{
                        if(now==1){owner.ask(input);if(owner.phase.pollAnswer().isPresent())throw new AssertionError("held answer accepted");owner.noTickets();}
                        else if(now==2){
                            if(answerGate.getCount()!=1)throw new AssertionError("answer gate released too early");
                            release.schedule(answerGate::countDown,100,TimeUnit.MILLISECONDS);
                            long began=System.nanoTime();eqBytes(packet,owner.answer(input));
                            if(System.nanoTime()-began<TimeUnit.MILLISECONDS.toNanos(20)||!owner.mapGate.entered.await(10,TimeUnit.SECONDS))
                                throw new AssertionError("did not wait for actual recorded answer/map worker");
                            if(owner.phase.pollReads())throw new AssertionError("map arrived in wrong cut");
                            owner.noTickets();
                        }else if(now==3){
                            release.schedule(owner.mapGate.release::countDown,100,TimeUnit.MILLISECONDS);
                            long began=System.nanoTime();await(owner.phase::pollReads);
                            if(System.nanoTime()-began<TimeUnit.MILLISECONDS.toNanos(20))throw new AssertionError("did not wait for actual recorded map");
                            eq(owner.phase.receipts(),RECEIPTS);owner.checkAccepted();
                        }else if(now==4)owner.expire();else throw new AssertionError("unexpected tick");
                    }catch(IOException failure){throw failure;}catch(Exception failure){throw new IOException(failure);}
                });}finally{answerGate.countDown();}
                eq(tape.differences(),0L);
            }
            // Real independently generated target, no playback of raw response/chunk bytes.
            var copiedRegion=copy.resolve("dimensions/minecraft/the_nether/region");
            byte[] parked=raw(region,MAP).orElseThrow();eqBytes(parked,raw(copiedRegion,MAP).orElseThrow());
            var slowRegion=slow.resolve("dimensions/minecraft/the_nether/region");eqBytes(parked,raw(slowRegion,MAP).orElseThrow());
            for(var p:List.of(A,B,K)){eqBytes(before.get(p),raw(region,p).orElseThrow());eqBytes(before.get(p),raw(copiedRegion,p).orElseThrow());eqBytes(before.get(p),raw(slowRegion,p).orElseThrow());}
            if(raw(region,NEAR).isPresent()||raw(copiedRegion,NEAR).isPresent()||raw(slowRegion,NEAR).isPresent())throw new AssertionError("nearest probe parked");
            var structuresTag=(CompoundTag)ChunkNbtDocument.read(parked).tag().children().get("structures");
            byte[] nativeStarts=NbtCodec.writeNetwork((CompoundTag)structuresTag.children().get("starts"));
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(nativeStarts));
            eq(hash,"1daef45810b018efc3c271d47715377d920096c2341a5659511f4b0de4135ac3");

            // Invalid recording inputs are only stimuli for refusal. Even a valid
            // command cannot consume incorrect recorded output or coordinate list.
            Path bad1=root.resolve("bad1.input"),bad2=root.resolve("bad2.input");
            var wrongAnswer=new Found(Optional.of(new BlockPos(305,0,480)),answer.chunk(),answer.structure(),answer.biome(),
                    answer.invalid(),answer.placed(),answer.stoppedAt(),answer.missing(),answer.problems(),answer.nanos(),
                    answer.logged(),answer.reads(),answer.scans());
            var wrongReads=new Found(reads.at(),reads.chunk(),reads.structure(),reads.biome(),reads.invalid(),reads.placed(),
                    reads.stoppedAt(),reads.missing(),reads.problems(),reads.nanos(),reads.logged(),List.of(A,NEAR,MAP),reads.scans());
            try(var tape=ReplayInputTape.record(bad1)){tape.tick(1);tape.locateCame(Stage.ASKED,1,Optional.of(Late.INSTANCE));
                tape.tick(2);tape.locateCame(Stage.ANSWERED,0,Optional.of(wrongAnswer));}
            try(var tape=ReplayInputTape.record(bad2)){tape.tick(1);tape.locateCame(Stage.ASKED,1,Optional.of(Late.INSTANCE));
                tape.tick(2);tape.locateCame(Stage.ANSWERED,0,Optional.of(answer));tape.sent(17,packet);
                tape.tick(3);tape.locateCame(Stage.READS,0,Optional.of(wrongReads));}
            mismatch(bad1,badAnswer,config);mismatch(bad2,badReads,config);
            for(var path:List.of(badAnswer,badReads)){
                var r=path.resolve("dimensions/minecraft/the_nether/region");
                if(raw(r,MAP).isPresent()||raw(r,NEAR).isPresent())throw new AssertionError("wrong tag80 wrote terrain");
                for(var p:List.of(A,B,K))eqBytes(before.get(p),raw(r,p).orElseThrow());
            }
            System.out.println("actual direct tag80 late ask/answer/reads (3 records, 4 ticks), two independent eager/late replays, rebuilt response "+packet.length+
                    " bytes with zero differences, 3 real stage receipts, parked exact "+parked.length+" bytes / native start bytes "+nativeStarts.length+
                    "; early acceptance and wrong answer/read coordinates refused");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void mismatch(Path log,Path world,Inputs config)throws Exception{
        boolean refused=false;
        try(var tape=ReplayInputTape.replay(log);var owner=new Owner(world,config)){
            try{tape.replayTicks((now,input)->{
                try{
                    if(now==1)owner.ask(input);
                    else if(now==2)owner.answer(input);
                    else if(now==3)await(owner.phase::pollReads);
                }catch(IOException failure){throw failure;}catch(Exception failure){throw new IOException(failure);}
            });}catch(ProtocolException expected){refused=expected.getMessage().contains("differs from actual worker");}
            owner.noTickets();eq(owner.phase.receipts(),List.of());
        }
        if(!refused)throw new AssertionError("wrong tag80 arrival accepted");
    }
    private static final class Owner implements AutoCloseable{
        final SavedWorldStart world;final ExecutorService scans=Executors.newSingleThreadExecutor(),chunks=Executors.newSingleThreadExecutor();
        final TicketedStockLevel level;final GateStorage mapGate;TicketedStockLevel.PendingLocateCommand phase;
        Owner(Path path,Inputs config)throws IOException{this(path,config,false);}
        Owner(Path path,Inputs config,boolean slow)throws IOException{
            world=SavedWorldStart.open(path);var ticks=SavedChunkTicks.stockOwner();
            var gen=world.stockGeneration(DIM,config.surfaces(),config.carvers(),config.facts(),config.assets());
            var storage=world.openStockChunkStorage(DIM,config.settings(),ticks,FreshStockLighting::project);
            mapGate=slow?new GateStorage(storage):null;
            level=new TicketedStockLevel(1,1,mapGate==null?storage:mapGate,gen,chunks,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false));
        }
        void ask(ReplayInputTape tape)throws Exception{
            if(level.submitLocateCommand(COMMAND,1,player(),scans,tape,1).isPresent())throw new AssertionError("non-op diagnostic ask");
            phase=level.submitLocateCommand(COMMAND,4,player(),scans,tape,1).orElseThrow();
        }
        void waitWorker()throws Exception{scans.submit(()->{}).get(20,TimeUnit.SECONDS);}
        byte[] answer(ReplayInputTape tape)throws Exception{
            StockLocateCommand.Located got=null;long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
            while(got==null){got=phase.pollAnswer().orElse(null);if(got==null&&System.nanoTime()>=end)throw new AssertionError("answer timeout");if(got==null)Thread.sleep(2);}
            eq(got.found().at(),Optional.of(new BlockPos(304,0,480)));
            byte[] packet=StockLocateCommand.response(got);tape.sent(17,packet);return packet;
        }
        void noTickets(){for(var p:List.of(A,B,MAP,NEAR))if(level.loadingLevel(p)<=44||level.available(p))throw new AssertionError("early or mismatched stage "+p);}
        void checkAccepted(){for(var p:ORDER)if(level.structureStarts(p).isEmpty()||level.available(p))throw new AssertionError("missing exact real stage "+p);}
        void expire(){for(int i=0;i<2;i++)level.ageTickets(true);noTickets();}
        @Override public void close()throws IOException{try{if(phase!=null)phase.close();level.close();}finally{try{scans.close();chunks.close();}finally{world.close();}}}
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
    private static PreparedCohortService.Player player(){
        var zeros=new Vec3(0,0,0);var position=new Vec3(415.5,64,415.75);
        var motion=new AuthoritativeMovement.Snapshot(
            new AuthoritativeMovement.Physics(position,zeros,false,false,false,false,null,false),
            new AuthoritativeMovement.Angles(0,0),AuthoritativeMovement.Profile.SURVIVAL,
            position,position,zeros,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(819,1),"fixture",17,DIM,motion);
    }
    @FunctionalInterface private interface Condition{boolean ready()throws Exception;}
    private static void await(Condition test)throws Exception{
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        while(!test.ready()){if(System.nanoTime()>=end)throw new AssertionError("map read timeout");Thread.sleep(2);}
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError("not equal "+a+" / "+b);}
    private static void eqBytes(byte[] a,byte[] b){if(!Arrays.equals(a,b))throw new AssertionError("bytes differ");}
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
