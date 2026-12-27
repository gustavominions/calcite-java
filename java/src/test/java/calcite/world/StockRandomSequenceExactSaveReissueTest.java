package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Actual canonical stock RNG saved-data owner, one forced journal record
 * before two complete staged file writes when the first move is refused. */
public final class StockRandomSequenceExactSaveReissueTest {
    private static final String KEY="data/minecraft/random_sequences.dat",NAME="minecraft:quest";
    private record Fixture(Path world,Path logs,Path target,Path journal,byte[] prior,byte[] terrain){}
    private static Fixture fixture(Path parent,boolean existing)throws Exception{
        var world=Files.createDirectories(parent.resolve("world"));var logs=Files.createDirectory(parent.resolve("rescue"));
        SavedWorldStartTest.setUp(world);var target=world.resolve(KEY);
        if(existing)try(var owner=SavedWorldStart.open(world)){
            var saver=owner.prepareStockRandomSequences();var values=saver.values();values.draw(NAME,1000);saver.checkpoint();
        }
        return new Fixture(world,logs,target,logs.resolve("journal-1.bin"),Files.exists(target)?Files.readAllBytes(target):null,
                Files.readAllBytes(world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca")));
    }
    private static byte[] journal(Fixture f,byte[] intended)throws IOException{
        byte[] raw=Files.readAllBytes(f.journal);var frames=RescueJournalFrames.read(raw);
        check(frames.problem()==null&&frames.torn()==0&&frames.batches().size()==1&&frames.batches().getFirst().sequence()==1,"expected exactly one durable RNG journal receipt");
        var record=frames.batches().getFirst().records().getFirst();
        check(frames.batches().getFirst().records().size()==1&&record.key().equals(KEY)&&Arrays.equals(record.payload(),intended),"durable RNG raw differs");return raw;
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("actual-stock-rng-save-reissue");
        try{
            for(String reason:List.of("Resource temporarily unavailable","No space left on device"))
                success(fixture(root.resolve(reason.startsWith("Resource")?"transient":"disk-refusal"),true),root.resolve(reason.startsWith("Resource")?"a.jfr":"b.jfr"),reason);
            for(String mode:List.of("permanent","second","target-edit","target-missing","target-replaced","stage-edited","stage-replaced","stage-missing"))
                refused(fixture(root.resolve(mode),true),mode);
            actualPermission(fixture(root.resolve("permission"),true));
            ordinary(fixture(root.resolve("no-journal"),true),false);
            ordinary(fixture(root.resolve("missing-existing"),false),true);
            System.out.println("StockRandomSequenceExactSaveReissueTest: two actual canonical RNG full restages, one physical journal frame/force each, exact state and cold; eight controlled refusals, ordinary controls and POSIX actual move refusal where supported");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void success(Fixture f,Path jfr,String reason)throws Exception{
        var temps=new ArrayList<Path>();var forced=new AtomicReference<byte[]>();var exact=new AtomicReference<byte[]>();CompoundTag expected;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var saver=owner.prepareStockRandomSequences();var values=saver.values();values.draw(NAME,1000);expected=values.packed();owner.rescueTick(20);
            saver.observeReissue((attempt,temp,target,raw)->{
                check(target.equals(f.target)&&Arrays.equals(f.prior,Files.readAllBytes(target))&&Arrays.equals(raw,Files.readAllBytes(temp)),"actual RNG target/stage changed before receipt");
                check(values.dirty()&&values.packed().equals(expected),"retry consumed or accepted RNG state prematurely");
                temps.add(temp);byte[] durable=journal(f,raw);
                if(attempt==1){forced.set(durable);exact.set(raw);throw new IOException(reason);}
                check(attempt==2&&temps.size()==2&&!temps.getFirst().equals(temp)&&Arrays.equals(raw,exact.get())&&Arrays.equals(durable,forced.get())
                        &&Arrays.equals(raw,Files.readAllBytes(temps.getFirst())),"retry not exact full independent restage/one durable receipt");
            });
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.enable("jdk.FileWrite").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();saver.checkpoint();recording.stop();recording.dump(jfr);
            }
            check(!values.dirty()&&values.packed().equals(expected)&&Arrays.equals(exact.get(),Files.readAllBytes(f.target))&&Arrays.equals(forced.get(),Files.readAllBytes(f.journal)),"successful RNG exact state/durable receipt differs");
            check(temps.size()==2&&temps.stream().noneMatch(Files::exists),"owned reissue temporary leaked");
            // Independent real later save after recovery, not a hidden fence.
            owner.rescueTick(30);owner.stockCommandStorage(f.world).write("minecraft","peer",new CompoundTag(Map.of("n",new IntTag(3))));
            var rows=RescueJournalFrames.read(Files.readAllBytes(f.journal)).batches();
            check(rows.size()==2&&rows.get(1).sequence()==2&&rows.get(1).records().getFirst().key().equals("data/minecraft/command_storage.dat"),"journal duplicated RNG or later save fenced");
        }
        var bytes=new HashMap<Path,Long>();var forces=new HashMap<Path,Integer>();
        for(var event:RecordingFile.readAllEvents(jfr)){
            if(!event.getEventType().getName().equals("jdk.FileWrite")&&!event.getEventType().getName().equals("jdk.FileForce"))continue;
            var path=Path.of(event.getString("path")).toAbsolutePath().normalize();if(!temps.contains(path)&&!path.equals(f.journal))continue;
            if(event.getEventType().getName().equals("jdk.FileForce")){check(event.getBoolean("metaData"),"data-only saved-file force");forces.merge(path,1,Integer::sum);}else bytes.merge(path,event.getLong("bytesWritten"),Long::sum);
        }
        check(forces.getOrDefault(f.journal,0)==1,"duplicate/missing actual durable journal force");
        for(var temp:temps)check(forces.getOrDefault(temp,0)==1&&bytes.getOrDefault(temp,0L)==exact.get().length,"restage did not write/force entire intended raw file");
        Files.delete(f.target);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var saver=owner.prepareStockRandomSequences();var values=saver.values();check(values.packed().equals(expected)&&!values.dirty(),"cold restored RNG source state differs");saver.checkpoint();
            check(Arrays.equals(exact.get(),Files.readAllBytes(f.target)),"cold clean RNG checkpoint rewrote bytes");
        }
        check(Arrays.equals(f.terrain,Files.readAllBytes(f.world.resolve("dimensions/minecraft/overworld/region/r.0.0.mca"))),"unrelated terrain changed");
    }
    private static void refused(Fixture f,String mode)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var temps=new ArrayList<Path>();var intended=new AtomicReference<byte[]>();var durable=new AtomicReference<byte[]>();var foreign=new AtomicReference<Path>();
        try{
            var saver=owner.prepareStockRandomSequences();var values=saver.values();values.draw(NAME,1000);var expected=values.packed();
            saver.observeReissue((attempt,temp,target,raw)->{
                temps.add(temp);intended.set(raw);durable.set(journal(f,raw));check(values.dirty()&&values.packed().equals(expected),"premature RNG receipt");
                if(attempt==1)switch(mode){
                    case "permanent" -> throw new IOException("permanent destination failure");
                    case "target-edit" -> {var bad=f.prior.clone();bad[bad.length-1]^=1;Files.write(target,bad,StandardOpenOption.TRUNCATE_EXISTING);}
                    case "target-missing" -> Files.delete(target);
                    case "target-replaced" -> {Files.move(target,target.resolveSibling("former.dat"));Files.write(target,f.prior,StandardOpenOption.CREATE_NEW);}
                    case "stage-edited" -> {var bad=raw.clone();bad[bad.length-1]^=1;Files.write(temp,bad,StandardOpenOption.TRUNCATE_EXISTING);}
                    case "stage-replaced" -> {Files.move(temp,temp.resolveSibling("former.pending"));Files.write(temp,raw,StandardOpenOption.CREATE_NEW);foreign.set(temp);}
                    case "stage-missing" -> Files.delete(temp);
                }
                throw new IOException("Resource temporarily unavailable");
            });
            try{saver.checkpoint();throw new AssertionError("unsafe RNG reissue accepted "+mode);}catch(IOException expectedFailure){}
            check(temps.size()==(mode.equals("second")?2:1)&&values.dirty()&&values.packed().equals(expected),"failed exact RNG reissue retried/committed incorrectly "+mode);
            if(mode.equals("target-missing"))check(Files.notExists(f.target),"missing target was recreated by refused reissue");
            else if(mode.equals("target-edit")){
                var bad=f.prior.clone();bad[bad.length-1]^=1;check(Arrays.equals(bad,Files.readAllBytes(f.target)),"changed target overwritten by refused reissue");
            }else check(Arrays.equals(f.prior,Files.readAllBytes(f.target)),"old actual target changed before failed receipt "+mode);
            if(foreign.get()!=null)check(Arrays.equals(intended.get(),Files.readAllBytes(foreign.get())),"foreign staged replacement deleted");
            try{owner.checkpointDrainedRescue();throw new AssertionError("failed RNG journal retired");}catch(IOException failed){}
            try{saver.checkpoint();throw new AssertionError("failed RNG owner accepted another save");}catch(IOException failed){}
            check(Arrays.equals(durable.get(),Files.readAllBytes(f.journal)),"failed source journal changed");
        }finally{try{owner.close();throw new AssertionError("failed RNG owner closed healthy");}catch(IOException expected){}}
    }
    private static void actualPermission(Fixture f)throws Exception{
        var parent=f.target.getParent();if(!Files.getFileStore(parent).supportsFileAttributeView("posix"))return;
        var mode=Files.getPosixFilePermissions(parent);var denied=EnumSet.copyOf(mode);denied.remove(PosixFilePermission.OWNER_WRITE);denied.remove(PosixFilePermission.GROUP_WRITE);denied.remove(PosixFilePermission.OTHERS_WRITE);
        Files.setPosixFilePermissions(parent,denied);boolean works=!Files.isWritable(parent);Files.setPosixFilePermissions(parent,mode);if(!works)return;
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var observed=new AtomicInteger();
        try{
            var saver=owner.prepareStockRandomSequences();saver.values().draw(NAME,1000);
            saver.observeReissue((attempt,temp,target,raw)->{journal(f,raw);observed.incrementAndGet();Files.setPosixFilePermissions(parent,denied);});
            try{saver.checkpoint();throw new AssertionError("actual denied rename accepted");}catch(IOException refusal){}
            finally{Files.setPosixFilePermissions(parent,mode);}
            check(observed.get()==1&&saver.values().dirty()&&Arrays.equals(f.prior,Files.readAllBytes(f.target)),"permanent physical rename refusal reissued/published");
            System.out.println("actual POSIX destination directory rename refusal observed and fenced");
        }finally{Files.setPosixFilePermissions(parent,mode);try{owner.close();throw new AssertionError("failed RNG actual owner closed healthy");}catch(IOException expected){}}
    }
    private static void ordinary(Fixture f,boolean journal)throws Exception{
        try(var owner=journal?SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20):SavedWorldStart.open(f.world)){
            var saver=owner.prepareStockRandomSequences();saver.values().draw(NAME,1000);
            saver.observeReissue((a,b,c,d)->{throw new AssertionError("ordinary no-journal/new target gained exact retry policy");});
            saver.checkpoint();check(!saver.values().dirty()&&Files.exists(f.target),"ordinary RNG saver not preserved");
        }
    }
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
}
