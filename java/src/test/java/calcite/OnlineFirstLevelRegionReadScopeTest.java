package calcite;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual no-rescue first-level terrain/entity/POI capture, with the
 * first storage writer held. JFR counts the physical MCA headers once
 * rather than asserting an internal counter. Same test runs on baseline. */
public final class OnlineFirstLevelRegionReadScopeTest {
    private static final String OVER="minecraft:overworld";
    private static void check(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static Map<Path,String> physical(Path folder)throws Exception{
        var hashes=new TreeMap<Path,String>();
        try(var paths=Files.walk(folder)){
            for(var p:paths.filter(q->q.toString().endsWith(".mca")).toList())
                hashes.put(folder.relativize(p),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
        }
        return hashes;
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var fields=new TreeMap<String,Tag>();
            c.children().forEach((k,v)->fields.put(k,canonical(v)));
            return new CompoundTag(fields);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(OnlineFirstLevelRegionReadScopeTest::canonical).toList());
        return tag;
    }
    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        Path tmp=Files.createTempDirectory("first-region-scope"),root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var dimension=root.resolve("dimensions/minecraft/overworld");
            var terrain=Files.createDirectories(dimension.resolve("region"));
            var entities=Files.createDirectories(dimension.resolve("entities"));
            var pois=Files.createDirectories(dimension.resolve("poi"));
            var center=new ChunkPos(-32,32);
            var tickets=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(OnlineFirstLevelRegionReadTest.ticket(center)))));
            var demand=TicketedStockWorld.startupReadDemand(tickets,true);
            var fulls=demand.reads().stream().filter(demand.full()::contains).toList();
            check(fulls.size()==25,"full native ticket demand");
            var expected=new LinkedHashMap<ChunkPos,List<byte[]>>();
            for(int i=0;i<fulls.size();i++){
                var at=fulls.get(i);
                var doc=OnlineFirstLevelRegionReadTest.doc(at,100+i);
                var entity=NbtCodec.writeNamed(new Named("",canonical(OnlineFirstLevelSidecarReadTest.entity(at,100+i))));
                var poi=NbtCodec.writeNamed(new Named("",canonical(OnlineFirstLevelSidecarReadTest.poi(100+i))));
                OnlineFirstLevelSidecarReadTest.write(terrain,at,doc.bytes());
                OnlineFirstLevelSidecarReadTest.write(entities,at,entity);
                OnlineFirstLevelSidecarReadTest.write(pois,at,poi);
                expected.put(at,List.of(doc.bytes(),entity,poi));
            }
            var ticketPath=Files.createDirectories(dimension.resolve("data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(ticketPath,AnvilCompression.GZIP.compress(OnlineFirstLevelSidecarReadTest.encode(new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",tickets)))));
            var settings=(CompoundTag)OnlineFirstLevelSidecarReadTest.decode(AnvilCompression.GZIP.decompress(
                    Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat")))).children().get("data");
            var before=physical(dimension);
            byte[] old=Files.readAllBytes(root.resolve("level.dat"));
            var release=new CountDownLatch(1);
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            var digest=MessageDigest.getInstance("SHA-256");
            long elapsed;
            try(var owner=SavedWorldStart.openForReopenedStockStartup(root,null,"read-scope",0,1024L);
                    var lane=Executors.newSingleThreadExecutor()){
                lane.execute(()->{try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
                try{
                    check(owner.enqueueStockFirstLevel(lane),"first saver queued");
                    Path jfr=tmp.resolve("capture.jfr");
                    try(var recording=new Recording()){
                        recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withoutStackTrace();
                        recording.setMaxSize(4L<<20);recording.start();
                        long start=System.nanoTime();factory.prepareStartupReads(owner);elapsed=System.nanoTime()-start;
                        recording.stop();recording.dump(jfr);
                    }
                    long headers=0,bytes=0,events=0;
                    for(var e:RecordingFile.readAllEvents(jfr)){
                        if(!e.getEventType().getName().equals("jdk.FileRead"))continue;
                        String p=e.getString("path");if(p==null||!p.endsWith(".mca"))continue;
                        events++;long moved=e.getLong("bytesRead");bytes+=moved;
                        if(moved==AnvilRegionFile.HEADER_BYTES)headers++;
                    }
                    check(owner.startupRegionReadStats().captured()==25,"all FULL sources captured");
                    check(owner.startupSidecarStats().entityCaptured()==25&&owner.startupSidecarStats().poiCaptured()==25,"all current sidecars captured");
                    check(before.equals(physical(dimension))&&Arrays.equals(old,Files.readAllBytes(root.resolve("level.dat"))),"detached capture is read only");
                    if(Arrays.asList(args).contains("--retained")){
                        boolean available=Files.readAttributes(terrain.resolve(center.regionFilename()),java.nio.file.attribute.BasicFileAttributes.class).fileKey()!=null;
                        if(available)check(headers<=16,"expected bounded distinct physical region header reads, got "+headers);
                    }
                    System.out.println("io headers="+headers+" bytes="+bytes+" events="+events+" elapsed_ms="+(elapsed/1e6));
                    // Exact raw-body and packet proof on actual post-barrier revalidation.
                    release.countDown();
                    var storage=owner.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                    var entityOwner=owner.stockEntityStorage(OVER);
                    for(var row:expected.entrySet()){
                        var at=row.getKey();var body=OnlineFirstLevelRegionReadTest.read(storage,at);
                        var values=row.getValue();
                        check(Arrays.equals(body.document().bytes(),values.get(0)),"exact FULL "+at);
                        var entity=entityOwner.read(at);
                        check(entity.root().equals(OnlineFirstLevelSidecarReadTest.decode(values.get(1))),"exact entity "+at);
                        check(Arrays.equals(OnlineFirstLevelSidecarReadTest.raw(pois,at),values.get(2)),"exact untreated poi "+at);
                        for(var raw:values)digest.update(raw);
                        digest.update(body.packet().encode());
                    }
                    check(owner.startupRegionReadStats().reused()==25,"all physical FULL receipts revalidated");
                    boolean keys=Files.readAttributes(terrain.resolve(center.regionFilename()),java.nio.file.attribute.BasicFileAttributes.class).fileKey()!=null;
                    if(keys)check(owner.startupSidecarStats().entityReused()==25&&owner.startupSidecarStats().poiReused()==25,"all physical sidecars revalidated");
                    check(before.equals(physical(dimension)),"revalidated reads are still read only");
                    System.out.println("proof rows=75 sha256="+HexFormat.of().formatHex(digest.digest()));
                    // Existing repair owner remains terminal and synchronous.
                    owner.checkpointStockPois();
                }finally{release.countDown();}
            }
        }finally{
            try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
