package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3121: missing primary and exact known UUID backup, optionally
 * one actual immutable level metadata owner, in one ordinary timed
 * saver. No backup publication or player session. */
final class TimedPlayerBackupRecovery {
    private TimedPlayerBackupRecovery(){}
    private record Image(byte[] bytes,FileTime time,Object key){}
    private record Row(String key,Path primary,Path backup,Image original,byte[] intended,boolean retained,boolean existing){}
    record Cut(RescueJournalPlan.Plan plan,List<Row> rows) {
        Cut {rows=List.copyOf(rows);}
        int changed(){return (int)rows.stream().filter(row->!row.retained&&!row.existing).count();}
    }

    static boolean selected(Path world,RescueJournalPlan.Plan source,StockRescueReplay.TimedSelection selection)throws IOException{
        if(selection!=null)return selection.backupPlayers();
        if(!source.timedBackupPlayerEligible())return false;
        for(var row:source.files())if(attributes(world.resolve(row.key()))!=null)return false;
        return true;
    }

    static Cut prepare(Path world,RescueJournalPlan.Plan source,StockRescueReplay.TimedSelection selection)throws IOException{
        if(!source.timedBackupPlayerEligible())throw new IOException("native timed UUID backup source is not a complete ordinary known player saver");
        verifyLevel(world,source);
        var rows=new ArrayList<Row>();var older=new ArrayList<String>();var digests=new LinkedHashMap<String,String>();
        for(var row:source.files()){
            Path primary=world.resolve(row.key()),backup=primary.resolveSibling(primary.getFileName()+"_old");
            requireParents(world,primary.getParent());
            var old=stable(backup);
            RescueJournalPlan.validateTimedFile(row.key(),old.bytes);
            boolean retained=old.time.toMillis()>source.timedWitness().modifiedMillis();
            boolean level=row.key().equals(RescueJournalPlan.CLOCK_LEVEL);
            String expected=retained?SavedWorldWritePlan.digest(row.payload()):level?source.timedPlayerLevelPrior():source.timedPlayerPriors().get(row.key());
            if(level&&!RescueJournalPlan.timedClockLevelIdentity(old.bytes).equals(RescueJournalPlan.timedClockLevelIdentity(row.payload())))
                throw new IOException("native timed backup level changes immutable current world metadata");
            if(expected==null||!expected.equals(SavedWorldWritePlan.digest(old.bytes)))
                throw new IOException("native timed UUID backup is not the exact chosen journal body: "+row.key());
            var current=attributes(primary);
            if(current!=null&&(selection==null||retained||!Arrays.equals(stable(primary).bytes,row.payload())))
                throw new IOException("native timed UUID backup branch requires absent or already intended restored primary: "+row.key());
            String digest=RescueJournalPlan.retainedObservationDigest(old.time,old.bytes);
            if(selection!=null&&(!digest.equals(selection.fileDigests().get(row.key()))||retained!=selection.older().contains(row.key())))
                throw new IOException("native timed UUID backup selection/time/body differs: "+row.key());
            digests.put(row.key(),digest);if(retained)older.add(row.key());
            rows.add(new Row(row.key(),primary,backup,old,row.payload(),retained,current!=null));
        }
        if(selection!=null&&!Set.copyOf(older).equals(selection.older()))
            throw new IOException("native timed UUID backup retained set differs");
        var cut=new Cut(source.withTimedBackupPlayers().withOlder(older).withTimedFiles(digests),rows);
        verify(world,cut,Set.of(),false);return cut;
    }

    private static void verifyLevel(Path world,RescueJournalPlan.Plan source)throws IOException{
        StorageProviderPin.requireAnvil(world);
        if(!source.timedWitness().equals(RescuePastMarks.requireTimed(world,source.timedWitness().name())))
            throw new IOException("native timed UUID backup mark changed");
        // In the mixed native half-replacement cut the current primary
        // may legitimately be absent; its exact known backup is instead
        // a row of this same immutable scope, rechecked with every UUID.
        if(source.timedBackupLevel())return;
        var image=stable(world.resolve("level.dat"));
        if(!source.timedPlayerBaseLevel().equals(SavedWorldWritePlan.digest(image.bytes)))
            throw new IOException("native timed UUID backup requires existing exact current journal level");
        try{LevelDatFile.readCurrent(world);}
        catch(IllegalArgumentException invalid){throw new IOException("native timed UUID backup level metadata is not current",invalid);}
    }

    private static void verify(Path world,Cut cut,Set<String> published,boolean completed)throws IOException{
        verifyLevel(world,cut.plan);
        for(var row:cut.rows){
            requireParents(world,row.primary.getParent());
            Image now=stable(row.backup);
            if(!same(row.original,now))
                throw new IOException("native timed UUID backup bytes/time/identity changed: "+row.key);
            var current=attributes(row.primary);
            boolean mustExist=!row.retained&&(row.existing||completed||published.contains(row.key));
            if(mustExist?(current==null||!Arrays.equals(stable(row.primary).bytes,row.intended)):current!=null)
                throw new IOException("native timed UUID backup primary changed: "+row.key);
        }
    }

    /** Actual archived original backup is observed, never an intended
     * .dat_old replacement or a primary before-image that did not exist. */
    static void verifyArchive(Path world,Path replaced,RescueJournalPlan.Plan source,
                              StockRescueReplay.TimedSelection selection,boolean completed)throws IOException{
        var cut=prepare(world,source,selection);
        for(var row:cut.rows){
            Path kept=replaced.resolve(row.key+"_old");
            if(archivePath(replaced,row.key)!=null)
                throw new IOException("native timed absent UUID primary has unexpected kept primary: "+row.key);
            Path old=archivePath(replaced,row.key+"_old");
            if((completed||row.existing)&&old==null
                    ||old!=null&&!Arrays.equals(stable(old).bytes,row.original.bytes))
                throw new IOException("native timed UUID backup original archive differs: "+kept);
        }
        verify(world,cut,Set.of(),completed);
    }

    static int apply(Path world,Cut cut,StockRescueReplay.BeforeWrite before,boolean retiring)throws IOException{
        var published=new HashSet<String>();int count=0;
        for(var row:cut.rows){
            // Keep the read-only backup before the absent primary may be created.
            if(before!=null)before.keep(row.backup);
            verify(world,cut,published,false);
            if(row.retained)continue;
            if(!row.existing){
                Path stage=stage(row.primary,row.intended);
                try{
                    verify(world,cut,published,false);
                    // Exclusive no-replace publication of the already forced
                    // same-directory staged stock primary. Never move the backup.
                    MetadataPublication.moveWithRetry(stage,row.primary,(from,to)->Files.move(from,to));
                    MetadataPublication.syncMoved(row.primary);
                    published.add(row.key);count++;
                }finally{Files.deleteIfExists(stage);}
            }
            verify(world,cut,published,false);
        }
        verify(world,cut,published,true);
        if(retiring){
            // A previous failure could have left the intended bytes readable
            // but not durable. Reissue an already-published exact primary,
            // not the read-only .dat_old.
            for(var row:cut.rows)if(!row.retained&&row.existing){
                verify(world,cut,published,true);
                Path stage=stage(row.primary,row.intended);
                try{
                    verify(world,cut,published,true);
                    MetadataPublication.moveWithRetry(stage,row.primary);
                    MetadataPublication.syncMoved(row.primary);
                }finally{Files.deleteIfExists(stage);}
            }
            var directories=new TreeSet<Path>(Comparator.comparingInt(Path::getNameCount).reversed().thenComparing(Comparator.naturalOrder()));
            for(var row:cut.rows)if(!row.retained)for(Path p=row.primary.getParent();p!=null&&p.startsWith(world);p=p.getParent())directories.add(p);
            for(Path p:directories)RescueFilesystem.syncDirectory(p);
        }
        verify(world,cut,published,true);
        return count;
    }

    /** Private copy carries only these witnessed backup times. */
    static Map<String,FileTime> copyTimes(Path world,RescueJournalPlan.Plan source,
                                         StockRescueReplay.TimedSelection selection)throws IOException{
        var cut=prepare(world,source,selection);var times=new LinkedHashMap<String,FileTime>();
        for(var row:cut.rows)times.put(row.key+"_old",row.original.time);
        return times;
    }

    private static Path stage(Path path,byte[] bytes)throws IOException{
        Path temp=Files.createTempFile(path.getParent(),".calcite-rescue-player-",".part");
        try(var out=FileChannel.open(temp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
            var data=ByteBuffer.wrap(bytes);
            while(data.hasRemaining())if(out.write(data)<=0)throw new IOException("native timed known backup primary staging stalled");
            out.force(true);return temp;
        }catch(IOException failure){try{Files.deleteIfExists(temp);}catch(IOException cleanup){failure.addSuppressed(cleanup);}throw failure;}
    }
    private static boolean same(Image first,Image second){
        return first.time.equals(second.time)&&Objects.equals(first.key,second.key)&&Arrays.equals(first.bytes,second.bytes);
    }
    private static Image stable(Path path)throws IOException{
        var before=attributes(path);
        if(before==null||!before.isRegularFile()||before.size()==0)
            throw new IOException("native timed UUID backup requires nonempty regular input: "+path);
        StockRescueReplay.requireUnshared(path);
        byte[] bytes;
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){bytes=AnvilCompression.readBounded(in,AnvilCompression.MAX_COMPRESSED_BYTES);}
        var after=attributes(path);
        if(after==null||!after.isRegularFile()||before.size()!=bytes.length||before.size()!=after.size()
                ||!before.lastModifiedTime().equals(after.lastModifiedTime())||!Objects.equals(before.fileKey(),after.fileKey()))
            throw new IOException("native timed UUID backup input changed during read: "+path);
        return new Image(bytes,before.lastModifiedTime(),before.fileKey());
    }
    private static void requireParents(Path world,Path at)throws IOException{
        for(Path p=at;p!=null&&p.startsWith(world);p=p.getParent()){
            var attr=attributes(p);if(attr==null||!attr.isDirectory())throw new IOException("native timed UUID backup requires existing ordinary folders: "+p);
        }
    }
    private static BasicFileAttributes attributes(Path p)throws IOException{
        try{return Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return null;}
    }
    private static Path archivePath(Path replaced,String key)throws IOException{
        Path p=replaced;for(String part:key.split("/")){
            var attrs=attributes(p);
            if(attrs==null)return null;
            if(!attrs.isDirectory())throw new IOException("unsafe native UUID backup archive path: "+p);
            p=p.resolve(part);
        }
        var attrs=attributes(p);
        if(attrs==null)return null;
        if(!attrs.isRegularFile())throw new IOException("unsafe native UUID backup archive image: "+p);
        return p;
    }
}
