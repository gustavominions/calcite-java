package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32C;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3206 ordinary rewrite: exact old framing, bounded I/O, and prepublication failure. */
public final class RescueStreamingRewriteTest {
    private static final String REGION="dimensions/minecraft/overworld/region";
    private static final String FIRST="journal-1.bin",SECOND="journal-2.bin",THIRD="journal-3.bin";
    private static final int HEAP_RECORDS=48;

    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("heap")){heap(Path.of(args[1]));return;}
        if(args.length==2&&(args[0].equals("stage-crash")||args[0].equals("link-crash"))){
            crashStage(Path.of(args[1]),args[0].equals("link-crash"));return;
        }
        Path root=Files.createTempDirectory("rescue-streaming-");
        try {
            exact(root.resolve("exact"));
            for(int piece:new int[]{1,90,700,5000})pieceOrder(root.resolve("piece-"+piece),piece);
            stageRefusal(root.resolve("stage-refusal"),false);
            stageRefusal(root.resolve("stage-changed-source"),true);
            foreignNext(root.resolve("foreign-next"));
            crashCold(root.resolve("stage-crash"),false);crashCold(root.resolve("link-crash"),true);
            invalid(root.resolve("changed-retained"),"changed-retained");
            invalid(root.resolve("invalid-count"),"invalid-count");
            invalid(root.resolve("dropped-corruption"),"dropped-corruption");
            copyChange(root.resolve("changed-copy"));
            changedPath(root.resolve("missing-active"),false);
            changedPath(root.resolve("replaced-active"),true);
            constrained(root.resolve("heap"));
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueStreamingRewriteTest: exact output/CRC/order, corrupted input and copy refusal, >40MiB rewrite under 32MiB Java heap");
    }

    private static RescueJournalFrames.Header header(int version){
        return new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"streaming-"+version,"",version);
    }
    private static RescueJournalFrames.Record row(String key,long tick,int bytes,int value){
        var payload=new byte[bytes];Arrays.fill(payload,(byte)value);
        return new RescueJournalFrames.Record(1,tick,key,payload);
    }
    private static RescueJournalRotation.Entry entry(RescueJournalFrames.Record row,long generation){
        return new RescueJournalRotation.Entry(row,generation,true);
    }
    private static String key(int n){return REGION+"/c."+n+".10.chunk";}

    /** Compare the whole rewritten file to the former materialized frame encoder, not just decoded rows. */
    private static void exact(Path root)throws Exception{
        Files.createDirectories(root);
        var generation=new AtomicInteger(0);
        var a=row(key(0),3,5*1024*1024,11);
        var b=row(key(1),4,5*1024*1024,22);
        var big=row(key(2),5,9*1024*1024,33); // singleton larger than piece cap
        var replaced=row(key(0),6,140_001,44);
        var empty=row(REGION+"/c.3.10.chunk",7,0,0);
        var dropped=row("data/minecraft/fixture.dat",8,19,5);
        var small=row(key(4),-1,17,55); // unsigned max tick
        try(var owner=RescueJournalRotation.open(root,"journal",128L<<20,()->header(generation.get()))){
            check(owner.append(4,List.of(entry(a,0),entry(b,0))),"initial write");
            check(owner.append(5,List.of(entry(big,2))),"oversized singleton write");
            check(owner.append(8,List.of(entry(replaced,3),entry(empty,1),entry(dropped,0))),"updated rows");
            check(owner.append(-1,List.of(entry(small,3))),"unsigned tick");
            generation.incrementAndGet();
            owner.base();
            var wanted=List.of(b,big,replaced,empty,small);
            byte[] image=Files.readAllBytes(root.resolve(SECOND));
            check(Arrays.equals(reference(header(1),-1,wanted),image),"streamed whole file bytes differ");
            check(Arrays.equals(image,owner.checkpointImage(128L<<20).get(SECOND)),"streamed extent differs");
            generation.incrementAndGet();
            owner.prune(2);
            var remaining=List.of(big,replaced,small);
            byte[] next=Files.readAllBytes(root.resolve(THIRD));
            check(Arrays.equals(reference(header(2),-1,remaining),next),"prune changed exact framing/order");
            check(Files.notExists(root.resolve(FIRST))&&Files.notExists(root.resolve(SECOND)),"old logs remain after complete publish");
            var later=row(key(5),9,30,99);
            int sequence=RescueJournalFrames.read(next).batches().size()+1;
            check(owner.append(9,List.of(entry(later,4))),"append after streaming");
            byte[] appended=Files.readAllBytes(root.resolve(THIRD));
            var expected=new ByteArrayOutputStream();expected.write(next);expected.write(RescueJournalWriter.frame(sequence,9,List.of(later)));
            check(Arrays.equals(expected.toByteArray(),appended),"append after positional checksum patch changed sequence or offset");
        }
    }

    private static byte[] reference(RescueJournalFrames.Header header,long tick,List<RescueJournalFrames.Record> rows)throws IOException{
        var result=new ByteArrayOutputStream();result.write(RescueJournalWriter.start(header));
        long seq=1;
        for(var batch:RescueJournalWriter.rewriteBatches(rows))result.write(RescueJournalWriter.frame(seq++,tick,batch));
        return result.toByteArray();
    }

    /** Native CAL-3206 copy_last: last physical record order, framed piece
     * bound (or one oversized record), and max retained record tick. */
    private static void pieceOrder(Path root,int piece)throws Exception{
        Files.createDirectories(root);var h=header(0);
        var a=row(key(0),3,18,1);var b=row(key(1),4,70,2);
        var a2=row(key(0),6,200,3);var c=row(key(2),5,0,4);
        var b2=row(key(1),8,1000,5);var dropped=row("data/minecraft/fixture.dat",999,12,6);
        var wanted=List.of(a2,c,b2);var bytes=new ByteArrayOutputStream();bytes.write(RescueJournalWriter.start(h));
        var batch=new java.util.ArrayList<RescueJournalFrames.Record>();long seq=1;int used=28;
        for(var row:wanted){
            int add=RescueJournalWriter.frameBytes(List.of(row))-28;
            if(!batch.isEmpty()&&used+add>piece){bytes.write(RescueJournalWriter.frame(seq++,8,batch));batch.clear();used=28;}
            used+=add;batch.add(row);
        }
        if(!batch.isEmpty())bytes.write(RescueJournalWriter.frame(seq,8,batch));
        byte[] exact=bytes.toByteArray();
        try(var owner=RescueJournalRotation.open(root,"journal",32L<<20,()->h,piece)){
            owner.append(100,List.of(entry(a,0),entry(b,0)));
            owner.append(101,List.of(entry(a2,0),entry(c,0)));
            owner.append(102,List.of(entry(b2,0),entry(dropped,0)));
            byte[] original=Files.readAllBytes(root.resolve(FIRST));var staged=new java.util.concurrent.atomic.AtomicBoolean();
            owner.observeOrdinaryRewriteStage((stage,next)->{
                check(stage.getFileName().toString().equals(SECOND+".tmp")&&next.equals(root.resolve(SECOND))&&
                        Files.notExists(next)&&Arrays.equals(original,Files.readAllBytes(root.resolve(FIRST)))&&
                        Arrays.equals(exact,Files.readAllBytes(stage)),"actual staged native piece bytes or source changed");
                staged.set(true);
            });
            owner.base();
            check(staged.get()&&Arrays.equals(exact,Files.readAllBytes(root.resolve(SECOND)))&&Files.notExists(root.resolve(FIRST))&&
                    Files.notExists(root.resolve(SECOND+".tmp")),"native physical order/final publication differs at piece "+piece);
        }
    }

    private static void stageRefusal(Path root,boolean corruptSource)throws Exception{
        Files.createDirectories(root);var h=header(0);Path first=root.resolve(FIRST),next=root.resolve(SECOND);
        try(var owner=RescueJournalRotation.open(root,"journal",32L<<20,()->h)){
            owner.append(1,List.of(entry(row(key(0),1,140_000,1),0)));
            owner.append(2,List.of(entry(row(key(0),2,140_000,2),0)));
            byte[] original=Files.readAllBytes(first);
            var observed=new java.util.concurrent.atomic.AtomicBoolean();
            owner.observeOrdinaryRewriteStage((stage,target)->{
                check(target.equals(next)&&Files.notExists(next)&&Files.exists(first)&&
                        RescueJournalFrames.read(Files.readAllBytes(stage)).problem()==null,"incomplete stage exposed");
                observed.set(true);
                if(!corruptSource)throw new IOException("injected staged write publication refusal");
                // A CRC-valid same-length historical mutation after source
                // indexing must stop publication before the old name is lost.
                var altered=original.clone();int at=RescueJournalWriter.start(h).length;
                int len=ByteBuffer.wrap(altered).order(ByteOrder.LITTLE_ENDIAN).getInt(at);
                altered[at+8+len-1]^=1;
                var crc=new CRC32C();crc.update(altered,at+8,len);
                ByteBuffer.wrap(altered).order(ByteOrder.LITTLE_ENDIAN).putInt(at+4,(int)crc.getValue());
                Files.write(first,altered);
            });
            refuses(owner::base);
            check(observed.get()&&Files.exists(first)&&Files.notExists(next)&&Files.notExists(root.resolve(SECOND+".tmp")),
                    "refused staged rewrite exposed a final file or removed source");
            if(!corruptSource)check(Arrays.equals(original,Files.readAllBytes(first)),"refused stage changed original");
            refuses(()->owner.append(3,List.of(entry(row(key(0),3,8,3),0))));
        }
    }

    private static void foreignNext(Path root)throws Exception{
        Files.createDirectories(root);var h=header(0);var first=root.resolve(FIRST);var next=root.resolve(SECOND);
        byte[] foreign={13,21,33};
        try(var owner=RescueJournalRotation.open(root,"journal",32L<<20,()->h)){
            owner.append(1,List.of(entry(row(key(0),1,140_000,1),0)));
            byte[] original=Files.readAllBytes(first);
            owner.observeOrdinaryRewriteStage((stage,target)->Files.write(target,foreign,StandardOpenOption.CREATE_NEW));
            refuses(owner::base);
            check(Arrays.equals(foreign,Files.readAllBytes(next))&&Arrays.equals(original,Files.readAllBytes(first))&&
                    Files.notExists(root.resolve(SECOND+".tmp")),"ordinary atomic publication replaced foreign final name");
        }
    }

    private static final String COMMAND="data/fixture/command_storage.dat";
    private static void crashStage(Path root,boolean linked)throws Exception{
        var world=root.resolve("world");var logs=root.resolve("journal");Path one=logs.resolve(FIRST);
        var owner=SavedWorldStart.openWithRescueJournal(world,logs,"world",1200);
        var field=SavedWorldStart.class.getDeclaredField("rescue");field.setAccessible(true);
        var rotation=StockWorldRescue.class.getDeclaredField("rotation");rotation.setAccessible(true);
        var actual=(RescueJournalRotation)rotation.get(field.get(owner));
        if(linked)actual.observeOrdinaryRewriteLink((stage,next)->{
            check(Files.exists(one)&&Files.exists(stage)&&Files.exists(next)&&Files.isSameFile(stage,next),
                    "actual atomic linked crash cut");
            var read=RescueJournalFrames.read(Files.readAllBytes(next));
            check(read.problem()==null&&read.torn()==0,"actual linked file incomplete");
            Runtime.getRuntime().halt(74);
        });
        else actual.observeOrdinaryRewriteStage((stage,next)->{
            check(Files.exists(one)&&Files.exists(stage)&&Files.notExists(next),"actual crash staging cut");
            var read=RescueJournalFrames.read(Files.readAllBytes(stage));
            check(read.problem()==null&&read.torn()==0,"actual crash stage incomplete");
            Runtime.getRuntime().halt(73);
        });
        var commands=owner.stockCommandStorage(world);
        for(int i=0;i<32;i++){
            owner.rescueTick(i+1);
            commands.write("fixture","counter",new CompoundTag(Map.of("value",new IntTag(i))));
        }
        throw new AssertionError("physical stage crash cut not reached");
    }

    private static void crashCold(Path root,boolean linked)throws Exception{
        var world=Files.createDirectories(root.resolve("world"));var logs=Files.createDirectories(root.resolve("journal"));
        SavedWorldStartTest.setUp(world);
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(java,"-Xmx64m","-ea","-cp",System.getProperty("java.class.path"),
                RescueStreamingRewriteTest.class.getName(),linked?"link-crash":"stage-crash",root.toString()).inheritIO().start();
        if(!child.waitFor(60,TimeUnit.SECONDS)){child.destroyForcibly();throw new AssertionError("stage crash child hung");}
        check(child.exitValue()==(linked?74:73)&&Files.exists(logs.resolve(FIRST))&&Files.exists(logs.resolve(SECOND+".tmp"))&&
                (linked?Files.isSameFile(logs.resolve(SECOND),logs.resolve(SECOND+".tmp")):Files.notExists(logs.resolve(SECOND))),
                "actual crash publication cut retained no exact source");
        var parsed=RescueJournalFrames.read(Files.readAllBytes(logs.resolve(FIRST)));
        byte[] expected=null;
        for(var batch:parsed.batches())for(var row:batch.records())if(row.key().equals(COMMAND))expected=row.payload();
        check(expected!=null,"actual prior journal lacks command receipt");
        try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
            check(Arrays.equals(expected,Files.readAllBytes(world.resolve(COMMAND))),"cold staged crash did not recover actual newest old journal command bytes");
        }
        System.out.println("actual JVM halted "+(linked?"after atomic link before stage unlink and directory fence":"after staged force before final name")+
                "; exact old journal cold command recovery");
    }

    private static void invalid(Path root,String fault)throws Exception{
        Files.createDirectories(root);
        var spatial=row(key(0),4,80_001,1);
        var dropped=row("data/minecraft/fixture.dat",4,1_001,2);
        var head=header(0);
        try(var owner=RescueJournalRotation.open(root,"journal",32L<<20,()->head)){
            owner.append(4,List.of(entry(spatial,0),entry(dropped,0)));
            Path active=root.resolve(FIRST);
            byte[] original=Files.readAllBytes(active);byte[] image;
            if(fault.equals("changed-retained")){
                byte[] other=RescueJournalWriter.frame(1,4,List.of(row(key(0),4,80_001,99),dropped));
                var out=new ByteArrayOutputStream();out.write(RescueJournalWriter.start(head));out.write(other);
                image=out.toByteArray();
            }else{
                image=original.clone();
                if(fault.equals("dropped-corruption"))image[image.length-1]^=1;
                else {
                    int frameAt=RescueJournalWriter.start(head).length;
                    var contents=ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN);
                    contents.putInt(frameAt+24,3); // two real records, three declared
                    var crc=new CRC32C();crc.update(image,frameAt+8,image.length-frameAt-8);
                    contents.putInt(frameAt+4,(int)crc.getValue());
                }
            }
            Files.write(active,image);
            refuses(owner::base);
            check(Arrays.equals(image,Files.readAllBytes(active)),"failing preflight removed/changed old journal");
            check(Files.notExists(root.resolve(SECOND)),"invalid source published a replacement");
            refuses(()->owner.append(5,List.of(entry(spatial,0))));
        }
    }

    private static void copyChange(Path root)throws Exception{
        Files.createDirectories(root);
        Path old=root.resolve(FIRST),next=root.resolve(SECOND);
        var h=header(0);var value=row(key(0),1,140_001,42);
        try(var writer=RescueJournalFile.create(old,h)){writer.append(1,List.of(value));}
        byte[] original=Files.readAllBytes(old);var sum=new CRC32C();sum.update(value.payload());
        var attrs=Files.readAttributes(old,BasicFileAttributes.class,NOFOLLOW_LINKS);
        try(var source=RescueJournalRetained.open(old,original.length,attrs.fileKey(),
                    RescueJournalWriter.start(h),Map.of(value.key(),new RescueJournalRetained.Expected(1,value.payloadLength(),sum.getValue())));
            var output=RescueJournalFile.create(next,h)){
            // Existing source, same extent, one changed retained byte after indexing.
            try(var change=FileChannel.open(old,StandardOpenOption.WRITE)){
                var replacement=ByteBuffer.wrap(new byte[]{99});
                check(change.write(replacement,original.length-1)==1,"fixture mutation failed");
                change.force(true);
            }
            refuses(()->output.appendRetained(source.tick(),source,source.pieces().getFirst()));
            refuses(()->output.append(2,List.of(value))); // uncertain replacement is fenced
            check(Files.isRegularFile(old),"source disappeared after changed copy");
        }
        byte[] unfinished=Files.readAllBytes(next);
        var cut=RescueJournalFrames.read(unfinished);
        check(ByteBuffer.wrap(unfinished).order(ByteOrder.LITTLE_ENDIAN).getInt(RescueJournalWriter.start(h).length)==0,
                "unverified source published a frame length");
        check(cut.header()!=null&&cut.batches().isEmpty()&&cut.torn()>0,"uncertain copied frame appeared valid");
        Files.write(old,original);
        check(Arrays.equals(original,Files.readAllBytes(old)),"fixture source restore");
    }

    private static void changedPath(Path root,boolean replace)throws Exception{
        Files.createDirectories(root);
        // An open-file rename is intentionally a POSIX-only fault fixture.
        if(!Files.getFileStore(root).supportsFileAttributeView("unix"))return;
        var value=row(key(0),4,80_001,3);
        try(var owner=RescueJournalRotation.open(root,"journal",32L<<20,()->header(0))){
            owner.append(4,List.of(entry(value,0)));
            Path active=root.resolve(FIRST),kept=root.resolve("prior-journal");
            byte[] original=Files.readAllBytes(active);
            var before=Files.readAttributes(active,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(replace&&before.fileKey()==null)return;
            Files.move(active,kept);
            if(replace)Files.write(active,original,StandardOpenOption.CREATE_NEW);
            refuses(owner::base);
            check(Arrays.equals(original,Files.readAllBytes(kept)),"old source was lost after path changed");
            check(Files.notExists(root.resolve(SECOND)),"changed source published a replacement");
            if(replace)check(Arrays.equals(original,Files.readAllBytes(active)),"new unrelated source changed");
            refuses(()->owner.append(5,List.of(entry(value,0))));
        }
    }

    private static ChunkPos heapPos(int index){return new ChunkPos(8+index,20);}
    private static RescueJournalFrames.Record heapRow(int index)throws IOException{
        var at=heapPos(index);var payload=new byte[900_000];Arrays.fill(payload,(byte)index);
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        fields.put("LastUpdate",new LongTag(index+10));
        fields.put("xPos",new IntTag(at.x()));fields.put("zPos",new IntTag(at.z()));
        fields.put("fixture",new ByteArrayTag(payload));
        var doc=NbtCodec.writeNamed(new Named("",new CompoundTag(fields)));
        byte[] framed=ByteBuffer.allocate(doc.length+5).putInt(doc.length+1)
                .put((byte)AnvilCompression.STORED.id()).put(doc).array();
        return new RescueJournalFrames.Record(1,index+10,REGION+"/c."+at.x()+"."+at.z()+".chunk",framed);
    }
    private static void heap(Path root)throws Exception{
        Path world=Files.createDirectories(root.resolve("world")),rescue=Files.createDirectory(root.resolve("journal"));
        SavedWorldStartTest.setUp(world);
        var h=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"bounded-heap",
                SavedWorldWritePlan.digest(Files.readAllBytes(world.resolve("level.dat"))),0);
        try(var owner=RescueJournalRotation.open(rescue,"journal",128L<<20,()->h)){
            for(int i=0;i<HEAP_RECORDS;i++)check(owner.append(i+10,List.of(entry(heapRow(i),0))),"heap fixture append");
            long old=Files.size(rescue.resolve(FIRST));
            check(old>40L<<20,"heap fixture too small");
            System.out.println("before rewrite: "+old+" bytes, heap "+Runtime.getRuntime().maxMemory());
            owner.base();
            check(Files.notExists(rescue.resolve(FIRST))&&Files.size(rescue.resolve(SECOND))>40L<<20,"heap rewrite not published");
            System.out.println("after rewrite: "+Files.size(rescue.resolve(SECOND))+" bytes");
        }
    }
    private static void constrained(Path root)throws Exception{
        String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(java,"-Xmx32m","-ea","-cp",System.getProperty("java.class.path"),
                RescueStreamingRewriteTest.class.getName(),"heap",root.toString()).inheritIO().start();
        if(!child.waitFor(90,TimeUnit.SECONDS)){child.destroyForcibly();throw new AssertionError("heap fixture hung");}
        check(child.exitValue()==0,"bounded-heap rewrite child failed: "+child.exitValue());
        byte[] image=Files.readAllBytes(root.resolve("journal").resolve(SECOND));
        var read=RescueJournalFrames.read(image);
        check(read.header()!=null&&read.problem()==null&&read.torn()==0,"bounded-heap output invalid");
        int n=0;
        for(var batch:read.batches()){
            check(RescueJournalWriter.frameBytes(batch.records())<=RescueJournalWriter.REWRITE_PIECE,"oversized heap frame");
            for(var actual:batch.records()){
                var wanted=heapRow(n++);
                check(actual.key().equals(wanted.key())&&actual.tick()==wanted.tick()
                        &&Arrays.equals(actual.payload(),wanted.payload()),"bounded-heap row differs");
            }
        }
        check(n==HEAP_RECORDS,"bounded-heap records missing");
    }

    @FunctionalInterface private interface Action{void run()throws Exception;}
    private static void refuses(Action action)throws Exception{
        try{action.run();}catch(IOException expected){return;}throw new AssertionError("expected compaction refusal");
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
