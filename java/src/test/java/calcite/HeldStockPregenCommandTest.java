package calcite;
import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class HeldStockPregenCommandTest {
    private static final String HOLDER="--pregen-fixture-holder";
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals(HOLDER)){
            int code=new LocalServerHolder(HeldStockPregenCommandTest.class,Arrays.copyOfRange(args,1,args.length)).hold();
            if(code!=0)System.exit(code);return;
        }
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            int code=LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),HeldStockPregenCommandTest::child);
            if(code!=0)System.exit(code);return;
        }
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("stock play assets");return;}
        Path tmp=Files.createTempDirectory("held-pregen"),world=tmp.resolve("world"),log=tmp.resolve("child.log");
        try{
            StockWorldInitializer.createFlat(world,Path.of(path),42);
            var descriptor=world.resolve("data/calcite/pregen.dat");
            check(!Files.exists(descriptor),"fixture pregen exists");
            stage(world,log,0,List.of("pregen shape square","pregen pattern spiral","pregen center 8 8","pregen radius 16","pregen start","pregen pause"));
            CompoundTag paused=(CompoundTag)rows(descriptor).getFirst();
            check(paused.children().get("paused").equals(new ByteTag((byte)1))&&paused.children().get("passed").equals(new LongTag(0))
                    &&paused.children().get("radius").equals(new DoubleTag(16)),"first physical native paused descriptor");
            stage(world,log,1,List.of("pregen continue","pregen cancel","pregen radius 0","pregen center 8 8","pregen start"));
            check(rows(descriptor).isEmpty(),"final descriptor did not complete");
            try(var mca=AnvilRegionFile.open(world.resolve("dimensions/minecraft/overworld/region"),0,0,false)){
                check(mca.hasChunk(new ChunkPos(0,0)),"completed world physical FULL not present");
            }
            System.out.println("actual local holder stdin, native start/pause cold restore/continue/cancel and final durable one-chunk completion");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    static List<Tag> rows(Path file)throws Exception{
        var root=(CompoundTag)NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS).tag();
        return ((ListTag)((CompoundTag)root.children().get("data")).children().get("tasks")).elements();
    }
    static void stage(Path world,Path log,int stage,List<String> commands)throws Exception{
        var launch=new ArrayList<String>();String exe=System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")?"java.exe":"java";
        launch.add(Path.of(System.getProperty("java.home"),"bin",exe).toString());launch.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        Collections.addAll(launch,"-cp",System.getProperty("java.class.path"),HeldStockPregenCommandTest.class.getName(),HOLDER,world.toString(),Integer.toString(stage));
        Process holder=new ProcessBuilder(launch).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try(var in=holder.getOutputStream()){
            for(String command:commands)in.write((command+"\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));in.flush();
            if(!holder.waitFor(80,TimeUnit.SECONDS)||holder.exitValue()!=0)throw new AssertionError(Files.readString(log));
        }finally{if(holder.isAlive()){holder.destroy();if(!holder.waitFor(15,TimeUnit.SECONDS))holder.destroyForcibly();}}
    }
    static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));var root=Path.of(args[0]);int stage=Integer.parseInt(args[1]);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var descriptor=root.resolve("data/calcite/pregen.dat");
            control.openConsole(System.in,false,false,false,null,true);
            try(var save=SavedWorldStart.open(root)){
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(where,edit)->{},()->false,true,false,dim->501L);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(StockProductionConstructorFixture.allocator(),12345L);owner.bindFunctionRunner(ignored->{});
                    if(stage==0)check(!Files.exists(descriptor),"owner creation wrote file before local command");
                    else{
                        byte[] held=Files.readAllBytes(descriptor);
                        for(int i=0;i<4;i++){owner.settleBeforeGlobalPhase();owner.tick();}
                        check(Arrays.equals(held,Files.readAllBytes(descriptor)),"paused task advanced before continue");
                    }
                    int count=stage==0?6:5;
                    for(int i=0;i<count;i++){
                        String command=null;long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
                        while(command==null&&System.nanoTime()<until){command=control.takePregen();if(command==null)Thread.sleep(5);}
                        check(command!=null,"trusted stdin command absent");
                        var result=owner.localStockPregen(command);check(!result.getFirst().startsWith("Local stock pregen unavailable"),"owner lost");System.out.println(result);
                    }
                    if(stage==1){
                        for(int i=0;i<300&&!rows(descriptor).isEmpty();i++){owner.settleBeforeGlobalPhase();owner.tick();Thread.sleep(5);}
                        check(rows(descriptor).isEmpty(),"new task never completed");
                    }
                }
            }
            return 0;
        }catch(Exception|AssertionError e){e.printStackTrace();return 1;}
    }
}
