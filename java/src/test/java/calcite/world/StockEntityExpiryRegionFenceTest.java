package calcite.world;

import calcite.game.*;
import calcite.runtime.LiveItemEntities;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual ordinary expiring loose-item slots, one mixed and one clear-only
 * region, under the native late-write/explicit-fence policy. */
public final class StockEntityExpiryRegionFenceTest {
    private static final String DIM="minecraft:overworld",ENTITIES="dimensions/minecraft/overworld/entities",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),C=new ChunkPos(32,0),OTHER=new ChunkPos(2,0);
    private static final List<ChunkPos> ACTIVE=List.of(A,B,C);
    private record Fixture(Path world,Path logs,Map<Integer,byte[]> before,byte[] neighbor,byte[] terrain){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String key(ChunkPos pos){return ENTITIES+"/c."+pos.x()+"."+pos.z()+".chunk";}
    private static Path file(Fixture f,int rx){return f.world.resolve(ENTITIES).resolve("r."+rx+".0.mca");}
    private static CompoundTag item(ChunkPos at,int age,boolean unknown){
        var row=new LinkedHashMap<String,Tag>();
        row.put("id",new StringTag("minecraft:item"));row.put("UUID",new IntArrayTag(new int[]{0,2864,1,at.x()+1}));
        row.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()*16+8.5),new DoubleTag(64),new DoubleTag(8.5))));
        row.put("NoGravity",new ByteTag((byte)1));
        new DroppedItem(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(4))),5,age,0,null,null).saveFields(row);
        if(unknown)row.put("fixtureUnknown",new StringTag("expiry fallback"));
        return new CompoundTag(row);
    }
    private static Optional<byte[]> raw(Path world,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(world.resolve(ENTITIES),at.regionX(),at.regionZ())){
            return file.readJournalRecord(at);
        }
    }
    private static Fixture fixture(Path root,boolean unknown)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),logs=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);var store=new ItemEntityAnvil(world.resolve(ENTITIES));
        for(var at:List.of(A,B,C,OTHER))check(store.initializeIfAbsent(at,List.of(item(at,at.equals(A)||at.equals(C)?5999:20,unknown&&at.equals(A))),11,()->{}),"physical initial sidecar");
        return existing(world,logs);
    }
    private static Fixture existing(Path world,Path logs)throws IOException{
        return new Fixture(world,logs,Map.of(0,Files.readAllBytes(world.resolve(ENTITIES).resolve("r.0.0.mca")),
                1,Files.readAllBytes(world.resolve(ENTITIES).resolve("r.1.0.mca"))),raw(world,OTHER).orElseThrow(),
                Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")));
    }
    private static ItemEntityAnvil store(SavedWorldStart save,Path world)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        save.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
        return save.stockEntityStorage(DIM);
    }
    private static final class Air implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos p){return ACTIVE.contains(p);}
        public LiveItemEntities.Move move(Vec3 pos,Vec3 vel){return new LiveItemEntities.Move(pos,vel,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb box){return List.of();}
    }
    private static void flush(SavedWorldStart save,ItemEntityAnvil disk)throws IOException{
        var live=new LiveItemEntities(new Air(),disk,new AtomicInteger()::incrementAndGet,()->{throw new AssertionError("unexpected new item");});
        for(var at:ACTIVE)live.activate(at);
        live.tick(ACTIVE,29,1);save.rescueTick(29);
        var started=new AtomicBoolean();
        try{live.flush(77,()->started.set(true));}
        catch(IOException|RuntimeException failed){if(started.get())throw save.fenceStockEntityWrite(failed);throw failed;}
        check(started.get()&&!live.pendingTransfers(),"ordinary expiry flush did not settle");
    }
    private static byte[] journal(Fixture f)throws IOException{
        var read=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(read.problem()==null&&read.torn()==0&&read.batches().size()==1,"actual complete expiry journal absent");
        var batch=read.batches().getFirst();var rows=batch.records();
        check(batch.tick()==29&&rows.stream().map(RescueJournalFrames.Record::key).toList().equals(ACTIVE.stream().map(StockEntityExpiryRegionFenceTest::key).toList()),"actual mixed ordered journal");
        check(rows.getFirst().payload().length==0&&rows.getLast().payload().length==0,"native empty entity tombstones");
        byte[] raw=rows.get(1).payload();
        check(ByteBuffer.wrap(raw).getInt()==raw.length-4&&raw[4]==2,"inline survivor frame");
        var body=(CompoundTag)calcite.wire.NbtCodec.readNamed(AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(raw,5,raw.length)),calcite.wire.NbtCodec.DEFAULT_LIMITS).tag();
        check(EntityChunkData.readCurrent(B,body).entities().getFirst().children().get("Age").equals(new ShortTag((short)21)),"ordinary survivor aged");
        return raw;
    }
    private static void physical(Fixture f,byte[] survivor)throws IOException{
        check(raw(f.world,A).isEmpty()&&raw(f.world,C).isEmpty()&&Arrays.equals(raw(f.world,B).orElseThrow(),survivor),"mixed clear/keep physical slots");
        check(Arrays.equals(f.neighbor,raw(f.world,OTHER).orElseThrow())&&Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"unrelated neighbor/terrain changed");
    }
    private static void observe(Fixture f,List<String> phases,Map<ChunkPos,AnvilRegionFile> helds,
            ItemEntityAnvil.FencePhase phase,ChunkPos region,AnvilRegionFile held)throws IOException{
        phases.add(phase+":"+region.x());byte[] survivor=journal(f);
        if(phase==ItemEntityAnvil.FencePhase.JOURNALED){
            check(!held.late()&&Arrays.equals(f.before.get(region.x()),Files.readAllBytes(file(f,region.x()))),"journal after body");
            helds.put(region,held);
        }else{
            check(helds.get(region)==held&&held.late()==(phase==ItemEntityAnvil.FencePhase.WRITTEN),"expiry not fenced on same held descriptor");
            var expired=region.x()==0?A:C;check(held.readJournalRecord(expired).isEmpty(),"known cleared slot still referenced");
            if(region.x()==0)check(Arrays.equals(held.readJournalRecord(B).orElseThrow(),survivor),"mixed survivor after clear");
        }
    }
    private static byte[] save(Fixture f,boolean enable,boolean unknown)throws IOException{
        var phases=new ArrayList<String>();var helds=new HashMap<ChunkPos,AnvilRegionFile>();byte[] survivor;
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(enable)check(save.coalesceJournaledOrdinaryRegionSync(),"ordinary policy");
            var disk=store(save,f.world);
            if(enable)disk.observeOrdinaryFence((phase,region,held)->observe(f,phases,helds,phase,region,held));
            flush(save,disk);survivor=journal(f);physical(f,survivor);
        }
        List<String> expected=!enable?List.of():unknown?
                List.of("JOURNALED:1","WRITTEN:1","SYNCED:1"):
                List.of("JOURNALED:0","WRITTEN:0","SYNCED:0","JOURNALED:1","WRITTEN:1","SYNCED:1");
        check(phases.equals(expected),"clear groups selected wrong physical fence: "+phases);
        return survivor;
    }
    private static void cold(Fixture f,byte[] survivor)throws IOException{
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var disk=store(save,f.world);
            check(disk.read(A).digest().isEmpty()&&disk.read(C).digest().isEmpty()&&disk.read(B).entities().size()==1,"cold actual entity owner");
        }
        physical(f,survivor);
    }
    private static void child(Path world,Path logs,String cut)throws Exception{
        var f=existing(world,logs);
        try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            check(save.coalesceJournaledOrdinaryRegionSync(),"child policy");var disk=store(save,world);
            disk.observeOrdinaryFence((phase,region,held)->{
                journal(f);
                if(region.x()==0&&phase==ItemEntityAnvil.FencePhase.WRITTEN&&cut.equals("written")||
                        region.x()==1&&phase==ItemEntityAnvil.FencePhase.SYNCED&&cut.equals("synced"))Runtime.getRuntime().halt(90);
            });
            flush(save,disk);
            if(cut.equals("receipt"))Runtime.getRuntime().halt(90);
        }
    }
    private static void killed(Fixture f,String cut)throws Exception{
        var java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var p=new ProcessBuilder(java,"-ea","-Xmx350m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),
                StockEntityExpiryRegionFenceTest.class.getName(),f.world.toString(),f.logs.toString(),cut).inheritIO().start();
        check(p.waitFor(40,TimeUnit.SECONDS)&&p.exitValue()==90,"actual halted expiry cut absent "+cut);
        byte[] survivor=journal(f);
        if(cut.equals("written")){
            // Model a visible prior durable header/body resurfacing; the
            // actual durable journal, including both tombstones, is retained.
            Files.write(file(f,0),f.before.get(0));check(raw(f.world,A).isPresent(),"prior actual clear source resurfaced");
        }else physical(f,survivor);
        cold(f,survivor);
    }
    private static void failed(Fixture f)throws Exception{
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        try{
            check(save.coalesceJournaledOrdinaryRegionSync(),"failure policy");
            var disk=store(save,f.world);disk.observeOrdinaryFence((phase,region,held)->{
                if(region.x()==0&&phase==ItemEntityAnvil.FencePhase.WRITTEN){
                    try{
                        var fd=AnvilRegionFile.class.getDeclaredField("file");fd.setAccessible(true);((FileChannel)fd.get(held)).close();
                    }catch(ReflectiveOperationException error){throw new AssertionError(error);}
                }
            });
            try{flush(save,disk);throw new AssertionError("failed expiry force accepted");}catch(IOException expected){}
            check(Arrays.equals(f.before.get(1),Files.readAllBytes(file(f,1))),"failed expiry force moved later region");
            try{save.checkpointDrainedRescue();throw new AssertionError("failed actual force retired journal");}catch(IOException expected){}
        }finally{try{save.close();throw new AssertionError("failed expiry owner closed healthy");}catch(IOException expected){}}
        var survivor=journal(f);Files.write(file(f,0),f.before.get(0));cold(f,survivor);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("entity-expiry-fence");
        try{
            var a=fixture(root.resolve("baseline"),false);var b=fixture(root.resolve("selected"),false);var c=fixture(root.resolve("unknown"),true);
            byte[] original,selected,unknown;
            Path jfr=root.resolve("forces.jfr");
            try(var record=new Recording()){
                record.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();record.start();
                original=save(a,false,false);selected=save(b,true,false);unknown=save(c,true,true);
                record.stop();record.dump(jfr);
            }
            var want=Map.of(file(a,0),4,file(a,1),2,file(b,0),1,file(b,1),1,file(c,0),4,file(c,1),1);
            var got=new HashMap<Path,Integer>();
            for(var event:RecordingFile.readAllEvents(jfr))if(event.getEventType().getName().equals("jdk.FileForce")){
                Path path=Path.of(event.getString("path")).toAbsolutePath().normalize();
                if(want.containsKey(path)){check(event.getBoolean("metaData"),"wrong force");got.merge(path,1,Integer::sum);}
            }
            check(got.equals(want),"expiry force counts "+got+" expected "+want);
            check(Arrays.equals(original,selected)&&Arrays.equals(selected,unknown),"default/coalesced survivor raw body differs");
            if(args.length==1){
                Path dir=Files.createDirectories(Path.of(args[0])),before=Files.createDirectory(dir.resolve("before")),after=Files.createDirectory(dir.resolve("after"));
                for(int rx:List.of(0,1)){
                    Files.write(before.resolve("r."+rx+".0.mca"),b.before.get(rx));
                    Files.copy(file(b,rx),after.resolve("r."+rx+".0.mca"));
                }
            }
            cold(a,original);cold(b,selected);cold(c,unknown);
            var retired=fixture(root.resolve("retired"),false);byte[] retiredSurvivor;
            try(var save=SavedWorldStart.openWithRescueJournal(retired.world,retired.logs,"world",16L<<20)){
                check(save.coalesceJournaledOrdinaryRegionSync(),"retirement policy");
                flush(save,store(save,retired.world));retiredSurvivor=journal(retired);
                physical(retired,retiredSurvivor);
                check(save.checkpointDrainedRescue(),"healthy actual drained entity tombstone checkpoint refused");
                check(!Files.exists(retired.logs.resolve(LOG)),"old source journal still present");
            }
            physical(retired,retiredSurvivor);
            for(var cut:List.of("written","synced","receipt"))killed(fixture(root.resolve(cut),false),cut);
            failed(fixture(root.resolve("failed"),false));
            System.out.println("actual expiry tombstones + survivor: mixed region forces 4->1, clear-only 2->1; unknown fallback; 3 halted physical cuts, failed force and cold exact replay");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
