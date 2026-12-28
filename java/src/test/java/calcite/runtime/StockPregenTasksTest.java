package calcite.runtime;

import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native saved task resumes the real stock level queue and physical MCA records. */
public final class StockPregenTasksTest {
    static final String DIM="fixture:deep";
    static final ChunkPos WEST=new ChunkPos(111,104), EAST=new ChunkPos(112,104), MISSING=new ChunkPos(110,104);
    static final ChunkPos TENTH=new ChunkPos(120,104), SEVENTEENTH=new ChunkPos(127,104);
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,16,false);
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("pregen-task-real");
        try{
            walks();
            SavedWorldStartTest.setUp(root);
            var folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/region"));
            var area=new LinkedHashSet<ChunkPos>();
            for(int x=111;x<=128;x++)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)area.add(new ChunkPos(x+dx,104+dz));
            for(var at:area)if(!at.equals(MISSING))write(folder,at,!List.of(WEST,EAST,TENTH,SEVENTEENTH).contains(at));
            var descriptor=Files.createDirectories(root.resolve("data/calcite")).resolve("pregen.dat");
            var row=new CompoundTag(Map.of("dimension",new StringTag(DIM),"shape",new StringTag("rectangle"),"pattern",new StringTag("loop"),
                    "center_x",new DoubleTag(1920),"center_z",new DoubleTag(1672),"radius",new DoubleTag(136),"radius_z",new DoubleTag(0),
                    "passed",new LongTag(0),"spent",new LongTag(0),"paused",new ByteTag((byte)0)));
            var payload=new CompoundTag(Map.of("tasks",new ListTag(10,List.of(row))));
            Files.write(descriptor,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",payload))))));
            byte[] initial=Files.readAllBytes(descriptor);
            CompoundTag settings=payload(root.resolve("data/minecraft/world_gen_settings.dat"));
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var workers=new Queued();
                try(var level=new TicketedStockLevel(2,2,storage,p->{throw new AssertionError("saved pregen regenerated "+p);},workers,false,TICKS,()->0L,BOUNDS)){
                    var tasks=new StockPregenTasks(owner.stockPregenSave().orElseThrow(),Map.of(DIM,level));
                    var queue=new PlayerChunkWorkQueue(level);
                    tasks.step(0,true);level.settleBetweenTicks();check(level.fullDemand().isEmpty(),"give way admitted task");
                    tasks.step(1,false);level.settleBetweenTicks();
                    check(level.fullDemand().containsAll(List.of(WEST,EAST)),"task failed actual hold");
                    for(int i=0;i<512;i++){
                        queue.advance(1,(p,e)->{if(!p.equals(MISSING))throw new AssertionError(p.toString(),e);});workers.runAll();tasks.step(i+2,false);level.settleBetweenTicks();
                        check(!level.fullDemand().contains(SEVENTEENTH),"bounded native double window let seventeenth center escape first hole");
                    }
                    // East may finish, but the missing west halo forbids skipping its hole.
                    check(Arrays.equals(initial,Files.readAllBytes(descriptor)),"descriptor overtook missing first chunk");
                    check(!level.fullResident(WEST),"missing halo published");
                    check(storage.load(EAST).orElseThrow().document().tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0,
                            "later center never physically finished across first hole");
                    check(storage.load(TENTH).orElseThrow().document().tag().children().get("isLightOn") instanceof ByteTag tenth&&tenth.value()!=0,
                            "completed slots must free active capacity past the original eight-position limit");
                    tasks.step(30_000,false);
                    var saved=taskRow(descriptor);
                    check(((LongTag)saved.children().get("passed")).value()==0&&((LongTag)saved.children().get("spent")).value()==30_000,
                            "periodic native save must retain the contiguous prefix and elapsed milliseconds");
                    tasks.step(30_250,false);tasks.close();level.settleBetweenTicks();
                    var closed=taskRow(descriptor);
                    check(((LongTag)closed.children().get("passed")).value()==0&&((LongTag)closed.children().get("spent")).value()==30_250,
                            "shutdown must save elapsed time without overtaking first missing halo");
                }
            }
            write(folder,MISSING,true);
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                var workers=new Queued();
                try(var level=new TicketedStockLevel(2,2,storage,p->{throw new AssertionError("saved pregen regenerated "+p);},workers,false,TICKS,()->0L,BOUNDS)){
                    var tasks=new StockPregenTasks(owner.stockPregenSave().orElseThrow(),Map.of(DIM,level));
                    var queue=new PlayerChunkWorkQueue(level);
                    for(int i=0;i<1024&&!((ListTag)payload(descriptor).children().get("tasks")).elements().isEmpty();i++){
                        tasks.step(i,false);level.settleBetweenTicks();queue.advance(1,(p,e)->{throw new AssertionError(p.toString(),e);});workers.runAll();
                    }
                    check(((ListTag)payload(descriptor).children().get("tasks")).elements().isEmpty(),"cold task never completed");
                    tasks.close();level.settleBetweenTicks();
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                for(var at:List.of(WEST,EAST,TENTH,SEVENTEENTH)){
                    var doc=storage.load(at).orElseThrow().document();
                    check(doc.tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0,"descriptor preceded physical FULL");
                }
            }
            System.out.println("stock persisted PREGEN: 36 walks, held first hole remains durable across bounded double window, periodic/shutdown saves, cold descriptor resumes real FULLs");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    static void walks()throws IOException{
        for(String shape:List.of("square","rectangle","circle","ellipse","diamond","triangle","pentagon","hexagon","star")){
            Set<ChunkPos> expected=null;
            for(String pattern:List.of("loop","region","concentric","spiral")){
                var walk=new StockPregenTasks.Selection(shape,pattern,8,8,33,19).walk();
                var distinct=new HashSet<>(walk);check(walk.size()==distinct.size(),"duplicate");
                if(expected==null)expected=distinct;else check(expected.equals(distinct),"walk changed shape");
            }
        }
        var spiral=new StockPregenTasks.Selection("square","spiral",8,8,16,16).walk();
        check(spiral.equals(List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(1,1),new ChunkPos(0,1),new ChunkPos(-1,1),new ChunkPos(-1,0),new ChunkPos(-1,-1),new ChunkPos(0,-1),new ChunkPos(1,-1))),"spiral native order");
    }
    static CompoundTag taskRow(Path path)throws IOException{return (CompoundTag)((ListTag)payload(path).children().get("tasks")).elements().getFirst();}
    static CompoundTag payload(Path path)throws IOException{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(path)),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    static void write(Path folder,ChunkPos at,boolean lit)throws IOException{
        var doc=ChunkNbtDocument.createFull(at,0);var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)(lit?1:0)));
        try(var f=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(fields)).writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static final class Queued extends AbstractExecutorService{
        final ArrayDeque<Runnable> jobs=new ArrayDeque<>();void runAll(){while(!jobs.isEmpty())jobs.removeFirst().run();}
        public void execute(Runnable r){jobs.addLast(r);}public void shutdown(){}public List<Runnable> shutdownNow(){var out=List.copyOf(jobs);jobs.clear();return out;}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return jobs.isEmpty();}public boolean awaitTermination(long n,TimeUnit u){return jobs.isEmpty();}
    }
}
