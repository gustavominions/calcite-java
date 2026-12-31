package calcite.runtime;

import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Existing local unjournaled stock PREGEN, real retained FULL prefix
 * checkpoints at native cadence, nanos accumulated before stored ms. */
public final class StockNativePregenCadenceTest {
    private static final String DIM="minecraft:the_nether";
    private static final ChunkPos FIRST=new ChunkPos(111,104),SECOND=new ChunkPos(112,104),HOLE=new ChunkPos(114,105);
    private static final List<ChunkPos> DARK=List.of(FIRST,SECOND,new ChunkPos(113,104),new ChunkPos(114,104),new ChunkPos(115,104),new ChunkPos(120,104));
    private static final long PERIOD=30_000_000_000L,CONTINUE=31_000_125_000L;
    private record Fixture(Path root){
        Path region(){return root.resolve("dimensions/minecraft/the_nether/region");}
        Path descriptor(){return root.resolve("data/calcite/pregen.dat");}
    }
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static void writeData(Path path,CompoundTag body)throws IOException{
        var root=new HashMap<String,Tag>();root.put("data",body);root.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        Files.write(path,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(root)))));
    }
    private static Fixture setup(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var f=new Fixture(root);
        var settings=root.resolve("data/minecraft/world_gen_settings.dat");
        var data=StockPregenTasksTest.payload(settings);
        var fields=new LinkedHashMap<>(data.children());
        var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(DIM,dims.remove("fixture:deep"));fields.put("dimensions",new CompoundTag(dims));
        writeData(settings,new CompoundTag(fields));
        Files.createDirectories(f.region());
        var area=new LinkedHashSet<ChunkPos>();
        for(int x=111;x<=128;x++)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)area.add(new ChunkPos(x+dx,104+dz));
        for(var at:area)if(!at.equals(HOLE))StockPregenTasksTest.write(f.region(),at,!DARK.contains(at));
        Files.createDirectories(f.descriptor().getParent());
        var row=new LinkedHashMap<String,Tag>();
        // Native codec input reordered on purpose, all exact current tags.
        row.put("paused",new ByteTag((byte)0));row.put("spent",new LongTag(0));row.put("passed",new LongTag(0));
        row.put("radius_z",new DoubleTag(0));row.put("radius",new DoubleTag(136));
        row.put("center_z",new DoubleTag(1672));row.put("center_x",new DoubleTag(1920));
        row.put("pattern",new StringTag("loop"));row.put("shape",new StringTag("rectangle"));row.put("dimension",new StringTag(DIM));
        writeData(f.descriptor(),new CompoundTag(Map.of("tasks",new ListTag(10,List.of(new CompoundTag(row))))));
        return f;
    }
    private static final class Live implements AutoCloseable{
        final SavedWorldStart owner;
        final TicketedStockChunks.Storage storage;
        final StockPregenTasksTest.Queued workers=new StockPregenTasksTest.Queued();
        final TicketedStockLevel level;
        final StockPregenTasks task;
        final PlayerChunkWorkQueue queue;
        Live(Fixture f)throws Exception{
            owner=SavedWorldStart.open(f.root);
            var settings=StockPregenTasksTest.payload(f.root.resolve("data/minecraft/world_gen_settings.dat"));
            storage=owner.openStockChunkStorage(DIM,settings,StockPregenTasksTest.TICKS,FreshStockLighting::project);
            level=new TicketedStockLevel(2,2,storage,p->{throw new AssertionError("retained pregen regenerated "+p);},workers,false,
                    StockPregenTasksTest.TICKS,()->0L,StockPregenTasksTest.BOUNDS);
            var source=owner.stockPregenSave().orElseThrow();
            check(source.canonicalNativeEnvelope(),"stock native source not canonical");
            task=new StockPregenTasks(source,Map.of(DIM,level),0,true);
            queue=new PlayerChunkWorkQueue(level);
        }
        void step(long ns)throws IOException{task.stepNanos(ns,false);level.settleBetweenTicks();}
        void pump()throws IOException{
            queue.advance(1,(p,e)->{if(!p.equals(HOLE))throw new AssertionError(p.toString(),e);});workers.runAll();
        }
        void initial()throws IOException{
            step(500_000);
            for(int i=1;i<=512;i++){pump();step(i*1_000_000L+500_000);}
            check(!level.fullResident(new ChunkPos(114,104)),"missing halo published unlit center");
            for(var at:List.of(FIRST,SECOND,new ChunkPos(120,104))){
                var saved=storage.load(at).orElseThrow().document();
                check(saved.tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0,"expected actual durable FULL "+at);
            }
        }
        @Override public void close()throws IOException{try{level.close();}finally{owner.close();}}
    }
    private static void proof(Fixture f,Path out,String name)throws IOException{
        if(out!=null){Files.createDirectories(out);Files.copy(f.descriptor(),out.resolve(name+".dat"),StandardCopyOption.REPLACE_EXISTING);}
    }
    private static void cut(Fixture f,Path out,String phase,long passed,long spent,boolean paused)throws IOException{
        var row=StockPregenTasksTest.taskRow(f.descriptor()).children();
        check(new LongTag(passed).equals(row.get("passed"))&&new LongTag(spent).equals(row.get("spent"))
                &&new ByteTag((byte)(paused?1:0)).equals(row.get("paused")),"actual "+phase+" descriptor differs: "+row);
        proof(f,out,phase);
    }
    private static void cadence(Fixture f,Path out)throws Exception{
        byte[] initial=Files.readAllBytes(f.descriptor());proof(f,out,"before");
        try(var live=new Live(f)){
            live.initial();
            check(Arrays.equals(initial,Files.readAllBytes(f.descriptor())),"ready prefix caused eager disk checkpoint");
            live.step(PERIOD-1);
            check(Arrays.equals(initial,Files.readAllBytes(f.descriptor())),"premature periodic descriptor");
            live.step(PERIOD);cut(f,out,"periodic",2,29_999,false);
            live.task.localAtNanos("pregen pause",0,0,PERIOD+500_000);cut(f,out,"pause",2,29_999,true);
            live.step(PERIOD+1_000_000);
            live.task.localAtNanos("pregen continue",0,0,CONTINUE);cut(f,out,"continue",2,30_000,false);
            live.step(CONTINUE+750_000);live.step(CONTINUE+1_375_000);
            live.task.autosaveNative(CONTINUE+1_475_000,false);cut(f,out,"autosave",2,30_001,false);
            live.step(CONTINUE+2_875_000);live.task.close();cut(f,out,"stop",2,30_002,false);
            live.level.settleBetweenTicks();
        }
        StockPregenTasksTest.write(f.region(),HOLE,true);
        try(var cold=new Live(f)){
            for(int i=0;i<1024&&!((ListTag)StockPregenTasksTest.payload(f.descriptor()).children().get("tasks")).elements().isEmpty();i++){
                cold.step(i*1_000_000L);cold.pump();
            }
            var rows=(ListTag)StockPregenTasksTest.payload(f.descriptor()).children().get("tasks");
            check(rows.elements().isEmpty()&&rows.elementType()==0,"native terminal empty descriptor differs");
            proof(f,out,"terminal");cold.task.close();
        }
    }
    private static void child(Fixture f)throws Exception{
        var live=new Live(f);live.initial();
        live.step(PERIOD-1);
        // Never close the descriptor or the actual save owner: only
        // the existing durable FULL prefix may survive this process.
        Runtime.getRuntime().halt(90);
    }
    private static void interrupted(Fixture f)throws Exception{
        var initial=Files.readAllBytes(f.descriptor());
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var p=new ProcessBuilder(java,"-ea","-Xmx500m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockNativePregenCadenceTest.class.getName(),f.root.toString(),"halt").inheritIO().start();
        check(p.waitFor(60,TimeUnit.SECONDS)&&p.exitValue()==90,"actual JVM cut failed");
        check(Arrays.equals(initial,Files.readAllBytes(f.descriptor())),"unpublished prefix changed disk before cadence");
        StockPregenTasksTest.write(f.region(),HOLE,true);
        try(var cold=new Live(f)){
            for(var at:List.of(FIRST,SECOND))
                check(cold.storage.load(at).orElseThrow().document().tag().children().get("isLightOn") instanceof ByteTag b&&b.value()!=0,"durable prefix lost across halt");
            for(int i=0;i<1024&&!((ListTag)StockPregenTasksTest.payload(f.descriptor()).children().get("tasks")).elements().isEmpty();i++){
                cold.step(i*1_000_000L);cold.pump();
            }
            check(((ListTag)StockPregenTasksTest.payload(f.descriptor()).children().get("tasks")).elements().isEmpty(),"cold rewalk failed after lost checkpoint");
            cold.task.close();
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[1].equals("halt")){child(new Fixture(Path.of(args[0])));return;}
        var temp=Files.createTempDirectory("native-local-pregen-cadence");
        try{
            Path out=args.length==1?Files.createDirectories(Path.of(args[0])):null;
            cadence(setup(temp.resolve("cadence")),out);interrupted(setup(temp.resolve("halted")));
            System.out.println("native ordinary PREGEN descriptor: real durable two-column prefix before 30s; no eager cut, exact ns→ms, pause/continue/autosave/stop and terminal, interrupted cold rewalk without generation");
        }finally{try(var files=Files.walk(temp)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
