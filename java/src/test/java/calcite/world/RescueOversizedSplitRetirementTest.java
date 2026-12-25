package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** CAL-3267: a killed recovery must keep both journals, including their unreadable latest chunks. */
public final class RescueOversizedSplitRetirementTest {
    private static final String REGION="dimensions/minecraft/overworld/region", FIRST="journal-4.bin", SECOND="journal-5.bin";
    private static final int CUT_EXIT=83;
    private static final ChunkPos A=new ChunkPos(10,10),B=new ChunkPos(11,10),
            C=new ChunkPos(12,10),D=new ChunkPos(13,10),NEIGHBOR=new ChunkPos(1,0);
    private record Fixture(Path world,Path rescue,Map<String,byte[]> originals,byte[] regionBefore,
                           Map<ChunkPos,byte[]> expected,byte[] neighbor) {}

    public static void main(String[] args)throws Exception {
        if(args.length==3){child(Path.of(args[0]),Path.of(args[1]),args[2]);return;}
        Path root=Files.createTempDirectory("rescue-large-split-");
        try{
            for(String cut:List.of("marked","no-moves","first","second","both"))
                exercise(root.resolve(cut),cut);
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueOversizedSplitRetirementTest: five killed processes, both exact journals archived, same three notices, raw slots retained");
    }

    private static String key(ChunkPos p){return REGION+"/c."+p.x()+"."+p.z()+".chunk";}
    private static byte[] terrain(ChunkPos p,long time,int marker)throws IOException {
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "xPos",new IntTag(p.x()),"zPos",new IntTag(p.z()),"LastUpdate",new LongTag(time),
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"fixture",new IntTag(marker)))));
    }
    private static byte[] frame(byte[] bytes) {
        return ByteBuffer.allocate(bytes.length+5).putInt(bytes.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(bytes).array();
    }
    private static byte[] record(ChunkPos p,long time,int mark)throws IOException{
        return frame(AnvilCompression.DEFLATE.compress(terrain(p,time,mark)));
    }
    private static byte[] large(ChunkPos p)throws IOException{
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            out.writeByte(10);out.writeUTF("");
            out.writeByte(3);out.writeUTF("DataVersion");out.writeInt(MinecraftProtocol.DATA_VERSION);
            out.writeByte(3);out.writeUTF("xPos");out.writeInt(p.x());
            out.writeByte(3);out.writeUTF("zPos");out.writeInt(p.z());
            out.writeByte(4);out.writeUTF("LastUpdate");out.writeLong(30);
            out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(33_600_000);
            var block=new byte[8192];
            for(int left=33_600_000;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));
            out.writeByte(0);
        }finally{deflater.end();}
        return frame(bytes.toByteArray());
    }
    private static RescueJournalFrames.Record row(ChunkPos p,long tick,byte[] bytes){
        return new RescueJournalFrames.Record(1,tick,key(p),bytes);
    }

    private static Fixture fixture(Path root)throws Exception {
        Path world=Files.createDirectories(root.resolve("world")),rescue=Files.createDirectory(root.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        Path folder=world.resolve(REGION);byte[] sibling,keep;
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            region.write(A,terrain(A,50,1),AnvilCompression.DEFLATE,1234);
            region.write(B,terrain(B,10,1),AnvilCompression.DEFLATE,1234);
            region.write(D,terrain(D,70,1),AnvilCompression.DEFLATE,1234);
            region.force();
            sibling=region.readJournalRecord(NEIGHBOR).orElseThrow();
            keep=region.readJournalRecord(A).orElseThrow();
            check(region.readJournalRecord(C).isEmpty(),"omitted-only already present");
        }
        byte[] aOld=record(A,20,2),bOld=record(B,20,2),ordinary=record(D,31,3);
        String sha=SavedWorldWritePlan.digest(Files.readAllBytes(world.resolve("level.dat")));
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"split-large",sha,0);
        try(var j=RescueJournalFile.create(rescue.resolve(FIRST),header)){
            j.append(20,List.of(row(A,20,aOld),row(B,20,bOld),row(C,20,large(C))));
        }
        try(var j=RescueJournalFile.create(rescue.resolve(SECOND),header)){
            j.append(30,List.of(row(A,30,large(A)),row(B,30,large(B))));
            j.append(31,List.of(row(D,31,ordinary)));
        }
        return new Fixture(world,rescue,Map.of(FIRST,Files.readAllBytes(rescue.resolve(FIRST)),
                SECOND,Files.readAllBytes(rescue.resolve(SECOND))),
                Files.readAllBytes(folder.resolve(A.regionFilename())),Map.of(A,keep,B,bOld,D,ordinary),sibling);
    }

    private static void child(Path world,Path rescue,String cut)throws Exception {
        var journals=new LinkedHashMap<String,byte[]>();
        for(String name:List.of(FIRST,SECOND))journals.put(name,Files.readAllBytes(rescue.resolve(name)));
        try(var lock=FileChannel.open(world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=lock.lock()){
            Path active=NativeRecoveryAttempt.mark(world,rescue,"world",lease,journals);
            check(active!=null,"marker not published");
            if(!cut.equals("marked")){
                // Use the same durable before-image helper as NativeRecoveryAttempt.finish.
                var keep=NativeRecoveryAttempt.class.getDeclaredMethod("keep",Path.class,Path.class,Path.class);
                keep.setAccessible(true);
                var report=StockRescueReplay.applyOwnedReport(world,lease,"world",journals,57,target->{
                    try{keep.invoke(null,world,active.resolve("replaced"),target);}
                    catch(InvocationTargetException failure){
                        if(failure.getCause() instanceof IOException e)throw e;
                        throw new AssertionError(failure.getCause());
                    }catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
                });
                check(report.applied().records()==2&&report.oversized().size()==3,"unexpected replay");
                // Put actual bytes in the exact on-disk state of the corresponding archive cut.
                // This is a controlled phase fixture, not injection into Files.move.
                if(cut.equals("first")||cut.equals("both"))move(rescue,active,FIRST);
                if(cut.equals("second")||cut.equals("both"))move(rescue,active,SECOND);
            }
            Runtime.getRuntime().halt(CUT_EXIT);
        }
        throw new AssertionError("cut not reached");
    }
    private static void move(Path root,Path active,String name)throws IOException{
        Files.move(root.resolve(name),active.resolve(name),StandardCopyOption.ATOMIC_MOVE);
        RescueFilesystem.syncDirectory(active);RescueFilesystem.syncDirectory(root);
    }

    private static void exercise(Path root,String cut)throws Exception{
        var f=fixture(root);var folder=f.world.resolve(REGION);var region=folder.resolve(A.regionFilename());
        String executable=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(executable,"-Xmx512m","-ea","-cp",System.getProperty("java.class.path"),
                RescueOversizedSplitRetirementTest.class.getName(),f.world.toString(),f.rescue.toString(),cut)
                .inheritIO().start();
        if(!child.waitFor(45,TimeUnit.SECONDS)){child.destroyForcibly();throw new AssertionError("child hung: "+cut);}
        check(child.exitValue()==CUT_EXIT,"wrong child exit: "+child.exitValue());
        Path active;
        try(var dirs=Files.newDirectoryStream(f.rescue,"recovering-*")){
            var it=dirs.iterator();check(it.hasNext(),"lost active marker");active=it.next();check(!it.hasNext(),"duplicate attempt");
        }
        byte[] mark=Files.readAllBytes(active.resolve("attempt.bin"));
        for(var name:List.of(FIRST,SECOND)){
            boolean inAttempt=cut.equals("both")||cut.equals("first")&&name.equals(FIRST)||cut.equals("second")&&name.equals(SECOND);
            Path from=(inAttempt?active:f.rescue).resolve(name);
            check(Arrays.equals(f.originals.get(name),Files.readAllBytes(from)),"cut lost original "+name);
            check(Files.notExists((inAttempt?f.rescue:active).resolve(name)),"cut duplicated "+name);
        }
        byte[] atCut=Files.readAllBytes(region);
        if(cut.equals("marked"))check(Arrays.equals(f.regionBefore,atCut),"premature region write");
        else verify(f);
        if(cut.equals("first")||cut.equals("second")){
            // A changed journal at either physical location must refuse before any further mutation.
            Path tampered=active.resolve(cut.equals("first")?FIRST:SECOND);
            var good=Files.readAllBytes(tampered);var bad=good.clone();bad[bad.length-1]^=1;
            Files.write(tampered,bad);
            try(var ignored=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){
                throw new AssertionError("changed split log accepted");
            }catch(IOException expected){
                check(expected.getMessage().contains("attempt journal changed"),"wrong refusal "+expected);
            }
            check(Arrays.equals(bad,Files.readAllBytes(tampered)),"changed split log removed");
            check(Arrays.equals(mark,Files.readAllBytes(active.resolve("attempt.bin"))),"marker changed on refusal");
            check(Arrays.equals(atCut,Files.readAllBytes(region)),"save changed on refusal");
            Files.write(tampered,good);
        }
        var stderr=System.err;var text=new ByteArrayOutputStream();
        try(var capture=new PrintStream(text,true)){
            System.setErr(capture);
            try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
        }finally{System.setErr(stderr);}
        String notices=text.toString(java.nio.charset.StandardCharsets.UTF_8);
        for(var disposition:List.of(new StockRescueReplay.LargeTerrain(key(A),false),
                new StockRescueReplay.LargeTerrain(key(B),true),new StockRescueReplay.LargeTerrain(key(C),false))){
            String wanted=disposition.notice();
            check(notices.contains(wanted)&&notices.indexOf(wanted)==notices.lastIndexOf(wanted),"wrong notices: "+notices);
        }
        verify(f);
        if(!cut.equals("marked"))check(Arrays.equals(atCut,Files.readAllBytes(region)),"resume rewrote already completed region");
        check(Files.notExists(active),"attempt not archived");
        Path archive;
        try(var dirs=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=dirs.iterator();check(it.hasNext(),"lost oversized archive");archive=it.next();check(!it.hasNext(),"duplicate archive");
        }
        for(var name:List.of(FIRST,SECOND)){
            check(Files.notExists(f.rescue.resolve(name)),"journal left active");
            check(Arrays.equals(f.originals.get(name),Files.readAllBytes(archive.resolve(name))),"archive lost exact "+name);
        }
        check(Arrays.equals(mark,Files.readAllBytes(archive.resolve("attempt.bin"))),"archived marker differs");
        check(Arrays.equals(f.regionBefore,Files.readAllBytes(archive.resolve("replaced").resolve(REGION).resolve(region.getFileName()))),"before-image lost");
        var done=Files.readAllBytes(region);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
        check(Arrays.equals(done,Files.readAllBytes(region)),"reopen changed save");
        for(var name:List.of(FIRST,SECOND))
            check(Arrays.equals(f.originals.get(name),Files.readAllBytes(archive.resolve(name))),"reopen discarded archive");
    }
    private static void verify(Fixture f)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            for(var e:f.expected.entrySet())
                check(Arrays.equals(e.getValue(),region.readJournalRecord(e.getKey()).orElse(null)),"wrong raw terrain "+e.getKey());
            check(region.timestamp(A)==1234,"newer saved timestamp lost");
            check(region.readJournalRecord(C).isEmpty(),"oversized-only became a new slot");
            check(Arrays.equals(f.neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow()),"unrelated sibling changed");
        }
    }
    private static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
}
