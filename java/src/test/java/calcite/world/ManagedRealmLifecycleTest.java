package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedRealmLifecycleTest {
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
    private static String id(ManagedRealmSnapshot.Result snapshot){return snapshot.destination().getFileName().toString().substring(9);}
    private static ManagedRealmLifecycle.Result operation(Path root,Path journal,String snapshot,boolean delete,boolean resume,
            ManagedRealmLifecycle.Cut cut)throws IOException{
        try(var save=SavedWorldStart.open(root)){
            return save.managedRealmLifecycle("local",NAME,descriptor(),snapshot,delete,resume,CENTER,journal,cut);
        }
    }
    private static void refuse(Throwing action,String why)throws Exception{
        try{action.run();}catch(IOException e){return;}throw new AssertionError(why);
    }
    @FunctionalInterface interface Throwing{void run()throws Exception;}
    private static void archivedLogs(Path archive,Map<String,byte[]> logs)throws IOException{
        try(var paths=Files.list(archive.resolve("journal"))){check(paths.count()==logs.size(),"archive names");}
        for(var row:logs.entrySet())check(Arrays.equals(row.getValue(),Files.readAllBytes(archive.resolve("journal").resolve(row.getKey()))),"archived log differs");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-lifecycle"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);Path folder=create(root),other=create(root,"other");
            ManagedRealmSnapshot.Result unrelated;
            try(var save=SavedWorldStart.open(root)){unrelated=save.snapshotManagedRealm("local","local:other",descriptor());}
            check(cut(root,journal,assets,false)==9,"real stage journal cut");
            var partialSnapshot=take(root,journal);var partial=read(folder);String selected=id(partialSnapshot);
            check(cut(root,journal,assets,true)==1,"real FULL journal cut");
            var fullSnapshot=take(root,journal);var full=read(folder);var logs=OfflineWorldRecovery.journals(journal);
            // Prepare and archive the actual old journal, then simulate a process
            // cut before the world directory switch. Cold open must not replay it.
            var wrong=Files.createDirectory(tmp.resolve("wrong"));
            for(var row:logs.entrySet())Files.write(wrong.resolve(row.getKey()),row.getValue());
            refuse(()->operation(root,wrong,selected,false,false,null),"wrong journal admitted");
            try{
                operation(root,journal,selected,false,false,phase->{if(phase==ManagedRealmLifecycle.Phase.JOURNAL_ARCHIVED)throw new IOException("controlled journal cut");});
                throw new AssertionError("journal cut missing");
            }catch(IOException expected){check(expected.getMessage().contains("controlled journal cut"),expected.toString());}
            sameRows(full,read(folder));check(OfflineWorldRecovery.journals(journal).isEmpty(),"old journal not logically retired");
            refuse(()->{try(var ignored=open(root,journal)){}}, "ordinary cold replay admitted while lifecycle pending");
            var restored=operation(root,journal,selected,false,true,null);
            sameRows(partial,read(folder));sameRows(full,read(restored.archive().resolve("previous")));
            sameRows(partial,read(partialSnapshot.destination().resolve("world")));
            sameRows(full,read(fullSnapshot.destination().resolve("world")));archivedLogs(restored.archive(),logs);
            check(Files.isRegularFile(restored.archive().resolve("receipts/full")),"old FULL intent not retained");
            // A stale FULL journal copied back to the abandoned live journal is
            // rejected by the actual startup binding after the rollback.
            for(var row:logs.entrySet())Files.write(journal.resolve(row.getKey()),row.getValue());
            refuse(()->{try(var ignored=open(root,journal)){}}, "stale FULL replay admitted after restore");
            sameRows(partial,read(folder));
            for(var row:logs.keySet())Files.delete(journal.resolve(row)); // disposable fixture only
            // The restored genuine stage can be finished again; journal/receipt
            // state was rolled back too, rather than only the physical MCA.
            check(cut(root,journal,assets,true)==1,"restored partial cannot finish");
            var latest=take(root,journal);sameRows(full,read(folder));var current=OfflineWorldRecovery.journals(journal);
            try{
                operation(root,journal,null,true,false,phase->{if(phase==ManagedRealmLifecycle.Phase.WORLD_ARCHIVED)throw new IOException("controlled world cut");});
                throw new AssertionError("delete cut missing");
            }catch(IOException expected){check(expected.getMessage().contains("controlled world cut"),expected.toString());}
            check(Files.notExists(folder),"archived world remains live");
            refuse(()->{try(var ignored=open(root,journal)){}}, "ordinary replay admitted during deletion");
            var deleted=operation(root,journal,null,true,true,null);
            check(Files.notExists(folder)&&deleted.restored().isEmpty(),"logical deletion not visible");
            sameRows(full,read(deleted.archive().resolve("previous")));archivedLogs(deleted.archive(),current);
            check(Files.isRegularFile(deleted.archive().resolve("receipts/stage"))&&Files.isRegularFile(deleted.archive().resolve("receipts/full")),"deleted intents not retained");
            for(var snapshot:List.of(partialSnapshot,fullSnapshot,latest)){
                check(Files.notExists(snapshot.destination()),"deleted realm snapshot remains active");
                var archived=deleted.archive().resolve("snapshots").resolve(snapshot.destination().getFileName());
                check(Files.isRegularFile(archived.resolve("manifest.tsv")),"deleted snapshot not retained");
            }
            check(Files.isDirectory(other)&&Files.isDirectory(unrelated.destination()),"unrelated realm or snapshot affected");
            check(ServerMain.run(new String[]{"--delete-managed-world",root.toString(),"local:other",TYPE,GEN,"5"})==0,"plain logical deletion CLI");
            check(Files.notExists(other)&&Files.notExists(unrelated.destination()),"plain realm still active");
            refuse(()->{try(var ignored=open(root,journal)){}}, "deleted world replay admitted");
            System.out.println("managed lifecycle: real partial <- FULL journal rollback, old logs + FULL receipt intact, stale replay refused, actual FULL regeneration, journaled deletion with both intents/three snapshots archived, unjournaled CLI deletion");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
