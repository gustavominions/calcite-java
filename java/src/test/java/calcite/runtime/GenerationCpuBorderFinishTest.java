package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Real stock saved-world storage, held level-34 epoch, and the same
 * current per-position dependency before-image on FULL promotion. */
public final class GenerationCpuBorderFinishTest {
    private static final String DIM="fixture:flat";
    private static final ChunkPos AT=new ChunkPos(32,-33),NEAR=new ChunkPos(33,-33);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final int DECORATED=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(AT,1)).size()
            +FeatureDependencyPlan.passes(AT,1).size();
    private record Receipt(byte[] nbt,byte[] packet){}

    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(assets==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS (held physical border Finish)");return;}
        Path root=Files.createTempDirectory("cpu-border-finish");var input=Path.of(assets);
        try{
            var baseline=ordinary(root.resolve("baseline"),input);
            reused(root.resolve("reuse"),input,baseline);
            changedInput(root.resolve("changed"),input,baseline);
        }finally{try(var all=Files.walk(root)){for(var f:all.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static Tag layer(int h,String name){return new CompoundTag(Map.of("height",new IntTag(h),"block",new StringTag("minecraft:"+name)));}
    private static void setup(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        Path settings=root.resolve("data/minecraft/world_gen_settings.dat");
        Named named;try(var in=new GZIPInputStream(Files.newInputStream(settings))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
        var wrapper=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)wrapper.get("data")).children());
        var dimensions=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var flat=new CompoundTag(Map.of("layers",new ListTag(10,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block"))),
                "biome",new StringTag("minecraft:plains")));
        dimensions.put(DIM,new CompoundTag(Map.of("type",new StringTag("minecraft:overworld"),"generator",
                new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",flat)))));
        data.put("generate_structures",new ByteTag((byte)0));data.put("dimensions",new CompoundTag(dimensions));
        wrapper.put("data",new CompoundTag(data));
        try(var out=new GZIPOutputStream(Files.newOutputStream(settings))){out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(wrapper))));}
    }
    private static StockWorldGeneration generator(SavedWorldStart w,Path assets)throws IOException{
        var src=w.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
        check(src.begin(AT) instanceof FreshFlatDecoration,"fixture is not the ordinary fresh flat owner");
        return src;
    }
    private static TicketedStockChunks.Storage storage(SavedWorldStart w,StockWorldGeneration src)throws IOException{
        return w.openStockChunkStorage(DIM,src.settings(),TICKS,FreshStockLighting::project);
    }
    private static TicketedStockChunks live(ChunkDistanceManager graph,TicketedStockChunks.Storage disk,StockWorldGeneration src,ExecutorService pool){
        return new TicketedStockChunks(graph,disk,src,pool,true,TICKS,()->42L,BOUNDS,p->{},p->{});
    }
    private static Path region(Path root){return root.resolve("dimensions/fixture/flat/region");}
    private static Optional<byte[]> raw(Path root,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(region(root),at.regionX(),at.regionZ())){return file.read(at);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }
    private static Receipt read(Path root,TicketedStockChunks.Storage disk)throws IOException{
        return new Receipt(raw(root,AT).orElseThrow(),disk.load(AT).orElseThrow().packet().encode());
    }
    private static void equal(Receipt a,Receipt b){
        check(Arrays.equals(a.nbt,b.nbt)&&Arrays.equals(a.packet,b.packet),"held FULL changed from ordinary reference");
    }
    private static void want(ChunkDistanceManager g,int level){g.addTicket(AT.pack(),new Ticket(Type.PREGEN,level));settle(g);}
    private static void settle(ChunkDistanceManager g){while(g.update()){}}
    private static void worker(ExecutorService pool)throws Exception{pool.submit(()->{}).get(40,TimeUnit.SECONDS);}

    private static final class Probe{
        final AtomicLong now=new AtomicLong(),used=new AtomicLong();
        final AtomicInteger starts=new AtomicInteger(),ends=new AtomicInteger(),naps=new AtomicInteger();
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        final GenerationCpuRoom room;final boolean throttle;
        Probe(boolean throttle){
            this.throttle=throttle;
            room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("fixture",1,used::get),()->-1),
                    this::clock,this::nap);
            room.ticking(true);
        }
        long clock(){
            String caller=StackWalker.getInstance().walk(s->s.skip(1).findFirst().orElseThrow().getMethodName());
            if(caller.equals("stageStarted"))starts.incrementAndGet();
            else if(caller.equals("stageFinished")){
                int n=ends.incrementAndGet();long nowAt=now.addAndGet(6_000_000L);
                if(throttle&&n==DECORATED)used.set(100_000_000L);
                return nowAt;
            }
            return now.get();
        }
        void nap(long ns){
            check(throttle&&naps.incrementAndGet()==1&&ns==3_000_000L&&ends.get()==DECORATED&&starts.get()==DECORATED,
                    "unexpected border terminal or Finish nap");
            now.addAndGet(ns);room.ticking(false);entered.countDown();
            try{check(release.await(30,TimeUnit.SECONDS),"Finish wait not released");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
        }
        void count(int count,int waits){
            check(starts.get()==count&&ends.get()==count&&naps.get()==waits,"wrong stage count "+starts+"/"+ends+"/"+naps);
        }
    }
    private static void border(TicketedStockChunks chunks,ChunkDistanceManager graph,ExecutorService pool,
            TicketedStockChunks.Storage disk,Path root,Probe probe)throws Exception{
        check(disk.neighbors(AT).isEmpty(),"border has foreign inputs");
        want(graph,34);check(chunks.advance(AT,true),"border not launched");worker(pool);
        check(chunks.inFlight()==0&&chunks.ready(AT).isEmpty()&&graph.fullDemand(AT.pack()).isEmpty()&&raw(root,AT).isEmpty(),
                "border was published or still in flight");
        probe.count(DECORATED,0);
    }
    private static Receipt ordinary(Path root,Path assets)throws Exception{
        setup(root);
        try(var world=SavedWorldStart.open(root);var pool=Executors.newSingleThreadExecutor()){
            var src=generator(world,assets);var disk=storage(world,src);var graph=new ChunkDistanceManager();
            try(var chunks=live(graph,disk,src,pool)){
                want(graph,33);check(chunks.advance(AT,true),"reference FULL not launched");worker(pool);
                chunks.advance(AT,false);return read(root,disk);
            }
        }
    }
    private static void reused(Path root,Path assets,Receipt baseline)throws Exception{
        setup(root);
        try(var world=SavedWorldStart.open(root);var pool=Executors.newSingleThreadExecutor()){
            var src=generator(world,assets);var disk=storage(world,src);var graph=new ChunkDistanceManager();
            var probe=new Probe(true);
            try(var chunks=live(graph,disk,src,pool)){
                chunks.bindGenerationCpuRoom(probe.room);
                try{
                    border(chunks,graph,pool,disk,root,probe);var held=graph.borderDemand(AT.pack()).orElseThrow();
                    want(graph,33);var old=graph.fullDemand(AT.pack()).orElseThrow();
                    check(chunks.advance(AT,true),"held FULL not launched");
                    check(probe.entered.await(15,TimeUnit.SECONDS)&&raw(root,AT).isEmpty(),"reused Finish did not wait or wrote before CPU");
                    graph.removeTicket(AT.pack(),Type.PREGEN,33);settle(graph);chunks.reap();
                    check(held.equals(graph.borderDemand(AT.pack()).orElseThrow())&&graph.fullDemand(AT.pack()).isEmpty()
                            &&chunks.inFlight()==1&&raw(root,AT).isEmpty(),"withdrawal lost held dependency or dispatched worker");
                    want(graph,33);
                    check(!old.equals(graph.fullDemand(AT.pack()).orElseThrow())&&held.equals(graph.borderDemand(AT.pack()).orElseThrow())
                            &&!chunks.advance(AT,true),"new FULL escaped previous dispatched Finish");
                }finally{probe.release.countDown();}
                worker(pool);chunks.reapWithdrawals();
                check(chunks.advance(AT,true),"replacement FULL not launched");worker(pool);chunks.advance(AT,false);
                equal(baseline,read(root,disk));probe.count(DECORATED+1,1);
            }
        }
        check(Arrays.equals(baseline.nbt,raw(root,AT).orElseThrow()),"cold reuse bytes");
        System.out.println("held border reused: "+DECORATED+" real prerequisites once, one 3ms reused Finish wait withdrawn, successor only Finish; same "+baseline.nbt.length+" cold FULL / "+baseline.packet.length+" packet bytes");
    }
    private static void changedInput(Path root,Path assets,Receipt baseline)throws Exception{
        setup(root);
        try(var world=SavedWorldStart.open(root);var pool=Executors.newSingleThreadExecutor()){
            var src=generator(world,assets);var disk=storage(world,src);var graph=new ChunkDistanceManager();var probe=new Probe(false);
            try(var chunks=live(graph,disk,src,pool)){
                chunks.bindGenerationCpuRoom(probe.room);border(chunks,graph,pool,disk,root,probe);
                // The existing physical store obtains a real other FULL after
                // the border receipt. No injected/foreign generator document.
                var neighbor=src.begin(NEAR);while(neighbor.advance()){}
                var full=FreshStockLighting.finish(NEAR,neighbor.take().orElseThrow(),true,TICKS,42);
                check(disk.publishIfAbsent(NEAR,full,new AtomicBoolean(true)).isPresent(),"physical neighbor not accepted");
                byte[] before=raw(root,NEAR).orElseThrow();
                check(disk.neighbors(AT).stream().anyMatch(doc->doc.position().equals(NEAR)),"physical source change not observed");
                want(graph,33);check(chunks.advance(AT,true),"changed-input FULL not launched");worker(pool);chunks.advance(AT,false);
                equal(baseline,read(root,disk));
                // The legacy nonempty-input path still runs its full source and
                // its original terminal probe; it is not a reused CPU Finish.
                probe.count(DECORATED*2+1,0);
                check(Arrays.equals(before,raw(root,NEAR).orElseThrow()),"neighbor overwritten by changed-input generation");
            }
        }
        check(Arrays.equals(baseline.nbt,raw(root,AT).orElseThrow()),"cold changed-input bytes");
        System.out.println("physical neighborhood changed: refused reuse, reran "+DECORATED+" real prerequisites; neighbor unchanged; cold FULL/packet exact");
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
