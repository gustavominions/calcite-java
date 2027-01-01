package calcite.world;

import calcite.OnlineEntityCheckpointLaneTest;
import calcite.runtime.PreparedCohortService;
import calcite.wire.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Real ordinary online native stationary loose-item sidecars joined
 * with the named metadata frame. No additional entity admission. */
public final class StockOrdinaryEntityMixedTest {
    private static final String BASE="dimensions/minecraft/overworld/entities",LEVEL="level.dat",
            CLOCKS="data/minecraft/world_clocks.dat",RULES="data/minecraft/game_rules.dat";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),OTHER=new ChunkPos(3,3);
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String key(ChunkPos pos){return BASE+"/c."+pos.x()+"."+pos.z()+".chunk";}
    private static byte[] physical(Path world,ChunkPos pos)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(BASE),pos.regionX(),pos.regionZ())){
            return file.readJournalRecord(pos).orElseThrow();
        }
    }
    private static int[] ages(Path world)throws IOException{return OnlineEntityCheckpointLaneTest.ages(world);}
    private static Map<String,byte[]> journal(Path logs,long tick,List<String> expected)throws IOException{
        var frames=new ArrayList<RescueJournalFrames.Batch>();
        try(var files=Files.list(logs)){
            for(var path:files.filter(p->p.getFileName().toString().matches("journal-[0-9]+\\.bin")).toList()){
                var read=RescueJournalFrames.read(Files.readAllBytes(path));check(read.problem()==null&&read.torn()==0,"complete durable source");
                for(var batch:read.batches())if(batch.tick()==tick)frames.add(batch);
            }
        }
        var keys=frames.stream().map(frame->frame.records().stream().map(RescueJournalFrames.Record::key).toList()).toList();
        check(frames.size()==1&&keys.getFirst().equals(expected),"single native dimension before level frame: "+keys);
        var result=new LinkedHashMap<String,byte[]>();for(var row:frames.getFirst().records())result.put(row.key(),row.payload());return result;
    }
    private static SavedWorldStart.StockClockSave clock(SavedWorldStart save)throws Exception{
        var field=SavedWorldStart.class.getDeclaredField("stockClockSave");field.setAccessible(true);
        return (SavedWorldStart.StockClockSave)field.get(save);
    }
    private static void exactEntities(Path world,Map<String,byte[]> frame)throws IOException{
        for(var pos:List.of(A,B))check(Arrays.equals(physical(world,pos),frame.get(key(pos))),"native exact entity sidecar "+pos);
    }

    private static void proof(Path world,Path output,String phase)throws IOException{
        if(output==null)return;
        var dir=Files.createDirectories(output.resolve(phase));
        Files.copy(world.resolve(BASE).resolve(A.regionFilename()),dir.resolve(A.regionFilename()),StandardCopyOption.REPLACE_EXISTING);
    }
    private static void test(Path folder,Path assets,boolean fault,Path output)throws Exception{
        Path world=folder.resolve("world"),logs=Files.createDirectories(folder.resolve("logs"));OnlineEntityCheckpointLaneTest.fixture(world,assets);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        byte[] neighbor=physical(world,OTHER);var intended=new LinkedHashMap<String,byte[]>();int[] calls={0},base=new int[2];
        var ownerBox=new PreparedCohortService.TicketedWorld[1];byte[][] old={null,null,null};boolean[] armed={false},written={false};
        Map<String,byte[]> younger=null;
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
            check(save.coalesceJournaledOrdinaryRegionSync(),"existing named entity policy");
            save.observeStockEntityCheckpointWrite(()->{
                if(++calls[0]!=1)return;
                try{
                    intended.putAll(journal(logs,71,List.of(key(A),key(B),LEVEL,CLOCKS,RULES)));
                    check(Arrays.equals(old[0],physical(world,A))&&Arrays.equals(old[1],physical(world,B))
                            &&Arrays.equals(old[2],Files.readAllBytes(world.resolve(LEVEL))),"durable frame before all physical bodies");
                    check(!save.checkpointDrainedRescue(),"mixed entity receipt holds metadata journal");
                    if(fault)return;
                    // Real later ordinary body turn while first immutable
                    // generation is issued. Dirty state must survive receipt.
                    OnlineEntityCheckpointLaneTest.step(ownerBox[0]);
                }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            });
            try(var owner=OnlineEntityCheckpointLaneTest.open(save,lane,assets,registry,true,()->{
                if(fault)save.stockEntityStorage("minecraft:overworld").observeOrdinaryFence((phase,region,file)->{
                    if(armed[0]&&phase==ItemEntityAnvil.FencePhase.WRITTEN){
                        written[0]=true;throw new IOException("mixed actual entity body/header written before final force");
                    }
                });
            })){
                ownerBox[0]=owner;
                owner.stockGameRules().set("advance_weather",0);owner.checkpointLocalWorld();
                int[] prev=ages(world);base[0]=prev[0];base[1]=prev[1];
                old[0]=physical(world,A);old[1]=physical(world,B);old[2]=Files.readAllBytes(world.resolve(LEVEL));
                armed[0]=true;proof(world,output,"held");
                var clock=clock(save);int[] levelAttempts={0};
                if(!fault)clock.observeLevelRetry(path->{if(path.endsWith("level.dat_old")&&++levelAttempts[0]==1)
                    throw new IOException("Resource temporarily unavailable");});
                OnlineEntityCheckpointLaneTest.step(owner);owner.stockGameRules().set("random_tick_speed",1);
                save.rescueTick(71);owner.bringAutosaveForward(1);
                try{check(owner.completedTick(6000),"actual selected mixed entity autosave");if(fault)throw new AssertionError("entity uncertainty accepted");}
                catch(SavedWorldStart.SaveWriteUncertain failure){
                    if(!fault)throw failure;
                    check(failure.part()==SavedWorldStart.SaveWriteUncertain.Part.ENTITIES&&!intended.isEmpty()&&written[0],"exact post-write entity uncertainty");
                    throw failure;
                }
                check(calls[0]==1&&!intended.isEmpty()&&clock.hasPendingLevel()&&save.ordinaryOwedFamilies().size()==1,"accepted entity + separate exact level debt");
                exactEntities(world,intended);proof(world,output,"accepted");
                check(Arrays.equals(ages(world),new int[]{base[0]+1,base[1]+1}),"first captured body ages");
                check(Arrays.equals(old[2],Files.readAllBytes(world.resolve(LEVEL)))&&Arrays.equals(neighbor,physical(world,OTHER)),"old level and untouched entity");
                Thread.sleep(1100);owner.completedTick(6000);lane.submit(()->{}).get(10,TimeUnit.SECONDS);owner.completedTick(6000);
                check(save.ordinaryOwedFamilies().isEmpty()&&!clock.hasPendingLevel()&&Arrays.equals(intended.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL))),"exact level retry");
                save.rescueTick(72);owner.bringAutosaveForward(1);check(owner.completedTick(6000),"younger mixed body cut");
                younger=journal(logs,72,List.of(key(A),key(B),LEVEL,CLOCKS));
                exactEntities(world,younger);check(Arrays.equals(ages(world),new int[]{base[0]+2,base[1]+2}),"younger body tick retained");
            }
        }catch(IOException expected){if(!fault||intended.isEmpty()||calls[0]!=1)throw expected;}
        try(var recovered=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            exactEntities(world,fault?intended:younger);
            if(fault)check(Arrays.equals(intended.get(LEVEL),Files.readAllBytes(world.resolve(LEVEL)))&&Arrays.equals(intended.get(RULES),Files.readAllBytes(world.resolve(RULES))),"cold exact handed metadata siblings");
            check(Arrays.equals(neighbor,physical(world,OTHER)),"unhanded physical entity unchanged");
            proof(world,output,"cold");
        }
        System.out.println("actual named mixed stationary entity: "+(fault?"durable common frame, entity uncertainty, exact cold":"two exact native body rows, independent level debt, younger dirty turn and cold"));
    }
    public static void main(String[] args)throws Exception{
        String a=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(a==null){calcite.test.StandaloneSkip.missing("stock assets");return;}
        var root=Files.createTempDirectory("stock-mixed-entities");
        try{test(root.resolve("ok"),Path.of(a),false,args.length==0?null:Path.of(args[0]));test(root.resolve("fault"),Path.of(a),true,null);}
        finally{try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    }
}
