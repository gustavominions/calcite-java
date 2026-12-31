package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import static calcite.world.StockPoiRegionCheckpointTest.*;

/** Actual ordinary current stock POI repairs with complete native
 * spatial journal source and explicit retained descriptor fences. */
public final class StockPoiJournalCheckpointTest {
    private static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld/poi",LOG="journal-1.bin";
    private static final List<ChunkPos> FIRST=List.of(POS.get(0),POS.get(7),POS.get(12));
    private record Fixture(Path world,Path logs,Map<Path,byte[]> source,Map<Path,byte[]> terrain){}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Path region(Fixture f,ChunkPos p){return poi(f.world).resolve(p.regionFilename());}
    private static String key(ChunkPos at){return FOLDER+"/c."+at.x()+"."+at.z()+".chunk";}
    private static Fixture existing(Path world,Path logs)throws IOException{
        var source=new LinkedHashMap<Path,byte[]>();var terrain=new LinkedHashMap<Path,byte[]>();
        for(var at:FIRST){
            var path=poi(world).resolve(at.regionFilename());source.put(path,Files.readAllBytes(path));
            var t=world.resolve("dimensions/minecraft/overworld/region").resolve(at.regionFilename());terrain.put(t,Files.readAllBytes(t));
        }
        return new Fixture(world,logs,source,terrain);
    }
    private static Fixture prepare(Path root)throws Exception{
        Path world=root.resolve("world");fixture(world);
        return existing(world,Files.createDirectory(root.resolve("rescue")));
    }
    private static List<byte[]> journal(Fixture f,List<ChunkPos> positions,int batches)throws Exception{
        var frames=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(frames.problem()==null&&frames.torn()==0&&frames.batches().size()==batches,"complete durable native POI source");
        var ordered=new ArrayList<RescueJournalFrames.Record>();
        for(var batch:frames.batches()){
            check(batch.tick()==29,"POI journal batch tick");ordered.addAll(batch.records());
        }
        check(ordered.size()==positions.size(),"wrong journaled POI prefix size "+ordered.size());
        var payloads=new ArrayList<byte[]>();
        for(int i=0;i<positions.size();i++){
            var row=ordered.get(i);var at=positions.get(i);var packed=AnvilCompression.DEFLATE.compress(expected(at));
            var target=ByteBuffer.allocate(5+packed.length).putInt(packed.length+1).put((byte)2).put(packed).array();
            check(row.key().equals(key(at))&&row.tick()==29&&Arrays.equals(row.payload(),target),"exact ordered native Save.Poi body "+at);
            payloads.add(target);
        }
        return payloads;
    }
    private static void unchanged(Fixture f)throws IOException{
        for(var t:f.terrain.entrySet())check(Arrays.equals(t.getValue(),Files.readAllBytes(t.getKey())),"terrain physical bytes changed");
    }
    private static byte[] raw(Fixture f,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(poi(f.world),at.regionX(),at.regionZ())){return file.readJournalRecord(at).orElseThrow();}
    }
    private static void physical(Fixture f,List<byte[]> expected)throws IOException{
        for(int i=0;i<POS.size();i++)check(Arrays.equals(expected.get(i),raw(f,POS.get(i))),"physical POI body differs");
        unchanged(f);
    }
    private static void witness(Fixture f,List<String> phases,Map<ChunkPos,AnvilRegionFile> helds,
            SavedWorldStart.OrdinaryRegionFencePhase phase,AnvilRegionFile file)throws IOException{
        var at=FIRST.get(phases.size()/3);
        phases.add(phase+":"+at.regionFilename());
        try{
            var payloads=journal(f,POS,1);
            if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                check(!file.late()&&Arrays.equals(f.source.get(region(f,at)),Files.readAllBytes(region(f,at))),"journal not before body");
                if(phases.size()==1)for(var row:f.source.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"later region write before source");
                helds.put(at,file);
            }else{
                check(helds.get(at)==file&&file.late()==(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN),"not the same late descriptor");
                for(int i=0;i<POS.size();i++)if(POS.get(i).regionFilename().equals(at.regionFilename()))
                    check(Arrays.equals(payloads.get(i),file.readJournalRecord(POS.get(i)).orElseThrow()),"held physical source mismatch");
            }
        }catch(IOException error){throw error;}
        catch(Exception error){throw new IOException("witness",error);}
    }
    private static List<byte[]> save(Fixture f,boolean selected)throws Exception{
        var phases=new ArrayList<String>();var helds=new HashMap<ChunkPos,AnvilRegionFile>();
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(selected){
                check(owner.coalesceJournaledOrdinaryRegionSync(),"journaled POI policy");
                owner.observeOrdinaryRegionFence((phase,file)->witness(f,phases,helds,phase,file));
            }
            admit(owner,f.world,false);owner.rescueTick(29);owner.checkpointStockPois();
            for(var at:POS)check(owner.pendingStockPoi(DIM,at).isEmpty(),"accepted POI still pending");
            check(owner.poiWait()==null,"checkpoint wait not retired");
        }
        if(selected){
            var want=new ArrayList<String>();for(var at:FIRST)for(var phase:SavedWorldStart.OrdinaryRegionFencePhase.values())want.add(phase+":"+at.regionFilename());
            check(phases.equals(want),"wrong exact retained POI phase count "+phases);
            var rows=journal(f,POS,1);physical(f,rows);return rows;
        }
        check(phases.isEmpty(),"default POI policy changed");
        var rows=new ArrayList<byte[]>();for(var at:POS)rows.add(raw(f,at));return rows;
    }
    private static void cold(Fixture f,List<byte[]> rows)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            admit(owner,f.world,true);
        }
        physical(f,rows);verify(f.world);
    }
    private static void stale(Fixture f)throws Exception{
        var changed=POS.get(4);var source=read(poi(f.world),changed);
        var fields=new LinkedHashMap<>(initial(changed).children());fields.put("fixture:outside",new IntTag(172));
        var outside=ChunkSidecarNbt.write(new CompoundTag(fields));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"stale prefix policy");
            admit(owner,f.world,false);owner.rescueTick(29);put(poi(f.world),changed,outside);
            try{owner.checkpointStockPois();throw new AssertionError("stale source accepted");}
            catch(IOException expected){check(expected.getMessage().contains("changed after preparation"),expected.toString());}
            journal(f,POS.subList(0,4),1);
            for(int i=0;i<POS.size();i++){
                var at=POS.get(i);check(owner.pendingStockPoi(DIM,at).isEmpty()==(i<4),"wrong stale prefix retired");
                check(Arrays.equals(read(poi(f.world),at),i<4?expected(at):i==4?outside:ChunkSidecarNbt.write(initial(at))),"wrong stale prefix body");
            }
            put(poi(f.world),changed,source);owner.checkpointStockPois();
            journal(f,POS,2);
        }
        verify(f.world);unchanged(f);
    }
    private static void unknown(Fixture f)throws Exception{
        var at=POS.getFirst();var body=new LinkedHashMap<>(initial(at).children());body.put("fixture:unknown",new IntTag(9));
        put(poi(f.world),at,ChunkSidecarNbt.write(new CompoundTag(body)));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"unknown control policy");
            var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(f.world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
            var disk=owner.openStockChunkStorage(DIM,(CompoundTag)doc.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            for(var p:POS)check(disk.load(p).isPresent(),"fixture FULL");
            var pending=owner.pendingStockPoi(DIM,at).orElseThrow();
            check(pending.children().get("fixture:unknown").equals(new IntTag(9)),"unknown source not preserved by existing codec");
            owner.rescueTick(29);owner.checkpointStockPois();
            journal(f,POS.subList(1,POS.size()),1);
            check(Arrays.equals(read(poi(f.world),at),ChunkSidecarNbt.write(pending)),"existing scalar unknown path changed");
        }
        unchanged(f);
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var f=existing(world,logs);var stages=new ArrayList<String>();var helds=new HashMap<ChunkPos,AnvilRegionFile>();
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"cut policy");
            owner.observeOrdinaryRegionFence((phase,file)->{
                witness(f,stages,helds,phase,file);
                if(cut.equals("journaled")&&stages.size()==1||cut.equals("written")&&stages.size()==2
                        ||cut.equals("synced")&&stages.size()==9)Runtime.getRuntime().halt(90);
            });
            admit(owner,world,false);owner.rescueTick(29);owner.checkpointStockPois();
            if(cut.equals("receipt"))Runtime.getRuntime().halt(90);
        }
    }
    private static void killed(Fixture f,String cut)throws Exception{
        var java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var p=new ProcessBuilder(java,"-ea","-Xmx380m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockPoiJournalCheckpointTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(p.waitFor(60,TimeUnit.SECONDS)&&p.exitValue()==90,"missing actual halted POI cut "+cut);
        var rows=journal(f,POS,1);
        if(cut.equals("journaled"))for(var old:f.source.entrySet())check(Arrays.equals(old.getValue(),Files.readAllBytes(old.getKey())),"premature POI write");
        if(cut.equals("written")){
            Path file=region(f,FIRST.getFirst());Files.write(file,f.source.get(file)); // model resurfaced durable earlier header/body
        }
        cold(f,rows);
    }
    private static void failed(Fixture f)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            check(owner.coalesceJournaledOrdinaryRegionSync(),"failure policy");var phases=new ArrayList<String>();var helds=new HashMap<ChunkPos,AnvilRegionFile>();
            owner.observeOrdinaryRegionFence((phase,file)->{
                witness(f,phases,helds,phase,file);
                if(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN&&phases.size()==2){
                    try{var fd=AnvilRegionFile.class.getDeclaredField("file");fd.setAccessible(true);((FileChannel)fd.get(file)).close();}
                    catch(ReflectiveOperationException error){throw new AssertionError(error);}
                }
            });
            admit(owner,f.world,false);owner.rescueTick(29);
            try{owner.checkpointStockPois();throw new AssertionError("failed physical sync accepted");}
            catch(SavedWorldStart.SaveWriteUncertain error){check(error.part()==SavedWorldStart.SaveWriteUncertain.Part.POI,"wrong physical failure fence");}
            for(var at:FIRST.subList(1,FIRST.size()))check(Arrays.equals(f.source.get(region(f,at)),Files.readAllBytes(region(f,at))),"failed force moved later region");
            try{owner.checkpointDrainedRescue();throw new AssertionError("failed force retired source");}catch(IOException expected){}
        }finally{try{owner.close();throw new AssertionError("failed force closed healthy");}catch(IOException expected){}}
        var rows=journal(f,POS,1);Path file=region(f,FIRST.getFirst());Files.write(file,f.source.get(file));cold(f,rows);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("journaled-poi-cut");
        try{
            var a=prepare(root.resolve("baseline"));var b=prepare(root.resolve("selected"));Path capture=root.resolve("forces.jfr");
            Path out=args.length==1?Path.of(args[0]):null;snapshot(b.world,out,"before");
            // The optimization deliberately keeps the existing physical
            // file-identity requirements of the ordinary periodic owner.
            // On filesystems which cannot identify a unique physical MCA,
            // the original strict scalar branch must still be exact.
            if(StockPoiPeriodicCut.Identity.capture(region(b,FIRST.getFirst()),false)==null
                    ||StockPoiPeriodicCut.parents(b.world,poi(b.world))==null){
                var original=save(a,false);
                try(var owner=SavedWorldStart.openWithRescueJournal(b.world,b.logs,"world",16L<<20)){
                    check(owner.coalesceJournaledOrdinaryRegionSync(),"unavailable identity policy");
                    owner.observeOrdinaryRegionFence((phase,file)->{throw new AssertionError("unidentified physical owner selected");});
                    admit(owner,b.world,false);owner.rescueTick(29);owner.checkpointStockPois();
                }
                physical(b,original);verify(b.world);
                System.out.println("physical identity unavailable: existing strict scalar POI fallback verified");
                return;
            }
            List<byte[]> original,selected;
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                original=save(a,false);selected=save(b,true);
                recording.stop();recording.dump(capture);
            }
            var want=new HashMap<Path,Integer>();for(int n=0;n<FIRST.size();n++){want.put(region(a,FIRST.get(n)),List.of(21,15,12).get(n));want.put(region(b,FIRST.get(n)),1);}
            var got=new HashMap<Path,Integer>();for(var event:RecordingFile.readAllEvents(capture))if(event.getEventType().getName().equals("jdk.FileForce")){
                var path=Path.of(event.getString("path")).toAbsolutePath().normalize();
                if(want.containsKey(path)){check(event.getBoolean("metaData"),"wrong metadata force");got.merge(path,1,Integer::sum);}
            }
            check(got.equals(want),"actual POI force counts "+got+" expected "+want);
            for(int i=0;i<POS.size();i++)check(Arrays.equals(original.get(i),selected.get(i)),"default raw body differs");
            snapshot(b.world,out,"after");
            verify(a.world);cold(b,selected);
            var retired=prepare(root.resolve("retired"));
            try(var owner=SavedWorldStart.openWithRescueJournal(retired.world,retired.logs,"world",16L<<20)){
                check(owner.coalesceJournaledOrdinaryRegionSync(),"retirement policy");
                admit(owner,retired.world,false);owner.rescueTick(29);owner.checkpointStockPois();journal(retired,POS,1);
                check(owner.checkpointDrainedRescue()&&!Files.exists(retired.logs.resolve(LOG)),"drained exact POI journal did not retire");
            }
            verify(retired.world);stale(prepare(root.resolve("stale")));unknown(prepare(root.resolve("unknown")));
            for(var cut:List.of("journaled","written","synced","receipt"))killed(prepare(root.resolve(cut)),cut);
            failed(prepare(root.resolve("failed")));
            System.out.println("journaled POI: 16 ordered physical rows, 3 same-descriptor fences, MCA forces 48->3; stale prefix/unknown controls, 4 halted cuts, failed force, healthy retirement and cold exact");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
