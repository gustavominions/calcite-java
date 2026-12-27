package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.CRC32C;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Real ordinary compaction publishes a checked replacement, then the
 * same-held descriptor can prove one exact failed append reissue. */
public final class RescueCompactedExactAppendReissueTest {
    private static final long LIMIT=1200;
    private static final String KEY="data/minecraft/command_storage.dat",PEER="data/fixture/command_storage.dat";
    private record Fixture(Path world,Path logs,Path one,Path two,byte[] terrain){}
    private static CompoundTag value(int n){return new CompoundTag(Map.of("value",new IntTag(n)));}
    private static Fixture fixture(Path folder)throws Exception{
        var world=Files.createDirectories(folder.resolve("world"));var logs=Files.createDirectory(folder.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        try(var owner=SavedWorldStart.open(world)){
            var commands=owner.stockCommandStorage(world);commands.write("minecraft","counter",value(0));commands.write("fixture","counter",value(0));
        }
        return new Fixture(world,logs,logs.resolve("journal-1.bin"),logs.resolve("journal-2.bin"),
                Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")));
    }
    private static RescueJournalRotation rotation(SavedWorldStart owner)throws Exception{
        var j=SavedWorldStart.class.getDeclaredField("rescue");j.setAccessible(true);
        var r=StockWorldRescue.class.getDeclaredField("rotation");r.setAccessible(true);return (RescueJournalRotation)r.get(j.get(owner));
    }
    private static RescueJournalFile writer(SavedWorldStart owner)throws Exception{
        var f=RescueJournalRotation.class.getDeclaredField("file");f.setAccessible(true);return (RescueJournalFile)f.get(rotation(owner));
    }
    private static void save(SavedWorldStart owner,SavedWorldStart.StockCommandStorage commands,String namespace,int n)throws IOException{
        owner.rescueTick(n+100);commands.write(namespace,"counter",value(n));
    }
    private static RescueJournalFrames.Read parse(byte[] raw)throws IOException{
        var read=RescueJournalFrames.read(raw);check(read.header()!=null&&read.problem()==null&&read.torn()==0,"actual journal framing changed");return read;
    }
    private static Map<String,byte[]> latest(byte[] raw)throws IOException{
        var map=new LinkedHashMap<String,byte[]>();for(var b:parse(raw).batches())for(var r:b.records())map.put(r.key(),r.payload());return map;
    }
    private static byte[] actual(Fixture f,String key)throws IOException{return Files.readAllBytes(f.world.resolve(key));}
    private static byte[] read(FileChannel ch,long at,int length)throws IOException{
        var b=ByteBuffer.allocate(length);while(b.hasRemaining())if(ch.read(b,at+b.position())<=0)throw new IOException("fixture read failed");return b.array();
    }
    private static void write(FileChannel ch,long at,byte[] bytes)throws IOException{
        var b=ByteBuffer.wrap(bytes);while(b.hasRemaining())if(ch.write(b,at+b.position())<=0)throw new IOException("fixture write failed");
    }
    private static byte[] alterFrame(byte[] raw,int start){
        var altered=raw.clone();var b=ByteBuffer.wrap(altered).order(ByteOrder.LITTLE_ENDIAN);int n=b.getInt(start);
        altered[start+8+n-1]^=0x41;var crc=new CRC32C();crc.update(altered,start+8,n);b.putInt(start+4,(int)crc.getValue());return altered;
    }
    private static int firstOffset(byte[] raw)throws IOException{return RescueJournalWriter.start(parse(raw).header()).length;}
    private static void equalMaps(Map<String,byte[]> a,Map<String,byte[]> b){
        check(a.keySet().equals(b.keySet()),"retained key set differs");for(var k:a.keySet())check(Arrays.equals(a.get(k),b.get(k)),"retained exact raw payload differs "+k);
    }
    private static int compact(Fixture f,SavedWorldStart owner,SavedWorldStart.StockCommandStorage commands)throws IOException{
        save(owner,commands,"fixture",5);int n=10;
        while(!Files.exists(f.two)&&n<30)save(owner,commands,"minecraft",n++);
        check(Files.exists(f.two)&&!Files.exists(f.one),"ordinary successor wasn't actually published/old retired");return n;
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("ordinary-compacted-exact-reissue");
        try{
            for(var mode:List.of("partial","full"))success(fixture(root.resolve(mode)),root.resolve(mode+".jfr"),mode);
            for(var mode:List.of("obsolete-source","forced-successor","committed-successor"))refuse(fixture(root.resolve(mode)),mode);
            System.out.println("RescueCompactedExactAppendReissueTest: actual forced successor, two retained namespace rows, exact transient partial/full reissue, later save/cold and 3 CRC-valid same-extent corruption controls");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void success(Fixture f,Path recordingPath,String mode)throws Exception{
        int marker;byte[] prefix;var exact=new AtomicReference<byte[]>();var held=new AtomicReference<FileChannel>();var phases=new ArrayList<String>();var completed=new AtomicBoolean();var forced=new AtomicInteger();
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",LIMIT)){
            var commands=owner.stockCommandStorage(f.world);
            rotation(owner).observeOrdinaryCompaction(next->{
                check(next.equals(f.two)&&Files.exists(f.one),"forced compaction source retired early");
                equalMaps(latest(Files.readAllBytes(f.one)),latest(Files.readAllBytes(next)));forced.incrementAndGet();
            });
            marker=compact(f,owner,commands);check(forced.get()==1,"actual strong compacted source proof not selected");
            prefix=Files.readAllBytes(f.two);var parsed=parse(prefix);check(parsed.batches().size()==1&&parsed.batches().getFirst().records().size()==2,"compaction didn't retain two actual saved data rows");
            var prior=actual(f,KEY);var peer=actual(f,PEER);
            writer(owner).observeRecoverableAppend((phase,attempt,channel,offset,frame)->{
                if(completed.get())return;
                phases.add(phase+":"+attempt);
                check(offset==prefix.length&&Arrays.equals(prefix,read(channel,0,prefix.length))&&Arrays.equals(prior,actual(f,KEY))&&Arrays.equals(peer,actual(f,PEER)),"compacted prefix/targets changed before receipt");
                if(exact.get()==null){exact.set(frame);held.set(channel);}
                check(held.get()==channel&&Arrays.equals(exact.get(),frame),"reissue differs after compaction");
                if(attempt==1&&(mode.equals("partial")&&phase==RescueJournalFile.AppendPhase.PREFIX||mode.equals("full")&&phase==RescueJournalFile.AppendPhase.BEFORE_FORCE))throw new IOException("Resource temporarily unavailable");
                if(attempt==2&&phase==RescueJournalFile.AppendPhase.BEFORE_FORCE)completed.set(true);
            });
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.enable("jdk.FileWrite").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                save(owner,commands,"minecraft",marker);recording.stop();recording.dump(recordingPath);
            }
            check(completed.get()&&phases.equals(mode.equals("partial")?List.of("PREFIX:1","PREFIX:2","BEFORE_FORCE:2"):List.of("PREFIX:1","BEFORE_FORCE:1","PREFIX:2","BEFORE_FORCE:2")),"compacted exact reissue phase order changed");
            byte[] second=Files.readAllBytes(f.two);check(Arrays.equals(second,ByteBuffer.allocate(prefix.length+exact.get().length).put(prefix).put(exact.get()).array()),"complete compacted reissue bytes differ");
            save(owner,commands,"minecraft",marker+1);byte[] third=Files.readAllBytes(f.two);var rows=parse(third).batches();
            check(rows.size()==3&&rows.get(0).sequence()==1&&rows.get(1).sequence()==2&&rows.get(2).sequence()==3,"post-compaction sequence duplicated/advanced");
            check(Arrays.equals(second,Arrays.copyOf(third,second.length))&&Arrays.equals(latest(third).get(KEY),actual(f,KEY))&&Arrays.equals(latest(third).get(PEER),actual(f,PEER)),"later actual exact pair changed");
        }
        long written=0;int forces=0;
        for(var event:RecordingFile.readAllEvents(recordingPath)){
            if(!event.getEventType().getName().equals("jdk.FileWrite")&&!event.getEventType().getName().equals("jdk.FileForce"))continue;
            if(!f.two.equals(Path.of(event.getString("path")).toAbsolutePath().normalize()))continue;
            if(event.getEventType().getName().equals("jdk.FileForce")){check(event.getBoolean("metaData"),"no metadata force");forces++;}else written+=event.getLong("bytesWritten");
        }
        check(forces==1&&written==exact.get().length+(mode.equals("partial")?37:exact.get().length),"compacted actual full retry writes/force differ");
        // Cold replay restores the newest actual values rather than merely
        // observing an already matching current file.
        Files.delete(f.world.resolve(KEY));
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",LIMIT)){
            check(owner.stockCommandStorage(f.world).read("minecraft","counter").equals(value(marker+1))&&owner.stockCommandStorage(f.world).read("fixture","counter").equals(value(5)),"compacted cold exact values differ");
        }
        check(Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"unrelated terrain changed");
    }
    private static void refuse(Fixture f,String mode)throws Exception{
        var changed=new AtomicBoolean();var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",LIMIT);
        var commands=owner.stockCommandStorage(f.world);int marker=10;byte[] old,disk;
        try{
            if(mode.equals("committed-successor")){
                marker=compact(f,owner,commands);old=Files.readAllBytes(f.two);
                writer(owner).observeRecoverableAppend((phase,attempt,held,offset,frame)->{
                    if(attempt!=1||phase!=RescueJournalFile.AppendPhase.PREFIX)return;
                    byte[] bad=alterFrame(old,firstOffset(old));parse(bad);write(held,0,bad);changed.set(true);throw new IOException("Resource temporarily unavailable");
                });
            }else{
                save(owner,commands,"fixture",5);save(owner,commands,"minecraft",marker++);
                if(mode.equals("forced-successor"))rotation(owner).observeOrdinaryCompaction(next->{
                    byte[] raw=Files.readAllBytes(next),bad=alterFrame(raw,firstOffset(raw));parse(bad);Files.write(next,bad,StandardOpenOption.TRUNCATE_EXISTING);changed.set(true);
                });
                else writer(owner).observeRecoverableAppend((phase,attempt,held,offset,frame)->{
                    if(phase!=RescueJournalFile.AppendPhase.PREFIX||offset+frame.length<=LIMIT)return;
                    byte[] raw=read(held,0,Math.toIntExact(offset));int first=firstOffset(raw);
                    int second=first+8+ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).getInt(first);
                    // Same-extent, CRC-valid obsolete minecraft frame, not a
                    // retained latest row. The full previous chain must matter.
                    byte[] bad=alterFrame(raw,second);parse(bad);write(held,0,bad);changed.set(true);
                });
                old=Files.readAllBytes(f.one);
            }
            boolean refused=false;disk=actual(f,KEY);
            for(int n=marker;n<marker+20;n++){
                disk=actual(f,KEY);
                try{save(owner,commands,"minecraft",n);}catch(IOException failure){refused=true;break;}
            }
            check(refused&&changed.get()&&Arrays.equals(disk,actual(f,KEY)),"unsafe compacted source/target published "+mode);
            Path retained=mode.equals("committed-successor")?f.two:f.one;
            check(Files.exists(retained)&&Files.exists(f.two)==!mode.equals("obsolete-source"),"unsafe source retirement occurred "+mode);
            byte[] refusedRaw=Files.readAllBytes(retained);
            try{save(owner,commands,"minecraft",99);throw new AssertionError("failed compaction owner accepted later save");}catch(IOException expected){}
            check(Arrays.equals(refusedRaw,Files.readAllBytes(retained))&&Arrays.equals(disk,actual(f,KEY)),"failed owner changed preserved source/target");
        }finally{try{owner.close();throw new AssertionError("fenced owner closed healthy");}catch(IOException expected){}}
    }
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
}
