package calcite;

import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.runtime.TicketedStockLevel;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.world.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Real process-holder restart acceptance after the actual cohort's rescue drain. */
public final class HeldRescueRestartFenceTest {
    private static final String FIXTURE="--rescue-holder-test";
    private static final String DIM="minecraft:overworld";
    private static final String FOLDER="dimensions/minecraft/overworld/region";
    private static final ChunkPos AT=new ChunkPos(0,0);

    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals(FIXTURE)){
            System.exit(new LocalServerHolder(HeldRescueRestartFenceTest.class,Arrays.copyOfRange(args,1,args.length)).hold());
        }
        if(args.length>0&&args[0].equals(LocalServerHolder.HELD)){
            System.exit(LocalServerHolder.runHeld(Arrays.copyOfRange(args,1,args.length),HeldRescueRestartFenceTest::child));
        }
        if(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")==null){
            calcite.test.StandaloneSkip.missing("registry snapshot for real held rescue owner");return;
        }
        Path root=Files.createTempDirectory("held-rescue-fence-");
        try{
            exercise(root,"healthy-restart",2,0);
            exercise(root,"lane-restart",2,0);
            exercise(root,"lost-restart",1,3);
            exercise(root,"lost-stop",1,0);
            exercise(root,"failed-close",1,3);
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("HeldRescueRestartFenceTest: real local JVM restart only after exact physical checkpoint, ordinary retained stop preserved, actual cold rescue");
    }

    private static void exercise(Path root,String mode,int children,int status)throws Exception{
        Path caseDir=Files.createDirectory(root.resolve(mode)), world=Files.createDirectory(caseDir.resolve("world"));
        Path journals=caseDir.resolve("journals"), trace=caseDir.resolve("children"), wanted=caseDir.resolve("wanted.nbt");
        SavedWorldStartTest.setUp(world);
        byte[] before=raw(world);
        String cp=String.join(java.io.File.pathSeparator,Arrays.stream(System.getProperty("java.class.path")
                .split(java.util.regex.Pattern.quote(java.io.File.pathSeparator),-1))
                .map(s->Path.of(s).toAbsolutePath().normalize().toString()).toList());
        boolean windows=System.getProperty("os.name").startsWith("Windows");
        Path executable=Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java");
        var holder=new ProcessBuilder(executable.toString(),"-Xmx300m","-ea","-cp",cp,HeldRescueRestartFenceTest.class.getName(),
                FIXTURE,caseDir.toString(),mode).redirectErrorStream(true).redirectOutput(caseDir.resolve("output.log").toFile()).start();
        try{
            if(!holder.waitFor(45,TimeUnit.SECONDS))throw new AssertionError("fixture holder timed out "+mode);
            if(holder.exitValue()!=status)throw new AssertionError(mode+" exit "+holder.exitValue()+" expected "+status+"\n"+Files.readString(caseDir.resolve("output.log")));
        }finally{if(holder.isAlive()){holder.destroy();holder.waitFor(40,TimeUnit.SECONDS);}}
        var rows=Files.readAllLines(trace);
        assert rows.size()==children:rows;
        assert new HashSet<>(rows.stream().map(row->row.split(",")[0]).toList()).size()==children;
        byte[] target=Files.readAllBytes(wanted);
        assert !Arrays.equals(target,before);
        Path active=journals.resolve("journal-1.bin");
        if(healthy(mode)){
            assert !Files.exists(active)&&Files.isRegularFile(journals.resolve("journal-2.bin"));
            assert Arrays.equals(target,raw(world));
        }else{
            assert Files.isRegularFile(active)&&Files.size(active)>0;
            assert Arrays.equals(before,raw(world));
            assert Files.readString(caseDir.resolve("output.log")).contains(mode.equals("lost-restart")
                    ?"Local restart refused":mode.equals("failed-close")?"fixture: close lost durable region":"RETAINED");
        }
        byte[] retained=Files.exists(active)?Files.readAllBytes(active):null;
        try(var reopened=SavedWorldStart.openWithRescueJournal(world,journals,"world",16L<<20)){
            assert Arrays.equals(target,raw(world));
            if(retained!=null&&Files.exists(active))assert !Arrays.equals(retained,Files.readAllBytes(active));
        }
    }

    private static int child(String[] args,LocalServerHolder.ChildControl control){
        try{
            Path dir=Path.of(args[0]),world=dir.resolve("world"),journals=dir.resolve("journals"),trace=dir.resolve("children");
            String mode=args[1];
            int sequence=Files.exists(trace)?Files.readAllLines(trace).size():0;
            var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
            var policy=new PreparedCohortService.Policy("rescue-cut",new UUID(58,2),32,true,new TickRate(),()->19L,2,20,Duration.ofSeconds(5));
            try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,1000,2)){
                var result=PreparedCohortService.runWithTicketedWorld(listener,world,registry,(name,digest,ip)->Optional.empty(),policy,
                        (ack,placed)->{throw new AssertionError("no clients");},
                        new PreparedCohortService.AfterTick(){
                            public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){
                                if(tick<2)return true;
                                if(sequence==0&&!mode.equals("lost-stop")){
                                    if(!control.requestRestart())throw new AssertionError("fixture local restart unavailable");
                                }
                                return false;
                            }
                        },new PreparedCohortService.TicketedWorldFactory(){
                            public PreparedCohortService.TicketedWorld open(SavedWorldStart save)throws IOException{
                                throw new AssertionError("actual cohort storage lane required");
                            }
                            public PreparedCohortService.TicketedWorld open(SavedWorldStart save,ExecutorService lane)throws IOException{
                            Files.writeString(trace,ProcessHandle.current().pid()+","+sequence+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                            CompoundTag settings;
                            try(var in=new GZIPInputStream(Files.newInputStream(world.resolve("data/minecraft/world_gen_settings.dat")))){
                                var root=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                                settings=(CompoundTag)root.children().get("data");
                            }
                            var disk=save.openStockChunkStorage(DIM,settings,SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                            var before=disk.load(AT).orElseThrow().document();
                            var fields=new LinkedHashMap<>(before.tag().children());
                            fields.put("LastUpdate",new LongTag(9000+sequence));
                            var after=before.withTag(new CompoundTag(fields));
                            Path path=world.resolve(FOLDER).resolve(AT.regionFilename());
                            byte[] oldRegion=Files.readAllBytes(path);
                            return new PreparedCohortService.TicketedWorld(){
                                public TicketedStockLevel level(){throw new AssertionError("no terrain simulation");}
                                public void settleBeforeGlobalPhase(){}
                                public void tick(){}
                                public void close()throws IOException{
                                    if(mode.equals("lane-restart")){
                                        // Real shared cohort storage lane finishing an outstanding
                                        // stock write during close. The checkpoint must wait.
                                        lane.execute(()->{
                                            try{Thread.sleep(250);write();}
                                            catch(InterruptedException stop){Thread.currentThread().interrupt();throw new RuntimeException(stop);}
                                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                                        });
                                    }else write();
                                }
                                private void write()throws IOException{
                                    // Real stock owner writes the actual region and rescue record.
                                    disk.save(AT,before,after,new AtomicBoolean(true));
                                    if(!Arrays.equals(after.bytes(),raw(world)))throw new AssertionError("stock region edit failed");
                                    Files.write(dir.resolve("wanted.nbt"),after.bytes());
                                    if(!healthy(mode)){
                                        // Simulate a lost physical write only in a disposable world,
                                        // after the real region file has been closed. Journal is untouched.
                                        Files.write(path,oldRegion);
                                        if(mode.equals("failed-close"))throw new IOException("fixture: close lost durable region");
                                    }
                                }
                            };
                            }
                        },new calcite.runtime.LiveBlockPublications(),null,new PreparedCohortService.RescueOptions(journals,16L<<20));
                System.out.println(result.rescueDrain());
                // Actual trusted holder gate, the same call as OnlineServer.
                control.confirmCohortStopped(result);
            }
            return 0;
        }catch(Exception failure){failure.printStackTrace();return 3;}
    }
    private static boolean healthy(String mode){return mode.equals("healthy-restart")||mode.equals("lane-restart");}
    private static byte[] raw(Path world)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(FOLDER),AT.regionX(),AT.regionZ())){
            return file.read(AT).orElseThrow();
        }
    }
}
