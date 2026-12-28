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

/** Actual current ordinary proto receipts in FULL, border and starts read owners across D2670. */
public final class OnlineFirstLevelProtoReadTest {
    static final String OVER="minecraft:overworld";
    static final ChunkPos FIRST=new ChunkPos(32,32),CHANGED=new ChunkPos(64,32),BORDER=new ChunkPos(35,32),
            START=new ChunkPos(32,37),RETRO=new ChunkPos(33,33),UNHELD=new ChunkPos(128,32);
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static CompoundTag ticket(ChunkPos pos){return new CompoundTag(Map.of("type",new StringTag("minecraft:forced"),
            "level",new IntTag(31),"chunk_pos",new IntArrayTag(new int[]{pos.x(),pos.z()})));}
    static ChunkNbtDocument proto(ChunkPos pos,String status,long marker,boolean retro){
        var doc=ChunkNbtDocument.createFull(pos,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag("minecraft:"+status));fields.put("isLightOn",new ByteTag((byte)(status.equals("spawn")?1:0)));
        fields.put("entities",new ListTag(0,List.of()));fields.put("LastUpdate",new LongTag(marker));
        if(retro)fields.put("retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:full"))));
        return doc.withTag(new CompoundTag(fields));
    }
    static void write(Path region,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
            doc.writeTo(file,AnvilCompression.DEFLATE,1);
        }
    }
    static byte[] raw(Path region,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    static ChunkNbtDocument readFull(TicketedStockChunks.Storage storage,ChunkPos at)throws IOException{
        var result=storage.readForTicket(at,new AtomicBoolean(true),p->{throw new AssertionError("unexpected proto generation");},null);
        check(result instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isPresent(),"native existing SPAWN promotion "+result);
        return ((TicketedStockChunks.SavedRead.Loaded)result).body().orElseThrow().document();
    }
    static void state(ChunkNbtDocument doc,long marker,String status){
        check(doc.tag().children().get("LastUpdate").equals(new LongTag(marker))&&doc.status().orElseThrow().equals("minecraft:"+status),
                "physical current source/status "+doc.tag());
    }
    public static void main(String... args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("first-level-proto");var root=tmp.resolve("world");var region=root.resolve("dimensions/minecraft/overworld/region");
        try{
            StockWorldInitializer.createFlat(root,assets,42);Files.createDirectories(region);
            write(region,proto(FIRST,"spawn",11,false));write(region,proto(CHANGED,"spawn",22,false));
            write(region,proto(BORDER,"spawn",33,false));write(region,proto(START,"structure_starts",44,false));
            write(region,proto(RETRO,"spawn",55,true));write(region,proto(UNHELD,"spawn",66,false));
            var positions=List.of(FIRST,CHANGED,BORDER,START,RETRO,UNHELD);
            var before=new LinkedHashMap<ChunkPos,byte[]>();for(var at:positions)before.put(at,raw(region,at));
            var ticketData=new CompoundTag(Map.of("tickets",new ListTag(10,List.of(ticket(FIRST),ticket(CHANGED)))));
            var path=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/data/minecraft")).resolve("chunk_tickets.dat");
            Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",ticketData))))));
            var settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(root.resolve("data/minecraft/world_gen_settings.dat"))),
                    NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
            byte[] oldLevel=Files.readAllBytes(root.resolve("level.dat"));
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},new TickRate()::runs,true);
            var release=new CountDownLatch(1);
            // Actual existing starts reader is restricted to no-rescue unkeyed stock startup.
            try(var owner=SavedWorldStart.openForReopenedStockStartup(root,null,"proto",16L<<20,555L);
                var lane=Executors.newSingleThreadExecutor();var reader=Executors.newSingleThreadExecutor()){
                lane.execute(()->{try{release.await();}catch(InterruptedException failure){Thread.currentThread().interrupt();}});
                try{
                    check(owner.enqueueStockFirstLevel(lane),"accepted first writer");
                    reader.submit(()->{factory.prepareStartupReads(owner);return null;}).get(20,TimeUnit.SECONDS);
                    var stats=owner.startupProtoReadStats();
                    long bytes=List.of(FIRST,CHANGED,BORDER,START).stream().mapToLong(p->before.get(p).length).sum();
                    check(stats.captured()==4&&stats.reused()==0&&stats.changed()==0&&stats.retainedBytes()==bytes,"only actual FULL/border/starts proto demand captured "+stats);
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat"))),"first writer held");
                    for(var at:positions)check(Arrays.equals(before.get(at),raw(region,at)),"no proto promotion before first saver "+at);
                    write(region,proto(CHANGED,"spawn",77,false)); // external fixture adversary, not startup publication
                    var opening=reader.submit(()->owner.openStockChunkStorage(OVER,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project));
                    Thread.sleep(50);check(!opening.isDone(),"no early storage owner");
                    release.countDown();var storage=opening.get(10,TimeUnit.SECONDS);
                    check(owner.prepareStockChunkTickets(OVER).data().equals(ticketData),"held ticket metadata exact");
                    var withdrawn=storage.readForTicket(FIRST,new AtomicBoolean(false),p->{throw new AssertionError("withdrawn generation");},null);
                    check(withdrawn instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isEmpty()&&owner.startupProtoReadStats().reused()==0,"withdrawn reader did not consume");
                    state(readFull(storage,FIRST),11,"full");
                    state(readFull(storage,CHANGED),77,"full");
                    var border=storage.borderProbe().orElseThrow().inspect(BORDER);
                    check(border instanceof TicketedStockChunks.SavedSpawn,"actual light-border stock proto "+border);
                    state(((TicketedStockChunks.SavedSpawn)border).document(),33,"spawn");
                    check(storage.supportsStartsStage(),"actual no-rescue starts owner");
                    var start=storage.readStartsStage(START);
                    check(start instanceof TicketedStockChunks.StartsRead.Loaded,"actual stored starts proto");
                    state(((TicketedStockChunks.StartsRead.Loaded)start).document(),44,"structure_starts");
                    var ordinary=storage.borderProbe().orElseThrow().inspect(UNHELD);
                    check(ordinary instanceof TicketedStockChunks.SavedSpawn,"unheld ordinary source");
                    var after=owner.startupProtoReadStats();
                    check(after.captured()==4&&after.reused()==3&&after.changed()==1&&after.retainedBytes()==0,"actual proto receipt use + change "+after);
                    for(var at:List.of(BORDER,START,RETRO,UNHELD))check(Arrays.equals(before.get(at),raw(region,at)),"read-only proto unchanged "+at);
                    check(Arrays.equals(oldLevel,Files.readAllBytes(root.resolve("level.dat_old"))),"first saver preceded actual promoted writes");
                }finally{release.countDown();}
            }
            System.out.println("stock first-level ordinary proto: four real current FULL/border/starts demand records read while first saver held, three exact reuses, one physical changed-body promotion, no early write, withdrawn/unheld/retrogen excluded");
        }finally{try(var all=Files.walk(tmp)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
