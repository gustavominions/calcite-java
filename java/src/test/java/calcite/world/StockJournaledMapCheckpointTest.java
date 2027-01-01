package calcite.world;

import calcite.runtime.StockMapScaling;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual existing ordinary canonical dirty map owner, grouped durable
 * source before the first physical replacement and exact cold recovery. */
public final class StockJournaledMapCheckpointTest {
    private static final String FOLDER="data/minecraft/maps/",LOG="journal-1.bin";
    private static final List<Integer> IDS=List.of(7,8,9,10,11,12,13,14),SECOND=List.of(7,8,9);
    private static final Method RASTER,REPLACE;
    static{
        try{
            RASTER=StockMapScaling.MapData.class.getDeclaredMethod("withDryRaster",byte[].class);
            REPLACE=StockMapScaling.class.getDeclaredMethod("replaceRaster",int.class,StockMapScaling.MapData.class,StockMapScaling.MapData.class,List.class);
            RASTER.setAccessible(true);REPLACE.setAccessible(true);
        }catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    private record Fixture(Path world,Path logs,byte[] index,byte[] other){}
    private record Result(Map<Integer,byte[]> cut,Map<Integer,byte[]> next,int forces){}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Path path(Fixture f,int id){return f.world.resolve(FOLDER+id+".dat");}
    private static String key(int id){return FOLDER+id+".dat";}
    private static byte[] read(Fixture f,int id)throws IOException{return Files.readAllBytes(path(f,id));}
    private static CompoundTag data(byte[] image)throws IOException{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(image),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)doc.tag()).children().get("data");
    }
    private static byte[] frame(StockMapScaling.MapData value)throws IOException{
        var fields=new HashMap<String,Tag>();fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));fields.put("data",value.packedData());
        return AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
    }
    private static StockMapScaling.MapData seed(int id){
        int scale=switch(id){case 8->1;case 11->2;case 14->4;default->0;};
        boolean tracking=id!=9&&id!=11,unlimited=id==10||id==11||id==14;
        Tag banners=null,frames=null;
        if(id==12||id==14){
            var banner=new LinkedHashMap<String,Tag>();
            banner.put("name",new StringTag("native marker"));banner.put("color",new StringTag("red"));banner.put("pos",new IntArrayTag(new int[]{id,70,-id}));
            banners=new ListTag(10,List.of(new CompoundTag(banner)));
        }
        if(id==13||id==14){
            var f=new LinkedHashMap<String,Tag>();
            f.put("entity_id",new IntTag(701+id));f.put("rotation",new IntTag(90));f.put("pos",new IntArrayTag(new int[]{id,71,-id}));
            frames=new ListTag(10,List.of(new CompoundTag(f)));
        }
        var d=new StockMapScaling.MapData("minecraft:overworld",0,0,scale,tracking,unlimited,false,
                new StockMapScaling.SavedContents(new ByteArrayTag(new byte[16384]),banners,frames,null));
        check(d.dryRasterSource(),"existing ordinary raster source");return d;
    }
    private static Fixture prepare(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("logs"));
        SavedWorldStartTest.setUp(world);
        var folder=Files.createDirectories(world.resolve(FOLDER));
        for(int id:IDS)Files.write(folder.resolve(id+".dat"),frame(seed(id)));
        var index=folder.resolve("last_id.dat");WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),new CompoundTag(Map.of("map",new IntTag(99))));
        Files.write(folder.resolve("99.dat"),frame(seed(99)));
        return existing(world,logs);
    }
    private static Fixture existing(Path world,Path logs)throws IOException{
        return new Fixture(world,logs,Files.readAllBytes(world.resolve(FOLDER+"last_id.dat")),Files.readAllBytes(world.resolve(FOLDER+"99.dat")));
    }
    private static void edit(StockMapScaling maps,int id,int at,int color)throws Exception{
        var prior=maps.snapshot(id);var pixels=prior.contents().colors().value();pixels[at]=(byte)color;
        var next=(StockMapScaling.MapData)RASTER.invoke(prior,(Object)pixels);
        check((Boolean)REPLACE.invoke(maps,id,prior,next,List.of()),"actual held ordinary map raster edit refused "+id);
    }
    private static void first(StockMapScaling maps)throws Exception{for(int id:IDS)edit(maps,id,100+id,40+id);}
    private static void second(StockMapScaling maps)throws Exception{edit(maps,7,200,31);edit(maps,8,200,35);edit(maps,7,201,51);edit(maps,9,200,53);}
    private static Map<Integer,byte[]> images(Fixture f)throws IOException{
        var out=new LinkedHashMap<Integer,byte[]>();for(int id:IDS)out.put(id,read(f,id));return out;
    }
    private static void same(Fixture f,Map<Integer,byte[]> wanted)throws IOException{
        for(var row:wanted.entrySet())check(Arrays.equals(read(f,row.getKey()),row.getValue()),"physical map differs "+row.getKey());
        check(Arrays.equals(f.index,Files.readAllBytes(f.world.resolve(FOLDER+"last_id.dat")))
                &&Arrays.equals(f.other,read(f,99)),"unrelated index or map changed");
    }
    private static void snapshot(Fixture f,Path out,String phase)throws IOException{
        if(out==null)return;var dir=Files.createDirectories(out.resolve(phase));
        for(int id:IDS)Files.copy(path(f,id),dir.resolve(id+".dat"),StandardCopyOption.REPLACE_EXISTING);
    }
    private static List<RescueJournalFrames.Batch> batches(Fixture f)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(parsed.problem()==null&&parsed.torn()==0,"complete exact journaled map cut");
        return parsed.batches();
    }
    private static Map<Integer,byte[]> journal(Fixture f,List<Integer> ids,int count,long tick)throws IOException{
        var batches=batches(f);check(batches.size()==count,"mutable map journal group count");
        var last=batches.getLast();check(last.tick()==tick&&last.records().size()==ids.size(),"complete actual map intent frame");
        var out=new LinkedHashMap<Integer,byte[]>();
        for(int i=0;i<ids.size();i++){
            var row=last.records().get(i);int id=ids.get(i);
            check(row.tick()==tick&&row.key().equals(key(id)),"ordered native map source");
            out.put(id,row.payload());
        }
        return out;
    }
    private static final class Witness {
        final Fixture f;
        List<Integer> pending;
        Map<Integer,byte[]> before,exact;
        int count,published;
        long tick;
        Witness(Fixture f){this.f=f;}
        void arm(List<Integer> ids,int count,long tick)throws IOException{
            pending=ids;before=images(f);this.count=count;this.tick=tick;published=0;exact=null;
        }
        void observe(SavedWorldStart.OrdinaryMapFencePhase phase,Path target)throws IOException{
            if(phase==SavedWorldStart.OrdinaryMapFencePhase.JOURNALED){
                check(exact==null&&target==null,"unexpected duplicate source intent");
                exact=journal(f,pending,count,tick);
                same(f,before);
                var staged=new HashSet<String>();
                try(var names=Files.list(f.world.resolve(FOLDER))){
                    for(var stage:names.filter(p->p.getFileName().toString().endsWith(".pending")).toList())
                        staged.add(SavedWorldWritePlan.digest(Files.readAllBytes(stage)));
                }
                check(staged.equals(new HashSet<>(exact.values().stream().map(SavedWorldWritePlan::digest).toList())),"source not the actual forced private stages");
            }else{
                check(exact!=null&&target.equals(path(f,pending.get(published))),"unexpected physical map publication order");
                published++;
                for(int id:IDS){
                    boolean done=pending.subList(0,published).contains(id);
                    check(Arrays.equals(read(f,id),done?exact.get(id):before.get(id)),"physical map moved before its ordered receipt");
                }
            }
        }
        void complete(){check(published==pending.size(),"incomplete physical map cut");}
    }
    private static Result save(Fixture f,boolean selected,Path out)throws Exception{
        var probe=new Witness(f);snapshot(f,out,"before");Map<Integer,byte[]> a,b;Path jfr=f.world.resolve("map-cut.jfr");
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(selected){check(owner.coalesceJournaledOrdinaryRegionSync(),"ordinary map journal policy");owner.observeOrdinaryMapFence(probe::observe);}
            var maps=owner.stockMapScaling();
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                owner.rescueTick(29);first(maps);probe.arm(IDS,1,29);owner.checkpointStockMapFrames();
                if(selected)probe.complete();
                a=images(f);snapshot(f,out,"cut");
                owner.rescueTick(31);second(maps);probe.arm(SECOND,2,31);owner.checkpointStockMapFrames();
                if(selected)probe.complete();
                b=images(f);snapshot(f,out,"next");
                recording.stop();recording.dump(jfr);
            }
            int expected=selected?2:11;
            check(batches(f).size()==expected,"actual journaled map group count");
        }
        int forces=0;for(var event:RecordingFile.readAllEvents(jfr))
            if(event.getEventType().getName().equals("jdk.FileForce")&&Objects.equals(event.getString("path"),f.logs.resolve(LOG).toString())){
                check(event.getBoolean("metaData"),"wrong journal force");forces++;
            }
        same(f,b);return new Result(a,b,forces);
    }
    private static void cold(Fixture f,Map<Integer,byte[]> intended)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var maps=owner.stockMapScaling();for(var row:intended.entrySet())
                check(maps.snapshot(row.getKey()).packedData().equals(data(row.getValue())),"cold actual map owner differs "+row.getKey());
        }
        same(f,intended);
    }
    private static void frozenCapture(Fixture f,Result baseline)throws Exception{
        var before=images(f);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"capture group policy");var maps=owner.stockMapScaling();
            owner.rescueTick(28);first(maps);
            var stale=owner.captureOrdinaryMapCheckpoint();
            owner.rescueTick(29);
            try{owner.publishOrdinaryMapCheckpoint(stale);throw new AssertionError("changed map journal tick");}
            catch(IOException expected){check(expected.getMessage().equals("stale ordinary map capture"),"wrong map tick refusal");}
            var frozen=owner.captureOrdinaryMapCheckpoint();
            check(frozen!=null&&frozen.tick()==29&&frozen.rows().size()==8,"exact ordinary map source");
            long raw=0;
            for(var row:frozen.rows()){
                var bytes=row.exact();check(Arrays.equals(bytes,baseline.cut.get(row.cut.id)),"captured map bytes");
                raw+=AnvilCompression.GZIP.decompress(bytes).length;
                bytes[0]^=1;check(!Arrays.equals(bytes,row.exact()),"capture leaked mutable image");
            }
            same(f,before);
            try(var files=Files.list(f.world.resolve(FOLDER))){check(files.count()==10,"capture staged a map");}
            check(!Files.exists(f.logs.resolve(LOG))||batches(f).isEmpty(),"capture journaled a map");
            // The older cut must retain the physical before-image even for
            // rows whose live pixels now belong to a younger generation.
            second(maps);owner.publishOrdinaryMapCheckpoint(frozen);
            same(f,baseline.cut);same(f,journal(f,IDS,1,29));
            try{owner.publishOrdinaryMapCheckpoint(frozen);throw new AssertionError("duplicate accepted map");}
            catch(IOException expected){check(expected.getMessage().equals("stale ordinary map capture"),"wrong duplicate refusal");}
            for(int id:SECOND)check(maps.snapshot(id).packedData().equals(data(baseline.next.get(id))),"younger live map lost");
            owner.rescueTick(31);var next=owner.captureOrdinaryMapCheckpoint();
            check(next!=null&&next.rows().size()==3&&next.tick()==31,"younger cut not preserved");
            for(var row:next.rows()){
                check(Arrays.equals(row.exact(),baseline.next.get(row.cut.id)),"younger captured map bytes");
                raw+=AnvilCompression.GZIP.decompress(row.exact()).length;
            }
            check(raw==181809,"native-sized two-cut payload changed");
            owner.publishOrdinaryMapCheckpoint(next);same(f,baseline.next);journal(f,SECOND,2,31);
            check(owner.captureOrdinaryMapCheckpoint()==null,"ack retained dirty group");
        }
        cold(f,baseline.next);
        System.out.println("capture-only 8+3 immutable map payloads, 181809 raw NBT bytes; no preparation/journal/ack at capture; 3 younger edits, stale tick/duplicate refused, cold exact");
    }
    private static void fallback(Fixture f)throws Exception{
        int unknown=8,alias=9;var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(read(f,unknown)),NbtCodec.DEFAULT_LIMITS);
        var fields=new LinkedHashMap<>(((CompoundTag)doc.tag()).children());fields.put("fixture:outside",new IntTag(42));
        Files.write(path(f,unknown),AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(fields)))));
        var oldAlias=read(f,alias);var link=f.world.resolve("prior-map-link.dat");boolean linked;
        try{Files.createLink(link,path(f,alias));linked=true;}
        catch(IOException|UnsupportedOperationException unavailable){linked=false;}
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"fallback map policy");var maps=owner.stockMapScaling();
            owner.rescueTick(29);first(maps);owner.checkpointStockMapFrames();
        }
        var sizes=batches(f).stream().map(b->b.records().size()).toList();
        check(sizes.equals(linked?List.of(1,1,1,5):List.of(1,1,6)),"unknown/aliased fallback source grouped "+sizes);
        var saved=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(read(f,unknown)),NbtCodec.DEFAULT_LIMITS);
        check(((CompoundTag)saved.tag()).children().get("fixture:outside").equals(new IntTag(42)),"unknown envelope old scalar changed");
        if(linked)check(Arrays.equals(oldAlias,Files.readAllBytes(link)),"alias received new target image");
    }
    private static void interrupted(Fixture f,String cut)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            check(owner.coalesceJournaledOrdinaryRegionSync(),"interruption map policy");var probe=new Witness(f);
            owner.observeOrdinaryMapFence((phase,target)->{
                probe.observe(phase,target);
                if(phase==SavedWorldStart.OrdinaryMapFencePhase.JOURNALED&&cut.equals("journaled"))Runtime.getRuntime().halt(90);
                if(phase==SavedWorldStart.OrdinaryMapFencePhase.PUBLISHED&&probe.published==1){
                    if(cut.equals("published"))Runtime.getRuntime().halt(90);
                    // Actual same-content substituted physical name after
                    // complete source but before its original stage may move.
                    Path next=path(f,IDS.get(1));Path replacement=Files.createTempFile(next.getParent(),"same-nbt-", ".tmp");
                    Files.write(replacement,probe.before.get(IDS.get(1)));
                    Files.move(replacement,next,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                }
            });
            var maps=owner.stockMapScaling();owner.rescueTick(29);first(maps);probe.arm(IDS,1,29);
            try{owner.checkpointStockMapFrames();throw new AssertionError("substituted map accepted");}
            catch(SavedWorldStart.SaveWriteUncertain expected){check(expected.part()==SavedWorldStart.SaveWriteUncertain.Part.MAP_DATA,"wrong map failure fence");}
            try{owner.checkpointDrainedRescue();throw new AssertionError("uncertain map cut retired");}catch(IOException expected){}
        }finally{try{owner.close();throw new AssertionError("failed map owner closed healthy");}catch(IOException expected){}}
    }
    private static void killed(Fixture f,String cut)throws Exception{
        var old=images(f);String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var proc=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockJournaledMapCheckpointTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(proc.waitFor(45,TimeUnit.SECONDS)&&proc.exitValue()==90,"actual map halt absent "+cut);
        var exact=journal(f,IDS,1,29);
        if(cut.equals("journaled"))same(f,old);
        else for(int id:IDS)check(Arrays.equals(read(f,id),id==7?exact.get(id):old.get(id)),"physical map cut prefix");
        cold(f,exact);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){interrupted(existing(Path.of(args[0]),Path.of(args[1])),args[2]);return;}
        var root=Files.createTempDirectory("ordinary-journaled-map-cut");
        try{
            var a=prepare(root.resolve("scalar"));var b=prepare(root.resolve("grouped"));
            // Keep the existing identity requirement on platforms where an
            // exclusive regular map-file identity is not available.
            if(StockMapCheckpointCut.Identity.file(path(b,7))==null){
                var baseline=save(a,false,null);
                try(var owner=SavedWorldStart.openWithRescueJournal(b.world,b.logs,"world",16L<<20)){
                    check(owner.coalesceJournaledOrdinaryRegionSync(),"identity fallback policy");
                    owner.observeOrdinaryMapFence((phase,target)->{throw new AssertionError("unidentified map selected");});
                    var maps=owner.stockMapScaling();owner.rescueTick(29);first(maps);owner.checkpointStockMapFrames();same(b,baseline.cut);
                    owner.rescueTick(31);second(maps);owner.checkpointStockMapFrames();same(b,baseline.next);
                    check(batches(b).size()==11,"unidentified map changed original scalar journal");
                }
                System.out.println("ordinary map physical identity unavailable: selected policy uses original exact scalar journal");
                return;
            }
            var scalar=save(a,false,null);var group=save(b,true,args.length==0?null:Path.of(args[0]));
            check(scalar.forces()==11&&group.forces()==2,"actual map journal force count "+scalar.forces()+"/"+group.forces());
            for(int id:IDS){
                check(Arrays.equals(scalar.cut.get(id),group.cut.get(id))&&Arrays.equals(scalar.next.get(id),group.next.get(id)),"default and grouped exact map body differ");
            }
            cold(b,group.next);
            frozenCapture(prepare(root.resolve("frozen")),scalar);
            fallback(prepare(root.resolve("fallback")));
            for(var cut:List.of("journaled","published"))killed(prepare(root.resolve(cut)),cut);
            var failed=prepare(root.resolve("substituted"));var old=images(failed);interrupted(failed,"substituted");
            var intended=journal(failed,IDS,1,29);
            for(int id:IDS)check(Arrays.equals(read(failed,id),id==7?intended.get(id):old.get(id)),"failed map moved later target");
            cold(failed,intended);
            var retired=prepare(root.resolve("retired"));
            try(var owner=SavedWorldStart.openWithRescueJournal(retired.world,retired.logs,"world",16L<<20)){
                check(owner.coalesceJournaledOrdinaryRegionSync(),"retirement map policy");owner.rescueTick(29);first(owner.stockMapScaling());owner.checkpointStockMapFrames();
                same(retired,journal(retired,IDS,1,29));
                check(owner.checkpointDrainedRescue()&&!Files.exists(retired.logs.resolve(LOG)),"healthy exact map journal did not retire");
            }
            System.out.println("actual existing ordinary map dirty cuts: 8+3 exact ordered source records, journal forces 11->2; two halted cuts, substituted source refusal, unknown/alias scalar fallback, healthy retirement and cold exact");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
