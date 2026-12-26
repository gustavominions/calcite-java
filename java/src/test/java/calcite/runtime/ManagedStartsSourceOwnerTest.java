package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.*;

public final class ManagedStartsSourceOwnerTest {
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos P1=new ChunkPos(40,40),P2=new ChunkPos(45,45),P3=new ChunkPos(50,50),
            TARGET=new ChunkPos(0,0),TARGET2=new ChunkPos(19,30),BORDER=new ChunkPos(41,40),WITHDRAW=new ChunkPos(-15,-17);
    public static void main(String[]args)throws Exception{
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),
                facts=System.getenv("CALCITE_TEST_FEATURE_FACTS"),structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),
                bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(surface==null||carver==null||facts==null||structures==null||bundle==null)StandaloneSkip.missing("managed starts assets");
        Path root=Files.createTempDirectory("managed-starts-owner");
        try{
            SavedWorldStartTest.setUp(root);var settings=netherSettings(root);
            Path region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            var assets=new StockWorldGeneration.Structures(StructureAssets.open(Path.of(structures)),
                    JigsawPools.openStock(Path.of(bundle)),StockStructureTemplates.open(Path.of(bundle)));
            var ticks=SavedChunkTicks.stockOwner();
            for(var center:List.of(P1,P2,P3))for(int x=center.x()-1;x<=center.x()+1;x++)
                for(int z=center.z()-1;z<=center.z()+1;z++)write(region,full(new ChunkPos(x,z)));
            byte[] before1=raw(region,P1).orElseThrow(),before2=raw(region,P2).orElseThrow(),before3=raw(region,P3).orElseThrow();
            try(var world=SavedWorldStart.open(root)){
                var gen=world.stockGeneration(DIM,SurfaceAssets.open(Path.of(surface)),CarverAssets.open(Path.of(carver)),Path.of(facts),assets);
                var actual=world.openStockChunkStorage(DIM,settings,ticks,FreshStockLighting::project);
                var storage=new Gate(actual);
                var gameTime=new AtomicLong(777);
                try(var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,storage,gen,pool,false,ticks,gameTime::get,new SavedChunkFeed.Dimension(0,16,false))){
                    level.restoreTickets(List.of(
                        new TicketSavedData.Restored(P1,new Ticket(Type.PREGEN,33)),
                        new TicketSavedData.Restored(P2,new Ticket(Type.PREGEN,33)),
                        new TicketSavedData.Restored(P3,new Ticket(Type.PREGEN,33))));
                    // Native-like flight pressure, two real saved FULL jobs. The
                    // first actual read is held, the second really queued.
                    if(!level.startWork(P1,true)||!level.startWork(P2,true)||!storage.entered.await(10,TimeUnit.SECONDS)||
                            level.inFlight()!=level.flightLimit())throw new AssertionError("actual normal flight saturation not established");
                    try(var managed=level.beginManagedStarts(TARGET).orElseThrow()){
                        try{
                            if(managed.pump()||level.structureStarts(TARGET).isPresent()||level.loadingLevel(TARGET)!=44||
                                    level.available(P1)||level.available(P2)||level.hasWork(P3)||level.inFlight()!=2)
                                throw new AssertionError("managed pump bypassed real pending work");
                        }finally{storage.release.countDown();}
                        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);int pumps=0;boolean acceptedExisting=false;
                        while(!managed.pump()){
                            pumps++;acceptedExisting|=level.available(P1)||level.available(P2);
                            if(level.hasWork(P3)||level.available(P3)||level.loadingLevel(TARGET)!=44||gameTime.get()!=777)
                                throw new AssertionError("managed pump launched unrelated center or advanced a tick");
                            if(System.nanoTime()>=deadline)throw new AssertionError("managed starts timed out");
                            Thread.sleep(2);
                        }
                        // The real existing FULL owner installs some work before
                        // the target stage uses a freed native flight slot.
                        if(!acceptedExisting&&!level.available(P1)&&!level.available(P2))throw new AssertionError("no actual existing FULL acceptance");
                        if(level.hasWork(P3)||level.available(P3)||level.available(TARGET)||level.editable(TARGET).isPresent()||
                                level.loadingLevel(TARGET)!=44||gameTime.get()!=777||raw(region,TARGET).isPresent())
                            throw new AssertionError("managed starts became normal simulation or FULL");
                        var actualBody=level.structureStarts(TARGET).orElseThrow();nativeHash(actualBody);
                        for(int i=0;i<2;i++)level.ageTickets(true);
                        if(!Arrays.equals(actualBody.bytes(),raw(region,TARGET).orElseThrow()))throw new AssertionError("managed body not parked at ordinary expiry");
                        System.out.printf("managed source pump: %d pending owner polls, actual existing FULL admission before starts, third demand unlaunched%n",pumps);
                    }
                    // The same target-source pump also retires the actual saved
                    // LIGHT_BORDER read while a normal FULL job occupies the other
                    // flight slot. No nonexistent border result is installed.
                    long settle=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                    while(!level.available(P2)){
                        level.startWork(P2,false);level.settleBetweenTicks();
                        if(System.nanoTime()>=settle)throw new AssertionError("second existing FULL not ready");
                        Thread.sleep(2);
                    }
                    byte[] borderBefore=raw(region,BORDER).orElseThrow();
                    storage.armBorder.set(true);
                    try{
                        if(!level.startWork(BORDER,true)||!storage.borderEntered.await(10,TimeUnit.SECONDS)||
                                !level.startWork(P3,true)||level.inFlight()!=level.flightLimit()||!level.hasBorderWork(BORDER))
                            throw new AssertionError("mixed actual border/FULL saturation missing");
                        try(var managed=level.beginManagedStarts(TARGET2).orElseThrow()){
                            try{
                                if(managed.pump()||!level.hasBorderWork(BORDER)||level.available(TARGET2))
                                    throw new AssertionError("pending border not preserved");
                            }finally{storage.borderRelease.countDown();}
                            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                            while(!managed.pump()){
                                if(System.nanoTime()>=until)throw new AssertionError("mixed managed pass timed out");
                                Thread.sleep(2);
                            }
                            if(level.hasBorderWork(BORDER)||level.available(BORDER)||level.available(TARGET2)||
                                    gameTime.get()!=777||!Arrays.equals(borderBefore,raw(region,BORDER).orElseThrow()))
                                throw new AssertionError("managed border reception or clock differs");
                            nativeHash(level.structureStarts(TARGET2).orElseThrow());
                            for(int i=0;i<2;i++)level.ageTickets(true);
                            nativeHash(ChunkNbtDocument.read(raw(region,TARGET2).orElseThrow()));
                        }
                    }finally{storage.borderRelease.countDown();}

                    // Ordinary external withdrawal crosses the starts epoch. The
                    // managed owner must not save or accept the completed worker.
                    try(var stale=level.beginManagedStarts(WITHDRAW).orElseThrow()){
                        for(int i=0;i<2;i++)level.ageTickets(true);
                        boolean refused=false;try{stale.pump();}catch(IOException expected){refused=true;}
                        pool.submit(()->{}).get(20,TimeUnit.SECONDS);
                        level.settleBetweenTicks();
                        if(!refused||level.structureStarts(WITHDRAW).isPresent()||raw(region,WITHDRAW).isPresent())
                            throw new AssertionError("withdrawn managed demand accepted");
                    }
                    if(!Arrays.equals(before1,raw(region,P1).orElseThrow())||!Arrays.equals(before2,raw(region,P2).orElseThrow())||
                            !Arrays.equals(before3,raw(region,P3).orElseThrow()))throw new AssertionError("managed pump changed saved FULL terrain");
                }
                // Native managed-pass arrival recording is still not ported; the
                // ordinary stock tape cannot enter this prerequisite.
                try(var tape=ReplayInputTape.recordStockViewAudit(root.resolve("audit.input"));var pool=Executors.newSingleThreadExecutor();
                    var level=new TicketedStockLevel(1,1,actual,gen,pool,false,ticks,()->777,new SavedChunkFeed.Dimension(0,16,false))){
                    level.bindStockReadyAudit(tape,DIM);
                    if(level.beginManagedStarts(WITHDRAW).isPresent()||level.loadingLevel(WITHDRAW)<=44)
                        throw new AssertionError("unrecorded managed pass admitted");
                }
            }
            System.out.println("actual private managed source: two saturated FULL workers and mixed real FULL/border, actual existing acceptance, two native exact generated starts/park; no unrelated center/tick, stale and ordinary tape refused");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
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
