package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3121 / CAL-2953: exact ordinary timed file recovery owner.
 * Covers the earlier known missing level/UUID backup branch and
 * the separate complete existing level/rule/clock + typed file
 * cohort. No backup publication, provider or player session. */
final class TimedPlayerBackupRecovery {
    private TimedPlayerBackupRecovery(){}
    private record Image(byte[] bytes,FileTime time,Object key){}
    /** Present and absent primaries are separate native source choices,
     * never inferred again following a partial publication. The prior
     * present body's digest and original precise time remain available
     * after its name has been replaced by the intended journal bytes. */
    private record PrimaryProof(FileTime time,String digest) {
        String encoded(){
            var at=time.toInstant();
            return "primary:"+at.getEpochSecond()+":"+at.getNano()+":"+digest;
        }
        static PrimaryProof parse(String encoded)throws IOException{
            try{
                String[] fields=encoded.split(":",-1);
                if(fields.length!=4||!fields[0].equals("primary")||!fields[3].matches("[0-9a-f]{64}"))
                    throw new IllegalArgumentException();
                var proof=new PrimaryProof(FileTime.from(Instant.ofEpochSecond(Long.parseLong(fields[1]),Integer.parseInt(fields[2]))),fields[3]);
                if(!proof.encoded().equals(encoded))throw new IllegalArgumentException();
                return proof;
            }catch(RuntimeException invalid){throw new IOException("invalid native timed present primary witness",invalid);}
        }
        boolean matches(Image image){return time.equals(image.time)&&digest.equals(SavedWorldWritePlan.digest(image.bytes));}
    }
    private record Row(String key,Path primary,Path source,Image observed,byte[] intended,
                       boolean retained,boolean existing,PrimaryProof primaryProof) {
        boolean wasPresent(){return primaryProof!=null;}
    }
    record Cut(RescueJournalPlan.Plan plan,List<Row> rows,Image previousLevel,Map<Path,Object> parents) {
        Cut {rows=List.copyOf(rows);parents=Map.copyOf(parents);}
        int changed(){return (int)rows.stream().filter(row->!row.retained&&!row.existing).count();}
    }

    static boolean selected(Path world,RescueJournalPlan.Plan source,StockRescueReplay.TimedSelection selection)throws IOException{
        if(source.timedExactFileCohort())return true;
        if(selection!=null)return selection.backupPlayers();
        if(!source.timedBackupPlayerEligible())return false;
        boolean missing=false;
        for(var row:source.files()){
            boolean absent=attributes(world.resolve(row.key()))==null;
            if(!source.timedBackupLevel()&&!absent)return false;
            missing|=absent;
        }
        return missing;
    }

    static Cut prepare(Path world,RescueJournalPlan.Plan source,StockRescueReplay.TimedSelection selection)throws IOException{
        boolean cohort=source.timedExactFileCohort();
        if(!cohort&&!source.timedBackupPlayerEligible())throw new IOException("native timed exact source is not a complete ordinary known saver");
        if(cohort&&selection!=null&&selection.backupPlayers())throw new IOException("native timed current cohort cannot choose a backup owner");
        verifyLevel(world,source);
        var rows=new ArrayList<Row>();var older=new ArrayList<String>();var digests=new LinkedHashMap<String,String>();
        var parents=new LinkedHashMap<Path,Object>();
        Image previousLevel=null;
        if(cohort){
            previousLevel=stable(world.resolve(RescueJournalPlan.CLOCK_BACKUP));
            RescueJournalPlan.validateTimedFile(RescueJournalPlan.CLOCK_LEVEL,previousLevel.bytes);
            String expected=RescueJournalPlan.retainedObservationDigest(previousLevel.time,previousLevel.bytes);
            if(!source.timedClockBackupDigest().equals(SavedWorldWritePlan.digest(previousLevel.bytes))
                    ||selection!=null&&!expected.equals(selection.fileDigests().get(RescueJournalPlan.CLOCK_BACKUP)))
                throw new IOException("native timed current cohort prior level backup changed");
            digests.put(RescueJournalPlan.CLOCK_BACKUP,expected);
        }
        boolean missing=false;
        for(var row:source.files()){
            Path primary=world.resolve(row.key()),backup=primary.resolveSibling(primary.getFileName()+"_old");
            requireParents(world,primary.getParent());
            if(cohort)for(Path path=primary.getParent();path!=null&&path.startsWith(world);path=path.getParent()){
                var attr=attributes(path);
                if(attr==null||!attr.isDirectory()||attr.fileKey()==null)throw new IOException("native timed current cohort requires exact parent identity: "+path);
                var before=parents.putIfAbsent(path,attr.fileKey());
                if(before!=null&&!before.equals(attr.fileKey()))throw new IOException("native timed current cohort parent changed: "+path);
            }
            String witness=selection==null?null:selection.fileDigests().get(row.key());
            if(selection!=null&&witness==null)throw new IOException("native timed UUID backup source witness absent: "+row.key());
            boolean present=selection==null?attributes(primary)!=null:witness.startsWith("primary:");
            if(cohort&&!present)throw new IOException("native timed current cohort requires exact existing primary: "+row.key());
            if(present&&!cohort&&!source.timedBackupLevel())throw new IOException("native timed UUID-only backup source requires all original primaries absent");
            missing|=!present;
            Path observedPath=present?primary:backup;
            Image observed=stable(observedPath);
            RescueJournalPlan.validateTimedFile(row.key(),observed.bytes);
            PrimaryProof proof=present?(selection==null?new PrimaryProof(observed.time,SavedWorldWritePlan.digest(observed.bytes)):PrimaryProof.parse(witness)):null;
            boolean retained=(present?proof.time:observed.time).toMillis()>source.timedWitness().modifiedMillis();
            boolean level=row.key().equals(RescueJournalPlan.CLOCK_LEVEL);
            String prior=level?(cohort?source.timedClockBackupDigest():source.timedPlayerLevelPrior()):source.timedFilePriors().get(row.key());
            String latest=SavedWorldWritePlan.digest(row.payload());
            String expected=retained?latest:prior;
            if(level&&cohort&&(!retained||!RescueJournalPlan.timedClockLevelIdentity(previousLevel.bytes).equals(RescueJournalPlan.timedClockLevelIdentity(row.payload()))))
                throw new IOException("native timed current cohort requires exact later level and immutable prior backup");
            if(level&&!RescueJournalPlan.timedClockLevelIdentity(observed.bytes).equals(RescueJournalPlan.timedClockLevelIdentity(row.payload())))
                throw new IOException("native timed backup level changes immutable current world metadata");
            if(expected==null||!expected.equals(present?proof.digest:SavedWorldWritePlan.digest(observed.bytes)))
                throw new IOException("native timed UUID source is not the exact chosen journal body: "+row.key());
            boolean existing;
            String digest;
            if(present){
                // The source is the primary name, as in native world_file.
                // Neither an unrelated backup nor its timestamp authorizes
                // this row. An older present body must differ from latest,
                // so a resumed read of latest has an unambiguous archive obligation.
                if(!retained&&prior.equals(latest))throw new IOException("native timed present primary has ambiguous prior/latest body: "+row.key());
                existing=!retained&&!proof.matches(observed)&&latest.equals(SavedWorldWritePlan.digest(observed.bytes));
                if(!proof.matches(observed)&&(selection==null||!existing))
                    throw new IOException("native timed present primary changed from original/intended source: "+row.key());
                digest=proof.encoded();
            }else{
                var current=attributes(primary);
                if(current!=null&&(selection==null||retained||!Arrays.equals(stable(primary).bytes,row.payload())))
                    throw new IOException("native timed UUID backup branch requires absent or already intended restored primary: "+row.key());
                existing=current!=null;
                digest=RescueJournalPlan.retainedObservationDigest(observed.time,observed.bytes);
            }
            if(selection!=null&&(!digest.equals(witness)||retained!=selection.older().contains(row.key())))
                throw new IOException("native timed UUID source selection/time/body differs: "+row.key());
            digests.put(row.key(),digest);if(retained)older.add(row.key());
            rows.add(new Row(row.key(),primary,observedPath,observed,row.payload(),retained,existing,proof));
        }
        if(!cohort&&!missing)throw new IOException("native timed mixed replacement requires an actual originally absent primary");
        if(selection!=null&&!Set.copyOf(older).equals(selection.older()))
            throw new IOException("native timed UUID backup retained set differs");
        var cut=new Cut((cohort?source:source.withTimedBackupPlayers()).withOlder(older).withTimedFiles(digests),rows,previousLevel,parents);
        verify(world,cut,Set.of(),Map.of(),false);return cut;
    }

    private static void verifyLevel(Path world,RescueJournalPlan.Plan source)throws IOException{
        StorageProviderPin.requireAnvil(world);
        if(!source.timedWitness().equals(RescuePastMarks.requireTimed(world,source.timedWitness().name())))
            throw new IOException("native timed UUID backup mark changed");
        // The mixed half-replacement has its level/backup row in
        // the exact scope. The complete-current branch has both an
        // exact retained level row and the independent observed prior
        // backup. Both are rechecked with every other selected file.
        if(source.timedBackupLevel()||source.timedExactFileCohort())return;
        var image=stable(world.resolve("level.dat"));
        if(!source.timedPlayerBaseLevel().equals(SavedWorldWritePlan.digest(image.bytes)))
            throw new IOException("native timed UUID backup requires existing exact current journal level");
        try{LevelDatFile.readCurrent(world);}
        catch(IllegalArgumentException invalid){throw new IOException("native timed UUID backup level metadata is not current",invalid);}
    }

    private static void verify(Path world,Cut cut,Set<String> published,Map<String,Image> renewed,boolean completed)throws IOException{
        verifyLevel(world,cut.plan);
        for(var parent:cut.parents.entrySet()){
            var attr=attributes(parent.getKey());
            if(attr==null||!attr.isDirectory()||!parent.getValue().equals(attr.fileKey()))
                throw new IOException("native timed current cohort parent identity changed: "+parent.getKey());
        }
        if(cut.previousLevel!=null&&!same(cut.previousLevel,stable(world.resolve(RescueJournalPlan.CLOCK_BACKUP))))
            throw new IOException("native timed current cohort prior level backup bytes/time/identity changed");
        for(var row:cut.rows){
            requireParents(world,row.primary.getParent());
            Image now=stable(row.source);
            boolean intended=!row.retained&&(row.existing||completed||published.contains(row.key));
            if(row.wasPresent()){
                if((intended&&!Arrays.equals(now.bytes,row.intended))||!same(renewed.getOrDefault(row.key,row.observed),now))
                    throw new IOException("native timed present primary bytes/time/identity changed: "+row.key);
            }else{
                if(!same(row.observed,now))
                    throw new IOException("native timed UUID backup bytes/time/identity changed: "+row.key);
                var current=attributes(row.primary);
                if(intended?(current==null||!Arrays.equals(stable(row.primary).bytes,row.intended)):current!=null)
                    throw new IOException("native timed UUID backup primary changed: "+row.key);
            }
        }
    }

    /** Actual archived original backup is observed, never an intended
     * .dat_old replacement or a primary before-image that did not exist. */
    static void verifyArchive(Path world,Path replaced,RescueJournalPlan.Plan source,
                              StockRescueReplay.TimedSelection selection,boolean completed)throws IOException{
        var cut=prepare(world,source,selection);
        for(var row:cut.rows){
            String keptKey=row.wasPresent()?row.key:row.key+"_old";
            String otherKey=row.wasPresent()?row.key+"_old":row.key;
            if(archivePath(replaced,otherKey)!=null)
                throw new IOException("native timed replacement has unexpected kept non-source name: "+otherKey);
            Path kept=archivePath(replaced,keptKey);
            String expected=row.wasPresent()?row.primaryProof.digest:SavedWorldWritePlan.digest(row.observed.bytes);
            if((completed||row.existing)&&kept==null
                    ||kept!=null&&!expected.equals(SavedWorldWritePlan.digest(stable(kept).bytes)))
                throw new IOException("native timed UUID source original archive differs: "+keptKey);
        }
        verify(world,cut,Set.of(),Map.of(),completed);
    }

    static int apply(Path world,Cut cut,StockRescueReplay.BeforeWrite before,boolean retiring)throws IOException{
        var published=new HashSet<String>();var renewed=new HashMap<String,Image>();int count=0;
        for(var row:cut.rows){
            // Keep exactly the original selected source name. A present
            // earlier primary has its own before-image; an absent one
            // keeps only its actual observed backup. Never move either backup.
            if(before!=null)before.keep(row.source);
            verify(world,cut,published,renewed,false);
            if(row.retained){
                // D2667/CAL-2953: a readable later PRIMARY may merely
                // appear durable following a failed sync. Native
                // write_again reissues it; a missing primary with a
                // retained backup has no such write. Keep the persisted
                // exact original selection/time even across our reissue.
                if(retiring&&row.wasPresent()){
                    verifyWritable(row.primary,row.observed.bytes);
                    Path stage=stage(row.primary,row.intended,row.primaryProof.time,true);
                    try{
                        Image replacement=stable(stage);
                        verify(world,cut,published,renewed,false);
                        verifyWritable(row.primary,row.observed.bytes);
                        MetadataPublication.moveWithRetry(stage,row.primary);
                        MetadataPublication.syncMoved(row.primary);
                        if(!same(replacement,stable(row.primary)))throw new IOException("native timed retained reissue changed: "+row.key);
                        renewed.put(row.key,replacement);
                    }finally{Files.deleteIfExists(stage);}
                    verify(world,cut,published,renewed,false);
                }
                continue;
            }
            if(!row.existing){
                if(row.wasPresent())verifyWritable(row.primary,row.observed.bytes);
                Path stage=stage(row.primary,row.intended,null,row.wasPresent());
                try{
                    Image replacement=row.wasPresent()?stable(stage):null;
                    verify(world,cut,published,renewed,false);
                    // The existing exclusive owner may replace only the
                    // exact proven earlier primary. Absent primaries retain
                    // the old no-replace publication fence.
                    if(row.wasPresent()){
                        verifyWritable(row.primary,row.observed.bytes);
                        MetadataPublication.moveWithRetry(stage,row.primary);
                    }else MetadataPublication.moveWithRetry(stage,row.primary,(from,to)->Files.move(from,to));
                    MetadataPublication.syncMoved(row.primary);
                    if(replacement!=null){
                        if(!same(replacement,stable(row.primary)))throw new IOException("native timed exact primary publication changed: "+row.key);
                        renewed.put(row.key,replacement);
                    }
                    published.add(row.key);count++;
                }finally{Files.deleteIfExists(stage);}
            }
            verify(world,cut,published,renewed,false);
        }
        verify(world,cut,published,renewed,true);
        if(retiring){
            // A previous failure could have left the intended bytes readable
            // but not durable. Reissue an already-published exact primary,
            // not the read-only .dat_old.
            for(var row:cut.rows)if(!row.retained&&row.existing){
                verify(world,cut,published,renewed,true);
                verifyWritable(row.primary,row.intended);
                Path stage=stage(row.primary,row.intended,null,true);
                try{
                    Image replacement=row.wasPresent()?stable(stage):null;
                    verify(world,cut,published,renewed,true);
                    verifyWritable(row.primary,row.intended);
                    MetadataPublication.moveWithRetry(stage,row.primary);
                    MetadataPublication.syncMoved(row.primary);
                    if(replacement!=null){
                        if(!same(replacement,stable(row.primary)))throw new IOException("native timed exact primary reissue changed: "+row.key);
                        renewed.put(row.key,replacement);
                    }
                }finally{Files.deleteIfExists(stage);}
            }
            var directories=new TreeSet<Path>(Comparator.comparingInt(Path::getNameCount).reversed().thenComparing(Comparator.naturalOrder()));
            for(var row:cut.rows)if(!row.retained)for(Path p=row.primary.getParent();p!=null&&p.startsWith(world);p=p.getParent())directories.add(p);
            for(Path p:directories)RescueFilesystem.syncDirectory(p);
        }
        verify(world,cut,published,renewed,true);
        return count;
    }

    /** Private copy carries only the exact selected source times. */
    static Map<String,FileTime> copyTimes(Path world,RescueJournalPlan.Plan source,
                                         StockRescueReplay.TimedSelection selection)throws IOException{
        var cut=prepare(world,source,selection);var times=new LinkedHashMap<String,FileTime>();
        for(var row:cut.rows)times.put(row.wasPresent()?row.key:row.key+"_old",row.observed.time);
        if(cut.previousLevel!=null)times.put(RescueJournalPlan.CLOCK_BACKUP,cut.previousLevel.time);
        return times;
    }

    private static void verifyWritable(Path path,byte[] exact)throws IOException{
        // Native replace_file must first open the existing file for
        // writing. A writable parent never authorizes skipping that
        // refusal by atomically replacing a read-only primary.
        new WorldTimeFiles.Image(path,exact,SavedWorldWritePlan.digest(exact)).verifyWritable();
    }
    private static Path stage(Path path,byte[] bytes,FileTime time,boolean existing)throws IOException{
        Path temp=Files.createTempFile(path.getParent(),".calcite-rescue-player-",".part");
        try(var out=FileChannel.open(temp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
            var data=ByteBuffer.wrap(bytes);
            while(data.hasRemaining())if(out.write(data)<=0)throw new IOException("native timed known backup primary staging stalled");
            if(existing)try{Files.setPosixFilePermissions(temp,Files.getPosixFilePermissions(path,NOFOLLOW_LINKS));}
            catch(UnsupportedOperationException ignored){}
            if(time!=null)Files.setLastModifiedTime(temp,time);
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
