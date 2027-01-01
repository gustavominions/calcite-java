package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Exercise the actual detached stock flat feature worker at its first
 * ready pass, with native 3x3 overlap geometry and existing cancellation. */
public final class GenerationCpuReadyDecorationTest {
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(0,1),C=new ChunkPos(-1,0),D=new ChunkPos(20,23),
            E=new ChunkPos(-1,1);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final FlatWorldSettings FLAT=new FlatWorldSettings(List.of(
            new FlatWorldSettings.Layer(1,"minecraft:bedrock"),new FlatWorldSettings.Layer(2,"minecraft:dirt"),
            new FlatWorldSettings.Layer(1,"minecraft:grass_block")),"minecraft:plains",null,false,false);
    private record Inputs(SurfaceAssets surface,Path facts){}
    private record Cut(ChunkPos at,FreshFlatDecoration cohort,AtomicBoolean permit){}
    private record Receipt(byte[] document,byte[] wire){}

    public static void main(String[] args)throws Exception{
        String files=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(files==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS (overlapping fresh decoration workers)");return;}
        var dir=Path.of(files);var in=new Inputs(SurfaceAssets.open(dir.resolve("surface.json.gz")),dir.resolve("features.gz"));
        Path root=Files.createTempDirectory("ready-decoration");
        try{
            var expected=new HashMap<ChunkPos,Receipt>();
            for(var at:List.of(A,C,D)){
                var fresh=open(in,at);while(fresh.advance()){}
                expected.put(at,finish(at,fresh.take().orElseThrow()));
            }
            withdrawalAndIndependent(in,root.resolve("first"),expected);
            rejectedAndGranted(in,root.resolve("second"),expected);
        }finally{try(var all=Files.walk(root)){for(var f:all.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static FreshFlatDecoration open(Inputs in,ChunkPos at)throws IOException{
        return FreshFlatDecoration.withoutStructures(at,42,LEVEL,FLAT,in.surface,in.facts);
    }
    /** Prepare only the same ordered actual terrain prefix. The final real
     * terrain job is measured on the worker as its preceding job. */
    private static Cut beforePass(Inputs in,ChunkPos at)throws IOException{
        var fresh=open(in,at);
        int terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(at,1)).size();
        for(int i=0;i<terrain-1;i++)check(fresh.nextDecoration()==null&&fresh.advance(),"missing real terrain "+at);
        check(fresh.nextDecoration()==null,"terrain was already complete");
        return new Cut(at,fresh,new AtomicBoolean(true));
    }
    private static final class Probe {
        final AtomicLong now=new AtomicLong(),used=new AtomicLong();
        final AtomicInteger starts=new AtomicInteger(),ends=new AtomicInteger(),naps=new AtomicInteger();
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        final GenerationCpuRoom room;
        Probe(){
            room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("fixture",1,used::get),()->-1),
                    this::clock,this::nap);
            room.ticking(true);check(!room.full(),"meter initially full");
        }
        long clock(){
            String method=StackWalker.getInstance().walk(s->s.skip(1).findFirst().orElseThrow().getMethodName());
            if(method.equals("stageStarted"))starts.incrementAndGet();
            else if(method.equals("stageFinished"))ends.incrementAndGet();
            return now.get();
        }
        void nap(long ns){
            check(ns==3_000_000L&&naps.incrementAndGet()==1,"blocked or retried pass slept");
            now.addAndGet(ns);entered.countDown();
            try{check(release.await(30,TimeUnit.SECONDS),"ready claim release timed out");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
        }
        void stopWaiting(){room.ticking(false);release.countDown();}
        void checkCounts(int seeded,int completed){
            int expected=seeded+completed*FeatureDependencyPlan.passes(A,1).size();
            check(starts.get()==expected&&ends.get()==expected&&naps.get()==1,"duplicate or missing CPU stage "+starts+"/"+ends);
        }
    }
    private static Future<CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>>> drive(
            ExecutorService pool,LiveDecorationJobs jobs,Probe probe,Cut cut,boolean first){
        return pool.submit(()->{
            long start=probe.room.stageStarted();
            check(cut.cohort.advance()&&cut.cohort.nextDecoration()!=null,"final real terrain");
            probe.now.addAndGet(6_000_000L);probe.room.stageFinished(start);
            if(first)probe.used.set(100_000_000L);
            return jobs.advance(cut.cohort,cut.permit,jobs.roomForFreshFinish(cut.cohort));
        });
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> get(
            Future<CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>>> f)throws Exception{
        return f.get(30,TimeUnit.SECONDS).get(40,TimeUnit.SECONDS);
    }
    private static void firstPass(Cut cut,ChunkPos expected){
        check(expected.equals(FeatureDependencyPlan.passes(cut.at,1).getFirst()),"unexpected overlap fixture "+cut.at);
        check(cut.cohort.nextDecoration()==null,"premature first pass");
    }
    private static void queue(LiveDecorationJobs jobs,int running,int waiting)throws Exception{
        var active=LiveDecorationJobs.class.getDeclaredField("running");active.setAccessible(true);
        var queue=LiveDecorationJobs.class.getDeclaredField("freshWaiting");queue.setAccessible(true);
        synchronized(jobs){
            check(((Map<?,?>)active.get(jobs)).size()==running&&((Collection<?>)queue.get(jobs)).size()==waiting,
                    "lost or duplicate readiness reservation");
        }
    }
    private static void withdrawalAndIndependent(Inputs in,Path root,Map<ChunkPos,Receipt> expected)throws Exception{
        var a=beforePass(in,A);var b=beforePass(in,B);var c=beforePass(in,C);var d=beforePass(in,D);
        var first=FeatureDependencyPlan.passes(A,1).getFirst();
        firstPass(a,first);firstPass(b,first);firstPass(c,first);
        check(Math.abs((long)first.x()-FeatureDependencyPlan.passes(D,1).getFirst().x())>2,"independent fixture conflicts");
        try(var pool=Executors.newFixedThreadPool(2)){
            var probe=new Probe();var jobs=new LiveDecorationJobs(pool);jobs.bindCpuRoom(probe.room);
            var owner=drive(pool,jobs,probe,a,true);
            CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> withdrawn,successor;
            try{
                check(probe.entered.await(30,TimeUnit.SECONDS),"first ready pass never waited");
                queue(jobs,1,0);
                withdrawn=drive(pool,jobs,probe,b,false).get(10,TimeUnit.SECONDS);
                successor=drive(pool,jobs,probe,c,false).get(10,TimeUnit.SECONDS);
                check(!withdrawn.isDone()&&!successor.isDone()&&probe.naps.get()==1,"blocked pass used room or worker");
                queue(jobs,1,2);
                b.permit.set(false);
                // A disjoint actual job uses the free worker while the original
                // ready owner is still blocked in its synthetic quota nap.
                probe.room.ticking(false);
                cold(root.resolve("independent"),D,get(drive(pool,jobs,probe,d,false)),expected.get(D));
                queue(jobs,1,1);
                check(withdrawn.get(10,TimeUnit.SECONDS)==null,"expired waiting permit retained");
                check(!owner.isDone()&&!successor.isDone(),"independent job released conflict");
            }finally{probe.stopWaiting();}
            cold(root.resolve("owner"),A,get(owner),expected.get(A));
            cold(root.resolve("successor"),C,successor.get(40,TimeUnit.SECONDS),expected.get(C));
            check(withdrawn.get(10,TimeUnit.SECONDS)==null&&b.cohort.take().isEmpty(),"queued withdrawn pass ran");
            queue(jobs,0,0);probe.checkCounts(4,3);
        }
        System.out.println("DECORATE readiness: two actual waiters, zero blocked naps; disjoint job finished while conflict held; one queued withdrawal, three exact cold FULL/packet bodies");
    }
    private static void rejectedAndGranted(Inputs in,Path root,Map<ChunkPos,Receipt> expected)throws Exception{
        var a=beforePass(in,A);var b=beforePass(in,B);var e=beforePass(in,E);var c=beforePass(in,C);
        var first=FeatureDependencyPlan.passes(A,1).getFirst();
        for(var cut:List.of(a,b,e,c))firstPass(cut,first);
        var handoffs=new AtomicInteger();var held=new AtomicReference<Runnable>();var parked=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            var probe=new Probe();
            Executor dispatch=task->{
                switch(handoffs.incrementAndGet()){
                    case 1 -> throw new RejectedExecutionException("fixture rejected ready pass");
                    case 2 -> {check(held.compareAndSet(null,task),"multiple reserved callbacks");parked.countDown();}
                    default -> pool.execute(task);
                }
            };
            var jobs=new LiveDecorationJobs(dispatch);jobs.bindCpuRoom(probe.room);
            var owner=drive(pool,jobs,probe,a,true);
            CompletableFuture<Map<ChunkPos,FreshStockDecoration.Column>> rejected,afterGrant,successor;
            try{
                check(probe.entered.await(30,TimeUnit.SECONDS),"missing original ready pass");
                rejected=drive(pool,jobs,probe,b,false).get(10,TimeUnit.SECONDS);
                afterGrant=drive(pool,jobs,probe,e,false).get(10,TimeUnit.SECONDS);
                successor=drive(pool,jobs,probe,c,false).get(10,TimeUnit.SECONDS);
                queue(jobs,1,3);
            }finally{probe.stopWaiting();}
            try{
                check(parked.await(30,TimeUnit.SECONDS),"no reserved callback after rejection");
                e.permit.set(false);pool.execute(Objects.requireNonNull(held.getAndSet(null)));
                try{rejected.get(10,TimeUnit.SECONDS);throw new AssertionError("rejected ready reservation succeeded");}
                catch(ExecutionException failure){check(failure.getCause() instanceof RejectedExecutionException,"wrong ready rejection");}
                check(afterGrant.get(10,TimeUnit.SECONDS)==null,"withdrawn ready reservation ran");
                check(b.cohort.take().isEmpty()&&e.cohort.take().isEmpty(),"failed worker published");
                cold(root.resolve("owner"),A,get(owner),expected.get(A));
                cold(root.resolve("replacement"),C,successor.get(40,TimeUnit.SECONDS),expected.get(C));
                queue(jobs,0,0);probe.checkCounts(4,2);
            }finally{
                var task=held.getAndSet(null);
                if(task!=null){e.permit.set(false);pool.execute(task);}
            }
        }
        System.out.println("DECORATE readiness: rejected reservation and post-grant withdrawal released exactly once; successor completed, two more cold FULL/packet bodies");
    }
    private static Receipt finish(ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> cols)throws IOException{
        var full=FreshStockLighting.finish(at,cols,true,TICKS,42);
        return new Receipt(full.document().bytes(),full.full().packet().encode());
    }
    private static void cold(Path path,ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> cols,Receipt expected)throws IOException{
        check(cols!=null,"missing actual feature handoff "+at);
        var body=finish(at,cols);check(Arrays.equals(expected.document,body.document)&&Arrays.equals(expected.wire,body.wire),"ready owner changed FULL "+at);
        Files.createDirectories(path);
        try(var region=AnvilRegionFile.open(path,at.regionX(),at.regionZ(),true)){
            region.write(at,body.document,AnvilCompression.DEFLATE,42);
        }
        try(var region=AnvilRegionFile.openReadOnly(path,at.regionX(),at.regionZ())){
            check(Arrays.equals(body.document,region.read(at).orElseThrow()),"cold ready owner changed "+at);
        }
    }
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
