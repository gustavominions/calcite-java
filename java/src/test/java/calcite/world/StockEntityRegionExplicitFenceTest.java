package calcite.world;

import calcite.game.DroppedItem;
import calcite.game.Vec3;
import calcite.game.BodyKinematics;
import calcite.game.Aabb;
import calcite.runtime.LiveItemEntities;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual stock live item tick/flush and saved-world entity region owner,
 * not a detached file-only analogue of CAL-2864. */
public final class StockEntityRegionExplicitFenceTest {
    private static final String DIM="minecraft:overworld",ENTITIES="dimensions/minecraft/overworld/entities",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),C=new ChunkPos(32,0),OTHER=new ChunkPos(2,0);
    private static final List<ChunkPos> SLOTS=List.of(A,B,C);
    private record Fixture(Path world,Path logs,Map<Integer,byte[]> original,byte[] neighbor,byte[] terrain,Map<ChunkPos,CompoundTag> before){}
    private static String key(ChunkPos at){return ENTITIES+"/c."+at.x()+"."+at.z()+".chunk";}
    private static Path region(Fixture f,int x){return f.world.resolve(ENTITIES).resolve("r."+x+".0.mca");}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag item(ChunkPos at,boolean extra){
        var row=new LinkedHashMap<String,Tag>();
        row.put("id",new StringTag("minecraft:item"));row.put("UUID",new IntArrayTag(new int[]{0,2864,0,at.x()+1}));
        row.put("Pos",vector(at.x()*16+8.5,64,8.5));row.put("NoGravity",new ByteTag((byte)1));
        new DroppedItem(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(4))),5,10+at.x(),0,null,null).saveFields(row);
        if(extra)row.put("fixtureUnknown",new StringTag("keep ordinary fallback"));
        return new CompoundTag(row);
    }
    private static byte[] raw(Path world,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(ENTITIES),at.regionX(),at.regionZ())){
            return file.readJournalRecord(at).orElseThrow();
        }
    }
    private static Fixture fixture(Path base,boolean direct)throws Exception{
        Path world=Files.createDirectories(base.resolve("world")),logs=Files.createDirectory(base.resolve("rescue"));
        SavedWorldStartTest.setUp(world);var store=new ItemEntityAnvil(world.resolve(ENTITIES));var before=new LinkedHashMap<ChunkPos,CompoundTag>();
        for(var at:List.of(A,B,C,OTHER)){
            var row=item(at,direct&&SLOTS.contains(at));before.put(at,row);
            check(store.initializeIfAbsent(at,List.of(row),11,()->{}),"known entity source didn't create");
        }
        return new Fixture(world,logs,Map.of(0,Files.readAllBytes(world.resolve(ENTITIES).resolve("r.0.0.mca")),
                1,Files.readAllBytes(world.resolve(ENTITIES).resolve("r.1.0.mca"))),raw(world,OTHER),
                Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")),before);
    }
    private static ItemEntityAnvil store(SavedWorldStart owner,Path world)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        owner.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return owner.stockEntityStorage(DIM);
    }
    private static final class Air implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
        public boolean available(ChunkPos p){return SLOTS.contains(p);}
        public LiveItemEntities.Move move(Vec3 position,Vec3 velocity){return new LiveItemEntities.Move(position,velocity,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb box){return List.of();}
    }
    private static void flush(SavedWorldStart owner,ItemEntityAnvil disk)throws IOException{
        var live=new LiveItemEntities(new Air(),disk,new AtomicInteger()::incrementAndGet,()->{throw new AssertionError("new entity identity");});
        for(var at:SLOTS)live.activate(at);live.tick(SLOTS,29,1);owner.rescueTick(29);
        var started=new AtomicBoolean();
        try{live.flush(77,()->started.set(true));}
        catch(IOException|RuntimeException failure){if(started.get())throw owner.fenceStockEntityWrite(failure);throw failure;}
        check(started.get()&&!live.pendingTransfers(),"actual ordinary item flush didn't finish");
    }
    private static Map<ChunkPos,byte[]> journal(Fixture f)throws IOException{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==1,"actual complete entity source absent");
        var batch=parsed.batches().getFirst();check(batch.tick()==29&&batch.records().size()==3,"actual grouped entity journal count/tick differs");
        var result=new LinkedHashMap<ChunkPos,byte[]>();
        for(int i=0;i<SLOTS.size();i++){
            var pos=SLOTS.get(i);var r=batch.records().get(i);var record=r.payload();
            check(r.key().equals(key(pos))&&record[4]==2&&ByteBuffer.wrap(record).getInt()==record.length-4,"actual entity journal order/framing differs");
            var body=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(record,5,record.length));
            var doc=(CompoundTag)calcite.wire.NbtCodec.readNamed(body,calcite.wire.NbtCodec.DEFAULT_LIMITS).tag();
            var item=EntityChunkData.readCurrent(pos,doc).entities().getFirst();
            var before=f.before.get(pos).children();var after=item.children();
            check(before.get("UUID").equals(after.get("UUID"))&&before.get("Pos").equals(after.get("Pos"))
                    &&before.get("Item").equals(after.get("Item"))&&after.get("Age").equals(new ShortTag((short)(11+pos.x())))
                    &&(!before.containsKey("fixtureUnknown")||before.get("fixtureUnknown").equals(after.get("fixtureUnknown"))),"actual stock live stationary tick body differs");
            result.put(pos,record);
        }
        return result;
    }
    private static void verify(Fixture f,Map<ChunkPos,byte[]> intended)throws IOException{
        var disk=new ItemEntityAnvil(f.world.resolve(ENTITIES));
        for(var at:SLOTS){
            check(Arrays.equals(intended.get(at),raw(f.world,at)),"physical entity raw body differs: "+at);
            check(disk.read(at).entities().size()==1,"actual cold entity owner differs");
        }
        check(Arrays.equals(f.neighbor,raw(f.world,OTHER))&&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"unrelated entity/terrain changed");
    }
    private static void cold(Fixture f,Map<ChunkPos,byte[]> intended)throws IOException{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var disk=store(owner,f.world);for(var at:SLOTS)check(disk.read(at).entities().size()==1,"cold actual saved entity owner refused");
        }
        verify(f,intended);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("stock-entity-final-fence");
        try{
            var baseline=fixture(root.resolve("default"),false);var coalesced=fixture(root.resolve("coalesced"),false);var fallback=fixture(root.resolve("fallback"),true);
            Path capture=root.resolve("force.jfr");Map<Path,Integer> want=new LinkedHashMap<>();Map<ChunkPos,byte[]> a,b,c;
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                a=save(baseline,false,false);b=save(coalesced,true,true);c=save(fallback,true,false);
                for(int region:List.of(0,1)){want.put(region(baseline,region),3);want.put(region(coalesced,region),1);want.put(region(fallback,region),3);}
                recording.stop();recording.dump(capture);
            }
            var got=new HashMap<Path,Integer>();for(var event:RecordingFile.readAllEvents(capture)){
                if(!event.getEventType().getName().equals("jdk.FileForce"))continue;
                Path path=Path.of(event.getString("path")).toAbsolutePath().normalize();
                if(want.containsKey(path)){check(event.getBoolean("metaData"),"entity sync wasn't metadata force");got.merge(path,1,Integer::sum);}
            }
            check(got.equals(want),"actual physical entity force counts differ: "+got+" expected "+want);
            for(var at:SLOTS)check(Arrays.equals(a.get(at),b.get(at)),"default and coalesced actual live entity bytes differ");
            cold(baseline,a);cold(coalesced,b);cold(fallback,c);
            for(String cut:List.of("journaled","written","synced","second","receipt","resurfaced"))killed(fixture(root.resolve(cut),false),cut);
            failed(fixture(root.resolve("failed"),false));
            for(String control:List.of("clear","new","override"))directControl(fixture(root.resolve(control),false),control);
            System.out.println("StockEntityRegionExplicitFenceTest: actual stationary live item checkpoint, 2 MCA default 3→1 each, unknown body fallback 3, raw bytes exact, six killed JVMs, actual failed force and three direct controls");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static Map<ChunkPos,byte[]> save(Fixture f,boolean enable,boolean expect)throws IOException{
        var phases=new ArrayList<String>();var helds=new HashMap<ChunkPos,AnvilRegionFile>();
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(enable)check(owner.coalesceJournaledOrdinaryRegionSync(),"entity coalesced owner didn't enable");
            var disk=store(owner,f.world);
            if(enable)disk.observeOrdinaryFence((phase,key,held)->{
                phases.add(phase+":"+key.x());journal(f);
                if(phase==ItemEntityAnvil.FencePhase.JOURNALED){
                    helds.put(key,held);check(!held.late()&&Arrays.equals(f.original.get(key.x()),Files.readAllBytes(region(f,key.x()))),"entity journal wasn't before region body");
                }else check(helds.get(key)==held&&held.late()==(phase==ItemEntityAnvil.FencePhase.WRITTEN),"entity force did not use same original late descriptor");
            });
            flush(owner,disk);
        }
        check(expect?phases.equals(List.of("JOURNALED:0","WRITTEN:0","SYNCED:0","JOURNALED:1","WRITTEN:1","SYNCED:1")):phases.isEmpty(),"ordinary entity policy selected wrong groups: "+phases);
        var intended=journal(f);verify(f,intended);return intended;
    }
    private static Fixture existing(Path world,Path logs)throws IOException{
        var before=new LinkedHashMap<ChunkPos,CompoundTag>();var store=new ItemEntityAnvil(world.resolve(ENTITIES));for(var at:List.of(A,B,C,OTHER))before.put(at,store.read(at).entities().getFirst());
        return new Fixture(world,logs,Map.of(0,Files.readAllBytes(world.resolve(ENTITIES).resolve("r.0.0.mca")),1,Files.readAllBytes(world.resolve(ENTITIES).resolve("r.1.0.mca"))),
                raw(world,OTHER),Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")),before);
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var f=existing(world,logs);
        try(var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"child entity owner selection absent");var disk=store(owner,world);
            disk.observeOrdinaryFence((phase,key,held)->{
                journal(f);
                if(key.x()==0&&(cut.equals(phase.name().toLowerCase(Locale.ROOT))||cut.equals("resurfaced")&&phase==ItemEntityAnvil.FencePhase.WRITTEN)
                        ||key.x()==1&&cut.equals("second")&&phase==ItemEntityAnvil.FencePhase.SYNCED)Runtime.getRuntime().halt(90);
            });
            flush(owner,disk);
            if(cut.equals("receipt"))Runtime.getRuntime().halt(90);
        }
    }
    private static void killed(Fixture f,String cut)throws Exception{
        var executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var p=new ProcessBuilder(executable,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockEntityRegionExplicitFenceTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(p.waitFor(45,java.util.concurrent.TimeUnit.SECONDS)&&p.exitValue()==90,"actual entity killed cut absent "+cut);
        var wanted=journal(f);
        if(cut.equals("journaled"))check(Arrays.equals(f.original.get(0),Files.readAllBytes(region(f,0))),"entity body started before actual journal");
        if(cut.equals("second")||cut.equals("receipt"))verify(f,wanted);
        if(cut.equals("resurfaced"))Files.write(region(f,0),f.original.get(0));
        cold(f,wanted);
    }
    private static void failed(Fixture f)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            check(owner.coalesceJournaledOrdinaryRegionSync(),"failed entity owner policy absent");
            var disk=store(owner,f.world);
            disk.observeOrdinaryFence((phase,key,held)->{
                if(phase==ItemEntityAnvil.FencePhase.WRITTEN&&key.x()==0){
                    try{var field=AnvilRegionFile.class.getDeclaredField("file");field.setAccessible(true);((FileChannel)field.get(held)).close();}
                    catch(ReflectiveOperationException e){throw new AssertionError(e);}
                }
            });
            try{flush(owner,disk);throw new AssertionError("actual failed entity force returned healthy flush");}catch(IOException expected){}
            check(Arrays.equals(f.original.get(1),Files.readAllBytes(region(f,1))),"failed first entity region wrote later region");
            journal(f);
            try{owner.checkpointDrainedRescue();throw new AssertionError("actual failed entity force retired journal");}catch(IOException expected){}
        }finally{try{owner.close();throw new AssertionError("failed entity owner healthy close");}catch(IOException expected){}}
        var wanted=journal(f);Files.write(region(f,0),f.original.get(0));cold(f,wanted);
    }
    private static void directControl(Fixture f,String mode)throws Exception{
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(owner.coalesceJournaledOrdinaryRegionSync(),"direct entity control policy absent");
            var disk=store(owner,f.world);disk.observeOrdinaryFence((phase,key,held)->{throw new AssertionError("unsupported ordinary entity group coalesced: "+mode);});
            var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
            var next=new LinkedHashMap<>(disk.read(A).entities().getFirst().children());next.put("Age",new ShortTag((short)21));
            before.put(A,disk.read(A));after.put(A,List.of(new CompoundTag(next)));
            if(mode.equals("clear")){before.put(B,disk.read(B));after.put(B,List.of());}
            else if(mode.equals("new")){var at=new ChunkPos(3,0);before.put(at,disk.read(at));after.put(at,List.of(item(at,false)));}
            owner.rescueTick(29);var began=new AtomicBoolean();
            if(mode.equals("override")){
                // Actual durable owner callback, deliberately supplied as a
                // different caller-owned wrapper (as generated staging does).
                var field=ItemEntityAnvil.class.getDeclaredField("journal");field.setAccessible(true);
                var real=(ItemEntityAnvil.Journal)field.get(disk);
                disk.write(before,after,77,()->began.set(true),records->real.beforeWrite(records));
            }else disk.write(before,after,77,()->began.set(true));
            check(began.get()&&disk.read(A).entities().equals(after.get(A)),"unchanged direct entity control didn't publish");
            for(var row:after.entrySet())check(disk.read(row.getKey()).entities().equals(row.getValue()),"existing direct entity control differs");
            var parsed=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
            check(parsed.problem()==null&&parsed.torn()==0&&parsed.batches().size()==1&&parsed.batches().getFirst().records().size()==after.size(),"direct actual source journal differs");
        }
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
