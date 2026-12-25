package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

public final class RescueOversizedTerrainTest {
    private static final String REGION="dimensions/minecraft/overworld/region",LOG="journal-9.bin";
    private record Fixture(Path world,Path rescue,byte[] journal,Map<ChunkPos,byte[]> expected,
                           Map<ChunkPos,byte[]> original,byte[] before,byte[] neighbor) {}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("rescue-oversized-terrain-");
        try{
            run(root.resolve("normal"),false,false);
            if(args.length==0){
                run(root.resolve("cut"),false,true);
                run(root.resolve("only-kept"),true,false);
                invalid(root.resolve("invalid"));
                uncertainSaved(root.resolve("uncertain-saved"));
                omittedOnly(root.resolve("omitted-only"),false);
                omittedOnly(root.resolve("pinned-omitted-only"),true);
            }
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueOversizedTerrainTest: newer/tie/older/absent/untimed/damaged, ordinary newest, marked archive and refusal");
    }
    private static ChunkPos pos(int n){return new ChunkPos(10+n,10);}
    private static String key(ChunkPos at){return REGION+"/c."+at.x()+"."+at.z()+".chunk";}
    private static byte[] raw(ChunkPos at,long time,int mark)throws IOException{
        var m=new LinkedHashMap<String,Tag>();
        m.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        m.put("xPos",new IntTag(at.x()));m.put("zPos",new IntTag(at.z()));
        if(time!=-1)m.put("LastUpdate",new LongTag(time));
        m.put("testMarker",new IntTag(mark));
        return NbtCodec.writeNamed(new Named("",new CompoundTag(m)));
    }
    private static byte[] frame(byte[] packed){
        return ByteBuffer.allocate(packed.length+5).putInt(packed.length+1)
                .put((byte)AnvilCompression.DEFLATE.id()).put(packed).array();
    }
    private static byte[] record(ChunkPos at,long time,int mark)throws IOException{
        return frame(AnvilCompression.DEFLATE.compress(raw(at,time,mark)));
    }
    /** A normal NBT byte array in a large recorded terrain snapshot, generated in bounded blocks. */
    private static byte[] oversized(ChunkPos at)throws IOException{return padded(at,33_600_000);}
    private static byte[] padded(ChunkPos at,int size)throws IOException {
        var bytes=new ByteArrayOutputStream();var deflater=new Deflater(Deflater.BEST_SPEED);
        try(var out=new DataOutputStream(new DeflaterOutputStream(bytes,deflater))){
            out.writeByte(10);out.writeUTF("");
            out.writeByte(3);out.writeUTF("DataVersion");out.writeInt(MinecraftProtocol.DATA_VERSION);
            out.writeByte(3);out.writeUTF("xPos");out.writeInt(at.x());
            out.writeByte(3);out.writeUTF("zPos");out.writeInt(at.z());
            out.writeByte(4);out.writeUTF("LastUpdate");out.writeLong(90);
            out.writeByte(7);out.writeUTF("fixturePad");out.writeInt(size);
            var block=new byte[8192];
            for(int left=size;left>0;left-=Math.min(left,block.length))out.write(block,0,Math.min(left,block.length));
            out.writeByte(0);
        }finally{deflater.end();}
        return frame(bytes.toByteArray());
    }
    private static RescueJournalFrames.Record row(ChunkPos at,long tick,byte[] value){
        return new RescueJournalFrames.Record(1,tick,key(at),value);
    }
    private static Fixture fixture(Path parent,boolean onlyKept)throws Exception {
        Path world=Files.createDirectories(parent.resolve("world")),rescue=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);Files.createFile(world.resolve("session.lock"));
        var region=world.resolve(REGION);Path file=region.resolve("r.0.0.mca");
        var original=new LinkedHashMap<ChunkPos,byte[]>();var expected=new LinkedHashMap<ChunkPos,byte[]>();
        var old=new ArrayList<RescueJournalFrames.Record>();var newer=new ArrayList<RescueJournalFrames.Record>();
        var latest=new ArrayList<RescueJournalFrames.Record>();
        // Current times for newer, older, absent, untimed, equal, ordinary-newest, no-fallback, corrupt, superseded.
        long[] times={50,10,-2,-1,20,100,50,10,100};
        int n=onlyKept?1:times.length;
        byte[] neighbor;
        try(var f=AnvilRegionFile.open(region,0,0,true)){
            neighbor=f.readJournalRecord(new ChunkPos(1,0)).orElseThrow();
            for(int i=0;i<n;i++){
                var at=pos(i);
                if(i==7)f.writePreflightCompressed(at,new byte[]{0x7f,0x6f,0x01},AnvilCompression.DEFLATE,1234);
                else if(times[i]!=-2)f.write(at,raw(at,times[i],1),AnvilCompression.DEFLATE,1234);
                var before=f.readJournalRecord(at).orElse(null);
                if(before!=null)original.put(at,before);
                byte[] older=record(at,20,2);
                if(i!=6)old.add(row(at,20,older));
                newer.add(row(at,30,oversized(at)));
                if(i==5||i==8)latest.add(row(at,i==5?31:30,record(at,25,3)));
                expected.put(at,switch(i){
                    case 0,6 -> before;
                    case 5,8 -> record(at,25,3);
                    default -> older;
                });
            }
            f.force();
        }
        byte[] regionBefore=Files.readAllBytes(file);
        byte[] level=Files.readAllBytes(world.resolve("level.dat"));
        var h=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"oversized-fixture",
                SavedWorldWritePlan.digest(level),0);
        try(var j=RescueJournalFile.create(rescue.resolve(LOG),h)){
            j.append(20,old);j.append(30,newer);
            if(!latest.isEmpty())j.append(31,latest);
        }
        return new Fixture(world,rescue,Files.readAllBytes(rescue.resolve(LOG)),Map.copyOf(expected),
                Map.copyOf(original),regionBefore,neighbor);
    }

    private static void run(Path parent,boolean onlyKept,boolean cut)throws Exception{
        var f=fixture(parent,onlyKept);Path path=f.world.resolve(REGION).resolve("r.0.0.mca");
        var logs=Map.of(LOG,f.journal);
        var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
        int wanted=onlyKept?0:7;
        check(preview.files()==0&&preview.records()==wanted,"wrong planned writes: "+preview);
        check(preview.oversized().size()==(onlyKept?1:7),"oversized status set");
        check(preview.oversized().stream().filter(StockRescueReplay.LargeTerrain::restoredOlder).count()
                ==(onlyKept?0:5),"wrong older fallback dispositions "+preview.oversized());
        check(Arrays.equals(f.before,Files.readAllBytes(path)),"preview writes");
        try(var lock=FileChannel.open(f.world.resolve("session.lock"),StandardOpenOption.WRITE);var lease=lock.lock()){
            check(!StockRescueReplay.durableCheckpoint(f.world,lease,"world",logs),"oversized journal eligible for deletion");
            refuses(()->StockRescueReplay.applyOwned(f.world,lease,"world",logs,57));
            check(Arrays.equals(f.before,Files.readAllBytes(path)),"unmarked owned replay writes");
            if(cut){
                Path mark=NativeRecoveryAttempt.mark(f.world,f.rescue,"world",lease,logs);
                check(mark!=null,"missing recovery mark");
                // Replay under the real marked mode, preserving its exact before-images, then stop
                // immediately before the mark/log archive transition.
                var report=StockRescueReplay.applyOwnedReport(f.world,lease,"world",logs,57,target->{
                    if(!Files.isRegularFile(target))return;
                    Path dest=mark.resolve("replaced").resolve(f.world.relativize(target));
                    Files.createDirectories(dest.getParent());
                    if(Files.notExists(dest))Files.copy(target,dest);
                });
                check(report.applied().records()==wanted,"cut application count");
                check(report.oversized().equals(preview.oversized()),"cut dispositions");
                check(Files.exists(mark)&&Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(LOG))),"cut log discarded");
                verify(f);
            }
        }
        if(!cut&&!onlyKept){
            Path copy=parent.resolve("copy");
            var applied=OfflineWorldRecovery.recover(f.world,f.rescue,copy,"world",57);
            check(applied.equals(new StockRescueReplay.Applied(0,wanted)),"copy update count");
            verify(new Fixture(copy,f.rescue,f.journal,f.expected,f.original,f.before,f.neighbor));
            check(Arrays.equals(f.before,Files.readAllBytes(path)),"source save changed by copy");
            check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(LOG))),"source log changed by copy");
        }
        var messages=new ByteArrayOutputStream();var stderr=System.err;
        try(var capture=new PrintStream(messages,true)){
            System.setErr(capture);
            try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
        }finally{System.setErr(stderr);}
        String notice=messages.toString(java.nio.charset.StandardCharsets.UTF_8);
        for(var row:preview.oversized())check(notice.contains(row.notice()),"missing completion notice "+row);
        Path archived;
        try(var dirs=Files.newDirectoryStream(f.rescue,"applied-*")){
            var it=dirs.iterator();check(it.hasNext(),"missing retained archive");
            archived=it.next();check(!it.hasNext(),"ambiguous archive");
        }
        check(Arrays.equals(f.journal,Files.readAllBytes(archived.resolve(LOG))),"newest unreadable data lost");
        check(Files.notExists(f.rescue.resolve(LOG)),"old journal left active");
        if(onlyKept)check(Arrays.equals(f.before,Files.readAllBytes(path)),"only-kept region rewritten");
        else check(Arrays.equals(f.before,Files.readAllBytes(archived.resolve("replaced").resolve(REGION).resolve(path.getFileName()))),"before-image changed");
        verify(f);
        byte[] done=Files.readAllBytes(path);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
        check(Arrays.equals(done,Files.readAllBytes(path)),"reopen changed completed region");
    }

    private static void verify(Fixture f)throws IOException {
        try(var region=AnvilRegionFile.openReadOnly(f.world.resolve(REGION),0,0)){
            for(var row:f.expected.entrySet()){
                check(Arrays.equals(row.getValue(),region.readJournalRecord(row.getKey()).orElse(null)),"wrong slot "+row.getKey());
                if(row.getValue()==f.original.get(row.getKey()))check(region.timestamp(row.getKey())==1234,"kept timestamp changed");
            }
            check(Arrays.equals(f.neighbor,region.readJournalRecord(new ChunkPos(1,0)).orElseThrow()),"unrelated slot changed");
        }
    }

    private static void uncertainSaved(Path parent)throws Exception{
        var f=fixture(parent,true);
        var at=pos(0);Path region=f.world.resolve(REGION);
        // It's valid serialized NBT, but exceeds Java's collection limit; it is not corrupt.
        // We cannot decide its LastUpdate and must not overwrite it with an older fallback.
        byte[] saved=padded(at,NbtCodec.DEFAULT_LIMITS.collectionLength()+1);
        try(var file=AnvilRegionFile.open(region,0,0,true)){
            file.writePreflightCompressed(at,Arrays.copyOfRange(saved,5,saved.length),AnvilCompression.DEFLATE,1234);
            file.force();
        }
        byte[] before=Files.readAllBytes(region.resolve(at.regionFilename()));
        refuses(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
        refuses(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
        check(Arrays.equals(f.journal,Files.readAllBytes(f.rescue.resolve(LOG))),"uncertain saved journal lost");
        check(Arrays.equals(before,Files.readAllBytes(region.resolve(at.regionFilename()))),"uncertain saved overwritten");
    }
    private static void omittedOnly(Path parent,boolean pinned)throws Exception {
        var f=fixture(parent,true);
        Path journal=f.rescue.resolve(LOG);Files.delete(journal);
        var at=pos(9); // Nothing to put back, and no saved slot at this position.
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"omitted-only",
                SavedWorldWritePlan.digest(Files.readAllBytes(f.world.resolve("level.dat"))),0);
        try(var j=RescueJournalFile.create(journal,header)){j.append(30,List.of(row(at,30,oversized(at))));}
        byte[] original=Files.readAllBytes(journal);
        if(pinned){
            Path pin=f.world.resolve("dimensions/minecraft/overworld/storage/pin.txt");
            Files.createDirectories(pin.getParent());byte[] pinBytes="not an ordinary Anvil store".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Files.write(pin,pinBytes);
            refuses(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
            refuses(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
            check(Arrays.equals(original,Files.readAllBytes(journal)),"pinned omitted journal lost");
            check(Arrays.equals(pinBytes,Files.readAllBytes(pin)),"pinned metadata changed");
        }else{
            var preview=OfflineWorldRecovery.preview(f.world,f.rescue,"world");
            check(preview.records()==0&&preview.oversized().equals(List.of(new StockRescueReplay.LargeTerrain(key(at),false))),"omitted only plan");
            try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}
            try(var entries=Files.newDirectoryStream(f.rescue,"applied-*")){
                var it=entries.iterator();check(it.hasNext(),"omitted-only journal not archived");
                check(Arrays.equals(original,Files.readAllBytes(it.next().resolve(LOG))),"omitted only archive differs");
                check(!it.hasNext(),"unexpected archive count");
            }
        }
        check(Arrays.equals(f.before,Files.readAllBytes(f.world.resolve(REGION).resolve("r.0.0.mca"))),"omitted only path wrote region");
    }

    private static void invalid(Path parent)throws Exception{
        var f=fixture(parent,true);Path journal=f.rescue.resolve(LOG);
        Files.delete(journal);
        var header=new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"invalid-fixture",
                SavedWorldWritePlan.digest(Files.readAllBytes(f.world.resolve("level.dat"))),0);
        var at=pos(0);
        try(var j=RescueJournalFile.create(journal,header)){
            j.append(20,List.of(row(at,20,record(at,20,2))));
            j.append(30,List.of(row(at,30,frame(new byte[]{1,2,3}))));
        }
        byte[] invalid=Files.readAllBytes(journal);
        refuses(()->OfflineWorldRecovery.preview(f.world,f.rescue,"world"));
        refuses(()->{try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.rescue,"world",16L<<20)){}});
        check(Arrays.equals(invalid,Files.readAllBytes(journal)),"invalid journal lost");
        check(Arrays.equals(f.before,Files.readAllBytes(f.world.resolve(REGION).resolve("r.0.0.mca"))),"invalid journal changed world");
    }
    @FunctionalInterface private interface Action {void run()throws Exception;}
    private static void refuses(Action action)throws Exception{
        try{action.run();}catch(IOException e){return;}throw new AssertionError("expected replay refusal");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
