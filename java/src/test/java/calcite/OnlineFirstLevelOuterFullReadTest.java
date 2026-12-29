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

/** Actual D2670 startup border/starts reads may find an already FULL body.
 * A read-only outer receipt must not become a FULL admission receipt. */
public final class OnlineFirstLevelOuterFullReadTest {
    private static final String OVER="minecraft:overworld";
    private static final ChunkPos ANCHOR=new ChunkPos(32,32), BORDER=new ChunkPos(35,32),
            START=new ChunkPos(32,37), CHANGED=new ChunkPos(32,38), WITHDRAWN=new ChunkPos(32,39),
            LATER_FULL=new ChunkPos(32,40), UNHELD=new ChunkPos(128,32),
            RETRO=new ChunkPos(33,37), INVALID=new ChunkPos(34,37);
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static ChunkNbtDocument full(ChunkPos at,long tick){return OnlineFirstLevelRegionReadTest.doc(at,tick);}
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,value);return doc.withTag(new CompoundTag(fields));
    }
    private static void write(Path region,ChunkNbtDocument doc)throws IOException{OnlineFirstLevelProtoReadTest.write(region,doc);}
    private static byte[] raw(Path region,ChunkPos at)throws IOException{return OnlineFirstLevelProtoReadTest.raw(region,at);}
    private static void starts(TicketedStockChunks.Storage storage,ChunkPos at,long marker)throws IOException{
        var result=storage.readStartsStage(at);
        check(result instanceof TicketedStockChunks.StartsRead.Loaded,"actual FULL starts reader "+result);
        OnlineFirstLevelProtoReadTest.state(((TicketedStockChunks.StartsRead.Loaded)result).document(),marker,"full");
    }
    public static void main(String... args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("first-level-outer-full");var root=tmp.resolve("world");
        var folder=root.resolve("dimensions/minecraft/overworld/region");
        try{
            StockWorldInitializer.createFlat(root,assets,42);
            var positions=List.of(ANCHOR,BORDER,START,CHANGED,WITHDRAWN,LATER_FULL,UNHELD,RETRO,INVALID);
            for(int i=0;i<positions.size();i++)write(folder,full(positions.get(i),10+i));
            write(folder,with(full(RETRO,17),"retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:full")))));
            write(folder,with(full(INVALID,18),"structures",new IntTag(1)));
            var before=new LinkedHashMap<ChunkPos,byte[]>();for(var at:positions)before.put(at,raw(folder,at));
            var ticketData=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(OnlineFirstLevelProtoReadTest.ticket(ANCHOR)))));
            var demand=TicketedStockWorld.startupReadDemand(ticketData,true);
            check(demand.full().contains(ANCHOR)&&!demand.full().contains(BORDER)&&!demand.full().contains(LATER_FULL)
                    &&demand.reads().containsAll(List.of(BORDER,START,CHANGED,WITHDRAWN,LATER_FULL))
                    &&!demand.reads().contains(UNHELD),"actual persistent outer demand");
            var tickets=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(tickets,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",ticketData))))));
            var settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(
                    Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),NbtCodec.DEFAULT_LIMITS)
                    .tag()).children().get("data");
            byte[] oldLevel=Files.readAllBytes(root.resolve("level.dat"));
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            var release=new CountDownLatch(1);
            try(var owner=SavedWorldStart.openForReopenedStockStartup(root,null,"outer-full",16L<<20,777L);
                var lane=Executors.newSingleThreadExecutor();var reader=Executors.newSingleThreadExecutor()){
                lane.execute(()->{try{release.await();}catch(InterruptedException stopped){Thread.currentThread().interrupt();}});
                try{
                    check(owner.enqueueStockFirstLevel(lane),"accepted first writer");
                    reader.submit(()->{factory.prepareStartupReads(owner);return null;}).get(20,TimeUnit.SECONDS);
                    long outerBytes=List.of(BORDER,START,CHANGED,WITHDRAWN,LATER_FULL).stream().mapToLong(p->before.get(p).length).sum();
                    eq(owner.startupOuterFullReadStats(),new SavedWorldStart.StartupOuterFullReadStats(5,0,0,0,outerBytes));
                    eq(owner.startupRegionReadStats().captured(),1);
                    eq(owner.startupProtoReadStats().captured(),0);
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat"))),"first writer physically held");
                    for(var at:positions)check(Arrays.equals(before.get(at),raw(folder,at)),"early read mutated "+at);

                    // External adversary wins the next actual starts query.
                    write(folder,full(CHANGED,77));
                    var opening=reader.submit(()->owner.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project));
                    Thread.sleep(50);check(!opening.isDone(),"storage owner escaped first-level gate");
                    release.countDown();var storage=opening.get(10,TimeUnit.SECONDS);
                    eq(owner.prepareStockChunkTickets(OVER).data(),ticketData);
                    check(storage.supportsStartsStage(),"actual no-rescue/unkeyed starts owner");
                    eq(storage.borderProbe().orElseThrow().inspect(BORDER),TicketedStockChunks.BorderSlot.OCCUPIED);
                    starts(storage,START,12);starts(storage,CHANGED,77);
                    var withdrawn=storage.readForTicket(WITHDRAWN,new AtomicBoolean(false),p->{throw new AssertionError("withdrawn generated");},null);
                    check(withdrawn instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isEmpty(),"withdrawn outer full read");
                    eq(owner.startupOuterFullReadStats().discarded(),0);
                    starts(storage,WITHDRAWN,14);
                    // The later ordinary FULL admission explicitly discards
                    // the earlier read-only outer receipt and uses its own decoder.
                    OnlineFirstLevelProtoReadTest.state(OnlineFirstLevelProtoReadTest.readFull(storage,LATER_FULL),15,"full");
                    eq(owner.startupRegionReadStats().reused(),0);
                    starts(storage,UNHELD,16);
                    OnlineFirstLevelProtoReadTest.state(OnlineFirstLevelProtoReadTest.readFull(storage,ANCHOR),10,"full");
                    eq(owner.startupOuterFullReadStats(),new SavedWorldStart.StartupOuterFullReadStats(5,3,1,1,0));
                    eq(owner.startupRegionReadStats().reused(),1);
                    for(var at:positions)if(!at.equals(CHANGED))check(Arrays.equals(before.get(at),raw(folder,at)),"read rewrote "+at);
                    check(Arrays.equals(full(CHANGED,77).bytes(),raw(folder,CHANGED))&&
                            Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat_old"))),"current physical source and first backup exact");
                }finally{release.countDown();}
            }
            System.out.println("native first-level outer FULL: 5 actual read-only captured records, 3 exact border/starts reuses, changed physical fallback and later FULL discard; no early writes or unheld/admission reuse");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
