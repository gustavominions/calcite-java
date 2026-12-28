package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedRealmJournalSnapshotTest {
    static final String NAME="local:end",TYPE="minecraft:the_end",GEN="minecraft:end";
    static final ChunkPos CENTER=new ChunkPos(100,100);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag descriptor(){return new CompoundTag(Map.of("seed",new LongTag(5),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));}
    private static Path create(Path root)throws IOException{return create(root,"end");}
    private static Path create(Path root,String leaf)throws IOException{
        Path folder=root.resolve("dimensions/local/"+leaf);
        for(String name:List.of("region","entities","poi"))Files.createDirectories(folder.resolve(name));
        Files.createFile(folder.resolve("calcite-world-managed"));
        try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){
            out.write(NbtCodec.writeNamed(new Named("",descriptor())));
        }
        return folder;
    }
    private static Map<ChunkPos,byte[]> read(Path folder)throws IOException{
        var rows=new LinkedHashMap<ChunkPos,byte[]>();
        try(var file=AnvilRegionFile.openReadOnly(folder.resolve("region"),CENTER.regionX(),CENTER.regionZ())){
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                var at=new ChunkPos(CENTER.x()+dx,CENTER.z()+dz);rows.put(at,file.read(at).orElseThrow());
            }
        }
        return rows;
    }
    private static SavedWorldStart open(Path root,Path journal)throws IOException{
        return SavedWorldStart.openManagedJournal(root,journal,new ManagedRealmPartialChunks.JournalBinding(NAME,descriptor(),CENTER,false));
    }
    private static long cut(Path root,Path journal,Path assets,boolean full)throws Exception{
        try(var save=open(root,journal)){
            try{
                save.managedChunk("local",NAME,descriptor(),CENTER,assets,full,wasFull->{
                    check(wasFull==full,"actual durable append ordering");throw new IOException("fixture interrupted after managed journal append");
                });
                throw new AssertionError("cut not reached");
            }catch(IOException expected){check(expected.getMessage().contains("fixture interrupted"),expected.toString());}
        }
        long records=0;
        for(var entry:OfflineWorldRecovery.journals(journal).entrySet()){
            var frame=RescueJournalFrames.read(entry.getValue());
            check(frame.problem()==null,"invalid managed journal frame");
            records+=frame.batches().stream().mapToLong(b->b.records().size()).sum();
            for(var batch:frame.batches())for(var row:batch.records())check(row.key().startsWith("dimensions/local/end/region/"),"wrong managed journal scope");
        }
        return records;
    }
    private static void sameLogs(Path journal,Map<String,byte[]> before)throws IOException{
        var after=OfflineWorldRecovery.journals(journal);
        check(before.keySet().equals(after.keySet()),"snapshot retired or renamed a journal");
        for(var row:before.entrySet())check(Arrays.equals(row.getValue(),after.get(row.getKey())),"snapshot changed journal bytes");
    }
    private static void sameRows(Map<ChunkPos,byte[]> before,Map<ChunkPos,byte[]> after){
        check(before.keySet().equals(after.keySet()),"snapshot chunk set changed");
        for(var row:before.entrySet())check(Arrays.equals(row.getValue(),after.get(row.getKey())),"snapshot chunk differs at "+row.getKey());
    }
    private static ManagedRealmSnapshot.Result take(Path world,Path journal)throws IOException{
        try(var save=SavedWorldStart.open(world)){
            return save.snapshotManagedRealmJournaled("local",NAME,descriptor(),CENTER,journal);
        }
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-journal-snapshot"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);Path folder=create(root);
            check(cut(root,journal,assets,false)==9,"actual durable partial cut");
            var partialLogs=OfflineWorldRecovery.journals(journal);
            try(var rows=Files.list(folder.resolve("region"))){check(rows.findAny().isEmpty(),"no premature physical region");}
            var foreign=Files.createDirectory(tmp.resolve("foreign"));
            for(var row:partialLogs.entrySet())Files.write(foreign.resolve(row.getKey()),row.getValue());
            try{take(root,foreign);throw new AssertionError("wrong journal admitted");}
            catch(IOException expected){check(expected.getMessage().contains("journal differs"),expected.toString());}
            var first=take(root,journal);
            var partial=read(folder);
            sameRows(partial,read(first.destination().resolve("world")));sameLogs(journal,partialLogs);
            for(var row:partial.values())check(ChunkNbtDocument.read(row).status().orElseThrow().equals("minecraft:initialize_light"),"source partial stage");
            // Existing real journal owner cold-reopens, then reaches another physical cut.
            check(cut(root,journal,assets,true)==1,"actual durable FULL cut");
            sameRows(partial,read(folder));
            var fullLogs=OfflineWorldRecovery.journals(journal);
            var second=take(root,journal);
            var full=read(folder);
            sameRows(full,read(second.destination().resolve("world")));sameLogs(journal,fullLogs);
            check(ChunkNbtDocument.read(full.get(CENTER)).status().orElseThrow().equals("minecraft:full"),"snapshot FULL missing");
            for(var row:partial.entrySet())if(!row.getKey().equals(CENTER))
                check(Arrays.equals(row.getValue(),full.get(row.getKey())),"snapshot flush changed neighbor");
            sameRows(partial,read(first.destination().resolve("world")));
            byte[] mca=Files.readAllBytes(folder.resolve("region/r.3.3.mca"));
            // A second snapshot of the already durable cut must do no rewrites.
            var third=take(root,journal);sameLogs(journal,fullLogs);sameRows(full,read(third.destination().resolve("world")));
            check(Arrays.equals(mca,Files.readAllBytes(folder.resolve("region/r.3.3.mca"))),"durable source changed");
            // CLI reaches same owner, retains exact journal bytes.
            check(ServerMain.run(new String[]{"--snapshot-managed-world-journaled",root.toString(),NAME,TYPE,GEN,"5","100","100",journal.toString()})==0,"actual snapshot CLI");
            sameLogs(journal,fullLogs);
            // Discrete fixture-only previous journal restoration is rejected rather than regressing a FULL body.
            for(var old:fullLogs.keySet())Files.delete(journal.resolve(old));
            for(var row:partialLogs.entrySet())Files.write(journal.resolve(row.getKey()),row.getValue());
            try{take(root,journal);throw new AssertionError("stale partial journal admitted");}
            catch(IOException expected){check(expected.getMessage().contains("regress FULL"),expected.toString());}
            sameLogs(journal,partialLogs);check(Arrays.equals(mca,Files.readAllBytes(folder.resolve("region/r.3.3.mca"))),"refused snapshot mutated source");
            System.out.println("managed journal snapshots: durable 9 partial then 1 FULL publication, four snapshots, exact source rows and retained journal bytes, stale/foreign refusals");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
