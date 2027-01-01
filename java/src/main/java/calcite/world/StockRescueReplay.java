package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Anvil journal replay for offline copies and exclusive startup. Each affected region is staged
 * separately; replay is not an atomic transaction across regions.
 */
final class StockRescueReplay implements AutoCloseable {
    private final Path world;
    private final FileChannel channel;
    private final FileLock lease;
    private boolean uncertain;

    record Applied(int files, int records) {}
    record LargeTerrain(String key,boolean restoredOlder) {
        String notice(){return (key.contains("/entities/")?"Rescue entity chunk exceeds inflated size limit: ":"Rescue terrain exceeds inflated size limit: ")+key+
                (restoredOlder?"; restored the latest readable journal record":"; left as saved");}
    }
    record Report(Applied applied,List<LargeTerrain> oversized,List<String> older) {
        Report { oversized=List.copyOf(oversized); older=List.copyOf(older); }
    }
    record Preview(long batches, long tick, long tornBytes, int files, int records, int newRegions,
                   List<LargeTerrain> oversized,List<String> older,RescuePastMarks.Timed timedWitness,Map<String,String> timedFiles,java.util.Set<String> timedOversizedNewer,Map<String,String> oversizedEntityOriginals,boolean timedBackupPlayers) {
        Preview { oversized=List.copyOf(oversized); older=List.copyOf(older); timedFiles=Map.copyOf(timedFiles); timedOversizedNewer=java.util.Set.copyOf(timedOversizedNewer); oversizedEntityOriginals=Map.copyOf(oversizedEntityOriginals); }
    }
    record TimedSelection(RescuePastMarks.Timed witness,java.util.Set<String> older,Map<String,String> fileDigests,java.util.Set<String> oversizedNewer,boolean backupPlayers) {
        TimedSelection(RescuePastMarks.Timed witness,java.util.Set<String> older){this(witness,older,Map.of(),java.util.Set.of(),false);}
        TimedSelection(RescuePastMarks.Timed witness,java.util.Set<String> older,Map<String,String> fileDigests){this(witness,older,fileDigests,java.util.Set.of(),false);}
        TimedSelection(RescuePastMarks.Timed witness,java.util.Set<String> older,Map<String,String> digests,java.util.Set<String> newer){this(witness,older,digests,newer,false);}
        TimedSelection { java.util.Objects.requireNonNull(witness); older=java.util.Set.copyOf(older); fileDigests=Map.copyOf(fileDigests); oversizedNewer=java.util.Set.copyOf(oversizedNewer); }
    }
    private record FileTarget(Path path, byte[] bytes, boolean changed,String beforeDigest,java.nio.file.attribute.FileTime retainedObservationTime) {}
    private record RegionTarget(Path folder, int x, int z) {
        Path path() { return folder.resolve("r." + x + "." + z + ".mca"); }
    }
    private record BeforeSlot(byte[] record,boolean missingExternal) {}
    private record ChunkTarget(ChunkPos position, byte[] beforeDigest, byte[] record, AnvilCompression codec,
                               boolean missingExternal, boolean repointExternal, boolean changed,int beforeTimestamp) {}
    private static byte[] slotDigest(byte[] bytes) {
        if (bytes == null) return null;
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError("SHA-256 required by Java", unavailable);
        }
    }
    private record RegionPlan(boolean missing, List<ChunkTarget> chunks) {
        boolean needsWrite() { return missing || chunks.stream().anyMatch(ChunkTarget::changed); }
    }
    private record OmittedReadOnly(RegionTarget region,ChunkPos position,String digest) {}
    private record DamagedReadOnly(RegionTarget region,String folder,List<RescueJournalPlan.RegionEdit> edits,
                                   DamagedOversizedTerrainObservation.Witness original){
        DamagedReadOnly{edits=List.copyOf(edits);}
    }
    private record Prepared(RescueJournalPlan.Plan plan, List<FileTarget> files, Map<RegionTarget,RegionPlan> regions,
                            List<LargeTerrain> oversized,List<OmittedReadOnly> omittedReadOnly,List<OmittedReadOnly> omittedEntities,
                            List<DamagedReadOnly> damagedReadOnly,String omittedLevelDigest,TimedPlayerBackupRecovery.Cut exactFiles) {}
    @FunctionalInterface interface AfterWrite { void applied(String key) throws IOException; }
    @FunctionalInterface interface BeforeWrite { void keep(Path target) throws IOException; }

    private StockRescueReplay(Path world, FileChannel channel, FileLock lease) {
        this.world = world; this.channel = channel; this.lease = lease;
    }

    static StockRescueReplay lockPrivateCopy(Path path) throws IOException {
        var world = path.toAbsolutePath().normalize();
        requireDirectories(world.getRoot(), world);
        var lock = world.resolve("session.lock");
        requireRegular(lock);
        var channel = FileChannel.open(lock, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
        try {
            var lease = channel.tryLock();
            if (lease == null) throw new IOException("world session.lock is already held");
            return new StockRescueReplay(world, channel, lease);
        } catch (IOException | RuntimeException failure) {
            try { channel.close(); } catch (IOException close) { failure.addSuppressed(close); }
            if (failure instanceof OverlappingFileLockException)
                throw new IOException("world session.lock is already held", failure);
            throw failure;
        }
    }

    /** Replay under the world owner's already held exclusive session lock. */
    static Applied applyOwned(Path world, FileLock lease, String level, Map<String, byte[]> journals,
                              int timestamp) throws IOException {
        return applyOwned(world,lease,level,journals,timestamp,null);
    }

    static Applied applyOwned(Path world,FileLock lease,String level,Map<String,byte[]> journals,
                              int timestamp,BeforeWrite before)throws IOException {
        if (!lease.isValid() || lease.isShared()) throw new IOException("recovery requires an exclusive world lease");
        return applyOwnedReport(world,lease,level,journals,timestamp,before).applied();
    }

    static Report applyOwnedReport(Path world,FileLock lease,String level,Map<String,byte[]> journals,
                                   int timestamp,BeforeWrite before)throws IOException {
        if (!lease.isValid() || lease.isShared()) throw new IOException("recovery requires an exclusive world lease");
        return new StockRescueReplay(world,null,lease).replay(level,journals,timestamp,key->{},true,before);
    }

    static Report applyOwnedTimedReport(Path world,FileLock lease,String level,Map<String,byte[]> journals,
                                        int timestamp,BeforeWrite before,TimedSelection selection)throws IOException {
        if(!lease.isValid()||lease.isShared()||before==null||selection==null)
            throw new IOException("timed written-past recovery requires its held marked attempt");
        return new StockRescueReplay(world,null,lease).replay(level,journals,timestamp,key->{},true,before,selection);
    }

    static Report applyOwnedOversizedEntityReport(Path world,FileLock lease,String level,Map<String,byte[]> journals,
                                                  int timestamp,BeforeWrite before,Map<String,String> originals)throws IOException{
        if(!lease.isValid()||lease.isShared()||before==null||originals==null)
            throw new IOException("oversized entity recovery requires its held marked attempt");
        return new StockRescueReplay(world,null,lease).replay(level,journals,timestamp,key->{},true,before,null,originals);
    }

    /** Validate the ordinary replay strictly before creating an attempt marker. */
    static RescueJournalPlan.Plan attemptPlan(Path world,FileLock lease,String level,Map<String,byte[]> journals)throws IOException {
        if(!lease.isValid()||lease.isShared())throw new IOException("attempt requires an exclusive world lease");
        var ready=prepare(world,level,journals,true,false,true);
        // A no-op with omitted data must still archive its complete original journal;
        // the ordinary no-op retirement deletes logs and cannot be used here.
        return ready.plan.markedPast()||!ready.oversized.isEmpty()||ready.files.stream().anyMatch(FileTarget::changed)
                ||ready.regions.values().stream().anyMatch(RegionPlan::needsWrite)?ready.plan:null;
    }

    /** Observe and force an already published snapshot. A mismatch is not a request to repair live storage. */
    static boolean durableCheckpoint(Path world,FileLock lease,String level,Map<String,byte[]> journals)throws IOException {
        if(!lease.isValid()||lease.isShared())throw new IOException("checkpoint requires an exclusive world lease");
        var ready=prepare(world,level,journals,true);
        if(ready.plan.markedPast())throw new IOException("native written-past mark requires cold recovery");
        if(ready.plan.tornBytes()!=0)throw new IOException("journal is torn at the full-save barrier");
        if(!ready.oversized.isEmpty())return false; // Never retire omitted data at a save barrier.
        if(ready.files.stream().anyMatch(FileTarget::changed)||ready.regions.values().stream().anyMatch(RegionPlan::needsWrite))
            return false;
        new StockRescueReplay(world,null,lease).syncBeforeRetirement(ready,false);
        return true;
    }

    synchronized Applied apply(String level, Map<String, byte[]> journals, int timestamp) throws IOException {
        return apply(level, journals, timestamp, key -> {});
    }

    synchronized Applied apply(String level, Map<String, byte[]> journals, int timestamp, AfterWrite witness)
            throws IOException {
        return replay(level,journals,timestamp,witness,false,null).applied();
    }

    synchronized Report applyReport(String level,Map<String,byte[]> journals,int timestamp)throws IOException {
        return replay(level,journals,timestamp,key->{},false,null);
    }

    synchronized Report applyTimedCopy(String level,Map<String,byte[]> journals,int timestamp,TimedSelection selection)throws IOException{
        return replay(level,journals,timestamp,key->{},false,null,selection);
    }

    synchronized Report applyOversizedEntityCopy(String level,Map<String,byte[]> journals,int timestamp,
                                                   Map<String,String> originals)throws IOException{
        return replay(level,journals,timestamp,key->{},false,null,null,originals);
    }

    private Report replay(String level,Map<String,byte[]> journals,int timestamp,AfterWrite witness,boolean retiring,BeforeWrite before)
            throws IOException {
        return replay(level,journals,timestamp,witness,retiring,before,null);
    }

    private Report replay(String level,Map<String,byte[]> journals,int timestamp,AfterWrite witness,boolean retiring,
                          BeforeWrite before,TimedSelection selection)throws IOException {
        return replay(level,journals,timestamp,witness,retiring,before,selection,null);
    }

    private Report replay(String level,Map<String,byte[]> journals,int timestamp,AfterWrite witness,boolean retiring,
                          BeforeWrite before,TimedSelection selection,Map<String,String> entityOriginals)throws IOException {
        if (!lease.isValid()) throw new IOException("offline replay requires a held session.lock");
        if (uncertain) throw new IOException("replay interrupted: close and inspect the copy before applying again");
        var ready = prepare(world, level, journals, true,before!=null,false,selection,entityOriginals);
        if(ready.plan.unmarkedOversizedEntity()&&entityOriginals==null)
            throw new IOException("native oversized entity recovery requires persisted initial slot witnesses");
        if(ready.plan.timedWitness()!=null&&selection==null)
            throw new IOException("native timed written-past recovery requires persisted selection");
        if(retiring&&before==null&&ready.plan.markedPast())
            throw new IOException("native written-past mark requires a marked recovery that archives its journal");
        if(retiring&&before==null&&!ready.oversized.isEmpty())
            throw new IOException("oversized terrain requires a marked recovery that archives its journal");
        if(ready.exactFiles()!=null){
            if(selection==null||!selection.backupPlayers()&&!ready.plan.timedExactFileCohort()||retiring&&before==null)
                throw new IOException("native timed exact files require persisted marked owner selection");
            uncertain=true;
            int restored=TimedPlayerBackupRecovery.apply(world,ready.exactFiles(),before,retiring);
            uncertain=false;return new Report(new Applied(restored,0),List.of(),ready.plan.older());
        }
        var files = ready.files;
        var regions = ready.regions;

        int fileWrites = 0, recordWrites = 0;
        var publishedTimedOversizedFiles=new java.util.HashSet<Path>();
        var publishedOversizedEntityRegions=new java.util.HashSet<RegionTarget>();
        var publishedTimedNamedRegions=new java.util.HashSet<RegionTarget>();
        // The original's ordinary path writes files first, then region folders.
        // A partial exception leaves the private copy uncertain; the journal is untouched.
        uncertain = true;
        if(!ready.damagedReadOnly.isEmpty()){
            verifyPendingOversizedEntities(ready,publishedOversizedEntityRegions);
            if(retiring)for(var row:ready.damagedReadOnly)keepWithDamagedObservation(ready,before,row.region().path());
        }
        for (var row : files) {
            if (row.changed) {
                replayDirectories(world, row.path.getParent(), true);
                if (attributesIfPresent(row.path) != null) requireRegular(row.path);
                if(row.beforeDigest()!=null&&!row.beforeDigest().equals(SavedWorldWritePlan.digest(read(row.path))))
                    throw new IOException("native timed written-past current file changed after preflight: "+row.path);
                if(before!=null)keepWithDamagedObservation(ready,before,row.path);
                if(ready.plan.timedClockBackupDigest()!=null){
                    verifyClockBackup(world,ready.plan,true);
                    if(row.beforeDigest()==null||!row.beforeDigest().equals(SavedWorldWritePlan.digest(read(row.path))))
                        throw new IOException("native timed metadata bank changed after its before-image: "+row.path);
                }
                if(ready.plan.timedOversized()){
                    // Before each differing existing file publication
                    // every inline terrain endpoint still has its prepared
                    // body/stock pin, and pending/retained/already-published
                    // files have their respective exact image.
                    verifyPendingTimedOversized(ready);
                    if(ready.plan.timedNamedSpatialLevel())verifyNamedOmittedRaw(ready);
                    verifyPendingTimedOversizedFiles(ready,publishedTimedOversizedFiles);
                }
                replace(row.path, row.bytes);
                if(ready.plan.timedOversized())publishedTimedOversizedFiles.add(row.path);
                fileWrites++;
                witness.applied(world.relativize(row.path).toString().replace('\\','/'));
            }
        }
        for (var entry : regions.entrySet()) {
            var key = entry.getKey();
            var planned = entry.getValue();
            if (!planned.needsWrite()) continue;
            if (planned.missing) {
                replayDirectories(world, key.folder, true);
            } else {
                requireDirectories(world, key.folder);
                requireRegular(key.path());
                requireUnshared(key.path());
            }
            for (var edit : planned.chunks) checkSidecar(key, edit.position, true, edit.record, before!=null);
            if(before!=null) {
                keepWithDamagedObservation(ready,before,key.path());
                for(var edit:planned.chunks)if(edit.changed())keepWithDamagedObservation(ready,before,key.folder.resolve(edit.position.externalFilename()));
            }
            if(ready.plan.timedOversized()){
                verifyTimedOversizedPins(ready);
                verifyTimedOversizedFiles(ready);
                verifyOmittedReadOnly(ready);
                if(ready.plan.timedNamedSpatialLevel())verifyTimedNamedRegions(ready,publishedTimedNamedRegions);
                try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
                    if(!region.diagnostics().isEmpty())throw new IOException("native timed oversized region header changed before publication");
                    for(var edit:planned.chunks())verifyRetainedTimedOversizedHeader(ready,key,region,edit.position());
                }
            }
            var omitted=ready.omittedReadOnly.stream().filter(row->row.region().equals(key)).toList();
            var entityObserved=ready.omittedEntities.stream().filter(row->row.region().equals(key)).toList();
            if(ready.plan.unmarkedOversizedEntity())verifyPendingOversizedEntities(ready,publishedOversizedEntityRegions);
            recordWrites += publishRegion(key,planned,timestamp,witness,omitted,entityObserved,ready.plan.unmarkedOversizedEntity()||ready.plan.timedNamedSpatialLevel());
            if(ready.plan.unmarkedOversizedEntity()){
                publishedOversizedEntityRegions.add(key);
                verifyPendingOversizedEntities(ready,publishedOversizedEntityRegions);
            }
            if(ready.plan.timedNamedSpatialLevel()){
                publishedTimedNamedRegions.add(key);verifyTimedNamedRegions(ready,publishedTimedNamedRegions);
            }
            if(ready.plan.timedHasOmitted())verifyOmittedReadOnly(ready);
            if(ready.plan.timedRetainedObservation())verifyTimedOversizedFiles(ready);

        }

        for (var row : files) {
            requireDirectories(world, row.path.getParent());
            if (!Arrays.equals(row.bytes, read(row.path)))
                throw new IOException("stock rescue file did not read back: " + row.path);
        }
        for (var entry : regions.entrySet()) {
            var key = entry.getKey();
            requireDirectories(world, key.folder);
            try (var region = AnvilRegionFile.openReadOnly(key.folder, key.x, key.z)) {
                if (!region.diagnostics().isEmpty()) throw new IOException("damaged Anvil header after replay: " + key.path());
                if (entry.getValue().missing && entry.getValue().chunks.stream().noneMatch(ChunkTarget::changed)
                        && Files.size(key.path()) != 0)
                    throw new IOException("stock rescue empty region did not read back: " + key.path());
                for (var edit : entry.getValue().chunks) {
                    if (!Arrays.equals(edit.record, region.readJournalRecord(edit.position).orElse(null)))
                        throw new IOException("stock rescue record did not read back at " + edit.position);
                }
            }
        }
        if(ready.plan.timedClockBackupDigest()!=null)verifyClockBackup(world,ready.plan,true);
        if(retiring){
            // Reissuing current inline bytes in a fully-past attempt still writes the disk.
            // Preserve each exact region before-image before the first such force/rewrite.
            if(ready.plan.markedPast()||ready.plan.unmarkedOversizedEntity()){
                for(var target:ready.regions.keySet())keepWithDamagedObservation(ready,before,target.path());
                // Read-only omitted slots have no replacement region;
                // archive the observed whole MCA without reissuing or
                // forcing any world file.
                var observed=new java.util.LinkedHashSet<Path>();
                for(var omitted:ready.omittedReadOnly)observed.add(omitted.region().path());
                for(var omitted:ready.omittedEntities)observed.add(omitted.region().path());
                for(var path:observed)keepWithDamagedObservation(ready,before,path);
                for(var row:ready.files)keepWithDamagedObservation(ready,before,row.path());
                if(ready.plan.timedClockBackupDigest()!=null)verifyCompletedTimedMetadata(ready);
                if(ready.plan.timedOversized())verifyCompletedTimedOversized(ready);
                if(ready.plan.unmarkedOversizedEntity())verifyCompletedOversizedEntities(ready);
            }
            syncBeforeRetirement(ready,true);
        }
        if(ready.plan.timedClockBackupDigest()!=null)verifyCompletedTimedMetadata(ready);
        if(ready.plan.timedOversized())verifyCompletedTimedOversized(ready);
        if(ready.plan.unmarkedOversizedEntity())verifyCompletedOversizedEntities(ready);
        uncertain = false;
        return new Report(new Applied(fileWrites,recordWrites),ready.oversized,ready.plan.older());
    }

    private void keepWithDamagedObservation(Prepared ready,BeforeWrite before,Path target)throws IOException{
        before.keep(target);
        if(!ready.damagedReadOnly.isEmpty()){
            verifyOversizedEntityPins(ready);verifyDamagedObservations(ready);
        }
    }
    private void verifyDamagedObservations(Prepared ready)throws IOException{
        for(var row:ready.damagedReadOnly){
            var actual=DamagedOversizedTerrainObservation.capture(row.region().path(),row.folder(),row.edits());
            if(!row.original().equals(actual))throw new IOException("native damaged observed terrain whole MCA/current identity changed: "+row.region().path());
        }
    }

    private void verifyOversizedEntityPins(Prepared ready)throws IOException{
        StorageProviderPin.requireAnvil(world);
        if(ready.omittedLevelDigest()==null||!ready.omittedLevelDigest().equals(SavedWorldWritePlan.digest(read(world.resolve("level.dat")))))
            throw new IOException("native oversized entity level identity changed");
        var checked=new java.util.HashSet<Path>();
        for(var key:ready.regions.keySet())
            requireAnvilFolder(world,world.relativize(key.folder()).toString().replace('\\','/'),key.folder(),checked);
        for(var omitted:ready.omittedEntities){
            var key=omitted.region();
            requireAnvilFolder(world,world.relativize(key.folder()).toString().replace('\\','/'),key.folder(),checked);
        }
        for(var omitted:ready.damagedReadOnly){
            var key=omitted.region();requireAnvilFolder(world,omitted.folder(),key.folder(),checked);
        }
    }

    /** A before-image callback cannot change another still-pending or
     * already published entity region and induce a later publication.
     * Matched regions keep their exact preflight body until retirement. */
    private void verifyPendingOversizedEntities(Prepared ready,java.util.Set<RegionTarget> written)throws IOException{
        verifyOversizedEntityPins(ready);
        verifyDamagedObservations(ready);
        for(var omitted:ready.omittedEntities)
            if(!omitted.digest().equals(observeEntity(world,omitted.region(),omitted.position(),true).digest()))
                throw new IOException("native omitted entity observed raw/header changed: "+omitted.position());
        for(var row:ready.regions.entrySet()){
            var key=row.getKey();var plan=row.getValue();
            requireDirectories(world,key.folder());requireRegular(key.path());requireUnshared(key.path());
            try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
                if(!region.diagnostics().isEmpty())throw new IOException("native oversized entity region header changed");
                for(var edit:plan.chunks()){
                    if(region.isExternal(edit.position())||attributesIfPresent(key.folder().resolve(edit.position().externalFilename()))!=null)
                        throw new IOException("native oversized entity sidecar changed: "+edit.position());
                    byte[] raw=region.readJournalRecord(edit.position()).orElse(null);
                    boolean exact=written.contains(key)?Arrays.equals(edit.record(),raw):Arrays.equals(edit.beforeDigest(),slotDigest(raw));
                    if(!exact||(!written.contains(key)||!edit.changed())&&
                            key.folder().getFileName().toString().equals("region")&&region.timestamp(edit.position())!=edit.beforeTimestamp())
                        throw new IOException("native mixed oversized pending/published body or retained header changed: "+edit.position());
                }
            }
        }
    }

    private void verifyCompletedOversizedEntities(Prepared ready)throws IOException{
        verifyPendingOversizedEntities(ready,ready.regions.keySet());
    }

    private void verifyTimedOversizedPins(Prepared ready)throws IOException{
        StorageProviderPin.requireAnvil(world);
        var checked=new java.util.HashSet<Path>();
        for(var key:ready.regions.keySet())
            requireAnvilFolder(world,world.relativize(key.folder()).toString().replace('\\','/'),key.folder(),checked);
        for(var row:ready.omittedReadOnly){
            var key=row.region();
            requireAnvilFolder(world,world.relativize(key.folder()).toString().replace('\\','/'),key.folder(),checked);
        }
    }

    private void verifyTimedOversizedFiles(Prepared ready)throws IOException{
        for(var row:ready.files){
            requireUnshared(row.path());
            if(row.retainedObservationTime()!=null){verifyRetainedObservationFile(row);continue;}
            if(!Arrays.equals(row.bytes(),read(row.path())))
                throw new IOException("native mixed timed oversized saved file changed: "+row.path());
        }
    }

    private static void verifyRetainedObservationFile(FileTarget row)throws IOException{
        var before=Files.readAttributes(row.path(),BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(row.changed()||!before.isRegularFile()||!row.retainedObservationTime().equals(before.lastModifiedTime())
                ||!Arrays.equals(row.bytes(),read(row.path())))
            throw new IOException("native mixed omitted retained stock file body or time changed: "+row.path());
        var after=Files.readAttributes(row.path(),BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!after.isRegularFile()||before.size()!=after.size()||!before.lastModifiedTime().equals(after.lastModifiedTime())
                ||before.fileKey()!=null&&!before.fileKey().equals(after.fileKey()))
            throw new IOException("native mixed omitted retained stock file changed during read: "+row.path());
    }

    private void verifyPendingTimedOversizedFiles(Prepared ready,java.util.Set<Path> published)throws IOException{
        for(var row:ready.files){
            requireUnshared(row.path());
            if(row.retainedObservationTime()!=null){verifyRetainedObservationFile(row);continue;}
            byte[] current=read(row.path());
            if(!row.changed()||published.contains(row.path())){
                if(!Arrays.equals(row.bytes(),current))
                    throw new IOException("native mixed timed oversized retained/published file changed: "+row.path());
            }else if(row.beforeDigest()==null||!row.beforeDigest().equals(SavedWorldWritePlan.digest(current)))
                throw new IOException("native mixed timed oversized pending file changed after before-image: "+row.path());
        }
    }

    private void verifyRetainedTimedOversizedHeader(Prepared ready,RegionTarget key,AnvilRegionFile region,ChunkPos at)throws IOException{
        String journalKey=RescueJournalPlan.terrainKey(world.relativize(key.folder()).toString().replace('\\','/'),at);
        if(ready.plan.oversizedTerrain().contains(journalKey)&&ready.plan.older().contains(journalKey)
                &&ready.plan.timedOversizedNewer().contains(journalKey)!=((long)region.timestamp(at)>=ready.plan.timedWitness().second()))
            throw new IOException("native timed oversized retained header changed during publication: "+journalKey);
    }

    private void verifyPendingTimedOversized(Prepared ready)throws IOException{
        verifyTimedOversizedPins(ready);
        for(var entry:ready.regions.entrySet()){
            var key=entry.getKey();
            requireDirectories(world,key.folder());requireRegular(key.path());requireUnshared(key.path());
            try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
                if(!region.diagnostics().isEmpty())throw new IOException("native mixed timed oversized region header changed");
                for(var edit:entry.getValue().chunks()){
                    if(region.isExternal(edit.position())||!Arrays.equals(edit.beforeDigest(),slotDigest(region.readJournalRecord(edit.position()).orElse(null)))
                            ||ready.plan.timedNamedSpatialLevel()&&region.timestamp(edit.position())!=edit.beforeTimestamp())
                        throw new IOException("native mixed timed oversized terrain changed before file: "+edit.position());
                    verifyRetainedTimedOversizedHeader(ready,key,region,edit.position());
                }
            }
        }
    }

    private void verifyOmittedReadOnly(Prepared ready)throws IOException{
        if(!ready.plan.timedHasOmitted())return;
        verifyTimedOversizedPins(ready);
        if(ready.omittedLevelDigest()==null||!ready.omittedLevelDigest().equals(SavedWorldWritePlan.digest(read(world.resolve("level.dat")))))
            throw new IOException("native timed omitted terrain level identity changed");
        for(var row:ready.omittedReadOnly)if(!row.digest().equals(omittedReadOnlyDigest(world,row.region(),row.position(),true)))
            throw new IOException("native timed omitted slot/header changed: "+row.position());
    }

    private void verifyTimedNamedRegions(Prepared ready,java.util.Set<RegionTarget> written)throws IOException{
        verifyTimedOversizedPins(ready);
        for(var entry:ready.regions.entrySet()){
            var key=entry.getKey();
            requireRegular(key.path());requireUnshared(key.path());
            try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
                if(!region.diagnostics().isEmpty())throw new IOException("native timed named region header changed");
                for(var edit:entry.getValue().chunks()){
                    byte[] raw=region.readJournalRecord(edit.position()).orElse(null);
                    boolean completed=written.contains(key);
                    if(region.isExternal(edit.position())||attributesIfPresent(key.folder().resolve(edit.position().externalFilename()))!=null
                            ||!(completed?Arrays.equals(edit.record(),raw):Arrays.equals(edit.beforeDigest(),slotDigest(raw)))
                            ||(!completed||!edit.changed())&&region.timestamp(edit.position())!=edit.beforeTimestamp())
                        throw new IOException("native timed named physical cut changed: "+edit.position());
                }
            }
        }
    }

    private void verifyNamedOmittedRaw(Prepared ready)throws IOException{
        for(var row:ready.omittedReadOnly)
            if(!row.digest().equals(omittedReadOnlyDigest(world,row.region(),row.position(),true)))
                throw new IOException("native timed named omitted raw/header changed before level publication: "+row.position());
    }

    private void verifyCompletedTimedOversized(Prepared ready)throws IOException{
        verifyTimedOversizedPins(ready);
        verifyTimedOversizedFiles(ready);
        verifyOmittedReadOnly(ready);
        if(ready.plan.timedNamedSpatialLevel())verifyTimedNamedRegions(ready,ready.regions.keySet());
        for(var entry:ready.regions.entrySet()){
            var key=entry.getKey();
            requireDirectories(world,key.folder());
            requireRegular(key.path());requireUnshared(key.path());
            try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
                if(!region.diagnostics().isEmpty())throw new IOException("native timed oversized region header changed");
                for(var edit:entry.getValue().chunks()){
                    if(region.isExternal(edit.position())||!Arrays.equals(edit.record(),region.readJournalRecord(edit.position()).orElse(null)))
                        throw new IOException("native timed oversized terrain changed before retirement: "+edit.position());
                    verifyRetainedTimedOversizedHeader(ready,key,region,edit.position());
                }
            }
        }
    }

    private void verifyCompletedTimedMetadata(Prepared ready)throws IOException{
        verifyClockBackup(world,ready.plan,true);
        for(var row:ready.files)if(!Arrays.equals(row.bytes(),read(row.path())))
            throw new IOException("native timed metadata bank changed before retirement: "+row.path());
    }

    /** Read-back can hit the page cache after a failed sync. At startup re-issue equal writes:
     * a previous failed writeback might not be retried by just force()ing the existing file.
     * A live successful full-save checkpoint keeps its normal force-only fence. */
    private void syncBeforeRetirement(Prepared ready,boolean replay)throws IOException {
        var directories=new java.util.LinkedHashSet<Path>();
        for(var row:ready.files){
            // Native's already-later exact current retained file is
            // observed and archived only, never a durability-reissue target.
            if(row.retainedObservationTime()!=null)continue;
            if(!row.changed){
                if(replay)rewriteSameFile(row.path,row.bytes);
                else forceFile(row.path);
            } // changed files were forced before their rename
            directories.add(row.path.getParent());
        }
        for(var entry:ready.regions.entrySet()){
            var target=entry.getKey();
            if(replay){
                var matches=entry.getValue().chunks.stream().filter(edit->!edit.changed())
                        .map(edit->new AnvilRegionFile.MatchedChunk(edit.position(),edit.record())).toList();
                if(!matches.isEmpty()){
                    try(var region=AnvilRegionFile.openForReplay(target.folder,target.x,target.z,false)){
                        region.rewriteMatched(matches,StockRescueReplay::rewriteSameFile);
                    }
                }
            }else{
                try(var region=AnvilRegionFile.openReadOnly(target.folder,target.x,target.z)){
                    for(var edit:entry.getValue().chunks)if(!edit.changed()&&region.isExternal(edit.position))
                        forceFile(target.folder.resolve(edit.position.externalFilename()));
                }
                if(!entry.getValue().needsWrite())forceFile(target.path());
            }
            directories.add(target.folder);
        }
        var parents=new java.util.TreeSet<Path>(java.util.Comparator.comparingInt(Path::getNameCount).reversed()
                .thenComparing(java.util.Comparator.naturalOrder()));
        for(var dir:directories)for(Path at=dir;at!=null&&at.startsWith(world);at=at.getParent())parents.add(at);
        for(var dir:parents)RescueFilesystem.syncDirectory(dir);
    }

    /** The caller holds the source's shared lock. Neither this check nor prepare writes anything. */
    static Preview preview(Path world, String level, Map<String,byte[]> journals) throws IOException {
        var ready = prepare(world, level, journals, false);
        int files = ready.exactFiles()==null?0:ready.exactFiles().changed(), records = 0, newRegions = 0;
        for (var file : ready.files) if (file.changed) files++;
        for (var region : ready.regions.values()) {
            if (region.missing) newRegions++;
            for (var chunk : region.chunks) if (chunk.changed()) records++;
        }
        var plan = ready.plan;
        return new Preview(plan.batches(),plan.tick(),plan.tornBytes(),files,records,newRegions,ready.oversized,plan.older(),plan.timedWitness(),plan.timedFiles(),plan.timedOversizedNewer(),plan.oversizedEntityOriginals(),plan.timedBackupPlayers());
    }

    private static Prepared prepare(Path world, String level, Map<String,byte[]> journals, boolean privateCopy)
            throws IOException {
        return prepare(world,level,journals,privateCopy,false);
    }

    private static Prepared prepare(Path world,String level,Map<String,byte[]> journals,boolean privateCopy,
                                    boolean verifiedAttempt)throws IOException {
        return prepare(world,level,journals,privateCopy,verifiedAttempt,false);
    }

    private static Prepared prepare(Path world,String level,Map<String,byte[]> journals,boolean privateCopy,
                                    boolean verifiedAttempt,boolean fingerprint)throws IOException {
        return prepare(world,level,journals,privateCopy,verifiedAttempt,fingerprint,null);
    }

    private static Prepared prepare(Path world,String level,Map<String,byte[]> journals,boolean privateCopy,
                                    boolean verifiedAttempt,boolean fingerprint,TimedSelection selection)throws IOException {
        return prepare(world,level,journals,privateCopy,verifiedAttempt,fingerprint,selection,null);
    }

    private static Prepared prepare(Path world,String level,Map<String,byte[]> journals,boolean privateCopy,
                                    boolean verifiedAttempt,boolean fingerprint,TimedSelection selection,Map<String,String> entitySelection)throws IOException {
        requireDirectory(world);
        StorageProviderPin.requireAnvil(world);
        var plan = RescueLevelIdentity.plan(world,level,journals,fingerprint);
        String omittedLevelDigest=null;
        if(plan.timedHasOmitted()||plan.unmarkedOversizedEntity()){
            if(plan.timedNamedSpatialLevel()){
                byte[] current=read(world.resolve("level.dat")),next=plan.files().getFirst().payload();
                String actual=SavedWorldWritePlan.digest(current),wanted=SavedWorldWritePlan.digest(next);
                boolean original=actual.equals(plan.timedPlayerBaseLevel());
                if((!original&&(selection==null||!actual.equals(wanted)))
                        ||selection!=null&&!plan.timedPlayerBaseLevel().equals(selection.fileDigests().get(RescueJournalPlan.CLOCK_LEVEL))
                        ||!RescueJournalPlan.timedClockLevelIdentity(current).equals(RescueJournalPlan.timedClockLevelIdentity(next)))
                    throw new IOException("native timed named level cut differs from exact current or intended owner");
                // All region publications follow the exact selected level.
                omittedLevelDigest=wanted;
            }else{
                var read=RescueJournalFrames.read(journals.values().iterator().next());
                omittedLevelDigest=read.header().levelHash();
                if(!omittedLevelDigest.equals(SavedWorldWritePlan.digest(read(world.resolve("level.dat")))))
                    throw new IOException("native bounded oversized level identity changed during preflight");
            }
        }
        if(entitySelection!=null&&(!plan.unmarkedOversizedEntity()||!entitySelection.keySet().equals(plan.oversizedEntityWitnessKeys())))
            throw new IOException("native oversized entity initial witness set differs");
        var entityOriginals=new LinkedHashMap<String,String>();
        var entityIds=new java.util.HashSet<calcite.wire.NbtCodec.Tag>();
        if(selection!=null&&(!selection.witness().equals(plan.timedWitness())||
                !plan.markedKeys().containsAll(selection.older())))
            throw new IOException("native timed written-past mark/selection differs from its persisted plan");
        if(selection!=null){
            var fallbackNewer=new java.util.HashSet<>(selection.oversizedNewer());fallbackNewer.removeAll(plan.timedOmittedKeys());
            if(!plan.oversizedTerrain().containsAll(selection.oversizedNewer())
                    ||!selection.older().containsAll(fallbackNewer)
                    ||!plan.timedOversized()&&!selection.oversizedNewer().isEmpty())
                throw new IOException("native timed oversized newer selection differs");
        }
        var retained=new java.util.HashSet<String>();
        var oversizedNewer=new java.util.HashSet<String>();
        var files = new ArrayList<FileTarget>();
        var fileDigests=new LinkedHashMap<String,String>();
        if(selection!=null&&!plan.timedWitnessKeys().equals(selection.fileDigests().keySet()))
            throw new IOException("native timed written-past witness set differs");
        if(TimedPlayerBackupRecovery.selected(world,plan,selection)){
            var cut=TimedPlayerBackupRecovery.prepare(world,plan,selection);
            return new Prepared(cut.plan(),List.of(),Map.of(),List.of(),List.of(),List.of(),List.of(),null,cut);
        }
        if(plan.timedBackupLevel())
            throw new IOException("native mixed level/UUID timed recovery requires the exact missing-primary backup cut");
        if(plan.timedClockBackupDigest()!=null){
            String backup=verifyClockBackup(world,plan,privateCopy);
            if(selection!=null&&!backup.equals(selection.fileDigests().get(RescueJournalPlan.CLOCK_BACKUP)))
                throw new IOException("native timed clock-level backup witness differs");
            fileDigests.put(RescueJournalPlan.CLOCK_BACKUP,backup);
        }
        var checkedDimensions = new java.util.HashSet<Path>();
        for (var row : plan.files()) {
            Path path = resolveTarget(world, row.key());
            byte[] bytes = row.payload(),prior;
            String beforeDigest=null;
            java.nio.file.attribute.FileTime retainedObservationTime=null;
            if(plan.timedWitness()!=null){
                String ticketDimension=RescueJournalPlan.timedTicketDimension(row.key());
                if(ticketDimension!=null)requireAnvilDimension(world,resolveTarget(world,ticketDimension),checkedDimensions);
                String borderDimension=RescueJournalPlan.timedBorderDimension(row.key());
                if(borderDimension!=null)requireAnvilDimension(world,resolveTarget(world,borderDimension),checkedDimensions);
                if(!replayDirectories(world,path.getParent(),false))
                    throw new IOException("native timed written-past current file directory missing: "+path);
                var attrs=attributesIfPresent(path);
                if(attrs==null||!attrs.isRegularFile()||attrs.size()==0)
                    throw new IOException("native timed written-past requires current nonempty stock file: "+path);
                if(privateCopy)requireUnshared(path);
                prior=read(path);
                var after=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(!after.isRegularFile()||after.size()!=attrs.size()||prior.length!=attrs.size()||
                        !after.lastModifiedTime().equals(attrs.lastModifiedTime())||
                        attrs.fileKey()!=null&&!attrs.fileKey().equals(after.fileKey()))
                    throw new IOException("native timed written-past current file changed during read: "+path);
                RescueJournalPlan.validateTimedFile(row.key(),prior);
                if(ticketDimension!=null&&!RescueJournalPlan.timedForcedTicketRows(prior).equals(RescueJournalPlan.timedForcedTicketRows(bytes)))
                    throw new IOException("native timed portal checkpoint changes read-only forced ticket anchors: "+path);
                if(borderDimension!=null&&!RescueJournalPlan.timedPreservedBorderFields(prior).equals(RescueJournalPlan.timedPreservedBorderFields(bytes)))
                    throw new IOException("native timed border checkpoint changes read-only damage/safe zone: "+path);
                if(row.key().equals(RescueJournalPlan.RULES_BANK)&&!RescueJournalPlan.timedPreservedRuleFields(prior).equals(RescueJournalPlan.timedPreservedRuleFields(bytes)))
                    throw new IOException("native timed game rule checkpoint changes unsupported or authority rules: "+path);
                beforeDigest=SavedWorldWritePlan.digest(prior);
                // Native older_than_world uses nonempty current file and strictly
                // later modification milliseconds. Unlike terrain's >= seconds,
                // a file at precisely the mark time is NOT already newer.
                boolean keep=selection!=null?selection.older().contains(row.key()):
                        attrs.lastModifiedTime().toMillis()>plan.timedWitness().modifiedMillis();
                if(row.key().equals(RescueJournalPlan.CLOCK_LEVEL)&&(!keep||!Arrays.equals(prior,bytes))
                        &&(!plan.timedNamedSpatialLevel()||keep))
                    throw new IOException("native timed clock-level must be the exact already-later journal image");
                if(plan.timedRetainedObservation()){
                    if(!keep||attrs.lastModifiedTime().toMillis()<=plan.timedWitness().modifiedMillis()||!Arrays.equals(prior,bytes))
                        throw new IOException("native mixed omitted retained file must be exact current already-later latest journal image: "+path);
                    retainedObservationTime=attrs.lastModifiedTime();
                    String observed=RescueJournalPlan.retainedObservationDigest(retainedObservationTime,prior);
                    if(selection!=null&&!observed.equals(selection.fileDigests().get(row.key())))
                        throw new IOException("native mixed omitted retained file time/body witness differs: "+path);
                    fileDigests.put(row.key(),observed);
                }else{
                    String original=selection==null?beforeDigest:selection.fileDigests().get(row.key());
                    if(original==null||(!original.equals(beforeDigest)&&(keep||
                            !SavedWorldWritePlan.digest(bytes).equals(beforeDigest))))
                        throw new IOException("native timed written-past file bytes differ from persisted input and journal: "+path);
                    fileDigests.put(row.key(),original);
                }
                if(keep){bytes=prior;retained.add(row.key());}
            }else prior=replayDirectories(world,path.getParent(),false)?readIfPresent(path):null;
            files.add(new FileTarget(path,bytes,!Arrays.equals(bytes,prior),beforeDigest,retainedObservationTime));
        }
        var regions = new LinkedHashMap<RegionTarget, RegionPlan>();
        var oversized=new LinkedHashMap<String,Boolean>();
        var omittedReadOnly=new ArrayList<OmittedReadOnly>();
        var omittedEntities=new ArrayList<OmittedReadOnly>();
        var damagedReadOnly=new ArrayList<DamagedReadOnly>();
        for(String key:plan.oversizedTerrain()){
            // Omitted-only slots still name ordinary Anvil stores, never a pinned provider.
            String name=key.substring(0,key.lastIndexOf('/'));
            Path folder=resolveTarget(world,name);
            requireAnvilFolder(world,name,folder,checkedDimensions);
            replayDirectories(world,folder,false);
            if(plan.timedOmittedKeys().contains(key)){
                var slot=RescueJournalPlan.oversizedOnlySlot(key);
                var at=slot.position();var region=new RegionTarget(folder,at.regionX(),at.regionZ());
                String original=selection==null?null:selection.fileDigests().get(key);
                String observed=omittedReadOnlyDigest(world,region,at,privateCopy);
                if(selection!=null&&!observed.equals(original))
                    throw new IOException("native timed omitted-only current raw slot/header differs: "+key);
                // Re-open with exact same body/header digest before choosing
                // the native read-only suppression disposition.
                try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
                    byte[] raw=file.readJournalRecord(at).orElseThrow(()->new IOException("native timed omitted-only slot missing: "+key));
                    if(file.isExternal(at)||!observed.equals(RescueJournalPlan.omittedOnlyTerrainDigest(file.timestamp(at),raw)))
                        throw new IOException("native timed omitted-only slot changed during selection: "+key);
                    boolean newer=(long)file.timestamp(at)>=plan.timedWitness().second();
                    if(selection!=null&&newer!=selection.oversizedNewer().contains(key))
                        throw new IOException("native timed omitted-only header selection differs: "+key);
                    if(newer)oversizedNewer.add(key);else oversized.put(key,false);
                }
                fileDigests.put(key,observed);
                omittedReadOnly.add(new OmittedReadOnly(region,at,observed));
            }else if(plan.omittedEntityKeys().contains(key)){
                var slot=RescueJournalPlan.omittedEntitySlot(key);var at=slot.position();
                var region=new RegionTarget(folder,at.regionX(),at.regionZ());
                var observed=observeEntity(world,region,at,privateCopy);
                if(!entityIds.add(observed.uuid())||entitySelection!=null&&!observed.digest().equals(entitySelection.get(key)))
                    throw new IOException("native omitted entity original body/header/UUID differs: "+key);
                entityOriginals.put(key,observed.digest());omittedEntities.add(new OmittedReadOnly(region,at,observed.digest()));
                // Native goes_back=false: no readable prior means no
                // publication and no terrain/written-past timestamp choice.
                oversized.put(key,false);
            }else oversized.put(key,false);
        }
        for (var batch : plan.regions()) {
            Path folder = resolveTarget(world, batch.folder());
            requireAnvilFolder(world,batch.folder(),folder,checkedDimensions);
            boolean folderExists = replayDirectories(world, folder, false);
            // Open each affected region read-only before any writes, including after later folders.
            var entries = new LinkedHashMap<RegionTarget, List<RescueJournalPlan.RegionEdit>>();
            for (var edit : batch.edits()) {
                var p = edit.position();
                entries.computeIfAbsent(new RegionTarget(folder, p.regionX(), p.regionZ()), k -> new ArrayList<>()).add(edit);
            }
            for (var entry : entries.entrySet()) {
                var key = entry.getKey();
                boolean missing = !folderExists || attributesIfPresent(key.path()) == null;
                if (!missing) {
                    requireRegular(key.path());
                    if (privateCopy) requireUnshared(key.path());
                }
                var chunks = new ArrayList<ChunkTarget>();
                try (var region = missing ? null : AnvilRegionFile.openReadOnly(folder, key.x, key.z)) {
                    if(region!=null&&!region.diagnostics().isEmpty()){
                        // Only the already admitted ordinary mixed oversized
                        // owner can observe a wholly disjoint bad neighbor.
                        // This region is NOT a replacement or matched rewrite.
                        if(!plan.unmarkedOversizedEntity()||batch.entities())
                            throw new IOException("damaged Anvil header: "+key.path());
                        var observed=DamagedOversizedTerrainObservation.capture(key.path(),batch.folder(),entry.getValue());
                        for(var row:observed.rows().entrySet()){
                            if(entitySelection!=null&&!row.getValue().equals(entitySelection.get(row.getKey())))
                                throw new IOException("native damaged observed terrain whole MCA witness differs: "+row.getKey());
                            entityOriginals.put(row.getKey(),row.getValue());oversized.put(row.getKey(),false);
                        }
                        damagedReadOnly.add(new DamagedReadOnly(key,batch.folder(),entry.getValue(),observed));
                        continue;
                    }
                    for (var edit : entry.getValue()) {
                        var record = edit.delete() ? null : edit.payload();
                        if (folderExists) checkSidecar(key, edit.position(), privateCopy, record,verifiedAttempt);
                        var before=readBefore(region,key.folder,edit.position(),verifiedAttempt);
                        if(plan.markedPast()){
                            // Narrow mark-all/timed owner: existing readable inline saved terrain.
                            if(region==null||before.missingExternal()||before.record()==null||region.isExternal(edit.position()))
                                throw new IOException("native written-past mark requires readable inline saved terrain at "+edit.position());
                            boolean ordinaryEntity=plan.timedNamedSpatialLevel()&&batch.entities();
                            if(ordinaryEntity){
                                var identity=RescueJournalPlan.oversizedEntityIdentity(edit.position(),record);
                                if(!identity.equals(RescueJournalPlan.oversizedEntityIdentity(edit.position(),before.record()))
                                        ||!entityIds.add(identity.children().get("UUID"))
                                        ||attributesIfPresent(key.folder().resolve(edit.position().externalFilename()))!=null)
                                    throw new IOException("native timed named entity current identity differs");
                            }else RescueJournalPlan.validateRetainedTerrain(edit.position(),before.record());
                            String journalKey=RescueJournalPlan.terrainKey(batch.folder(),edit.position());
                            // Native storage/rescue.calx::older_than_world compares the
                            // signed raw i32 slot time to the marker's i64 second.
                            // On resume the first decision is authoritative; a successful
                            // previous write may now have a time after the mark.
                            boolean keep=plan.allPastMark()!=null||(selection!=null?selection.older().contains(journalKey):
                                    (long)region.timestamp(edit.position())>=plan.timedWitness().second());
                            if(plan.timedOversized()&&edit.newestOversized()){
                                // Native only asks whether the newest omitted
                                // record is already saved where the readable
                                // fallback will not go back. A previously
                                // restored fallback's later header is not
                                // evidence of that newest record.
                                boolean newer=selection==null?keep:selection.oversizedNewer().contains(journalKey);
                                if(selection!=null&&keep&&newer!=((long)region.timestamp(edit.position())>=plan.timedWitness().second()))
                                    throw new IOException("native timed oversized retained header classification changed: "+journalKey);
                                if(newer){
                                    oversized.remove(journalKey);
                                    oversizedNewer.add(journalKey);
                                }else{
                                    if(selection==null)keep=newerSavedTerrain(edit.position(),before.record(),record);
                                    else if(keep&&!newerSavedTerrain(edit.position(),before.record(),record))
                                        throw new IOException("native timed oversized retained fallback time differs: "+journalKey);
                                    oversized.put(journalKey,!keep);
                                }
                            }
                            if(plan.timedTerrainWitness()){
                                String beforeHash=ordinaryEntity?RescueJournalPlan.mixedOversizedTerrainDigest(region.timestamp(edit.position()),before.record())
                                        :SavedWorldWritePlan.digest(before.record());
                                String original=selection==null?beforeHash:selection.fileDigests().get(journalKey);
                                // With a persisted mixed cut, a later timestamp
                                // cannot substitute an unknown terrain body.
                                // Only the initial slot or the exact applied
                                // journal image is repeatable; retained slots
                                // always match the original.
                                if(original==null||(!original.equals(beforeHash)&&(keep||
                                        !Arrays.equals(record,before.record()))))
                                    throw new IOException("native timed written-past terrain differs from persisted input and journal: "+journalKey);
                                fileDigests.put(journalKey,original);
                            }
                            if(ordinaryEntity&&keep&&(long)region.timestamp(edit.position())<plan.timedWitness().second())
                                throw new IOException("native timed named entity retained header changed");
                            if(keep){record=before.record();retained.add(journalKey);}
                        }
                        if(plan.unmarkedOversizedEntity()&&!batch.entities()){
                            String journalKey=RescueJournalPlan.terrainKey(batch.folder(),edit.position());
                            if(region==null||before.missingExternal()||region.isExternal(edit.position())
                                    ||attributesIfPresent(key.folder().resolve(edit.position().externalFilename()))!=null)
                                throw new IOException("native mixed oversized terrain requires existing ordinary inline MCA: "+journalKey);
                            String current=RescueJournalPlan.mixedOversizedTerrainDigest(region.timestamp(edit.position()),before.record());
                            String original=entitySelection==null?current:entitySelection.get(journalKey);
                            if(original==null||DamagedOversizedTerrainObservation.marked(original)||
                                    !original.equals(current)&&!Arrays.equals(record,before.record()))
                                throw new IOException("native mixed oversized terrain current slot differs from original and intended: "+journalKey);
                            entityOriginals.put(journalKey,original);
                            if(edit.newestOversized()){
                                boolean keep=newerSavedTerrain(edit.position(),before.record(),record);
                                oversized.put(journalKey,!keep);
                                if(keep)record=before.record();
                            }
                        }else if(plan.unmarkedOversizedEntity()){
                            String journalKey=RescueJournalPlan.terrainKey(batch.folder(),edit.position());
                            if(region==null||before.missingExternal()||before.record()==null||region.isExternal(edit.position())
                                    ||attributesIfPresent(key.folder().resolve(edit.position().externalFilename()))!=null)
                                throw new IOException("native oversized entity recovery requires existing inline stock entity: "+journalKey);
                            var identity=RescueJournalPlan.oversizedEntityIdentity(edit.position(),record);
                            if(!RescueJournalPlan.oversizedEntityIdentity(edit.position(),before.record()).equals(identity)
                                    ||!entityIds.add(identity.children().get("UUID")))
                                throw new IOException("native oversized entity fallback changes or duplicates stock item identity: "+journalKey);
                            String current=SavedWorldWritePlan.digest(before.record());
                            String original=entitySelection==null?current:entitySelection.get(journalKey);
                            if(original==null||!original.equals(current)&&!SavedWorldWritePlan.digest(record).equals(current))
                                throw new IOException("native oversized entity current slot differs from original and intended: "+journalKey);
                            entityOriginals.put(journalKey,original);
                            // Native CAL-3208 compares LastUpdate for terrain
                            // only. A readable entity fallback goes back.
                            if(edit.newestOversized())oversized.put(journalKey,true);
                        }else if(edit.newestOversized()&&!plan.timedOversized()){
                            String journalKey=batch.folder()+"/c."+edit.position().x()+"."+edit.position().z()+".chunk";
                            boolean keep=newerSavedTerrain(edit.position(),before.record(),record);
                            oversized.put(journalKey,!keep);
                            // Keep the exact original slot witness and assert it again at read-back.
                            if(keep)record=before.record();
                        }
                        var codec = record == null ? null : AnvilCompression.fromId(Byte.toUnsignedInt(record[4]));
                        // A marked attempt keeps the old stream and can repeat either publication cut.
                        // The ordinary unmarked writer still cannot change an external codec.
                        boolean repoint=verifiedAttempt&&record!=null&&before.record()!=null
                                &&record.length>255L*AnvilRegionFile.SECTOR_BYTES
                                &&before.record()[4]!=record[4]&&region.isExternal(edit.position());
                        // Keep only the old slot witness, not every compressed old chunk.
                        // The staged slot is read again before any replacement in its region.
                        boolean changed = before.missingExternal() || !Arrays.equals(before.record(),record);
                        chunks.add(new ChunkTarget(edit.position(), slotDigest(before.record()), record, codec,
                                before.missingExternal(),repoint,changed,region==null?0:region.timestamp(edit.position())));
                    }
                }
                regions.put(key, new RegionPlan(missing, chunks));
            }
        }
        if(plan.markedPast()){
            if(selection!=null&&!retained.equals(selection.older()))
                throw new IOException("native timed written-past selection changed");
            if(selection!=null&&!oversizedNewer.equals(selection.oversizedNewer()))
                throw new IOException("native timed oversized newer selection changed");
            plan=plan.withOlder(plan.markedKeys().stream().filter(retained::contains).toList()).withTimedFiles(fileDigests).withTimedOversizedNewer(oversizedNewer);
        }
        if(plan.unmarkedOversizedEntity())plan=plan.withOversizedEntityOriginals(entityOriginals);
        return new Prepared(plan,files,regions,oversized.entrySet().stream()
                .map(row->new LargeTerrain(row.getKey(),row.getValue())).toList(),List.copyOf(omittedReadOnly),List.copyOf(omittedEntities),List.copyOf(damagedReadOnly),omittedLevelDigest,null);
    }

    private record ObservedEntity(String digest,calcite.wire.NbtCodec.Tag uuid){}
    private static ObservedEntity observeEntity(Path world,RegionTarget key,ChunkPos at,boolean privateCopy)throws IOException{
        requireDirectories(world,key.folder());requireRegular(key.path());if(privateCopy)requireUnshared(key.path());
        if(attributesIfPresent(key.folder().resolve(at.externalFilename()))!=null)
            throw new IOException("native omitted entity external/orphan sidecar refused: "+at);
        try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
            if(!region.diagnostics().isEmpty()||region.isExternal(at))
                throw new IOException("native omitted entity requires intact inline region: "+at);
            byte[] raw=region.readJournalRecord(at).orElseThrow(()->new IOException("native omitted entity existing slot missing: "+at));
            var id=RescueJournalPlan.oversizedEntityIdentity(at,raw);
            return new ObservedEntity(RescueJournalPlan.omittedEntityDigest(region.timestamp(at),raw),id.children().get("UUID"));
        }
    }

    /** A wholly omitted timed saver observes existing stock inline
     * records and their exact signed header, without a replacement
     * target, sidecar or region rewrite. */
    private static String omittedReadOnlyDigest(Path world,RegionTarget key,ChunkPos at,boolean privateCopy)throws IOException{
        requireDirectories(world,key.folder());
        requireRegular(key.path());if(privateCopy)requireUnshared(key.path());
        if(attributesIfPresent(key.folder().resolve(at.externalFilename()))!=null)
            throw new IOException("native timed omitted-only external sidecar refused: "+at);
        try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
            if(!region.diagnostics().isEmpty()||region.isExternal(at))
                throw new IOException("native timed omitted-only requires intact inline region: "+at);
            byte[] raw=region.readJournalRecord(at).orElseThrow(()->new IOException("native timed omitted-only slot missing: "+at));
            RescueJournalPlan.validateRetainedTerrain(at,raw);
            return RescueJournalPlan.omittedOnlyTerrainDigest(region.timestamp(at),raw);
        }
    }

    /** Actual preceding level body is a read-only witness, never
     * a new journal target. The clock saver published level first,
     * retaining this exact previous body as level.dat_old. */
    private static String verifyClockBackup(Path world,RescueJournalPlan.Plan plan,boolean privateCopy)throws IOException{
        Path path=world.resolve(RescueJournalPlan.CLOCK_BACKUP);
        requireRegular(path);if(privateCopy)requireUnshared(path);
        var backup=WorldTimeFiles.Image.capture(path);
        if(backup.bytes()==null||!plan.timedClockBackupDigest().equals(backup.digest()))
            throw new IOException("native timed clock-level backup differs from prior journal identity");
        var level=plan.files().stream().filter(row->row.key().equals(RescueJournalPlan.CLOCK_LEVEL)).findFirst().orElseThrow();
        Path primary=world.resolve(RescueJournalPlan.CLOCK_LEVEL);
        requireRegular(primary);if(privateCopy)requireUnshared(primary);
        if(!Arrays.equals(level.payload(),read(primary)))
            throw new IOException("native timed clock-level witness is not the exact current primary");
        if(!RescueJournalPlan.timedClockLevelIdentity(backup.bytes()).equals(RescueJournalPlan.timedClockLevelIdentity(level.payload())))
            throw new IOException("native timed clock-level backup has different immutable world metadata");
        backup.verify();
        for(var row:plan.files()){
            String dimension=RescueJournalPlan.timedBorderDimension(row.key());
            if(dimension!=null){
                StorageProviderPin.requireAnvil(world);
                requireAnvilDimension(world,resolveTarget(world,dimension),new java.util.HashSet<>());
                verifyTimedBorderRealm(world,dimension);
            }
        }
        return backup.digest();
    }

    /** An existing canonical filename alone must not make an
     * orphan or renamed custom dimension a stock border owner. */
    private static void verifyTimedBorderRealm(Path world,String dimension)throws IOException{
        Path path=resolveTarget(world,"data/minecraft/world_gen_settings.dat");
        requireDirectories(world,path.getParent());
        requireRegular(path);
        var image=WorldTimeFiles.Image.capture(path);
        var doc=WorldTimeFiles.document(image);
        String name="minecraft:"+dimension.substring("dimensions/minecraft/".length());
        if(!(doc.tag() instanceof calcite.wire.NbtCodec.CompoundTag root)
                ||!new calcite.wire.NbtCodec.IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION).equals(root.children().get("DataVersion"))
                ||!(root.children().get("data") instanceof calcite.wire.NbtCodec.CompoundTag data)
                ||!(data.children().get("dimensions") instanceof calcite.wire.NbtCodec.CompoundTag dims)
                ||!(dims.children().get(name) instanceof calcite.wire.NbtCodec.CompoundTag stem)
                ||!new calcite.wire.NbtCodec.StringTag(name).equals(stem.children().get("type")))
            throw new IOException("native timed border requires the declared current ordinary dimension: "+name);
        image.verify();
    }

    static void requireAnvilFolder(Path world,String name,Path folder,java.util.Set<Path> checkedDimensions)
            throws IOException {
        if(name.startsWith("dimensions/"))requireAnvilDimension(world,folder.getParent(),checkedDimensions);
    }

    private static void requireAnvilDimension(Path world,Path dimension,java.util.Set<Path> checkedDimensions)throws IOException{
        if(checkedDimensions.add(dimension)){
            var storage=dimension.resolve("storage");
            if(replayDirectories(world,storage,false)&&attributesIfPresent(storage.resolve("pin.txt"))!=null)
                throw new IOException("the journal has Anvil records for pinned world "+world.relativize(dimension));
        }
    }

    static boolean newerSavedTerrain(ChunkPos position,byte[] saved,byte[] fallback)throws IOException {
        if(saved==null||fallback==null)return false;
        Long recorded=terrainSaveTime(position,fallback);
        if(recorded==null)throw new IOException("oversized fallback lacks validated terrain time at "+position);
        Long held;
        try { held=terrainSaveTime(position,saved); }
        catch(java.util.zip.ZipException|java.io.EOFException corrupt){
            // This is a damaged in-memory stream, not a failed filesystem read.
            return false;
        }
        // An unknown decoder/budget failure is not a damaged old save; let it stop this recovery.
        return held!=null&&held>recorded;
    }

    private static Long terrainSaveTime(ChunkPos position,byte[] record)throws IOException {
        byte[] raw=AnvilCompression.fromId(Byte.toUnsignedInt(record[4]))
                .decompress(Arrays.copyOfRange(record,5,record.length));
        var doc=calcite.wire.NbtCodec.readNamed(raw,calcite.wire.NbtCodec.DEFAULT_LIMITS);
        if(!(doc.tag() instanceof calcite.wire.NbtCodec.CompoundTag root))return null;
        var fields=root.children();
        if(!new calcite.wire.NbtCodec.IntTag(position.x()).equals(fields.get("xPos"))||
                !new calcite.wire.NbtCodec.IntTag(position.z()).equals(fields.get("zPos")))return null;
        return fields.get("LastUpdate") instanceof calcite.wire.NbtCodec.LongTag time?time.value():null;
    }

    private static BeforeSlot readBefore(AnvilRegionFile region,Path folder,ChunkPos position,boolean verifiedAttempt)throws IOException {
        if(region==null)return new BeforeSlot(null,false);
        try {return new BeforeSlot(region.readJournalRecord(position).orElse(null),false);}
        catch(NoSuchFileException missing) {
            // CAL-2980: a checked native attempt can have published the pointer before the stream.
            // Only its exact journal-target slot is repairable; other malformed records still fail.
            if(!verifiedAttempt||!region.isExternal(position)||
                    !Files.notExists(folder.resolve(position.externalFilename()),NOFOLLOW_LINKS))throw missing;
            return new BeforeSlot(null,true);
        }
    }

    private static void checkSidecar(RegionTarget key,ChunkPos position,boolean privateCopy,
                                     byte[] record,boolean verifiedAttempt)throws IOException {
        Path sidecar=key.folder.resolve(position.externalFilename());
        var attrs=attributesIfPresent(sidecar);
        if(attrs==null)return;
        var regionAttrs=attributesIfPresent(key.path());
        if(!attrs.isRegularFile()||regionAttrs!=null&&!regionAttrs.isRegularFile())
            throw new IOException("external Anvil path is not a regular referenced slot at " + position);
        if(privateCopy)requireUnshared(sidecar);
        if(regionAttrs!=null)try(var region=AnvilRegionFile.openReadOnly(key.folder,key.x,key.z)){
            // A cleared header can survive its unlinked body. Leave that body's bytes alone.
            if(region.isExternal(position)||record==null&&!region.hasChunk(position))return;
        }
        // Publishing a new stream precedes publishing the staged region. A marked attempt can
        // recognize precisely its own orphan, never an arbitrary external file.
        if(verifiedAttempt&&record!=null&&record.length>255L*AnvilRegionFile.SECTOR_BYTES
                &&attrs.size()==record.length-5L&&sameStream(sidecar,record))return;
        throw new IOException("external Anvil path is not a referenced slot at " + position);
    }

    private static boolean sameStream(Path sidecar,byte[] record)throws IOException {
        try(var in=Files.newInputStream(sidecar,NOFOLLOW_LINKS)){
            byte[] buffer=new byte[65536];
            int at=5;
            while(at<record.length){
                int n=in.readNBytes(buffer,0,Math.min(buffer.length,record.length-at));
                if(n==0||!Arrays.equals(buffer,0,n,record,at,at+n))return false;
                at+=n;
            }
            return in.read()==-1;
        }
    }

    private static Path resolveTarget(Path world, String key) throws IOException {
        Path file = world.resolve(key).normalize();
        if (!file.startsWith(world) || file.equals(world)) throw new IOException("invalid stock rescue target");
        return file;
    }

    // The original creates stock save and Anvil folders before publication. Preview stops at
    // the first missing component; replay creates segments only after whole-plan validation.
    private static boolean replayDirectories(Path root, Path parent, boolean create) throws IOException {
        requireDirectory(root);
        var current = root;
        for (var component : root.relativize(parent)) {
            if (component.toString().isEmpty()) continue;
            current = current.resolve(component);
            var attrs = attributesIfPresent(current);
            if (attrs == null) {
                if (!create) return false;
                Files.createDirectory(current);
            } else if (!attrs.isDirectory()) {
                throw new IOException("stock rescue expects a real directory: " + current);
            }
        }
        return true;
    }

    private static void requireDirectories(Path base, Path end) throws IOException {
        requireDirectory(base);
        for (var part : base.relativize(end)) {
            if (part.toString().isEmpty()) continue;
            base = base.resolve(part);
            requireDirectory(base);
        }
    }

    private static BasicFileAttributes attributesIfPresent(Path path) throws IOException {
        try { return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS); }
        catch (NoSuchFileException absent) { return null; }
    }

    private static void requireDirectory(Path dir) throws IOException {
        if (!Files.readAttributes(dir, BasicFileAttributes.class, NOFOLLOW_LINKS).isDirectory())
            throw new IOException("stock rescue expects a real directory: " + dir);
    }

    private static void requireRegular(Path path) throws IOException {
        if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isRegularFile())
            throw new IOException("stock rescue expects an existing regular file: " + path);
    }

    static void requireUnshared(Path path) throws IOException {
        try {
            if (!Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", NOFOLLOW_LINKS)))
                throw new IOException("stock rescue refuses shared files: " + path);
        } catch (UnsupportedOperationException | IllegalArgumentException unsupported) {
            if (!isWindows()) throw new IOException("cannot verify private region link counts", unsupported);
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows");
    }

    private static void verifyStagedEntityObserved(AnvilRegionFile region,List<OmittedReadOnly> observed)throws IOException{
        for(var row:observed){
            byte[] raw=region.readJournalRecord(row.position()).orElseThrow(()->new IOException("native staged omitted entity missing"));
            if(region.isExternal(row.position())||!row.digest().equals(RescueJournalPlan.omittedEntityDigest(region.timestamp(row.position()),raw)))
                throw new IOException("native staged omitted entity raw/header differs: "+row.position());
        }
    }

    private static void verifyStagedOmitted(AnvilRegionFile region,List<OmittedReadOnly> omitted)throws IOException{
        for(var row:omitted){
            byte[] raw=region.readJournalRecord(row.position()).orElseThrow(()->new IOException("native staged omitted slot missing"));
            if(region.isExternal(row.position())||!row.digest().equals(RescueJournalPlan.omittedOnlyTerrainDigest(region.timestamp(row.position()),raw)))
                throw new IOException("native staged omitted slot/header changed: "+row.position());
        }
    }

    /**
     * Prepare a complete region in a private sibling directory. Publishing the region by rename
     * prevents a torn header from destroying unrelated slots during a crash in recovery.
     */
    private int publishRegion(RegionTarget key, RegionPlan plan, int timestamp, AfterWrite witness,List<OmittedReadOnly> omitted,List<OmittedReadOnly> entityObserved,boolean strictEntity)
            throws IOException {
        Path stage=Files.createTempDirectory(key.folder,".calcite-rescue-");
        int count=0;
        try {
            Path stagedRegion=stage.resolve(key.path().getFileName());
            if(!plan.missing)
                Files.copy(key.path(),stagedRegion,StandardCopyOption.COPY_ATTRIBUTES,NOFOLLOW_LINKS);
            for(var edit:plan.chunks) {
                Path sidecar=key.folder.resolve(edit.position.externalFilename());
                if(attributesIfPresent(sidecar)!=null)
                    Files.copy(sidecar,stage.resolve(sidecar.getFileName()),StandardCopyOption.COPY_ATTRIBUTES,NOFOLLOW_LINKS);
            }
            try(var region=AnvilRegionFile.openForReplay(stage,key.x,key.z,plan.missing)) {
                if(!region.diagnostics().isEmpty())throw new IOException("damaged Anvil header: "+key.path());
                verifyStagedOmitted(region,omitted);
                verifyStagedEntityObserved(region,entityObserved);
                for(var edit:plan.chunks){
                    var before=readBefore(region,stage,edit.position,edit.missingExternal);
                    if(before.missingExternal()!=edit.missingExternal||!Arrays.equals(edit.beforeDigest,slotDigest(before.record())))
                        throw new IOException("stock rescue slot changed after preflight at "+edit.position);
                }
                for(var edit:plan.chunks) {
                    if(!edit.changed())continue;
                    if(edit.record==null)region.clear(edit.position,timestamp);
                    else {
                        if(edit.missingExternal||edit.repointExternal)region.clear(edit.position,timestamp);
                        region.writePreflightCompressed(edit.position,
                                Arrays.copyOfRange(edit.record,5,edit.record.length),edit.codec,timestamp);
                    }
                    count++;
                }
                verifyStagedOmitted(region,omitted);
                verifyStagedEntityObserved(region,entityObserved);
                region.force();
            }
            // A new external stream is visible before its pointer; obsolete streams are
            // removed after the region is published. Existing external codecs must match.
            for(var edit:plan.chunks) {
                if(!edit.changed())continue;
                Path name=Path.of(edit.position.externalFilename());
                Path staged=stage.resolve(name), target=key.folder.resolve(name);
                if(Files.exists(staged,NOFOLLOW_LINKS)) {
                    forceFile(staged);
                    Files.move(staged,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                }
            }
            RescueFilesystem.syncDirectory(key.folder);
            forceFile(stagedRegion);
            // In the newly admitted mixed terrain cut, the staged copy
            // intentionally contains slots which are not replacement
            // targets. Check their original raw header/body immediately
            // before committing the region with readable replacements.
            for(var row:omitted)if(!row.digest().equals(omittedReadOnlyDigest(world,key,row.position(),true)))
                throw new IOException("native timed omitted slot changed before region rename: "+row.position());
            if(strictEntity){
                for(var observed:entityObserved)
                    if(!observed.digest().equals(observeEntity(world,key,observed.position(),true).digest()))
                        throw new IOException("native omitted entity changed before shared region rename: "+observed.position());
                StorageProviderPin.requireAnvil(world);
                requireAnvilFolder(world,world.relativize(key.folder()).toString().replace('\\','/'),key.folder(),new java.util.HashSet<>());
                try(var region=AnvilRegionFile.openReadOnly(key.folder(),key.x(),key.z())){
                    if(!region.diagnostics().isEmpty())throw new IOException("native oversized entity header changed before rename");
                    for(var edit:plan.chunks())
                        if(region.isExternal(edit.position())||attributesIfPresent(key.folder().resolve(edit.position().externalFilename()))!=null
                                ||!Arrays.equals(edit.beforeDigest(),slotDigest(region.readJournalRecord(edit.position()).orElse(null)))
                                ||region.timestamp(edit.position())!=edit.beforeTimestamp())
                            throw new IOException("native mixed oversized slot changed before rename: "+edit.position());
                }
            }
            if(!omitted.isEmpty()){
                StorageProviderPin.requireAnvil(world);
                requireAnvilFolder(world,world.relativize(key.folder()).toString().replace('\\','/'),key.folder(),new java.util.HashSet<>());
            }
            Files.move(stagedRegion,key.path(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            RescueFilesystem.syncDirectory(key.folder);
            for(var edit:plan.chunks) {
                if(!edit.changed())continue;
                Path name=Path.of(edit.position.externalFilename());
                if(!Files.exists(stage.resolve(name),NOFOLLOW_LINKS)
                        && (edit.record==null || edit.record.length<=255L*AnvilRegionFile.SECTOR_BYTES))
                    Files.deleteIfExists(key.folder.resolve(name));
            }
            RescueFilesystem.syncDirectory(key.folder);
            for(var edit:plan.chunks)
                if(edit.changed())witness.applied(world.relativize(key.path()).toString().replace('\\','/'));
            if(plan.missing && count==0)witness.applied(world.relativize(key.path()).toString().replace('\\','/'));
            return count;
        } finally {
            try(var files=Files.newDirectoryStream(stage)) {
                for(Path file:files)Files.deleteIfExists(file);
            }
            Files.deleteIfExists(stage);
        }
    }

    /** Open the matched existing file writable before atomic re-publication, as native replace_file(anew). */
    private static void rewriteSameFile(Path path,byte[] expected)throws IOException{
        var prior=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!prior.isRegularFile())throw new IOException("matched rescue file is not regular: "+path);
        try(var file=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
            if(file.size()!=expected.length)throw new IOException("matched rescue file changed: "+path);
            var block=ByteBuffer.allocate(Math.min(Math.max(expected.length,1),64*1024));
            int offset=0;
            while(offset<expected.length){
                block.clear().limit(Math.min(block.capacity(),expected.length-offset));
                int n=file.read(block);
                if(n<=0||!Arrays.equals(block.array(),0,n,expected,offset,offset+n))
                    throw new IOException("matched rescue file changed: "+path);
                offset+=n;
            }
            if(file.size()!=expected.length)throw new IOException("matched rescue file changed: "+path);
        }
        var found=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!found.isRegularFile()||found.size()!=expected.length||
                prior.fileKey()!=null&&!prior.fileKey().equals(found.fileKey()))
            throw new IOException("matched rescue file changed: "+path);
        java.util.Set<java.nio.file.attribute.PosixFilePermission> permissions=null;
        try{permissions=Files.getPosixFilePermissions(path,NOFOLLOW_LINKS);}
        catch(UnsupportedOperationException unsupported){}
        replace(path,expected,permissions);
        if(!Arrays.equals(expected,read(path)))throw new IOException("matched rescue rewrite did not read back: "+path);
    }

    private static void forceFile(Path path)throws IOException {
        try(var file=FileChannel.open(path,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){file.force(true);}
    }

    private static byte[] read(Path path) throws IOException {
        requireRegular(path);
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            return AnvilCompression.readBounded(in, AnvilCompression.MAX_COMPRESSED_BYTES);
        }
    }

    private static byte[] readIfPresent(Path path) throws IOException {
        return attributesIfPresent(path) == null ? null : read(path);
    }

    private static void replace(Path path,byte[] bytes)throws IOException{replace(path,bytes,null);}

    private static void replace(Path path,byte[] bytes,java.util.Set<java.nio.file.attribute.PosixFilePermission> permissions)
            throws IOException {
        Path tmp=Files.createTempFile(path.getParent(),"calcite-replay-",".dat");
        try {
            try (var output = FileChannel.open(tmp, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) {
                var data = ByteBuffer.wrap(bytes);
                while(data.hasRemaining()){
                    if(output.write(data)<=0)throw new IOException("rescue file write made no progress");
                }
                if(permissions!=null)Files.setPosixFilePermissions(tmp,permissions);
                output.force(true);
            }
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            RescueFilesystem.syncDirectory(path.getParent());
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @Override public synchronized void close() throws IOException {
        channel.close();
    }
}
