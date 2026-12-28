package calcite;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** D2670: actual stock factory preparation and real ordinary ticket reader overlap a held first saver. */
public final class OnlineFirstLevelRegionReadTest {
    private static final String OVER="minecraft:overworld";
    private static final ChunkPos FIRST=new ChunkPos(2,2),CHANGED=new ChunkPos(3,2),NEIGHBOR=new ChunkPos(3,3),UNHELD=new ChunkPos(7,2);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static ChunkNbtDocument doc(ChunkPos at,long tick){
        var doc=ChunkNbtDocument.createFull(at,-4);
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
        f.put("LastUpdate",new LongTag(tick));return doc.withTag(new CompoundTag(f));
    }
    static void write(Path region,ChunkPos at,long tick)throws IOException{
        try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){doc(at,tick).writeTo(file,AnvilCompression.DEFLATE,1);}
    }
    static byte[] raw(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    static CompoundTag ticket(ChunkPos at){
        return new CompoundTag(Map.of("type",new StringTag("minecraft:forced"),"level",new IntTag(31),
                "chunk_pos",new IntArrayTag(new int[]{at.x(),at.z()})));
    }
    static FreshStockLighting.Full read(TicketedStockChunks.Storage storage,ChunkPos at)throws IOException{
        var result=storage.readForTicket(at,new AtomicBoolean(true),p->{throw new AssertionError("early FULL must not generate");},null);
        check(result instanceof TicketedStockChunks.SavedRead.Loaded,"physical FULL unexpectedly promoted "+result);
        return ((TicketedStockChunks.SavedRead.Loaded)result).body().orElseThrow();
    }
    public static void main(String... args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("stock-first-region");var root=tmp.resolve("world");var logs=tmp.resolve("logs");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
            write(region,FIRST,11);write(region,CHANGED,22);write(region,NEIGHBOR,31);write(region,UNHELD,33);
            byte[] first=raw(region,FIRST),changed=raw(region,CHANGED),neighbor=raw(region,NEIGHBOR),unheld=raw(region,UNHELD);
            var expected=new LinkedHashMap<ChunkPos,byte[]>();
            for(var center:List.of(FIRST,CHANGED))for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                var at=new ChunkPos(center.x()+dx,center.z()+dz);
                if(expected.containsKey(at)||!Files.exists(region.resolve(at.regionFilename())))continue;
                try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){
                    var bytes=file.read(at).orElse(null);if(bytes==null)continue;
                    var record=ChunkNbtDocument.read(bytes);
                    if(record.status().filter(v->v.equals("full")||v.equals("minecraft:full")).isPresent()
                            &&record.tag().children().get("DataVersion").equals(new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1))
                            &&!record.tag().children().containsKey("retrogen"))expected.put(at,bytes);
                }
            }
            check(expected.keySet().containsAll(List.of(FIRST,CHANGED,NEIGHBOR))&&!expected.containsKey(UNHELD),"expected persistent FULL demand");
            long expectedBytes=expected.values().stream().mapToLong(raw->raw.length).sum();
            var ticketData=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(ticket(FIRST),ticket(CHANGED)))));
            var tickets=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(tickets,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",ticketData))))));
            byte[] oldLevel=Files.readAllBytes(root.resolve("level.dat")),ticketImage=Files.readAllBytes(tickets);
            var levelFile=root.resolve("data/minecraft/world_gen_settings.dat");
            var settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(levelFile)),NbtCodec.DEFAULT_LIMITS)
                    .tag()).children().get("data");
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            var release=new CountDownLatch(1);
            try(var owner=SavedWorldStart.openForReopenedStockStartup(root,logs,"stock-region",16L<<20,777L);
                var lane=Executors.newSingleThreadExecutor();var reader=Executors.newSingleThreadExecutor()){
                lane.execute(()->{try{release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
                try{
                    check(owner.enqueueStockFirstLevel(lane),"accepted first saver");
                    reader.submit(()->{factory.prepareStartupReads(owner);return null;}).get(15,TimeUnit.SECONDS);
                    var captured=owner.startupRegionReadStats();
                    check(captured.captured()==expected.size()&&captured.reused()==0&&captured.changed()==0&&captured.retainedBytes()==expectedBytes,
                            "only exact actual ticket FULL demand decoded before first saver: "+captured);
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat")))&&!Files.exists(logs.resolve("journal-1.bin")),"level saver remains held");
                    check(Arrays.equals(first,raw(region,FIRST))&&Arrays.equals(changed,raw(region,CHANGED))&&Arrays.equals(unheld,raw(region,UNHELD))&&
                            Arrays.equals(ticketImage,Files.readAllBytes(tickets)),"no generation or region/ticket publication during preparation");
                    // Test adversary writes a new complete current FULL while the first
                    // lane is still held; the receipt must not resurrect the old body.
                    write(region,CHANGED,44);
                    var opening=reader.submit(()->owner.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project));
                    Thread.sleep(50);check(!opening.isDone(),"no actual storage capability before first saver");
                    release.countDown();
                    var storage=opening.get(10,TimeUnit.SECONDS);
                    var source=owner.prepareStockChunkTickets(OVER);
                    check(source.data().equals(ticketData)&&source.writable().isPresent(),"actual persistent ticket owner same captured input");
                    var withdrawn=storage.readForTicket(FIRST,new AtomicBoolean(false),p->{throw new AssertionError("withdrawn generation");},null);
                    check(withdrawn instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isEmpty()&&owner.startupRegionReadStats().reused()==0,
                            "withdrawn read cannot consume the positive receipt");
                    check(read(storage,FIRST).document().tag().children().get("LastUpdate").equals(new LongTag(11)),"exact old current FULL consumed");
                    check(read(storage,CHANGED).document().tag().children().get("LastUpdate").equals(new LongTag(44)),"stale early FULL replaced by new physical body");
                    check(read(storage,NEIGHBOR).document().tag().children().get("LastUpdate").equals(new LongTag(31)),"actual demanded neighbor consumed");
                    check(read(storage,UNHELD).document().tag().children().get("LastUpdate").equals(new LongTag(33)),"unheld ordinary read");
                    for(var at:expected.keySet())if(!List.of(FIRST,CHANGED,NEIGHBOR).contains(at))read(storage,at);
                    var after=owner.startupRegionReadStats();
                    check(after.captured()==expected.size()&&after.reused()==expected.size()-1&&after.changed()==1&&after.retainedBytes()==0,"exact compare/reuse/invalidation receipts "+after);
                    check(Arrays.equals(first,raw(region,FIRST))&&Arrays.equals(doc(CHANGED,44).bytes(),raw(region,CHANGED))&&Arrays.equals(unheld,raw(region,UNHELD)),
                            "reads don't rewrite physical slots");
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat_old")))&&Files.exists(logs.resolve("journal-1.bin")),"first saver backup + journal before storage");
                }finally{release.countDown();}
            }
            System.out.println("stock first level region: all present persistent FULL demand columns decoded while first saver blocked; exact reuses, one physical changed-body fallback, withdrawn and unheld no reuse, storage waits, no writes");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
