package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.wire.NbtCodec;
import calcite.game.DroppedItem;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.zip.*;

public final class RescueTimedNamedSpatialLevelTest {
    private static final String DIM="dimensions/minecraft/overworld/",REGION=DIM+"region",ENTITIES=DIM+"entities";
    private static final String SAVER="journal-1.bin",THREAD="entities-minecraft_overworld-1.bin";
    private static final ChunkPos A=new ChunkPos(10,10),B=new ChunkPos(11,10),C=new ChunkPos(12,10),D=new ChunkPos(40,10),E=new ChunkPos(41,10),F=new ChunkPos(42,10);
    private static final List<ChunkPos> TERRAIN=List.of(A,B,C,D),ITEMS=List.of(E,F);
    private static String key(String folder,ChunkPos pos){return RescueJournalPlan.terrainKey(folder,pos);}
    private record Fixture(Path world,Path rescue,byte[] before,byte[] next,Map<String,byte[]> originals,Map<String,byte[]> expected,Map<String,byte[]> logs,Path mark){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static byte[] frame(byte[] raw)throws IOException{
        byte[] z=AnvilCompression.DEFLATE.compress(raw);
        return ByteBuffer.allocate(z.length+5).putInt(z.length+1).put((byte)2).put(z).array();
    }
    private static byte[] terrain(ChunkPos p,int t)throws IOException{
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "xPos",new IntTag(p.x()),"zPos",new IntTag(p.z()),"LastUpdate",new LongTag(t)))));
    }
    private static byte[] large(ChunkPos p)throws IOException{
        var out=new ByteArrayOutputStream();var deflate=new Deflater(Deflater.BEST_SPEED);
        try(var data=new DataOutputStream(new DeflaterOutputStream(out,deflate))){
            var base=terrain(p,60);data.write(base,0,base.length-1);
            data.writeByte(7);data.writeUTF("pad");data.writeInt(33_600_000);
            byte[] zeros=new byte[8192];for(int left=33_600_000;left>0;left-=Math.min(left,zeros.length))data.write(zeros,0,Math.min(left,zeros.length));
            data.writeByte(0);
        }finally{deflate.end();}
        byte[] z=out.toByteArray();return ByteBuffer.allocate(z.length+5).putInt(z.length+1).put((byte)2).put(z).array();
    }
    private static CompoundTag item(ChunkPos p,int age){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:item"));fields.put("UUID",new IntArrayTag(new int[]{0,1838,0,p.x()}));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(p.x()*16.0+8.5),new DoubleTag(64),new DoubleTag(p.z()*16.0+8.5))));
        fields.put("NoGravity",new ByteTag((byte)1));
        new DroppedItem(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(3))),5,age,0,null,null).saveFields(fields);
        return new CompoundTag(fields);
    }
    private static byte[] slot(Path w,String folder,ChunkPos p)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(w.resolve(folder),p.regionX(),p.regionZ())){
            return region.readJournalRecord(p).orElseThrow();
        }
    }
    private static Fixture fixture(Path base)throws Exception{
        Path w=Files.createDirectories(base.resolve("world")),logs=Files.createDirectories(base.resolve("rescue"));
        SavedWorldStartTest.setUp(w);Files.createFile(w.resolve("session.lock"));
        byte[] level=Files.readAllBytes(w.resolve("level.dat"));
        LevelDatFile.saveCurrent(w,LevelDatFile.readCurrent(w).withTime(123),1234);
        byte[] next=Files.readAllBytes(w.resolve("level.dat"));Files.write(w.resolve("level.dat"),level);
        Files.setLastModifiedTime(w.resolve("level.dat"),FileTime.fromMillis(90_000));
        String hash=SavedWorldWritePlan.digest(level);
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"0011",hash,0);
        var expected=new LinkedHashMap<String,byte[]>();
        for(var at:TERRAIN){
            int time=at.equals(A)||at.equals(C)?70:5;
            try(var region=AnvilRegionFile.open(w.resolve(REGION),at.regionX(),at.regionZ(),true)){
                region.write(at,terrain(at,time),AnvilCompression.DEFLATE,time==70?100:90);
                expected.put(key(REGION,at),at.equals(B)||at.equals(D)?frame(terrain(at,10)):region.readJournalRecord(at).orElseThrow());
            }
        }
        var rows=new ArrayList<RescueJournalFrames.Record>();
        for(var at:List.of(A,B,D))rows.add(new RescueJournalFrames.Record(1,10,key(REGION,at),frame(terrain(at,10))));
        rows.add(new RescueJournalFrames.Record(1,10,"level.dat",next));
        try(var saver=RescueJournalFile.create(logs.resolve(SAVER),header)){
            saver.append(10,rows);
            rows.clear();for(var p:TERRAIN)rows.add(new RescueJournalFrames.Record(1,60,key(REGION,p),large(p)));
            saver.append(60,rows);
        }
        var ordinary=new ItemEntityAnvil(w.resolve(ENTITIES));
        for(var at:ITEMS)ordinary.initializeIfAbsent(at,List.of(item(at,5)),90,()->{});
        try(var named=RescueJournalFile.create(logs.resolve(THREAD),header)){
            var owner=new ItemEntityAnvil(w.resolve(ENTITIES),edits->{
                var body=new ArrayList<RescueJournalFrames.Record>();
                for(var e:edits.entrySet())body.add(new RescueJournalFrames.Record(1,10,key(ENTITIES,e.getKey()),
                    ByteBuffer.allocate(e.getValue().length+5).putInt(e.getValue().length+1).put((byte)2).put(e.getValue()).array()));
                named.append(10,body);
            });
            var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
            for(var at:ITEMS){before.put(at,owner.read(at));after.put(at,List.of(item(at,10)));}
            owner.write(before,after,10,()->{});
            expected.put(key(ENTITIES,E),slot(w,ENTITIES,E));
        }
        // Rewind the first actual ordinary after-image; the second was
        // superseded by a real later physical item save.
        var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        before.put(E,ordinary.read(E));after.put(E,List.of(item(E,5)));
        ordinary.write(before,after,90,()->{});
        before.clear();after.clear();before.put(F,ordinary.read(F));after.put(F,List.of(item(F,20)));
        ordinary.write(before,after,100,()->{});expected.put(key(ENTITIES,F),slot(w,ENTITIES,F));
        Path mark=w.resolve("rescue-past-0011-100");Files.createFile(mark);Files.setLastModifiedTime(mark,FileTime.fromMillis(99_000));
        var originals=new LinkedHashMap<String,byte[]>();for(var row:Map.of(REGION,TERRAIN,ENTITIES,ITEMS).entrySet())for(var p:row.getValue()){
            String file=row.getKey()+"/"+p.regionFilename();if(!originals.containsKey(file))originals.put(file,Files.readAllBytes(w.resolve(file)));
        }
        var names=new LinkedHashMap<String,byte[]>();for(String n:List.of(SAVER,THREAD))names.put(n,Files.readAllBytes(logs.resolve(n)));
        return new Fixture(w,logs,level,next,originals,expected,names,mark);
    }
    private static StockRescueReplay.Preview preview(Path w,Path logs)throws IOException{
        var p=OfflineWorldRecovery.preview(w,logs,"world");
        check(p.files()==1&&p.records()==3&&p.older().equals(List.of(key(ENTITIES,F),key(REGION,A)))
                &&p.timedOversizedNewer().equals(Set.of(key(REGION,A),key(REGION,C)))
                &&p.oversized().stream().map(StockRescueReplay.LargeTerrain::key).collect(java.util.stream.Collectors.toSet()).equals(Set.of(key(REGION,B),key(REGION,D))),"exact native composition "+p);
        return p;
    }
    private static void verify(Fixture f,Path w)throws Exception{
        check(Arrays.equals(f.next(),Files.readAllBytes(w.resolve("level.dat"))),"exact selected level");
        check(Arrays.equals(f.before(),Files.readAllBytes(w.resolve("level.dat_old"))),"unchanged previous level");
        for(var row:Map.of(REGION,TERRAIN,ENTITIES,ITEMS).entrySet())for(var at:row.getValue())
            check(Arrays.equals(f.expected().get(key(row.getKey(),at)),slot(w,row.getKey(),at)),"exact current body "+row.getKey()+"/"+at);
    }
    private static void keep(Path world,Path active,Path target)throws IOException{
        try{var m=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);m.setAccessible(true);m.invoke(null,world,active.resolve("replaced"),target);}
        catch(java.lang.reflect.InvocationTargetException e){if(e.getCause() instanceof IOException io)throw io;throw new AssertionError(e);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private static void child(Path w,Path logs,String cut)throws Exception{
        var p=preview(w,logs);var names=new LinkedHashMap<String,byte[]>();for(String n:List.of(SAVER,THREAD))names.put(n,Files.readAllBytes(logs.resolve(n)));
        try(var ch=FileChannel.open(w.resolve("session.lock"),StandardOpenOption.WRITE);var lease=ch.lock()){
            Path active=NativeRecoveryAttempt.mark(w,logs,"world",lease,names);
            if(cut.equals("marked"))Runtime.getRuntime().halt(83);
            StockRescueReplay.applyOwnedTimedReport(w,lease,"world",names,150,target->{
                keep(w,active,target);
                if(cut.equals("after-level")&&target.toString().contains("/entities/r."))Runtime.getRuntime().halt(83);
                if(cut.equals("after-entities")&&target.toString().contains("/region/r."))Runtime.getRuntime().halt(83);
            },new StockRescueReplay.TimedSelection(p.timedWitness(),Set.copyOf(p.older()),p.timedFiles(),p.timedOversizedNewer()));
            Files.move(logs.resolve(cut.equals("saver-first")?SAVER:THREAD),active.resolve(cut.equals("saver-first")?SAVER:THREAD),StandardCopyOption.ATOMIC_MOVE);
            Runtime.getRuntime().halt(83);
        }
    }
    private static void archive(Fixture f)throws IOException{
        try(var files=Files.list(f.rescue())){
            var a=files.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
            for(var e:f.logs().entrySet())check(Arrays.equals(e.getValue(),Files.readAllBytes(a.resolve(e.getKey()))),"original journal omitted "+e.getKey());
            for(var e:f.originals().entrySet())check(Arrays.equals(e.getValue(),Files.readAllBytes(a.resolve("replaced").resolve(e.getKey()))),"exact kept MCA "+e.getKey());
            check(Arrays.equals(f.before(),Files.readAllBytes(a.resolve("replaced/level.dat"))),"original prior level lost");
        }
    }
    private static void control(Path root,String kind)throws Exception{
        var f=fixture(root);Path level=f.world().resolve("level.dat");
        switch(kind){
            case "other-id","foreign-thread" -> {
                Path path=f.rescue().resolve(THREAD);var decoded=RescueJournalFrames.read(Files.readAllBytes(path));
                Files.delete(path);var h=decoded.header();
                try(var j=RescueJournalFile.create(path,new RescueJournalFrames.Header("world",h.dataVersion(),
                        kind.equals("other-id")?"0012":h.id(),h.levelHash(),h.startedMs()))){
                    for(var batch:decoded.batches()){
                        var rows=batch.records().stream().map(r->kind.equals("foreign-thread")?
                                new RescueJournalFrames.Record(1,r.tick(),r.key().replace("overworld","the_end"),r.payload()):r).toList();
                        j.append(batch.tick(),rows);
                    }
                }
            }
            case "extra-saver" -> Files.copy(f.rescue().resolve(SAVER),f.rescue().resolve("journal-2.bin"));
            case "later-level","foreign-level" -> {
                if(kind.equals("later-level"))Files.setLastModifiedTime(level,FileTime.fromMillis(100_000));
                else LevelDatFile.saveCurrent(f.world(),LevelData.parseSnbt("{LevelName:\"foreign\"}"),0);
            }
            case "invalid-omitted" -> {
                Path file=f.world().resolve(REGION).resolve(C.regionFilename());
                try(var ch=FileChannel.open(file,StandardOpenOption.WRITE)){
                    int slot=(C.x()&31)+32*(C.z()&31);
                    ch.write(ByteBuffer.allocate(4).putInt(65535<<8|1).flip(),slot*4L);ch.force(true);
                }
            }
            case "retained-entity-header" -> {
                var p=preview(f.world(),f.rescue());
                try(var ch=FileChannel.open(f.world().resolve("session.lock"),StandardOpenOption.WRITE);var lease=ch.lock()){
                    NativeRecoveryAttempt.mark(f.world(),f.rescue(),"world",lease,f.logs());
                }
                Path file=f.world().resolve(ENTITIES).resolve(F.regionFilename());
                try(var ch=FileChannel.open(file,StandardOpenOption.WRITE)){
                    int slot=(F.x()&31)+32*(F.z()&31);
                    ch.write(ByteBuffer.allocate(4).putInt(101).flip(),4096L+slot*4L);ch.force(true);
                }
            }
            default -> throw new AssertionError(kind);
        }
        var files=new LinkedHashMap<Path,byte[]>();
        for(String key:f.originals().keySet())files.put(f.world().resolve(key),Files.readAllBytes(f.world().resolve(key)));
        files.put(level,Files.readAllBytes(level));
        try(var l=Files.list(f.rescue())){for(var path:l.filter(Files::isRegularFile).toList())files.put(path,Files.readAllBytes(path));}
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world(),f.rescue(),"world",16L<<20)){
            throw new AssertionError("invalid marked composition admitted "+kind);
        }catch(IOException expected){}
        for(var row:files.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(row.getKey())),"invalid source changed "+kind+" "+row.getKey());
    }
    public static void main(String[] args)throws Exception{
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        if(args.length==1){
            var f=fixture(Path.of(args[0]));
            preview(f.world(),f.rescue());
            var out=Files.createDirectories(Path.of(args[0]).resolve("expected"));
            Files.write(out.resolve("level.dat"),f.next());
            Files.write(out.resolve("level.dat_old"),f.before());
            for(var row:Map.of(REGION,TERRAIN,ENTITIES,ITEMS).entrySet())for(var at:row.getValue())
                Files.write(out.resolve(row.getKey().substring(DIM.length())+"-"+at.x()+"-"+at.z()),f.expected().get(key(row.getKey(),at)));
            return;
        }
        Path root=Files.createTempDirectory("timed-named-spatial-level");
        try{
            var direct=fixture(root.resolve("direct"));preview(direct.world(),direct.rescue());
            Path copy=root.resolve("private");var result=OfflineWorldRecovery.recover(direct.world(),direct.rescue(),copy,"world",150);
            check(result.files()==1&&result.records()==3,"private count");verify(direct,copy);
            check(Arrays.equals(direct.before(),Files.readAllBytes(direct.world().resolve("level.dat"))),"private changed original");
            try(var owner=SavedWorldStart.openWithRescueJournal(direct.world(),direct.rescue(),"world",16L<<20)){}
            verify(direct,direct.world());archive(direct);
            for(String cut:List.of("marked","after-level","after-entities","saver-first","entity-first")){
                var f=fixture(root.resolve(cut));
                var executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
                var proc=new ProcessBuilder(executable,"-XX:ActiveProcessorCount=2","-Xmx460m","-ea","-cp",System.getProperty("java.class.path"),RescueTimedNamedSpatialLevelTest.class.getName(),f.world().toString(),f.rescue().toString(),cut).inheritIO().start();
                check(proc.waitFor(60,java.util.concurrent.TimeUnit.SECONDS)&&proc.exitValue()==83,"actual interrupted cut "+cut);
                try(var owner=SavedWorldStart.openWithRescueJournal(f.world(),f.rescue(),"world",16L<<20)){}
                verify(f,f.world());archive(f);
            }
            for(String c:List.of("other-id","foreign-thread","extra-saver","later-level","foreign-level","invalid-omitted","retained-entity-header"))
                control(root.resolve(c),c);
            System.out.println("same-mark named mixed history: exact saved level, 2 resident item slots, 4 oversized terrain rows, 5 cold interrupted recovery cuts, seven exact refusal controls");
        }finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
