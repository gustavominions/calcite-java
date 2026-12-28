package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedRealmJournalPartialTest {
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
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-journal-half-made"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);Path folder=create(root);byte[] original;
            try(var save=SavedWorldStart.open(root)){
                var generation=save.prepareManagedRealm("local",NAME,descriptor(),SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null).generation();
                var task=generation.begin(CENTER);while(task.advance()){}
                original=FreshStockLighting.finishStorage(CENTER,task.take().orElseThrow(),generation.sky(),SavedChunkTicks.WORLDGEN,
                        save.metadata().time(),GeneratedBlockRegistry.stock()).document().bytes();
            }
            check(cut(root,journal,assets,false)==9,"one actual complete nine-row journal batch");
            var savedPartialJournal=OfflineWorldRecovery.journals(journal);
            Path wrong=Files.createDirectory(tmp.resolve("foreign"));
            for(var entry:savedPartialJournal.entrySet())Files.write(wrong.resolve(entry.getKey()),entry.getValue());
            try(var ignored=open(root,wrong)){throw new AssertionError("foreign journal path admitted");}
            catch(IOException expected){check(expected.getMessage().contains("journal differs"),expected.toString());}
            try(var names=Files.list(folder.resolve("region"))){check(names.findAny().isEmpty(),"physical MCA appeared before stage cut");}
            Map<ChunkPos,byte[]> partial;
            try(var cold=open(root,journal)){
                partial=read(folder);
                for(var body:partial.values())check(ChunkNbtDocument.read(body).status().orElseThrow().equals("minecraft:initialize_light"),"cold journal partial status");
            }
            check(cut(root,journal,assets,true)==1,"one exact FULL journal batch");
            var retained=read(folder);for(var p:partial.keySet())check(Arrays.equals(partial.get(p),retained.get(p)),"pre-FULL publication changed disk");
            // Actual stock journal recovery on independent cold open replaces only the intended center.
            try(var cold=open(root,journal)){
                var full=read(folder);
                check(Arrays.equals(original,full.get(CENTER)),"cold recovered FULL differs from uninterrupted generation");
                for(var p:partial.keySet())if(!p.equals(CENTER))check(Arrays.equals(partial.get(p),full.get(p)),"FULL recovery changed neighbor");
                var result=cold.managedChunk("local",NAME,descriptor(),CENTER,assets,true);
                check(result.finished(),"exact recovered FULL not recognized");
            }
            var finalRows=read(folder);
            for(var p:partial.keySet())if(!p.equals(CENTER))check(Arrays.equals(partial.get(p),finalRows.get(p)),"idempotent reopen changed partial neighbor");
            check(Arrays.equals(original,finalRows.get(CENTER)),"final physical FULL");
            // Reintroduce the previously captured journal bytes at its own path
            // in this disposable fixture only. FULL must never regress.
            Path mca=folder.resolve("region/r."+CENTER.regionX()+"."+CENTER.regionZ()+".mca");
            byte[] before=Files.readAllBytes(mca);
            for(var old:OfflineWorldRecovery.journals(journal).keySet())Files.delete(journal.resolve(old));
            for(var entry:savedPartialJournal.entrySet())Files.write(journal.resolve(entry.getKey()),entry.getValue());
            try(var ignored=open(root,journal)){throw new AssertionError("stale partial journal admitted over FULL");}
            catch(IOException expected){check(expected.getMessage().contains("regress FULL"),expected.toString());}
            check(Arrays.equals(before,Files.readAllBytes(mca)),"stale journal touched physical FULL");
            // Successful physical append+publication also retires the actual
            // journal only after checking every written row in its Anvil file.
            var other=create(root,"end2");var secondJournal=tmp.resolve("journal2");
            String[] stage={"--stage-managed-chunk-journaled",root.toString(),"local:end2",TYPE,GEN,"5",assets.toString(),"100","100",secondJournal.toString()};
            check(ServerMain.run(stage)==0,"ordinary managed journal stage did not retire");
            for(var raw:OfflineWorldRecovery.journals(secondJournal).values())
                check(RescueJournalFrames.read(raw).batches().isEmpty(),"staged journal was not retired");
            stage[0]="--finish-managed-chunk-journaled";
            check(ServerMain.run(stage)==0,"ordinary managed journal FULL did not retire");
            for(var raw:OfflineWorldRecovery.journals(secondJournal).values())
                check(RescueJournalFrames.read(raw).batches().isEmpty(),"full journal was not retired");
            check(Arrays.equals(original,read(other).get(CENTER)),"normal journaled FULL differs");
            System.out.println("managed rescue handoffs: 9 durable INITIALIZE_LIGHT rows before absent MCA, cold recovery; one durable FULL before overwrite, cold recovery exact uninterrupted, eight neighbor bytes unchanged");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
