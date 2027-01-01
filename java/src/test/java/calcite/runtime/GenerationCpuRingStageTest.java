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

/** A real structured flat ticket. The first 128 jobs are the ordinary
 * source's existing ring searches, not added starts/terrain/holder work. */
public final class GenerationCpuRingStageTest {
    private static final ChunkPos AT=new ChunkPos(0,0);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);

    public static void main(String[] args)throws Exception{
        String files=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(files==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS (fresh stock ring jobs)");return;}
        var assets=Path.of(files);var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var src=generator(assets,structures);Path root=Files.createTempDirectory("cpu-rings-");
        try{
            var reference=run(root.resolve("base"),src,null,false);
            var probe=new Probe(false);var candidate=run(root.resolve("room"),src,probe,false);
            check(Arrays.equals(reference.document().bytes(),candidate.document().bytes()),"FULL bytes");
            check(Arrays.equals(reference.full().packet().encode(),candidate.full().packet().encode()),"packet bytes");
            var withdrawn=new Probe(true);
            check(run(root.resolve("withdrawn"),src,withdrawn,true)==null,"withdrawn publication");
            System.out.println("CAL-3106 Ring: "+(probe.stages-probe.baseStages)+" ring searches, "+probe.stages+" CPU stages and one Finish; one exact 3ms nap after the first ring, "+
                    candidate.document().bytes().length+" cold FULL / "+candidate.full().packet().encode().length+" packet bytes exact; withdrawn before second ring");
        }finally{try(var all=Files.walk(root)){for(var f:all.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static StockWorldGeneration generator(Path assets,StockWorldGeneration.Structures structures)throws IOException{
        String dim="minecraft:overworld";
        var descriptor=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                        "layers",new ListTag(10,List.of(layer(1,"bedrock"),layer(2,"dirt"),layer(1,"grass_block"))),
                        "biome",new StringTag("minecraft:plains"),
                        "structure_overrides",new ListTag(8,List.of(new StringTag("minecraft:strongholds")))))));
        var stem=new CompoundTag(Map.of("type",new StringTag(dim),"generator",descriptor));
        var settings=new CompoundTag(Map.of("seed",new LongTag(42),"generate_structures",new ByteTag((byte)1),
                "dimensions",new CompoundTag(Map.of(dim,stem))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                null,assets.resolve("features.gz"),structures);
    }
    private static Tag layer(int h,String block){
        return new CompoundTag(Map.of("height",new IntTag(h),"block",new StringTag("minecraft:"+block)));
    }
    private static final class Probe {
        final int expected,baseStages;
        long now;int stages,finishStarts,finishEnds,naps;
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        final boolean withdraw;final GenerationCpuRoom room;
        Probe(boolean withdraw){
            var passes=FeatureDependencyPlan.passes(AT,1);
            baseStages=passes.size()+FeatureDependencyPlan.terrainFor(passes).size();
            expected=128+baseStages;this.withdraw=withdraw;
            room=new GenerationCpuRoom(new GenerationCpuRoom.Meter(()->new GenerationCpuRoom.Limit("fixture",1,
                    ()->stages==1?100_000_000L:0L),()->-1),this::clock,this::nap);
            room.ticking(true);
        }
        long clock(){
            var calls=StackWalker.getInstance().walk(s->s.limit(15).toList());
            boolean advance=calls.stream().anyMatch(f->f.getClassName().equals(LiveDecorationJobs.class.getName())
                    &&f.getMethodName().equals("advanceStages"));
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
            check(n==3_000_000L&&stages==1&&finishStarts==0&&++naps==1,"unexpected ring nap "+n);
            now+=n;room.ticking(false);entered.countDown();
            if(withdraw)try{check(release.await(30,TimeUnit.SECONDS),"withdrawal timeout");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
        }
    }
    private static FreshStockLighting.Generated run(Path path,StockWorldGeneration src,Probe probe,boolean withdraw)throws Exception{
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
                var live=new TicketedStockChunks(graph,store,src,worker,true,TICKS,()->42L,BOUNDS,p->{},p->{})){
            if(probe!=null)live.bindGenerationCpuRoom(probe.room);
            graph.addTicket(AT.pack(),new Ticket(Type.PREGEN,33));while(graph.update()){}
            check(live.advance(AT,true),"ticket not started");
            if(withdraw)try{
                check(probe.entered.await(60,TimeUnit.SECONDS),"Ring wait never reached");
                graph.removeTicket(AT.pack(),Type.PREGEN,33);while(graph.update()){}live.reap();
            }finally{probe.release.countDown();}
            worker.submit(()->{}).get(120,TimeUnit.SECONDS);
            live.advance(AT,false);
            if(probe!=null)check(probe.stages==(withdraw?1:probe.expected)&&probe.naps==1&&probe.room.waitedNanos()==3_000_000L
                    &&probe.finishStarts==(withdraw?0:1)&&probe.finishEnds==probe.finishStarts,"Ring stage or terminal probe count "+probe.stages+" "+probe.expected);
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
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
