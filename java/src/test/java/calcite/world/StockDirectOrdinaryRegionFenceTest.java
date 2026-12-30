package calcite.world;

import calcite.runtime.StockDirectRegionHeldFixture;
import calcite.runtime.TicketedStockChunks.Storage;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual direct ordinary FULL edit, durable intent, same-held explicit force. */
public final class StockDirectOrdinaryRegionFenceTest {
    private static final String DIM="minecraft:overworld",FOLDER="dimensions/minecraft/overworld/region",LOG="journal-1.bin";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(2,2);
    private static final List<ChunkPos> HALO=halo();
    private static List<ChunkPos> halo(){
        var out=new ArrayList<ChunkPos>();for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)out.add(new ChunkPos(x,z));return List.copyOf(out);
    }
    private record Fixture(Path world,Path logs,Path region,Map<Path,byte[]> originals,Map<ChunkPos,byte[]> beforeBodies,byte[] before,byte[] neighbor){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Path folder(Path world){return world.resolve(FOLDER);}
    private static byte[] raw(Path world,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder(world),at.regionX(),at.regionZ())){
            check(file.diagnostics().isEmpty(),"invalid physical terrain");return file.read(at).orElseThrow();
        }
    }
    private static byte[] packed(Path world,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder(world),at.regionX(),at.regionZ())){
            return file.readJournalRecord(at).orElseThrow();
        }
    }
    private static Fixture fixture(Path root)throws Exception{
        var world=Files.createDirectories(root.resolve("world"));var logs=Files.createDirectories(root.resolve("rescue"));
        StockDirectRegionHeldFixture.seed(world);
        var region=folder(world).resolve(A.regionFilename());
        var originals=new LinkedHashMap<Path,byte[]>();var bodies=new LinkedHashMap<ChunkPos,byte[]>();
        for(var at:HALO){var path=folder(world).resolve(at.regionFilename());if(!originals.containsKey(path))originals.put(path,Files.readAllBytes(path));bodies.put(at,raw(world,at));}
        return new Fixture(world,logs,region,Map.copyOf(originals),Map.copyOf(bodies),bodies.get(A),raw(world,B));
    }
    private static Storage storage(SavedWorldStart save,Path world)throws IOException{
        var settings=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(world.resolve("data/minecraft/world_gen_settings.dat"))).tag();
        return save.openStockChunkStorage(DIM,(CompoundTag)settings.children().get("data"),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
    }
    private record DirectRecord(ChunkPos at,byte[] payload){}
    private static List<DirectRecord> journalRows(Fixture f)throws IOException{
        var result=RescueJournalFrames.read(Files.readAllBytes(f.logs.resolve(LOG)));
        check(result.problem()==null&&result.torn()==0,"complete direct durable intent");
        var rows=new ArrayList<DirectRecord>();
        for(var batch:result.batches()){
            check(batch.tick()==27&&batch.records().size()==1,"actual direct journal tick/width differs: "+batch.records().size());
            var record=batch.records().getFirst();var payload=record.payload();
            check(payload[4]==2&&ByteBuffer.wrap(payload).getInt()==payload.length-4,"direct framed source differs");
            var actual=ChunkNbtDocument.read(body(payload));var at=actual.position();
            check(record.key().equals(FOLDER+"/c."+at.x()+"."+at.z()+".chunk")
                    &&actual.tag().children().get("LastUpdate") instanceof LongTag time&&record.tick()==time.value(),"exact direct record key/time differs");
            rows.add(new DirectRecord(at,payload));
        }
        return List.copyOf(rows);
    }
    private static byte[] journal(Fixture f)throws IOException{
        return journalRows(f).stream().filter(r->r.at().equals(A)).reduce((a,b)->b).orElseThrow().payload();
    }
    private static byte[] body(byte[] packed)throws IOException{
        return AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(packed,5,packed.length));
    }
    private static int forces(Path capture,Path path)throws IOException{
        int n=0;
        for(var event:RecordingFile.readAllEvents(capture))if(event.getEventType().getName().equals("jdk.FileForce")
                &&Path.of(event.getString("path")).toAbsolutePath().normalize().equals(path)){
            check(event.getBoolean("metaData"),"nonmetadata force");n++;
        }
        return n;
    }
    private static void proof(Fixture f,Path output,String phase)throws IOException{
        if(output==null)return;var dir=Files.createDirectories(output.resolve(phase));
        for(var path:f.originals.keySet())Files.copy(path,dir.resolve(path.getFileName()),StandardCopyOption.REPLACE_EXISTING);
    }
    private static Map<ChunkPos,byte[]> healthy(Fixture f,boolean selected,Path output)throws Exception{
        var expectedPhases=new ArrayList<SavedWorldStart.OrdinaryRegionFencePhase>();var witnessed=new ArrayList<ChunkPos>();
        var holder=new AtomicReference<StockDirectRegionHeldFixture>();var same=new AtomicReference<AnvilRegionFile>();
        var capture=f.world.getParent().resolve("forces.jfr");var after=new LinkedHashMap<ChunkPos,byte[]>();
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            if(selected){
                check(save.coalesceJournaledOrdinaryRegionSync(),"authorized local policy not selected");
                save.observeOrdinaryRegionFence((phase,held)->{
                    expectedPhases.add(phase);var live=holder.get();var row=journalRows(f).getLast();var at=row.at();
                    check(live!=null&&Arrays.equals(f.beforeBodies.get(at),live.authoritative(at))&&live.packets()==0,"direct holder/publication acknowledged before final receipt: "+at);
                    if(phase==SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED){
                        same.set(held);witnessed.add(at);
                        check(!held.late()&&Arrays.equals(f.beforeBodies.get(at),held.read(at).orElseThrow()),"direct journal did not precede body");
                    }else{
                        check(same.get()==held&&Arrays.equals(row.payload(),held.readJournalRecord(at).orElseThrow()),"direct final force was not same physical packed source");
                        check(held.late()==(phase==SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN),"wrong native direct late state");
                    }
                });
            }
            try(var live=new StockDirectRegionHeldFixture(save,f.world)){
                holder.set(live);save.rescueTick(27);
                if(selected)proof(f,output,"before");
                try(var recording=new Recording()){
                    recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                    live.editStone();
                    recording.stop();recording.dump(capture);
                }
                var rows=journalRows(f);check(rows.stream().map(DirectRecord::at).toList().equals(HALO),"actual direct halo journal order/width differs");
                for(var row:rows){
                    var at=row.at();var raw=raw(f.world,at);after.put(at,raw);
                    check(Arrays.equals(raw,live.authoritative(at))&&Arrays.equals(raw,body(row.payload()))
                            &&Arrays.equals(row.payload(),packed(f.world,at)),"direct exact packed journal/physical/live row differs "+at);
                }
                check(!Arrays.equals(after.get(A),f.before)&&live.packets()>0,"actual direct stone/packet publication missing");
                check(Arrays.equals(f.neighbor,raw(f.world,B)),"unrelated physical slot changed");
                if(selected)proof(f,output,"after");
            }
        }
        int count=0;for(var path:f.originals.keySet())count+=forces(capture,path);
        check(count==HALO.size()*(selected?1:3),"actual direct force count "+count+" selected="+selected);
        var phases=new ArrayList<SavedWorldStart.OrdinaryRegionFencePhase>();
        if(selected)for(var at:HALO)phases.addAll(List.of(SavedWorldStart.OrdinaryRegionFencePhase.JOURNALED,
                SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN,SavedWorldStart.OrdinaryRegionFencePhase.SYNCED));
        check(expectedPhases.equals(phases)&&witnessed.equals(selected?HALO:List.of()),"direct phase sequence differs "+witnessed);
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var disk=storage(cold,f.world);
            for(var at:HALO)check(Arrays.equals(after.get(at),disk.load(at).orElseThrow().document().bytes()),"cold exact direct source differs "+at);
            check(Arrays.equals(f.neighbor,raw(f.world,B)),"cold unrelated row changed");
        }
        System.out.println("direct "+(selected?"single final fence":"default")+" actual "+count+" MCA forces across 9 one-slot requests, exact held FULL / packet / journal / cold");
        return Map.copyOf(after);
    }
    /** Actual unsupported direct body and stale physical preflight keep all
     * previous policy/failure behavior. No promotion or new writer route. */
    private static void fallback(Fixture f)throws Exception{
        var capture=f.world.getParent().resolve("forces.jfr");
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(save.coalesceJournaledOrdinaryRegionSync(),"fallback setup");
            save.observeOrdinaryRegionFence((phase,held)->{throw new AssertionError("unsupported direct owner selected deferred fence");});
            var disk=storage(save,f.world);var expected=disk.load(A).orElseThrow().document();
            var tags=new LinkedHashMap<>(expected.tag().children());tags.put("fixture_extra",new IntTag(27));tags.put("LastUpdate",new LongTag(7));
            var updated=expected.withTag(new CompoundTag(tags));save.rescueTick(27);
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                disk.save(A,expected,updated,new AtomicBoolean(true));
                recording.stop();recording.dump(capture);
            }
            check(forces(capture,f.region)==3&&Arrays.equals(raw(f.world,A),updated.bytes()),"unsupported direct source lost original synchronous force");
            var next=new LinkedHashMap<>(updated.tag().children());next.put("LastUpdate",new LongTag(8));
            var stale=new LinkedHashMap<>(updated.tag().children());stale.put("LastUpdate",new LongTag(9));
            byte[] changed=updated.withTag(new CompoundTag(stale)).bytes();
            var beforeJournal=Files.readAllBytes(f.logs.resolve(LOG));
            try(var r=AnvilRegionFile.open(folder(f.world),0,0,true)){r.write(A,changed,AnvilCompression.DEFLATE,9);}
            try{disk.save(A,updated,updated.withTag(new CompoundTag(next)),new AtomicBoolean(true));throw new AssertionError("stale direct source accepted");}
            catch(IOException expectedFailure){check(expectedFailure.getMessage().contains("changed after loading"),"wrong source refusal "+expectedFailure);}
            check(Arrays.equals(changed,raw(f.world,A))&&Arrays.equals(beforeJournal,Files.readAllBytes(f.logs.resolve(LOG)))
                    &&Arrays.equals(f.neighbor,raw(f.world,B)),"stale selected direct source changed");
            try(var r=AnvilRegionFile.open(folder(f.world),0,0,true)){r.write(A,updated.bytes(),AnvilCompression.DEFLATE,9);}
        }
        System.out.println("unsupported direct remains 3 forces, changed physical source clean refusal");
    }
    /** An existing external STORED body can recompress below the inline
     * threshold. Its actual old physical pointer still selects the original
     * durable direct writer, not the metadata-only deferred lane. */
    private static void external(Fixture f)throws Exception{
        ChunkNbtDocument external;
        try(var r=AnvilRegionFile.open(folder(f.world),0,0,true)){
            var original=ChunkNbtDocument.readFrom(r,A).orElseThrow();
            var tags=new LinkedHashMap<>(original.tag().children());tags.put("fixture_external_a",new ByteArrayTag(new byte[600_000]));tags.put("fixture_external_b",new ByteArrayTag(new byte[600_000]));
            external=original.withTag(new CompoundTag(tags));r.write(A,external.bytes(),AnvilCompression.STORED,9);
            check(r.isExternal(A),"physical old external slot missing");
        }
        var capture=f.world.getParent().resolve("forces.jfr");
        try(var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            check(save.coalesceJournaledOrdinaryRegionSync(),"external fallback setup");
            save.observeOrdinaryRegionFence((phase,held)->{throw new AssertionError("existing external slot selected deferred inline fence");});
            var disk=storage(save,f.world);var old=disk.load(A).orElseThrow().document();
            check(Arrays.equals(old.bytes(),external.bytes()),"external source changed on load");
            var fields=new LinkedHashMap<>(old.tag().children());fields.put("LastUpdate",new LongTag(11));
            var next=old.withTag(new CompoundTag(fields));
            check(AnvilCompression.DEFLATE.compress(next.bytes()).length<255*4096,"expected external source to compress inline");
            save.rescueTick(27);
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();
                disk.save(A,old,next,new AtomicBoolean(true));recording.stop();recording.dump(capture);
            }
            check(forces(capture,f.region)==3&&Arrays.equals(next.bytes(),raw(f.world,A))&&Arrays.equals(f.neighbor,raw(f.world,B)),
                    "external direct source lost synchronous fallback");
            try(var r=AnvilRegionFile.openReadOnly(folder(f.world),0,0)){
                check(!r.isExternal(A)&&Files.notExists(folder(f.world).resolve(A.externalFilename())),"ordinary external replacement failed");
            }
        }
        System.out.println("actual old external -> small inline replacement retained original 3-force direct path");
    }
    private static void failed(Fixture f)throws Exception{
        var after=new AtomicReference<byte[]>();var held=new AtomicReference<StockDirectRegionHeldFixture>();
        var save=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);
        boolean failed=false,closed=false;
        try{
            check(save.coalesceJournaledOrdinaryRegionSync(),"failure setup");
            save.observeOrdinaryRegionFence((phase,file)->{
                if(phase!=SavedWorldStart.OrdinaryRegionFencePhase.WRITTEN||!journalRows(f).getLast().at().equals(A))return;
                check(file.late()&&Arrays.equals(f.before,held.get().authoritative())&&held.get().packets()==0,"failed direct write acknowledged early");
                after.set(body(journal(f)));
                check(Arrays.equals(after.get(),file.read(A).orElseThrow()),"failed direct actual written body differs");
                try{var field=AnvilRegionFile.class.getDeclaredField("file");field.setAccessible(true);((FileChannel)field.get(file)).close();}
                catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
            });
            var owner=new StockDirectRegionHeldFixture(save,f.world);held.set(owner);
            try{
                save.rescueTick(27);
                try{owner.editStone();throw new AssertionError("failed direct explicit force returned");}
                catch(IOException expected){failed=true;}
                check(Arrays.equals(f.before,owner.authoritative())&&owner.packets()==0,"failed direct source became a healthy live receipt");
                try{save.checkpointDrainedRescue();throw new AssertionError("failed direct force retired journal");}
                catch(IOException expected){}
            }finally{try{owner.close();}catch(Exception expected){}}
        }finally{try{save.close();}catch(IOException expected){closed=true;}}
        check(failed&&closed&&after.get()!=null,"real closed descriptor failure not sticky");
        byte[] exact=Files.readAllBytes(f.logs.resolve(LOG));
        check(Arrays.equals(after.get(),body(journal(f))),"durable failed source missing");
        var rows=journalRows(f);check(rows.stream().map(DirectRecord::at).toList().equals(HALO.subList(0,5)),"failed direct journal prefix differs");
        for(var old:f.originals.entrySet())Files.write(old.getKey(),old.getValue()); // observed older-file recovery cut, not power-loss simulation
        try(var cold=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            for(var row:rows)check(Arrays.equals(raw(f.world,row.at()),body(row.payload())),"cold direct failed force lost record "+row.at());
            check(Arrays.equals(raw(f.world,A),after.get())&&Arrays.equals(raw(f.world,B),f.neighbor),"cold unrelated source changed");
        }
        try(var names=Files.list(f.logs)){
            var archive=names.filter(p->p.getFileName().toString().startsWith("applied-")).findFirst().orElseThrow();
            check(Arrays.equals(exact,Files.readAllBytes(archive.resolve(LOG))),"direct source archive exact bytes lost");
        }
        System.out.println("actual closed direct descriptor force failed, sticky retained source, observed older MCA cold exact");
    }
    public static void main(String... args)throws Exception{
        if(System.getenv("CALCITE_TEST_FEATURE_FACTS")==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        var tmp=Files.createTempDirectory("direct-ordinary-sync");
        try{
            var a=healthy(fixture(tmp.resolve("default")),false,null);
            var b=healthy(fixture(tmp.resolve("selected")),true,args.length==0?null:Path.of(args[0]));
            for(var at:HALO)check(Arrays.equals(a.get(at),b.get(at)),"default/selected actual terrain edit differed "+at);
            fallback(fixture(tmp.resolve("fallback")));
            external(fixture(tmp.resolve("external")));
            failed(fixture(tmp.resolve("failed")));
        }finally{try(var walk=Files.walk(tmp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
