package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** CAL-2829 ordinary format-2 compaction pieces; no provider journal is involved. */
public final class RescueBoundedRewriteTest {
    private static final String REGION="dimensions/minecraft/overworld/region",FIRST="journal-1.bin",SECOND="journal-2.bin";
    private static final int PIECE=8*1024*1024, MAGIC="calcite-rescue\n".length();
    private static final ChunkPos NEIGHBOR=new ChunkPos(1,0);

    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("rescue-bounded-rewrite-");
        try{
            owner(root);
            if(args.length==0)boundary();
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("RescueBoundedRewriteTest: bounded rewrite frames, exact size/order/sequence, torn split startup, complete startup");
    }

    private static String key(ChunkPos p){return REGION+"/c."+p.x()+"."+p.z()+".chunk";}
    private static byte[] terrain(ChunkPos p,long time,int marker)throws IOException{
        // Ordinary valid NBT below the Java collection budget. Stored codec keeps the
        // frame large enough to exercise real partitioning without huge individual records.
        var pad=new byte[900_000];Arrays.fill(pad,(byte)marker);
        return NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),"LastUpdate",new LongTag(time),
                "xPos",new IntTag(p.x()),"zPos",new IntTag(p.z()),"fixture",new ByteArrayTag(pad)))));
    }
    private static byte[] frame(ChunkPos p,long tick,int marker)throws IOException {
        var raw=terrain(p,tick,marker);
        return ByteBuffer.allocate(raw.length+5).putInt(raw.length+1)
                .put((byte)AnvilCompression.STORED.id()).put(raw).array();
    }
    private static RescueJournalRotation.Entry entry(ChunkPos p,long tick,byte[] raw){
        return new RescueJournalRotation.Entry(new RescueJournalFrames.Record(1,tick,key(p),raw),0,true);
    }
    private static ChunkPos at(int k){return new ChunkPos(10+k,10);}
    private static RescueJournalFrames.Header header(Path world)throws IOException{
        return new RescueJournalFrames.Header("world",MinecraftProtocol.DATA_VERSION,"bounded-rewrite",
                SavedWorldWritePlan.digest(Files.readAllBytes(world.resolve("level.dat"))),0);
    }
    private static Path world(Path parent)throws Exception {
        Path world=Files.createDirectories(parent.resolve("world"));
        SavedWorldStartTest.setUp(world);
        Files.createFile(world.resolve("session.lock"));
        return world;
    }

    private static void owner(Path root)throws Exception{
        Path normal=world(root.resolve("normal")),rescue=Files.createDirectory(root.resolve("normal/rescue"));
        var expected=new LinkedHashMap<ChunkPos,byte[]>();byte[] before,compacted,complete,neighbor;
        try(var file=AnvilRegionFile.openReadOnly(normal.resolve(REGION),0,0)){
            neighbor=file.readJournalRecord(NEIGHBOR).orElseThrow();
        }
        var fixed=header(normal);
        try(var rotation=RescueJournalRotation.open(rescue,"journal",64L<<20,()->fixed)){
            for(int i=0;i<11;i++){
                var p=at(i);byte[] rec=frame(p,10+i,i+1);
                check(rotation.append(10+i,List.of(entry(p,10+i,rec))),"append refused");
                expected.put(p,rec);
            }
            // CAL-3206: replace one early key; latest physical source order,
            // rather than first key insertion order, is the rewrite order.
            var first=at(0);var update=frame(first,47,42);
            check(rotation.append(47,List.of(entry(first,47,update))),"update refused");
            expected.remove(first);expected.put(first,update);
            before=Files.readAllBytes(rescue.resolve(FIRST));
            rotation.base();
            check(Files.notExists(rescue.resolve(FIRST)),"old journal not retired after complete rewrite");
            compacted=Files.readAllBytes(rescue.resolve(SECOND));
            var parsed=RescueJournalFrames.read(compacted);
            check(parsed.problem()==null&&parsed.torn()==0,"invalid compacted journal");
            check(parsed.batches().size()>1,"compaction emits one oversized multi-record frame");
            int at=frameEnd(compacted,MAGIC);long sequence=1;int count=0;
            var expectedRows=expected.entrySet().iterator();
            for(var batch:parsed.batches()){
                int end=frameEnd(compacted,at);
                check(end-at<=PIECE,"multi-record frame exceeds 8MiB");
                check(batch.sequence()==sequence++&&batch.tick()==47,"wrong sequence/tick after compaction");
                for(var row:batch.records()){
                    var want=expectedRows.next();count++;
                    check(row.kind()==1&&row.key().equals(key(want.getKey()))&&Arrays.equals(want.getValue(),row.payload()),
                            "changed compacted row or order "+row.key());
                }
                at=end;
            }
            check(at==compacted.length&&count==11&&!expectedRows.hasNext(),"framed extent or keys differ");
            check(Arrays.equals(compacted,rotation.checkpointImage(64L<<20).get(SECOND)),"active size accounting differs");
            // Preserve an exact interrupted prefix, then prove live append uses the next sequence.
            byte[] extra=frame(at(11),48,43);
            check(rotation.append(48,List.of(entry(at(11),48,extra))),"post-rewrite append refused");
            complete=Files.readAllBytes(rescue.resolve(SECOND));
            var after=RescueJournalFrames.read(complete);
            check(after.problem()==null&&after.torn()==0&&after.batches().getLast().sequence()==sequence,
                    "post-rewrite sequence differs");
            check(Arrays.equals(complete,rotation.checkpointImage(64L<<20).get(SECOND)),"append size accounting differs");
        }
        // Model a crash between complete first rewritten frame and the next frame's complete write:
        // the original journal must still be available with every retained record.
        Path cut=world(root.resolve("cut")),cutJournal=Files.createDirectory(root.resolve("cut/rescue"));
        check(header(cut).levelHash().equals(fixed.levelHash()),"fixture level differs");
        int firstEnd=frameEnd(compacted,frameEnd(compacted,MAGIC));
        byte[] torn=Arrays.copyOf(compacted,firstEnd+100);
        check(RescueJournalFrames.read(torn).torn()==100,"fixture torn tail");
        Files.write(cutJournal.resolve(FIRST),before);Files.write(cutJournal.resolve(SECOND),torn);
        try(var owner=SavedWorldStart.openWithRescueJournal(cut,cutJournal,"world",64L<<20)){}
        verify(cut,expected,neighbor);
        checkArchive(cutJournal,Map.of(FIRST,before,SECOND,torn));
        // The next writer may reuse ordinal one after the old journals have been archived.
        var fresh=RescueJournalFrames.read(Files.readAllBytes(cutJournal.resolve(FIRST)));
        check(fresh.header()!=null&&fresh.batches().isEmpty()&&fresh.torn()==0&&fresh.problem()==null
                &&Files.notExists(cutJournal.resolve(SECOND)),"interrupted source logs remain active");
        expected.put(at(11),frame(at(11),48,43));
        try(var owner=SavedWorldStart.openWithRescueJournal(normal,rescue,"world",64L<<20)){}
        verify(normal,expected,neighbor);
        checkArchive(rescue,Map.of(SECOND,complete));
    }

    private static int frameEnd(byte[] image,int at){
        return at+8+ByteBuffer.wrap(image).order(ByteOrder.LITTLE_ENDIAN).getInt(at);
    }
    private static void verify(Path world,Map<ChunkPos,byte[]> expected,byte[] neighbor)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(world.resolve(REGION),0,0)){
            for(var row:expected.entrySet())
                check(Arrays.equals(row.getValue(),region.readJournalRecord(row.getKey()).orElseThrow()),"wrong replay "+row.getKey());
            check(Arrays.equals(neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow()),"neighbor changed");
        }
    }
    private static void checkArchive(Path rescue,Map<String,byte[]> originals)throws IOException{
        try(var dirs=Files.newDirectoryStream(rescue,"applied-*")){
            var it=dirs.iterator();check(it.hasNext(),"journal archive missing");
            Path archive=it.next();check(!it.hasNext(),"ambiguous archive");
            for(var row:originals.entrySet())
                check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve(row.getKey()))),"archive changed "+row.getKey());
        }
    }

    private static void boundary() {
        // Exact UTF-8 key bytes, frame headers included. A too-large individual record is not split.
        String key="é";
        var exact=new RescueJournalFrames.Record(1,1,key,new byte[PIECE-28-15-2]);
        var single=new RescueJournalFrames.Record(1,2,"x",new byte[PIECE]);
        var tiny=new RescueJournalFrames.Record(1,3,"n",new byte[]{5});
        var rows=List.of(exact,tiny,single,tiny,tiny);
        var batches=RescueJournalWriter.rewriteBatches(rows);
        check(batches.size()==4,"wrong bounded partition");
        check(batches.get(0).equals(List.of(exact))&&batches.get(1).equals(List.of(tiny))
                &&batches.get(2).equals(List.of(single))&&batches.get(3).equals(List.of(tiny,tiny)),"record split/order");
        check(RescueJournalWriter.frameBytes(batches.get(0))==PIECE,"exact boundary differs");
        long seq=1;
        for(var batch:batches){
            byte[] framed=RescueJournalWriter.frame(seq++,3,batch);
            check(framed.length==RescueJournalWriter.frameBytes(batch),"wire size mismatch");
            check(framed.length<=PIECE||batch.size()==1,"unexpected oversized multi-record batch");
        }
        check(RescueJournalWriter.rewriteBatches(List.of()).isEmpty(),"empty rewrite produced a batch");
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
