package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Physical JDK I/O for one ordinary 19 MB rewrite. The same fixture
 * also runs unchanged against the previous writer. */
public final class RescueOrdinaryRewriteIoTest {
    private static RescueJournalRotation.Entry row(int n)throws Exception{
        var at=new ChunkPos(8+n,20);
        byte[] bytes=new byte[400_000];Arrays.fill(bytes,(byte)n);
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        fields.put("LastUpdate",new LongTag(n+1));fields.put("xPos",new IntTag(at.x()));
        fields.put("zPos",new IntTag(at.z()));fields.put("fixture",new ByteArrayTag(bytes));
        byte[] doc=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
        byte[] packed=ByteBuffer.allocate(doc.length+5).putInt(doc.length+1).put((byte)AnvilCompression.STORED.id()).put(doc).array();
        return new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,n+1,
                "dimensions/minecraft/overworld/region/c."+at.x()+"."+at.z()+".chunk",packed),0,true);
    }
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
    public static void main(String[] args)throws Exception{
        boolean baseline=Arrays.asList(args).contains("baseline"),wall=Arrays.asList(args).contains("wall");
        var root=Files.createTempDirectory("ordinary-rewrite-io");
        try{
            var logs=Files.createDirectory(root.resolve("journal"));var jfr=root.resolve("io.jfr");
            var first=logs.resolve("journal-1.bin");var next=logs.resolve("journal-2.bin");var stage=logs.resolve("journal-2.bin.tmp");
            var head=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"ordinary-rewrite-io","0".repeat(64),1);
            long nanos,cpu=0;
            try(var owner=RescueJournalRotation.open(logs,"journal",64L<<20,()->head)){
                for(int i=0;i<48;i++)check(owner.append(i+1,List.of(row(i))),"actual source append");
                check(Files.size(first)>18L<<20,"actual multi-piece source size");
                if(wall){
                    var threads=java.lang.management.ManagementFactory.getThreadMXBean();
                    long start=System.nanoTime(),before=threads.getCurrentThreadCpuTime();
                    owner.base();cpu=threads.getCurrentThreadCpuTime()-before;nanos=System.nanoTime()-start;
                }else try(var recording=new Recording()){
                    recording.enable("jdk.FileWrite").withThreshold(Duration.ZERO).withoutStackTrace();
                    recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();
                    recording.start();long start=System.nanoTime();owner.base();nanos=System.nanoTime()-start;
                    recording.stop();recording.dump(jfr);
                }
                check(Files.notExists(first)&&Files.notExists(stage)&&Files.isRegularFile(next),"physical rewrite not published");
            }
            int forces=0,writes=0;long written=0;
            if(!wall)for(var event:RecordingFile.readAllEvents(jfr)){
                String eventName=event.getEventType().getName();
                if(!eventName.equals("jdk.FileWrite")&&!eventName.equals("jdk.FileForce"))continue;
                String name=event.getString("path");if(name==null)continue;
                var path=Path.of(name).toAbsolutePath().normalize();
                if(!path.equals(next)&&!path.equals(stage))continue;
                if(eventName.equals("jdk.FileForce")){check(event.getBoolean("metaData"),"data metadata not forced");forces++;}
                else{writes++;written+=event.getLong("bytesWritten");}
            }
            var image=Files.readAllBytes(next);var read=RescueJournalFrames.read(image);
            check(read.problem()==null&&read.torn()==0&&read.batches().size()==3,"actual framed piece count");
            int n=0;
            for(var batch:read.batches())for(var found:batch.records()){
                var expected=row(n++).record();
                check(found.key().equals(expected.key())&&found.tick()==expected.tick()&&Arrays.equals(found.payload(),expected.payload()),
                        "actual retained raw record differs");
            }
            check(n==48,"retained rows missing");
            if(!wall)check(forces==(baseline?4:1)&&writes>0&&written>=image.length,"actual replacement write or force count: "+forces+"/"+writes);
            System.out.println((baseline?"before":"after")+" bytes="+image.length+" sha256="+SavedWorldWritePlan.digest(image)+
                    (wall?" wallMs="+nanos/1e6+" threadCpuMs="+cpu/1e6:
                    " fileWrites="+writes+" fileBytesWritten="+written+" fileForces="+forces+" elapsedMs="+nanos/1e6));
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
