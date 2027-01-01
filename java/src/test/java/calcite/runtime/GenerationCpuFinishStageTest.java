package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Uses an injected quota clock, never an artificial delay in the generator.
 * The completed baseline and candidate each go through the real fresh ticket and a separate MCA. */
public final class GenerationCpuFinishStageTest {
    private static final ChunkPos AT=new ChunkPos(0,0);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();

    public static void main(String[] args)throws Exception{
        genericUnchanged();
        String files=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(files==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS (fresh flat/End ticket Finish)");return;}
        Path root=Files.createTempDirectory("cpu-finish-");
        try{
            for(boolean end:List.of(false,true)){
                var src=generator(Path.of(files),end);
                var bounds=new SavedChunkFeed.Dimension(src.level().minY(),src.level().height()/16,src.sky());
                var reference=run(root.resolve(end+"-base"),src,bounds,null,false);
                var probe=new Probe(false);var candidate=run(root.resolve(end+"-room"),src,bounds,probe,false);
                check(Arrays.equals(reference.document().bytes(),candidate.document().bytes()),"FULL bytes");
                check(Arrays.equals(reference.full().packet().encode(),candidate.full().packet().encode()),"packet bytes");
                var withdrawn=new Probe(true);
                check(run(root.resolve(end+"-withdrawn"),src,bounds,withdrawn,true)==null,"withdrawn publication");
                System.out.println((end?"End":"flat")+": "+probe.stages+" stages, one Finish nap, "+
                        candidate.document().bytes().length+" cold FULL and "+candidate.full().packet().encode().length+
                        " packet bytes equal; withdrawn Finish never started");
            }
        }finally{try(var filesIn=Files.walk(root)){for(var f:filesIn.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static StockWorldGeneration generator(Path a,boolean end)throws IOException{
        // A distinct named flat realm keeps the ordinary flat cohort rather than the uniform-overworld shortcut.
        String key=end?"minecraft:the_end":"calcite:flat";
        var descriptor=end?new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:end"),
                "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_end"))))):
                new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                        "layers",new ListTag(10,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block"))),
                        "biome",new StringTag("minecraft:plains")))));
        var stem=new CompoundTag(Map.of("type",new StringTag(end?key:"minecraft:overworld"),"generator",descriptor));
        var settings=new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(key,stem))));
        return StockWorldGeneration.open(settings,key,SurfaceAssets.open(a.resolve("surface.json.gz")),
                end?CarverAssets.open(a.resolve("carvers.json.gz")):null,a.resolve("features.gz"),null);
    }
    private static Tag layer(int h,String block){
        return new CompoundTag(Map.of("height",new IntTag(h),"block",new StringTag("minecraft:"+block)));
    }
    private static final class Probe {
        // Independent expected count from the native dependency-color schedule, not the candidate cursor.
        final int expected;long now;int stages,finishStarts,finishEnds,naps;
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        final boolean withdraw;final GenerationCpuRoom room;
        Probe(boolean withdraw){
            var passes=FeatureDependencyPlan.passes(AT,1);
            expected=passes.size()+FeatureDependencyPlan.terrainFor(passes).size();this.withdraw=withdraw;
            room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("fixture",1,
                    ()->stages==expected?100_000_000L:0L),()->-1),this::clock,this::nap);
            room.ticking(true);
        }
        long clock(){
            // Observe the room's existing start/finish calls, with no production counters or hooks.
            var calls=StackWalker.getInstance().walk(s->s.limit(15).toList());
            boolean advance=calls.stream().anyMatch(f->f.getClassName().equals(LiveDecorationJobs.class.getName())
                    &&f.getMethodName().equals("advance"));
            for(var f:calls)if(f.getClassName().equals(GenerationCpuRoom.class.getName())){
                if(f.getMethodName().equals("stageStarted")&&!advance)finishStarts++;
                if(f.getMethodName().equals("stageFinished")){
                    if(advance)stages++;else finishEnds++;now+=6_000_000L;
                }
                break;
            }
            return now;
        }
        void nap(long n){
            check(n==3_000_000L&&stages==expected&&finishStarts==0&&++naps==1,"unexpected nap "+n);
            now+=n;room.ticking(false);entered.countDown();
            if(withdraw)try{check(release.await(30,TimeUnit.SECONDS),"withdrawal timeout");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
        }
    }
    private static FreshStockLighting.Generated run(Path path,StockWorldGeneration src,SavedChunkFeed.Dimension bounds,
            Probe probe,boolean withdraw)throws Exception{
        Files.createDirectories(path);var graph=new ChunkDistanceManager();
        var result=new CompletableFuture<FreshStockLighting.Generated>();
        var store=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p){return Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit)throws IOException{
                check(p.equals(AT)&&permit.get()&&!withdraw,"withdrawn or foreign save");
                try(var region=AnvilRegionFile.open(path,p.regionX(),p.regionZ(),true)){g.document().writeTo(region,AnvilCompression.DEFLATE,42);}
                result.complete(g);return Optional.of(g.full());
            }
        };
        try(var worker=Executors.newSingleThreadExecutor();
                var live=new TicketedStockChunks(graph,store,src,worker,bounds.hasSky(),TICKS,()->42L,bounds,p->{},p->{})){
            if(probe!=null)live.bindGenerationCpuRoom(probe.room);
            graph.addTicket(AT.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
            check(live.advance(AT,true),"ticket not started");
            if(withdraw){
                try{
                    check(probe.entered.await(180,TimeUnit.SECONDS),"Finish wait never reached");
                    graph.removeTicket(AT.pack(),Type.PREGEN,33);while(graph.update()){}live.reap();
                }finally{probe.release.countDown();}
            }
            // The initial task and all its synchronous continuations precede this single-worker barrier.
            worker.submit(()->{}).get(180,TimeUnit.SECONDS);
            live.advance(AT,false);
            if(probe!=null)check(probe.stages==probe.expected&&probe.naps==1&&probe.room.waitedNanos()==3_000_000L
                    &&probe.finishStarts==(withdraw?0:1)&&probe.finishEnds==probe.finishStarts,"Finish or terminal probe count");
            if(withdraw){
                try(var entries=Files.list(path)){check(entries.findAny().isEmpty()&&!result.isDone(),"withdrawal wrote an MCA");}
                return null;
            }
            var body=result.getNow(null);check(body!=null,"missing publication");
            try(var region=AnvilRegionFile.openReadOnly(path,AT.regionX(),AT.regionZ())){
                check(Arrays.equals(body.document().bytes(),region.read(AT).orElseThrow()),"cold MCA mismatch");
            }
            return body;
        }
    }
    private static void genericUnchanged()throws Exception{
        var fake=new StockWorldGeneration.Cohort(){
            int calls;public boolean advance(){return ++calls==1;}
            public Optional<Map<ChunkPos,FreshStockDecoration.Column>> take(){check(calls==2,"generic terminal probe");return Optional.of(Map.of());}
        };
        var jobs=new LiveDecorationJobs(Runnable::run);var probe=new Probe(false);
        jobs.bindCpuRoom(probe.room);check(jobs.roomForFreshFinish(fake)==null,"generic finish timed");
        jobs.advance(fake,new AtomicBoolean(true)).get();
        check(probe.stages==2&&probe.finishStarts==0&&probe.naps==0,"generic stage behavior");
        System.out.println("generic cohort: unchanged terminal probe, no fresh Finish or extra nap");
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
