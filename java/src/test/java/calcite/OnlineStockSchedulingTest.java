package calcite;

import calcite.config.*;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ThreadPoolExecutor;

/** The selected ordinary factory really configures its live worker queue and detached region lane. */
public final class OnlineStockSchedulingTest {
    static final List<ChunkPos> CENTERS=List.of(new ChunkPos(64,64),new ChunkPos(65,64),new ChunkPos(64,65),new ChunkPos(65,65));
    static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    static StockSchedulingSettings plan(String prop,int cpus,boolean legacy){return StockSchedulingSettings.load(OrderedProperties.parse(prop),cpus,legacy);}
    static Object field(Object source,String name)throws Exception{
        var f=source.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(source);
    }
    static CompoundTag data(Path path)throws Exception{
        return (CompoundTag)((CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(path)),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
    }
    public static void main(String[] args)throws Exception{
        for(int cpus=1;cpus<=16;cpus++){
            check(plan("",cpus,false).parallelRegions()==(cpus>=3),"auto threshold");
            check(plan("parallel-regions=  AUTO  ",cpus,true).parallelRegions(),"legacy auto override");
            check(!plan("parallel-regions=false",cpus,true).parallelRegions(),"explicit false overrides legacy");
            check(!plan("parallel-regions=garbage",cpus,true).parallelRegions(),"invalid native text false");
            check(plan("parallel-regions= On ",cpus,false).parallelRegions(),"native on alias");
            check(plan("",cpus,false).generatorWorkers()==(cpus>2?cpus-1:1),"native CPU-1 budget");
        }
        check(plan("chunk-workers=100",4,false).generatorWorkers()==64,"bounded stock queue");
        check(plan("chunk-workers=-1",8,false).generatorWorkers()==7,"nonpositive auto");
        check(plan("chunk-workers=oops",8,false).generatorWorkers()==7,"invalid auto");
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured),tmp=Files.createTempDirectory("stock-native-scheduling");
        try{
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var serial=trial(tmp.resolve("serial"),assets,registry,false,1);
            var parallel=trial(tmp.resolve("parallel"),assets,registry,true,2);
            check(Arrays.equals(serial,parallel),"serial/parallel physical generated FULL documents differ");
            System.out.println("ordinary factory native scheduling: serial/parallel 4 cold generated FULLs exact SHA256 "+
                    HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(serial)));
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    static byte[] trial(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean parallel,int workers)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        Path descriptor=Files.createDirectories(root.resolve("data/calcite")).resolve("pregen.dat");
        // Four distant real requested FULLs; native walk region order and no previous chunk records.
        var row=new CompoundTag(Map.of("dimension",new StringTag("minecraft:overworld"),"shape",new StringTag("square"),"pattern",new StringTag("region"),
                "center_x",new DoubleTag(1040),"center_z",new DoubleTag(1040),"radius",new DoubleTag(8),"radius_z",new DoubleTag(8),
                "passed",new LongTag(0),"spent",new LongTag(0),"paused",new ByteTag((byte)0)));
        var payload=new CompoundTag(Map.of("tasks",new ListTag(10,List.of(row))));
        Files.write(descriptor,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"data",payload))))));
        try(var save=SavedWorldStart.open(root)){
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
            int cpus=Runtime.getRuntime().availableProcessors();
            // Exercise actual auto admission at the native boundary when run on 3 CPUs,
            // yet leave this fixture portable to machines with a different processor count.
            String selected=parallel&&cpus==3?"parallel-regions=auto\nchunk-workers=0":
                    "parallel-regions="+parallel+"\nchunk-workers="+workers;
            factory.stockScheduling(plan(selected,cpus,false));
            try(var owner=factory.open(save)){
                owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                var level=owner.level();var chunks=field(level,"chunks");var pool=(ThreadPoolExecutor)field(chunks,"workers");
                check(pool.getMaximumPoolSize()==workers,"factory kept old fixed pool instead of native worker plan");
                var layout=new RegionLayout();
                layout.update(List.of(new RegionLayout.Player(201,0,0,0,4,0),new RegionLayout.Player(202,0,64,64,4,1)),List.of());
                check(layout.snapshot().playersApart(0),"two region fixture");
                owner.publishRegionCut(layout.snapshot());
                check((field(level,"regionalNear")!=null)==(parallel&&cpus>=2),"factory ignored configured regional read ownership");
                for(int tick=0;tick<1800&&!((ListTag)data(descriptor).children().get("tasks")).elements().isEmpty();tick++){
                    owner.settleBeforeGlobalPhase();owner.tick();Thread.sleep(5);
                }
                check(((ListTag)data(descriptor).children().get("tasks")).elements().isEmpty(),"real generated task stalled");
                check(pool.getLargestPoolSize()==workers,"actual generation queue did not use selected pool");
            }
        }
        var bytes=new java.io.ByteArrayOutputStream();
        var region=root.resolve("dimensions/minecraft/overworld/region");
        for(var at:CENTERS)try(var mca=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
            check(mca.hasChunk(at),"missing physical FULL "+at);
            var doc=ChunkNbtDocument.read(mca.read(at).orElseThrow());
            bytes.write(doc.bytes());
        }
        return bytes.toByteArray();
    }
}
