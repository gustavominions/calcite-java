package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.*;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Native D2576: write the whole exact saved file again even if a refused
 * directory sync followed a proven successful move. No speculative retry
 * of a move whose result/identity was not established by its owner. */
public final class StockRandomSequenceMovedSyncReissueTest {
    private static final String KEY="data/minecraft/random_sequences.dat",NAME="minecraft:quest";
    private record Fixture(Path world,Path logs,Path target,Path journal,byte[] prior){}
    private static Fixture fixture(Path folder)throws Exception{
        var world=Files.createDirectories(folder.resolve("world"));var logs=Files.createDirectory(folder.resolve("rescue"));SavedWorldStartTest.setUp(world);
        try(var owner=SavedWorldStart.open(world)){var saver=owner.prepareStockRandomSequences();saver.values().draw(NAME,1000);saver.checkpoint();}
        var target=world.resolve(KEY);return new Fixture(world,logs,target,logs.resolve("journal-1.bin"),Files.readAllBytes(target));
    }
    private static byte[] journal(Fixture f,byte[] intended)throws IOException{
        byte[] raw=Files.readAllBytes(f.journal);var rows=RescueJournalFrames.read(raw);
        check(rows.problem()==null&&rows.torn()==0&&rows.batches().size()==1&&rows.batches().getFirst().sequence()==1&&rows.batches().getFirst().records().size()==1,"exact durable RNG record duplicated/missing");
        var row=rows.batches().getFirst().records().getFirst();check(row.key().equals(KEY)&&Arrays.equals(row.payload(),intended),"exact RNG journal raw differs");return raw;
    }
    private static Object key(Path p)throws IOException{return Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey();}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("actual-rng-postmove-reissue");
        try{
            for(String reason:List.of("Resource temporarily unavailable","No space left on device"))
                success(fixture(root.resolve(reason.startsWith("Resource")?"transient":"disk")),root.resolve(reason.startsWith("Resource")?"a.jfr":"b.jfr"),reason);
            for(String mode:List.of("permanent-sync","second-sync","target-edited","target-replaced","stage-reappeared","target-removed","uncertain-move"))refused(fixture(root.resolve(mode)),mode);
            actualPermission(fixture(root.resolve("permission")));
            System.out.println("StockRandomSequenceMovedSyncReissueTest: two actual exact moved target full restages, one physical journal force/record, two exact move identities and final directory force where supported, seven controls and actual POSIX postmove directory refusal where supported");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void success(Fixture f,Path jfr,String reason)throws Exception{
        var temps=new ArrayList<Path>();var keys=new ArrayList<Object>();var intended=new AtomicReference<byte[]>();var durable=new AtomicReference<byte[]>();var phases=new ArrayList<String>();CompoundTag expected;
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var saver=owner.prepareStockRandomSequences();var data=saver.values();data.draw(NAME,1000);expected=data.packed();owner.rescueTick(20);
            saver.observeReissue(new WorldTimeFiles.RandomSequenceReissueWitness(){
                public void beforeMove(int attempt,Path temp,Path target,byte[] raw)throws IOException{
                    phases.add("MOVE:"+attempt);temps.add(temp);keys.add(key(temp));
                    check(target.equals(f.target)&&Arrays.equals(raw,Files.readAllBytes(temp))&&keys.getLast()!=null,"actual staged file differs");
                    check(data.dirty()&&data.packed().equals(expected),"premature/multiple RNG receipt");
                    if(attempt==1){intended.set(raw);durable.set(journal(f,raw));check(Arrays.equals(f.prior,Files.readAllBytes(target)),"initial target changed");}
                    else check(attempt==2&&Arrays.equals(intended.get(),raw)&&Arrays.equals(durable.get(),journal(f,raw))&&Arrays.equals(raw,Files.readAllBytes(target))
                            &&Objects.equals(key(target),keys.getFirst())&&!Objects.equals(keys.getFirst(),keys.getLast())&&Files.notExists(temps.getFirst()),"postmove full restage did not preserve exact first moved inode/source journal");
                }
                public void beforeDirectorySync(int attempt,Path former,Path target,byte[] raw)throws IOException{
                    phases.add("SYNC:"+attempt);check(Files.notExists(former)&&Objects.equals(key(target),keys.get(attempt-1))&&Arrays.equals(raw,Files.readAllBytes(target))
                            &&Arrays.equals(durable.get(),journal(f,raw))&&data.dirty(),"actual completed move exact inode/body proof differs");
                    if(attempt==1)throw new IOException(reason);
                }
            });
            try(var recording=new Recording()){
                recording.enable("jdk.FileForce").withThreshold(Duration.ZERO).withoutStackTrace();recording.enable("jdk.FileWrite").withThreshold(Duration.ZERO).withoutStackTrace();recording.start();saver.checkpoint();recording.stop();recording.dump(jfr);
            }
            check(phases.equals(List.of("MOVE:1","SYNC:1","MOVE:2","SYNC:2"))&&data.packed().equals(expected)&&!data.dirty(),"wrong postmove reissue order/state");
            check(Arrays.equals(intended.get(),Files.readAllBytes(f.target))&&Objects.equals(key(f.target),keys.getLast())&&Arrays.equals(durable.get(),Files.readAllBytes(f.journal)),"final exact target/journal differs");
            owner.stockCommandStorage(f.world).write("minecraft","peer",new CompoundTag(Map.of("n",new IntTag(2))));
            var frames=RescueJournalFrames.read(Files.readAllBytes(f.journal)).batches();check(frames.size()==2&&frames.get(1).sequence()==2,"postmove reissue fenced later actual saver or duplicated initial frame");
        }
        var bytes=new HashMap<Path,Long>();var forces=new HashMap<Path,Integer>();
        for(var event:RecordingFile.readAllEvents(jfr)){
            if(!event.getEventType().getName().equals("jdk.FileWrite")&&!event.getEventType().getName().equals("jdk.FileForce"))continue;
            var path=Path.of(event.getString("path")).toAbsolutePath().normalize();
            if(event.getEventType().getName().equals("jdk.FileForce")){if(temps.contains(path)||path.equals(f.journal)||path.equals(f.target.getParent()))check(event.getBoolean("metaData"),"actual force was data-only");forces.merge(path,1,Integer::sum);}
            else bytes.merge(path,event.getLong("bytesWritten"),Long::sum);
        }
        for(var temp:temps)check(bytes.getOrDefault(temp,0L)==intended.get().length&&forces.getOrDefault(temp,0)==1,"not a complete fresh physical stage/force");
        check(forces.getOrDefault(f.journal,0)==1,"duplicate/missing actual journal force");
        if(!System.getProperty("os.name","").startsWith("Windows"))check(forces.getOrDefault(f.target.getParent(),0)==1,"final actual directory force missing");
        Files.delete(f.target);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20)){
            var saver=owner.prepareStockRandomSequences();var data=saver.values();check(data.packed().equals(expected)&&!data.dirty(),"cold exact RNG state differs");saver.checkpoint();
            check(Arrays.equals(intended.get(),Files.readAllBytes(f.target)),"cold clean checkpoint rewrote saved state");
        }
    }
    private static void refused(Fixture f,String mode)throws Exception{
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var attempts=new ArrayList<String>();var intended=new AtomicReference<byte[]>();var durable=new AtomicReference<byte[]>();var foreign=new AtomicReference<Path>();
        try{
            var saver=owner.prepareStockRandomSequences();var data=saver.values();data.draw(NAME,1000);var expected=data.packed();
            saver.observeReissue(new WorldTimeFiles.RandomSequenceReissueWitness(){
                public void beforeMove(int attempt,Path temp,Path target,byte[] raw)throws IOException{
                    attempts.add("MOVE:"+attempt);intended.set(raw);durable.set(journal(f,raw));
                    if(mode.equals("uncertain-move")){
                        Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                        throw new IOException("Resource temporarily unavailable");
                    }
                }
                public void beforeDirectorySync(int attempt,Path former,Path target,byte[] raw)throws IOException{
                    attempts.add("SYNC:"+attempt);check(Files.notExists(former)&&Arrays.equals(raw,Files.readAllBytes(target))&&data.dirty(),"actual completed target not exact before refusal");
                    if(attempt==1)switch(mode){
                        case "permanent-sync" -> throw new IOException("permanent directory sync I/O failure");
                        case "target-edited" -> {byte[] bad=raw.clone();bad[bad.length-1]^=1;Files.write(target,bad,StandardOpenOption.TRUNCATE_EXISTING);}
                        case "target-replaced" -> {Files.move(target,target.resolveSibling("moved.dat"));Files.write(target,raw,StandardOpenOption.CREATE_NEW);}
                        case "stage-reappeared" -> {Files.write(former,raw,StandardOpenOption.CREATE_NEW);foreign.set(former);}
                        case "target-removed" -> Files.delete(target);
                    }
                    throw new IOException("Resource temporarily unavailable");
                }
            });
            try{saver.checkpoint();throw new AssertionError("unsafe moved save reissue accepted "+mode);}catch(IOException expectedFailure){}
            List<String> want=mode.equals("second-sync")?List.of("MOVE:1","SYNC:1","MOVE:2","SYNC:2"):
                    mode.equals("uncertain-move")?List.of("MOVE:1"):List.of("MOVE:1","SYNC:1");
            check(attempts.equals(want)&&data.dirty()&&data.packed().equals(expected),"unsafe repeated/early moved receipt "+mode);
            if(mode.equals("target-removed"))check(Files.notExists(f.target),"removed moved target spuriously recreated");
            else if(mode.equals("target-edited")){var raw=intended.get().clone();raw[raw.length-1]^=1;check(Arrays.equals(raw,Files.readAllBytes(f.target)),"divergent moved target overwritten");}
            else check(Arrays.equals(intended.get(),Files.readAllBytes(f.target)),"already moved exact target lost after refused receipt");
            if(foreign.get()!=null)check(Arrays.equals(intended.get(),Files.readAllBytes(foreign.get())),"reappeared foreign stage deleted");
            try{owner.checkpointDrainedRescue();throw new AssertionError("failed moved source retired");}catch(IOException expectedFailure){}
            try{saver.checkpoint();throw new AssertionError("failed moved owner accepted later save");}catch(IOException expectedFailure){}
            check(Arrays.equals(durable.get(),Files.readAllBytes(f.journal)),"failed moved source journal changed");
        }finally{try{owner.close();throw new AssertionError("failed moved owner closed healthy");}catch(IOException expected){}}
    }
    private static void actualPermission(Fixture f)throws Exception{
        var parent=f.target.getParent();if(!Files.getFileStore(parent).supportsFileAttributeView("posix"))return;
        var initial=Files.getPosixFilePermissions(parent);var denied=EnumSet.copyOf(initial);denied.remove(PosixFilePermission.OWNER_READ);denied.remove(PosixFilePermission.GROUP_READ);denied.remove(PosixFilePermission.OTHERS_READ);
        Files.setPosixFilePermissions(parent,denied);boolean supported=!Files.isReadable(parent);Files.setPosixFilePermissions(parent,initial);if(!supported)return;
        var owner=SavedWorldStart.openWithRescueJournal(f.world,f.logs,"world",16L<<20);var syncs=new AtomicInteger();var exact=new AtomicReference<byte[]>();
        try{
            var saver=owner.prepareStockRandomSequences();saver.values().draw(NAME,1000);
            saver.observeReissue(new WorldTimeFiles.RandomSequenceReissueWitness(){
                public void beforeMove(int attempt,Path temp,Path target,byte[] raw)throws IOException{exact.set(raw);journal(f,raw);}
                public void beforeDirectorySync(int attempt,Path former,Path target,byte[] raw)throws IOException{syncs.incrementAndGet();Files.setPosixFilePermissions(parent,denied);}
            });
            try{saver.checkpoint();throw new AssertionError("actual denied directory sync accepted");}catch(IOException expected){}
            finally{Files.setPosixFilePermissions(parent,initial);}
            check(syncs.get()==1&&saver.values().dirty()&&Arrays.equals(exact.get(),Files.readAllBytes(f.target)),"actual permanent sync refusal target/receipt changed");
            journal(f,exact.get());System.out.println("actual POSIX postmove directory-open refusal observed and fenced");
        }finally{Files.setPosixFilePermissions(parent,initial);try{owner.close();throw new AssertionError("actual failed sync owner closed healthy");}catch(IOException expected){}}
    }
    private static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
}
