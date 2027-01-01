package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.CRC32C;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Single-owner format-2 rotation and retention. The caller exclusively owns the directory. */
final class RescueJournalRotation implements AutoCloseable {
    @FunctionalInterface interface HeaderSource {
        RescueJournalFrames.Header current() throws IOException;
        // A named stock journal may hold the last exact level identity even
        // while a later optional header read is temporarily denied.
        default boolean temporarilyHeld(IOException refused) { return false; }
    }

    record Entry(RescueJournalFrames.Record record, long generation, boolean force) {}
    private record Meta(long tick, int length, long checksum, long generation) {}
    private record Named(long number, Path path) {}

    private static final long MERGE_FROM=8L<<20;
    private static final Pattern COLUMN = Pattern.compile("c\\.-?[0-9]+\\.-?[0-9]+\\.chunk");
    private final Path directory;
    private final String prefix;
    private final long maxBytes;
    private final HeaderSource headers;
    private final int rewritePiece;
    private Map<String, Meta> metadata = new LinkedHashMap<>();
    private RescueJournalFile file;
    private Path path;
    private Object activeFileKey;
    private byte[] activeHeader;
    private long size, compactAt;
    private Long oldest;
    private volatile Throwable failure;
    private boolean closed, compactionDeferred;
    private MetadataBase writingBase;
    private final Map<String,Meta> afterBase=new LinkedHashMap<>();

    /** Exact closed extent of the earlier journal while a new unnamed
     * generation is accepting records. Neither a metadata base nor a
     * selected mixed epoch is a general full-world-save receipt. */
    private record Source(Path path,long size,Object key,byte[] header) {}
    static final class MetadataBase {
        private final Source prior;
        private final long generation;
        private final byte[] priorHash;
        private final String previousLevelHash;
        private final java.util.Set<String> mixedFiles;
        private String levelHash;
        private boolean pendingLevel;
        private MetadataBase(Source prior,long generation,String levelHash,byte[] priorHash,String previousLevelHash,java.util.Set<String> mixedFiles){
            this.prior=prior;this.generation=generation;this.levelHash=levelHash;this.priorHash=priorHash;
            this.previousLevelHash=previousLevelHash;this.mixedFiles=java.util.Set.copyOf(mixedFiles);
        }
        private boolean mixed(){return !mixedFiles.isEmpty();}
        boolean canKeepLevel(){return priorHash!=null;}
    }
    /** Actual deferred ordinary files only. Re-naming two retained extents
     * does not acknowledge these debts; only their exact physical owner can. */
    enum OrdinaryFile {
        LEVEL("level.dat"), SCHEDULE("data/minecraft/scheduled_events.dat"),
        RANDOM_SEQUENCES("data/minecraft/random_sequences.dat"), STOPWATCHES("data/minecraft/stopwatches.dat"),
        TRADER("data/minecraft/wandering_trader.dat"), SCOREBOARD("data/minecraft/scoreboard.dat"),
        BOSS("data/minecraft/custom_boss_events.dat"),
        OVERWORLD_RAIDS("dimensions/minecraft/overworld/data/minecraft/raids.dat"),
        END_RAIDS("dimensions/minecraft/the_end/data/minecraft/raids.dat"),
        NETHER_RAIDS("dimensions/minecraft/the_nether/data/minecraft/raids.dat");
        final String key;
        OrdinaryFile(String key){this.key=key;}
        boolean fixed(){return ordinal()>=TRADER.ordinal();}
        static OrdinaryFile fixed(String key)throws IOException{
            for(var file:values())if(file.fixed()&&file.key.equals(key))return file;
            throw new IOException("unknown fixed ordinary saved-data key");
        }
        static OrdinaryFile ancillary(WorldTimeFiles.RetrySavedKind kind){
            return switch(kind){case SCHEDULE->SCHEDULE;case RANDOM_SEQUENCES->RANDOM_SEQUENCES;case STOPWATCHES->STOPWATCHES;};
        }
    }
    static final class OrdinaryDebt {
        private final RescueJournalRotation owner;
        private final OrdinaryFile family;
        private final long firstGeneration,generation;
        private final byte[] intended;
        private OrdinaryDebt(RescueJournalRotation owner,OrdinaryFile family,long firstGeneration,long generation,byte[] intended){
            this.owner=owner;this.family=family;this.firstGeneration=firstGeneration;this.generation=generation;this.intended=intended.clone();
        }
    }
    record OwedFamily(OrdinaryFile family,long firstGeneration,long generation){}
    private final Map<OrdinaryFile,OrdinaryDebt> owed=new java.util.EnumMap<>(OrdinaryFile.class);
    synchronized List<OwedFamily> owedFamilies(){
        return owed.values().stream().map(d->new OwedFamily(d.family,d.firstGeneration,d.generation)).toList();
    }
    synchronized boolean hasOwedFiles(){return !owed.isEmpty();}
    private void requireDebt(OrdinaryFile family,OrdinaryDebt prior)throws IOException{
        requireActive();
        if(owed.get(family)!=prior||prior!=null&&(prior.owner!=this||prior.family!=family))
            throw new IOException("foreign or superseded ordinary file custody: "+family.key);
    }
    private void requireDebtBytes(OrdinaryFile family,OrdinaryDebt debt,byte[] intended)throws IOException{
        requireDebt(family,debt);
        var meta=metadata.get(family.key);
        if(debt==null||meta==null||meta.generation!=debt.generation||!java.util.Arrays.equals(debt.intended,intended))
            throw new IOException("ordinary file custody generation or bytes changed: "+family.key);
    }
    // Called only after the existing exact durable-source check; the record
    // generation is the one actually written, not the current journal tick.
    private OrdinaryDebt adoptDebt(OrdinaryFile family,OrdinaryDebt prior,byte[] intended)throws IOException{
        var meta=metadata.get(family.key);
        if(meta==null||prior!=null&&Long.compareUnsigned(meta.generation,prior.generation)<0)
            throw new IOException("ordinary file custody generation changed: "+family.key);
        if(prior!=null&&prior.generation==meta.generation&&java.util.Arrays.equals(prior.intended,intended))return prior;
        var debt=new OrdinaryDebt(this,family,prior==null?meta.generation:prior.firstGeneration,meta.generation,intended);
        owed.put(family,debt);return debt;
    }
    synchronized OrdinaryDebt retainLevelDebt(OrdinaryDebt prior,MetadataBase base,byte[] intended)throws IOException{
        requireDebt(OrdinaryFile.LEVEL,prior);
        if(base!=null&&prior==null)holdPendingLevel(base,intended);
        else if(!verifyPendingLevel(base,intended))throw new IOException("pending level has no exact durable journal");
        return adoptDebt(OrdinaryFile.LEVEL,prior,intended);
    }
    synchronized OrdinaryDebt retainSavedDebt(WorldTimeFiles.RetrySavedKind kind,OrdinaryDebt prior,byte[] intended)throws IOException{
        var family=OrdinaryFile.ancillary(kind);requireDebt(family,prior);
        if(!verifyPendingSavedData(kind,intended))throw new IOException("pending saved-data receipt cannot cross held base");
        return adoptDebt(family,prior,intended);
    }
    synchronized OrdinaryDebt retainFixedDebt(OrdinaryFile family,OrdinaryDebt prior,byte[] intended)throws IOException{
        if(!family.fixed())throw new IOException("not an ordinary fixed debt");
        requireDebt(family,prior);
        if(!verifyPendingOrdinaryRecord(family.key,intended))throw new IOException("fixed saved-data receipt cannot cross held base");
        return adoptDebt(family,prior,intended);
    }
    synchronized boolean verifyFixedDebt(OrdinaryFile family,OrdinaryDebt debt,byte[] intended)throws IOException{
        if(!family.fixed())throw new IOException("not an ordinary fixed debt");
        requireDebtBytes(family,debt,intended);return verifyPendingOrdinaryRecord(family.key,intended);
    }
    synchronized boolean verifyLevelDebt(OrdinaryDebt debt,MetadataBase base,byte[] intended)throws IOException{
        requireDebtBytes(OrdinaryFile.LEVEL,debt,intended);return verifyPendingLevel(base,intended);
    }
    synchronized boolean verifySavedDebt(WorldTimeFiles.RetrySavedKind kind,OrdinaryDebt debt,byte[] intended)throws IOException{
        requireDebtBytes(OrdinaryFile.ancillary(kind),debt,intended);return verifyPendingSavedData(kind,intended);
    }
    /** Witness is the physically accepted image from the existing file
     * writer. A still held base cannot become an all-files release. */
    synchronized void acceptDebt(OrdinaryFile family,OrdinaryDebt debt,byte[] physical)throws IOException{
        requireDebtBytes(family,debt,physical);
        if(!verifyPendingOrdinaryRecord(family.key,physical))
            throw new IOException("ordinary file custody durable generation changed: "+family.key);
        owed.remove(family);
    }
    private Source activeSource(){return new Source(path,size,activeFileKey,activeHeader);}

    private RescueJournalRotation(Path directory, String prefix, long maxBytes, HeaderSource headers,int rewritePiece) {
        this.directory = directory;
        this.prefix = prefix;
        this.maxBytes = maxBytes;
        this.headers = headers;
        this.rewritePiece=rewritePiece;
        this.compactAt = maxBytes;
    }

    /** Starts a fresh file, leaving previous writers' files for the first successful base. */
    static RescueJournalRotation open(Path directory, String prefix, long maxBytes, HeaderSource headers)
            throws IOException {
        return open(directory,prefix,maxBytes,headers,RescueJournalWriter.REWRITE_PIECE);
    }

    /** Keep the native piece constraint bounded; fixture can exercise smaller
     * exact framed cuts without changing the production default. */
    static RescueJournalRotation open(Path directory,String prefix,long maxBytes,HeaderSource headers,int rewritePiece)throws IOException{
        if (!prefix.matches("[a-z0-9_.:-]+") || maxBytes <= 0||rewritePiece<=0||rewritePiece>RescueJournalWriter.REWRITE_PIECE)
            throw new IllegalArgumentException();
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("not a journal directory");
        var journal = new RescueJournalRotation(directory, prefix, maxBytes, headers,rewritePiece);
        journal.rotate(false, false, 0);
        return journal;
    }

    /** Appends one durable batch, then compacts if the size threshold was crossed. */
    synchronized boolean append(long tick, List<Entry> entries) throws IOException {
        return append(tick,entries,true);
    }

    private boolean append(long tick,List<Entry> entries,boolean compact)throws IOException{
        return append(tick,entries,compact,false);
    }

    private boolean append(long tick,List<Entry> entries,boolean compact,boolean newestPendingLevel)throws IOException{
        requireActive();
        if(newestPendingLevel&&(writingBase==null||!writingBase.pendingLevel||entries.size()!=1||
                !entries.getFirst().record().key().equals("level.dat")))
            throw new IOException("not a held newest ordinary level image");
        var changes = new LinkedHashMap<String, Meta>();
        var records = new ArrayList<RescueJournalFrames.Record>();
        Long batchOldest = null;
        for (var entry : entries) {
            var record = entry.record;
            if (record.kind() != 1) throw new IllegalArgumentException("expected a file record");
            var payload = record.payload();
            var crc = new CRC32C();
            crc.update(payload, 0, payload.length);
            var meta = new Meta(record.tick(), payload.length, crc.getValue(), entry.generation);
            var previous = changes.getOrDefault(record.key(), metadata.get(record.key()));
            if(writingBase!=null&&(record.key().equals("level.dat")&&!newestPendingLevel
                    ||Long.compareUnsigned(entry.generation,writingBase.generation)<0
                    ||previous!=null&&spatial(record.key())&&Long.compareUnsigned(previous.tick,meta.tick)>0))
                throw new IOException("record cannot cross the held metadata base");
            if (previous != null && !entry.force && previous.length == meta.length
                    && previous.checksum == meta.checksum
                    && Long.compareUnsigned(previous.generation, meta.generation) >= 0
                    && !RescueJournalPlan.entityRecord(record.key())) continue;
            records.add(record);
            changes.put(record.key(), meta);
            batchOldest = lower(batchOldest, entry.generation);
        }
        if (records.isEmpty()) return false;
        long nextSize = addSize(size,RescueJournalWriter.frameBytes(records));
        try {
            if(prefix.equals("journal")&&writingBase==null)file.appendRecoverable(tick,records);
            else file.append(tick, records);
        } catch (IOException | RuntimeException failure) {
            this.failure = failure;
            throw failure;
        }
        metadata.putAll(changes);
        if(writingBase!=null)afterBase.putAll(changes);
        if (batchOldest != null) oldest = lower(oldest, batchOldest);
        size = nextSize;
        if (compact&&writingBase==null&&size>compactAt) rotate(true, false, 0, true);
        return true;
    }

    /** Ordinary stock metadata subset of native begin_base. The whole file
     * batch is durable before the unnamed successor can become active. The
     * small-journal and already-deferred paths keep their existing writer. */
    synchronized MetadataBase appendMetadataBase(long tick,List<Entry> entries,long generation,String levelHash)throws IOException{
        return appendMetadataBase(tick,entries,generation,levelHash,false);
    }

    synchronized MetadataBase appendMetadataBase(long tick,List<Entry> entries,long generation,String levelHash,
            boolean exactOrdinaryLevel)throws IOException{
        return appendMetadataBase(tick,entries,generation,levelHash,exactOrdinaryLevel,false);
    }
    private MetadataBase appendMetadataBase(long tick,List<Entry> entries,long generation,String levelHash,
            boolean exactOrdinaryLevel,boolean mixed)throws IOException{
        requireActive();
        if(writingBase!=null)throw new IOException("metadata journal base already held");
        if(generation<=0||levelHash==null||!levelHash.matches("[0-9a-f]{64}"))
            throw new IOException("metadata journal base has no level identity or generation");
        int levels=0;
        for(var entry:entries){
            if(Long.compareUnsigned(entry.generation,generation)>=0)
                throw new IOException("metadata journal base batch is not before its generation");
            if(entry.record.key().equals("level.dat")){
                levels++;
                if(!SavedWorldWritePlan.digest(entry.record.payload()).equals(levelHash))
                    throw new IOException("metadata journal base level image differs");
            }
        }
        if(levels!=1)throw new IOException("metadata journal base requires one level image");
        boolean appended=append(tick,entries,false);
        if(!appended||!prefix.equals("journal")||size<=MERGE_FROM||compactionDeferred||metadata.isEmpty()){
            if(appended&&size>compactAt)rotate(true,false,0,true);
            return null;
        }
        RescueJournalFile replacement=null;
        try{
            var prior=listed();
            // Cold startup retires all earlier journals before creating this
            // owner. Do not start a two-source rewrite over ambiguous extra files.
            checkCheckpointFile();
            var expected=new LinkedHashMap<String,RescueJournalRetained.Expected>();
            metadata.forEach((key,meta)->expected.put(key,expectation(meta)));
            // The existing exact level-only and selected mixed owners
            // require the original committed chain, never inferred from disk.
            // Mixed target refusals are named with every record retained.
            byte[] priorHash=(mixed||exactOrdinaryLevel&&entries.size()==1)&&activeFileKey!=null?
                    file.committedSourceHash(size,activeFileKey):null;
            // The combined subset cannot lend an unproved whole chain.
            // The common frame is already durable; complete its physical
            // owners on this named writer with no retirement.
            if(mixed&&priorHash==null)return null;
            // Before allowing the actual target writer to start, verify all
            // live source records and the exact prior chain when available.
            try(var checked=retain(activeSource(),expected,priorHash)){checked.verifySource();}
            long number=nextApart(prior.getLast().number);
            Path next=directory.resolve(prefix+"-"+Long.toUnsignedString(number)+".bin");
            var named=headers.current();
            if(named.levelHash().isEmpty())throw new IOException("current level identity unavailable before metadata base");
            var unnamed=new RescueJournalFrames.Header(named.level(),named.dataVersion(),named.id(),"",named.startedMs());
            byte[] header=RescueJournalWriter.start(unnamed);
            try{replacement=priorHash==null?RescueJournalFile.createForCompaction(next,unnamed):
                    RescueJournalFile.createForHeldOrdinaryMetadata(next,unnamed);}
            catch(RescueJournalFile.OpenRefused refused){
                if(!canDeferCompaction(prior,next))throw refused;
                compactionDeferred=true;compactAt=saturatedAdd(size,maxBytes);
                return null;
            }
            var identity=Files.readAttributes(next,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!identity.isRegularFile()||identity.size()!=header.length)
                throw new IOException("unnamed journal changed before publication");
            syncDirectory();
            if(mixed&&identity.fileKey()==null)throw new IOException("mixed epoch successor lacks physical identity");
            var mixedFiles=mixed?entries.stream().map(e->e.record.key()).filter(key->!spatial(key))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()):java.util.Set.<String>of();
            var base=new MetadataBase(activeSource(),generation,levelHash,identity.fileKey()==null?null:priorHash,named.levelHash(),mixedFiles);
            file.close();
            file=replacement;replacement=null;
            path=next;size=header.length;activeHeader=header;activeFileKey=identity.fileKey();
            writingBase=base;afterBase.clear();
            return base;
        }catch(IOException|RuntimeException failed){
            failure=failed;
            if(replacement!=null)try{replacement.close();}catch(IOException close){failed.addSuppressed(close);}
            throw failed;
        }
    }

    private static long nextApart(long number)throws IOException{
        long next=number+2;
        if(Long.compareUnsigned(next,number)<=0)throw new IOException("journal ordinal exhausted");
        return next;
    }

    private static RescueJournalRetained.Expected expectation(Meta m){
        return new RescueJournalRetained.Expected(m.tick,m.length,m.checksum);
    }
    private static RescueJournalRetained retain(Source source,Map<String,RescueJournalRetained.Expected> expected)throws IOException{
        return retain(source,expected,null);
    }
    private static RescueJournalRetained retain(Source source,Map<String,RescueJournalRetained.Expected> expected,byte[] hash)throws IOException{
        return RescueJournalRetained.open(source.path,source.size,source.key,source.header,expected,hash);
    }
    private record Run(boolean later,List<String> keys) {}
    private List<Named> requireHeldSet(MetadataBase exact)throws IOException{
        var logs=listed();
        if(logs.size()!=2||!logs.getFirst().path.equals(exact.prior.path)||!logs.getLast().path.equals(path))
            throw new IOException("metadata base journal set changed");
        return logs;
    }
    private byte[] heldActiveHash(MetadataBase exact)throws IOException{
        if(exact==null||writingBase!=exact||exact.priorHash==null||activeFileKey==null||
                exact.prior.key==null||activeFileKey.equals(exact.prior.key))
            throw new IOException("held ordinary metadata has no distinct committed source pair");
        var hash=file.committedSourceHash(size,activeFileKey);
        if(hash==null)throw new IOException("held ordinary metadata active chain unavailable");
        return hash;
    }
    private void verifyHeldLevel(MetadataBase exact,byte[] intended)throws IOException{
        requireActive();
        if(!exact.levelHash.equals(SavedWorldWritePlan.digest(intended)))
            throw new IOException("held ordinary level image changed");
        requireHeldSet(exact);
        var activeHash=heldActiveHash(exact);
        var meta=metadata.get("level.dat");
        if(meta==null)throw new IOException("held ordinary level record missing");
        boolean later=afterBase.containsKey("level.dat");
        var expected=Map.of("level.dat",expectation(meta));
        try(var before=retain(exact.prior,later?Map.of():expected,exact.priorHash);
                var active=retain(activeSource(),later?expected:Map.of(),activeHash)){
            (later?active:before).verifyExactPayload("level.dat",intended);
            before.verifySource();active.verifySource();
        }
        requireHeldSet(exact);
    }

    private void holdPendingLevel(MetadataBase exact,byte[] intended)throws IOException{
        if(exact==null||writingBase!=exact||exact.pendingLevel)
            throw new IOException("stale held pending level receipt");
        verifyHeldLevel(exact,intended);
        exact.pendingLevel=true;
    }

    private boolean verifyPendingLevel(MetadataBase exact,byte[] intended)throws IOException{
        if(exact==null)return verifyPendingLevel(intended);
        if(writingBase!=exact||!exact.pendingLevel)throw new IOException("held pending level owner changed");
        verifyHeldLevel(exact,intended);return true;
    }

    synchronized void appendHeldPendingLevel(MetadataBase exact,long tick,Entry entry,byte[] previous)throws IOException{
        if(exact==null||writingBase!=exact||!exact.pendingLevel||entry.generation()!=exact.generation||
                !entry.record().key().equals("level.dat")||!entry.force())
            throw new IOException("held pending level receipt changed");
        verifyHeldLevel(exact,previous);
        byte[] next=entry.record().payload();
        if(!java.util.Arrays.equals(previous,next)){
            if(!append(tick,List.of(entry),false,true))throw new IOException("newest held level journal receipt missing");
            exact.levelHash=SavedWorldWritePlan.digest(next);
        }
        verifyHeldLevel(exact,next);
    }

    /** The actual metadata files are durable. Name their current level, then
     * retain every latest record from both checked extents. This is not a
     * complete native full-save/prune: unrelated pre-base keys are retained. */
    synchronized void endMetadataBase(MetadataBase exact)throws IOException{
        if(exact==null||exact.mixed())throw new IOException("mixed base requires all selected physical owners");
        endBase(exact,exact.levelHash,java.util.Set.of());
    }
    /** Exact selected files, not the whole native saver. Spatial and
     * unrelated file records retain the existing full-drain/prune owner. */
    synchronized void endMixedBase(MetadataBase exact)throws IOException{
        requireMixedBase(exact);
        String physicalLevel=owed.containsKey(OrdinaryFile.LEVEL)?exact.previousLevelHash:exact.levelHash;
        // Any known independent debt forbids forgetting *any* record.
        endBase(exact,physicalLevel,owed.isEmpty()?exact.mixedFiles:java.util.Set.of());
    }
    private void endBase(MetadataBase exact,String expectedLevel,java.util.Set<String> forget)throws IOException{
        requireActive();
        if(exact==null||writingBase!=exact)throw new IOException("stale metadata journal base receipt");
        RescueJournalFile replacement=null;
        try{
            var prior=requireHeldSet(exact);
            byte[] activeHash=exact.priorHash==null?null:heldActiveHash(exact);
            var header=headers.current();
            if(header.levelHash().isEmpty()||!header.levelHash().equals(expectedLevel))
                throw new IOException("published level identity differs from held metadata base");
            var kept=new LinkedHashMap<String,Meta>();
            var before=new LinkedHashMap<String,RescueJournalRetained.Expected>();
            var later=new LinkedHashMap<String,RescueJournalRetained.Expected>();
            var runs=new ArrayList<Run>();
            ArrayList<String> run=null;boolean fromLater=false;
            for(var entry:metadata.entrySet()){
                boolean there=afterBase.containsKey(entry.getKey());
                if(!there&&forget.contains(entry.getKey()))continue;
                kept.put(entry.getKey(),entry.getValue());
                (there?later:before).put(entry.getKey(),expectation(entry.getValue()));
                if(run==null||there!=fromLater){
                    run=new ArrayList<>();fromLater=there;runs.add(new Run(there,run));
                }
                run.add(entry.getKey());
            }
            long number=nextApart(prior.getLast().number);
            Path next=directory.resolve(prefix+"-"+Long.toUnsignedString(number)+".bin");
            byte[] nextHeader=RescueJournalWriter.start(header);
            long nextSize=nextHeader.length;
            try(var old=retain(exact.prior,before,exact.priorHash);var active=retain(activeSource(),later,activeHash)){
                long tick=Long.compareUnsigned(old.tick(),active.tick())>=0?old.tick():active.tick();
                replacement=activeHash==null?RescueJournalFile.create(next,header):
                        RescueJournalFile.createForOrdinaryCompaction(next,header);
                for(var part:runs){
                    var source=part.later?active:old;
                    for(var piece:source.piecesFor(part.keys)){
                        replacement.appendRetained(tick,source,piece);
                        nextSize=addSize(nextSize,piece.bytes());
                    }
                }
                old.verifySource();active.verifySource();
            }
            var identity=Files.readAttributes(next,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!identity.isRegularFile()||identity.size()!=nextSize)
                throw new IOException("named metadata base journal changed before publication");
            syncDirectory();
            if(activeHash!=null){
                if(identity.fileKey()==null||identity.fileKey().equals(activeFileKey)||identity.fileKey().equals(exact.prior.key))
                    throw new IOException("named ordinary metadata successor has no distinct physical identity");
                // The successor cannot authorize retirement until its actual
                // forced bytes and both original committed chains are proved.
                replacement.activateCompactedOrdinary(nextSize,identity.fileKey());
                try(var old=retain(exact.prior,before,exact.priorHash);
                        var active=retain(activeSource(),later,activeHash)){
                    old.verifySource();active.verifySource();
                }
                var logs=listed();
                if(logs.size()!=3||!logs.get(0).path.equals(exact.prior.path)||
                        !logs.get(1).path.equals(path)||!logs.getLast().path.equals(next))
                    throw new IOException("held ordinary level journal set changed before retirement");
                var exactHeader=headers.current();
                if(!exactHeader.levelHash().equals(header.levelHash())||!exactHeader.level().equals(header.level())||
                        exactHeader.dataVersion()!=header.dataVersion()||!exactHeader.id().equals(header.id()))
                    throw new IOException("held ordinary level header identity changed");
            }
            file.close();
            file=replacement;replacement=null;
            path=next;size=nextSize;activeHeader=nextHeader;activeFileKey=identity.fileKey();
            metadata=kept;oldest=null;for(var meta:kept.values())oldest=lower(oldest,meta.generation);
            compactAt=size>=maxBytes?saturatedAdd(size,maxBytes):maxBytes;
            // Only the already fully synced exact retained union can replace
            // these earlier journals. Oldest first, same refusal rule as rotate.
            try{for(var retired:prior)Files.deleteIfExists(retired.path);}
            catch(IOException failed){try{syncDirectory();}catch(IOException sync){failed.addSuppressed(sync);}throw failed;}
            syncDirectory();
            writingBase=null;afterBase.clear();compactionDeferred=false;
        }catch(IOException|RuntimeException failed){
            failure=failed;
            if(replacement!=null)try{replacement.close();}catch(IOException close){failed.addSuppressed(close);}
            throw failed;
        }
    }

    /** The healthy three-file ready cut requires the existing named writer;
     * a held unnamed metadata base keeps the original scalar path. */
    synchronized boolean ordinaryReadySavedData()throws IOException{
        requireActive();
        if(writingBase!=null||!prefix.equals("journal")||activeFileKey==null)return false;
        var header=RescueJournalFrames.read(activeHeader).header();
        if(header==null||header.levelHash().isEmpty())return false;
        checkCheckpointFile();return true;
    }

    synchronized boolean ordinaryMixedRoom(List<RescueJournalFrames.Record> records)throws IOException{
        if(!ordinaryReadySavedData()||hasOwedFiles()||compactionDeferred)return false;
        long next=addSize(size,RescueJournalWriter.frameBytes(records));
        return next<=MERGE_FROM&&next<=compactAt;
    }
    synchronized void appendOrdinaryMixed(long tick,List<Entry> rows)throws IOException{
        if(!ordinaryMixedRoom(rows.stream().map(Entry::record).toList())||
                !append(tick,rows,false))
            throw new IOException("ordinary mixed named journal receipt missing");
    }

    /** CAL-3049 active ordinary selected family. No new epoch unless
     * the existing named source and debt/compaction gates are healthy. */
    synchronized boolean ordinaryMixedEpochRoom(List<RescueJournalFrames.Record> records)throws IOException{
        if(!ordinaryReadySavedData()||hasOwedFiles()||compactionDeferred)return false;
        long next=addSize(size,RescueJournalWriter.frameBytes(records));
        return next<=compactAt&&(next<=MERGE_FROM||file.committedSourceHash(size,activeFileKey)!=null);
    }
    synchronized MetadataBase appendOrdinaryMixedEpoch(long tick,List<Entry> rows,long generation,String levelHash)throws IOException{
        if(!ordinaryMixedEpochRoom(rows.stream().map(Entry::record).toList()))
            throw new IOException("ordinary selected mixed epoch unavailable");
        return appendMetadataBase(tick,rows,generation,levelHash,false,true);
    }
    private void requireMixedBase(MetadataBase exact)throws IOException{
        requireActive();
        if(exact==null||!exact.mixed()||writingBase!=exact||exact.priorHash==null||exact.pendingLevel)
            throw new IOException("foreign or stale selected mixed epoch");
    }
    /** Qualified held source only: the old exact selected row still belongs
     * to the first synced batch. Never borrow it for an unrelated pending
     * owner, or replace the latest row of a younger generation. */
    synchronized boolean verifyMixedFiles(MetadataBase exact,Map<String,byte[]> images)throws IOException{
        requireMixedBase(exact);requireHeldSet(exact);
        var expected=new LinkedHashMap<String,RescueJournalRetained.Expected>();
        for(var image:images.entrySet()){
            var key=image.getKey();var meta=metadata.get(key);
            if(!exact.mixedFiles.contains(key)||afterBase.containsKey(key)||meta==null||
                    Long.compareUnsigned(meta.generation,exact.generation)>=0)return false;
            expected.put(key,expectation(meta));
        }
        var activeHash=heldActiveHash(exact);
        try(var before=retain(exact.prior,expected,exact.priorHash);
                var active=retain(activeSource(),Map.of(),activeHash)){
            for(var image:images.entrySet())before.verifyExactPayload(image.getKey(),image.getValue());
            before.verifySource();active.verifySource();
        }
        requireHeldSet(exact);return true;
    }
    synchronized OrdinaryDebt retainMixedDebt(MetadataBase exact,OrdinaryFile family,OrdinaryDebt prior,byte[] intended)throws IOException{
        requireDebt(family,prior);
        if(prior!=null||!verifyMixedFiles(exact,Map.of(family.key,intended)))
            throw new IOException("mixed epoch ordinary debt has no exact selected source");
        return adoptDebt(family,null,intended);
    }

    /** The one pending ordinary RNG file must still have its exact latest
     * durable bytes in the owned journal. A held metadata base defers this
     * read until its normal exact union publication. */
    private boolean verifyPendingSavedData(WorldTimeFiles.RetrySavedKind kind,byte[] exact)throws IOException{
        return verifyPendingOrdinaryRecord(kind.key(),exact);
    }
    synchronized boolean verifyPendingLevel(byte[] exact)throws IOException{
        return verifyPendingOrdinaryRecord("level.dat",exact);
    }
    /** The named pending level's independently published current stock
     * clock/rule files must be the exact latest durable rows of this writer. */
    synchronized boolean verifyPendingClockRules(Map<String,byte[]> images)throws IOException{
        requireActive();
        if(writingBase!=null)return false;
        if(!prefix.equals("journal")||activeFileKey==null||images.size()<2||images.size()>3||!images.containsKey("level.dat"))
            throw new IOException("pending named clock/rule metadata identity missing");
        var header=RescueJournalFrames.read(activeHeader).header();
        if(header==null||header.levelHash().isEmpty())return false;
        var expected=new LinkedHashMap<String,RescueJournalRetained.Expected>();
        for(var image:images.entrySet()){
            String key=image.getKey();
            if(!key.equals("level.dat")&&!key.equals("data/minecraft/world_clocks.dat")&&!key.equals("data/minecraft/game_rules.dat"))
                throw new IOException("unsupported pending named metadata key");
            var meta=metadata.get(key);
            if(meta==null)throw new IOException("pending named metadata row missing: "+key);
            expected.put(key,expectation(meta));
        }
        checkCheckpointFile();
        try(var retained=RescueJournalRetained.open(path,size,activeFileKey,activeHeader,expected,file.committedSourceHash(size,activeFileKey))){
            for(var image:images.entrySet())retained.verifyExactPayload(image.getKey(),image.getValue());
        }
        checkCheckpointFile();return true;
    }

    private boolean verifyPendingOrdinaryRecord(String key,byte[] exact)throws IOException{
        requireActive();if(writingBase!=null)return false;
        var meta=metadata.get(key);
        if(!prefix.equals("journal")||meta==null||activeFileKey==null)
            throw new IOException("pending ordinary durable record/physical identity missing: "+key);
        checkCheckpointFile();
        try(var retained=RescueJournalRetained.open(path,size,activeFileKey,activeHeader,Map.of(key,expectation(meta)),
                file.committedSourceHash(size,activeFileKey))){retained.verifyExactPayload(key,exact);}
        checkCheckpointFile();return true;
    }

    /** Emergency ordinary player drain after a different physical store
     * failed: prove this exact journal is still present, not the world. */
    synchronized boolean verifyOrdinaryDrainSource(List<RescueJournalFrames.Record> durableTerrain)throws IOException{
        requireActive();
        if(writingBase!=null||metadata.isEmpty()||!prefix.equals("journal"))return false;
        checkCheckpointFile();
        var exact=file.committedSourceHash(size,activeFileKey);
        if(exact==null)return false;
        var expected=new LinkedHashMap<String,RescueJournalRetained.Expected>();
        metadata.forEach((key,meta)->expected.put(key,expectation(meta)));
        try(var retained=RescueJournalRetained.open(path,size,activeFileKey,activeHeader,expected,exact)){
            // A deduplication decision alone is not evidence for a potentially
            // lost terrain write. Verify the failed batch's exact compressed
            // row bytes and tick against this still committed source.
            if(durableTerrain.isEmpty())return false;
            for(var row:durableTerrain){
                var meta=metadata.get(row.key());
                if(meta==null||meta.tick()!=row.tick()||!spatial(row.key()))return false;
                retained.verifyExactPayload(row.key(),row.payload());
            }
            retained.verifySource();
        }
        checkCheckpointFile();return true;
    }

    /** Only the active, completely synced journal is eligible for a clean-stop checkpoint. */
    synchronized Map<String,byte[]> checkpointImage(long budget)throws IOException {
        requireActive();
        if(writingBase!=null||hasOwedFiles()||metadata.isEmpty()||size>budget)return Map.of();
        var image=readCheckpointImage();
        verifyCheckpointImage(image);
        return Map.of(path.getFileName().toString(),image);
    }

    /**
     * CAL-3049/CAL-3206: a large ordinary drained journal is checked in bounded
     * views of its exact latest rows, retaining the same real header and level
     * witness in each detached frame. No view is published or used for recovery.
     * Validate the whole historical source first; an omitted, malformed or
     * oversized record never becomes a clean-stop/prune receipt.
     */
    synchronized boolean checkpointStreamed(Path world,java.nio.channels.FileLock lease,String level,
                                            long budget,long generation)throws IOException{
        requireActive();
        if(writingBase!=null||hasOwedFiles()||metadata.isEmpty()||size<=budget||budget<64*1024||!prefix.equals("journal"))return false;
        checkCheckpointFile();
        var expected=new LinkedHashMap<String,RescueJournalRetained.Expected>();
        metadata.forEach((key,meta)->expected.put(key,expectation(meta)));
        byte[] exact=file.committedSourceHash(size,activeFileKey);
        if(exact==null)return false; // only an authenticated active descriptor may use this barrier
        int bound=(int)Math.min(budget,8L<<20),individual=bound/2;
        try(var retained=RescueJournalRetained.openCheckpoint(path,size,activeFileKey,activeHeader,expected,exact,individual)){
            var levelRow=expected.containsKey("level.dat")?retained.checkpointRecord("level.dat"):null;
            var rows=new ArrayList<RescueJournalFrames.Record>();
            if(levelRow!=null)rows.add(levelRow);
            long base=activeHeader.length+28+(levelRow==null?0:(RescueJournalWriter.frameBytes(List.of(levelRow))-28));
            long used=base;
            if(base>bound)return false;
            for(var key:expected.keySet()){
                if(key.equals("level.dat"))continue;
                var row=retained.checkpointRecord(key);
                long added=(RescueJournalWriter.frameBytes(List.of(row))-28);
                if(base+added>bound)return false;
                if(used+added>bound){
                    if(!checkDetachedCheckpoint(world,lease,level,retained.tick(),rows))return false;
                    rows.clear();if(levelRow!=null)rows.add(levelRow);
                    used=base;
                }
                rows.add(row);used+=added;
            }
            if(!rows.isEmpty()&&!checkDetachedCheckpoint(world,lease,level,retained.tick(),rows))return false;
            retained.verifySource();
        }catch(RescueJournalRetained.CheckpointTooLarge|AnvilCompression.SizeLimit unsupported){return false;}
        checkCheckpointFile();
        // Exact owner hash, not an extent/CRC-only guess. Physical fences may
        // take a long time; a replaced same-length source must still refuse.
        try(var checked=RescueJournalRetained.open(path,size,activeFileKey,activeHeader,expected,exact)){
            checked.verifySource();
        }
        checkCheckpointFile();prune(generation);
        return true;
    }

    private boolean checkDetachedCheckpoint(Path world,java.nio.channels.FileLock lease,String level,long tick,
            List<RescueJournalFrames.Record> rows)throws IOException{
        byte[] frame=RescueJournalFrames.frame(new RescueJournalFrames.Batch(1,tick,rows));
        byte[] view=new byte[Math.addExact(activeHeader.length,frame.length)];
        System.arraycopy(activeHeader,0,view,0,activeHeader.length);
        System.arraycopy(frame,0,view,activeHeader.length,frame.length);
        return StockRescueReplay.durableCheckpoint(world,lease,level,Map.of(path.getFileName().toString(),view));
    }

    private byte[] readCheckpointImage()throws IOException {
        checkCheckpointFile();
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            var image=in.readNBytes(Math.toIntExact(size+1));
            if(image.length!=size)throw new IOException("journal length changed before the full-save barrier");
            checkCheckpointFile();
            return image;
        }
    }

    private void checkCheckpointFile()throws IOException {
        var logs=listed();
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(logs.size()!=1||!logs.getFirst().path.equals(path)||!attrs.isRegularFile()||attrs.size()!=size||
                activeFileKey!=null&&!activeFileKey.equals(attrs.fileKey()))
            throw new IOException("journal changed before the full-save barrier");
    }

    /** A replayable older disk image cannot stand for the owner's current drained journal.
     * Compare exactly the record identities that replay would consider before allowing a prune. */
    private void verifyCheckpointImage(byte[] image)throws IOException {
        if(activeHeader==null||image.length<activeHeader.length||
                !java.util.Arrays.equals(image,0,activeHeader.length,activeHeader,0,activeHeader.length))
            throw new IOException("journal header changed before the full-save barrier");
        var read=RescueJournalFrames.read(image);
        if(read.header()==null||read.problem()!=null||read.torn()!=0)
            throw new IOException("journal contains an unreadable batch at the full-save barrier");
        var latest=new LinkedHashMap<String,Meta>();
        var crc=new CRC32C();long next=1;
        for(var batch:read.batches()){
            if(batch.sequence()!=next++)throw new IOException("journal sequence changed before the full-save barrier");
            for(var row:batch.records()){
                var want=metadata.get(row.key());
                if(row.kind()!=1||want==null)throw new IOException("unexpected journal record at the full-save barrier");
                var prior=latest.get(row.key());
                if(prior!=null&&spatial(row.key())&&Long.compareUnsigned(prior.tick,row.tick())>0)continue;
                var payload=row.payload();crc.reset();crc.update(payload,0,payload.length);
                latest.put(row.key(),new Meta(row.tick(),payload.length,crc.getValue(),want.generation));
            }
        }
        if(!latest.equals(metadata))throw new IOException("journal records differ from the drained owner");
    }

    /** After syncing the matched targets, retire only the same journal which was checked. */
    synchronized void pruneCheckpoint(Map<String,byte[]> snapshot,long generation)throws IOException {
        requireActive();
        if(writingBase!=null||hasOwedFiles())throw new IOException("metadata journal base or ordinary file debt still held");
        var image=snapshot.get(path.getFileName().toString());
        if(snapshot.size()!=1||image==null||!java.util.Arrays.equals(image,readCheckpointImage()))
            throw new IOException("journal changed during the full-save barrier");
        prune(generation);
    }

    /** Full save reached disk. Preserve spatial records until their workers have flushed. */
    synchronized void base() throws IOException {
        requireActive();
        if(writingBase!=null||hasOwedFiles())throw new IOException("metadata journal base or ordinary file debt still held");
        rotate(true, true, 0);
    }

    /** Workers flushed records older than this full-save generation. */
    synchronized void prune(long generation) throws IOException {
        requireActive();
        if(writingBase!=null||hasOwedFiles())throw new IOException("metadata journal base or ordinary file debt still held");
        if (oldest != null && Long.compareUnsigned(oldest, generation) < 0)
            rotate(true, true, generation);
    }

    private void rotate(boolean retire, boolean spatialOnly, long generation) throws IOException {
        rotate(retire,spatialOnly,generation,false);
    }

    private void rotate(boolean retire,boolean spatialOnly,long generation,boolean optionalCompaction)throws IOException {
        RescueJournalFile replacement = null;
        RescueJournalRetained retained=null;
        try {
            var old = listed();
            var kept = new LinkedHashMap<String, Meta>();
            for (var entry : metadata.entrySet()) {
                if (!spatialOnly || spatial(entry.getKey())
                        && Long.compareUnsigned(entry.getValue().generation, generation) >= 0)
                    kept.put(entry.getKey(), entry.getValue());
            }
            byte[] exactSourceHash=null;
            if(!kept.isEmpty()){
                if(prefix.equals("journal")&&writingBase==null)
                    exactSourceHash=file.committedSourceHash(size,activeFileKey);
                var expected=new LinkedHashMap<String,RescueJournalRetained.Expected>();
                for(var row:kept.entrySet()){
                    var m=row.getValue();
                    expected.put(row.getKey(),new RescueJournalRetained.Expected(m.tick,m.length,m.checksum));
                }
                retained=RescueJournalRetained.openRewrite(path,size,activeFileKey,activeHeader,expected,exactSourceHash,rewritePiece);
            }
            long number = old.isEmpty() ? 1 : old.getLast().number + 1;
            if (number == 0) throw new IOException("journal ordinal exhausted");
            Path next = directory.resolve(prefix + "-" + Long.toUnsignedString(number) + ".bin");
            RescueJournalFrames.Header header;
            try {
                header = headers.current();
            } catch (IOException refused) {
                // CAL-3121: the batch is already synced. Unlike native's
                // time/size fallback, leave its exact existing header in place.
                // No new journal was opened and no identity check is relaxed.
                if(!optionalCompaction || !headers.temporarilyHeld(refused))throw refused;
                if(retained!=null) {
                    retained.verifySource();
                    retained.close();retained=null;
                }
                if(!canDeferCompaction(old,next))throw refused;
                deferCompaction(refused);
                return;
            }
            byte[] nextHeader=RescueJournalWriter.start(header);
            var pieces=retained==null?List.<RescueJournalRetained.Piece>of():retained.piecesInSourceOrder(rewritePiece);
            long nextSize=nextHeader.length;
            for(var piece:pieces)nextSize=addSize(nextSize,piece.bytes());
            boolean exactRewrite=retained!=null&&exactSourceHash!=null;
            Object exactDirectory=null;
            if(exactRewrite){
                var dir=Files.readAttributes(directory,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(!dir.isDirectory()||old.isEmpty()||!old.getLast().path.equals(path))
                    throw new IOException("ordinary rewrite lacks exclusive current directory/source name");
                exactDirectory=dir.fileKey();
            }
            // No directory identity means retain the former strict direct
            // writer rather than invent a new-name staging authority.
            boolean staged=exactRewrite&&exactDirectory!=null;
            if(retained!=null)retained.verifySource();
            try{
                replacement=staged?RescueJournalFile.createRewriteStage(next,header,rewritePiece):
                        exactRewrite?RescueJournalFile.createForOrdinaryCompaction(next,header):
                        optionalCompaction?RescueJournalFile.createForCompaction(next,header):RescueJournalFile.create(next,header);
            }catch(RescueJournalFile.OpenRefused refused){
                // CAL-2891 / D2576: the batch that prompted optional compaction is
                // already durable. No replacement was opened or written; if the old
                // journal is demonstrably still the newest, continue in it. A partial
                // or ambiguous newer file, or a failed required base/prune, still fences.
                if(!optionalCompaction||!canDeferCompaction(old,next))throw refused;
                if(retained!=null){retained.close();retained=null;}
                deferCompaction(refused.getCause());
                return;
            }
            if(retained!=null){
                long most=retained.latestRecordTick();
                for(var piece:pieces){
                    if(staged)replacement.appendRewritePiece(most,retained,piece);
                    else replacement.appendRetained(most,retained,piece);
                }
                retained.verifySource();
                if(staged){
                    replacement.finishRewrite(nextSize);
                    if(ordinaryRewriteStageWitness!=null)ordinaryRewriteStageWitness.forced(replacement.rewriteStagePath(),next);
                    retained.verifyCommittedSource(exactSourceHash);
                    requireRewriteDirectory(exactDirectory);
                    if(!old.equals(listed())||!Files.notExists(next,NOFOLLOW_LINKS))
                        throw new IOException("ordinary rewrite successor name changed before publication");
                    // Stage is already forced and verified. Publish a new
                    // sibling name, then use the exact reopened descriptor.
                    try{replacement=replacement.publishRewrite(next,nextSize,ordinaryRewriteLinkWitness);}
                    catch(RescueJournalFile.RewriteLinkUnsupported unsupported){
                        // No final name exists and the exact original source
                        // still owns its complete chain. The previous direct
                        // bounded writer remains the strict portable fallback.
                        replacement.close();replacement=null;
                        requireRewriteDirectory(exactDirectory);
                        retained.verifyCommittedSource(exactSourceHash);
                        if(!old.equals(listed())||!Files.notExists(next,NOFOLLOW_LINKS))throw unsupported;
                        try{replacement=RescueJournalFile.createForOrdinaryCompaction(next,header);}
                        catch(RescueJournalFile.OpenRefused denied){
                            if(!optionalCompaction||!canDeferCompaction(old,next))throw denied;
                            retained.close();retained=null;deferCompaction(denied.getCause());return;
                        }
                        for(var piece:pieces)replacement.appendRetained(most,retained,piece);
                        retained.verifySource();
                    }
                }
            }
            var identity=Files.readAttributes(next,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!identity.isRegularFile()||identity.size()!=nextSize)throw new IOException("compacted journal changed before publication");
            // The replacement's directory entry must survive a crash before any old file is removed.
            syncDirectory();
            if(exactRewrite){
                if(staged)requireRewriteDirectory(exactDirectory);
                if(ordinaryCompactionWitness!=null)ordinaryCompactionWitness.forced(next);
                replacement.activateCompactedOrdinary(nextSize,identity.fileKey());
                retained.verifySource();
                if(staged){
                    requireRewriteDirectory(exactDirectory);
                    var names=listed();
                    if(names.size()!=old.size()+1||!names.subList(0,old.size()).equals(old)||!names.getLast().path.equals(next))
                        throw new IOException("ordinary rewrite source set changed before retirement");
                }
            }
            if(retained!=null){retained.close();retained=null;}
            // Publish only after the complete replacement has been synced.
            if (file != null) file.close();
            file = replacement;
            replacement = null;
            path = next;
            activeFileKey=identity.fileKey();
            activeHeader=nextHeader;
            size = nextSize;
            metadata = kept;
            oldest = null;
            for (var meta : kept.values()) oldest = lower(oldest, meta.generation);
            compactAt = size >= maxBytes ? saturatedAdd(size, maxBytes) : maxBytes;
            if (retire) {
                // As in Journal.sweep, do not remove a newer record after an older
                // journal could not be unlinked: the newer record may suppress a key
                // deliberately dropped by this full-save generation.
                try {
                    for (var item : old) Files.deleteIfExists(item.path);
                } catch (IOException failure) {
                    try { syncDirectory(); }
                    catch (IOException sync) { failure.addSuppressed(sync); }
                    throw failure;
                }
                syncDirectory();
            }
            if(compactionDeferred)System.getLogger(RescueJournalRotation.class.getName()).log(
                    System.Logger.Level.INFO,"Rescue journal compaction resumed");
            compactionDeferred=false;
        } catch (IOException | RuntimeException failure) {
            this.failure = failure;
            if(retained!=null){
                try{retained.close();}catch(IOException close){failure.addSuppressed(close);}
            }
            if (replacement != null) {
                try { replacement.close(); } catch (IOException close) { failure.addSuppressed(close); }
            }
            throw failure;
        }
    }

    private void deferCompaction(Throwable refused) {
        if(!compactionDeferred)System.getLogger(RescueJournalRotation.class.getName()).log(
                System.Logger.Level.WARNING,"Could not start compacted rescue journal; keeping the durable active journal: "+refused);
        compactionDeferred=true;
        compactAt=saturatedAdd(size,maxBytes);
    }

    private boolean canDeferCompaction(List<Named> prior,Path next)throws IOException{
        if(path==null||activeFileKey==null||prior.isEmpty()||!prior.getLast().path.equals(path)
                ||!Files.notExists(next,NOFOLLOW_LINKS)||!prior.equals(listed()))return false;
        var found=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        return found.isRegularFile()&&found.size()==size&&activeFileKey.equals(found.fileKey());
    }

    private void requireRewriteDirectory(Object key)throws IOException{
        var attrs=Files.readAttributes(directory,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isDirectory()||!java.util.Objects.equals(key,attrs.fileKey()))
            throw new IOException("ordinary rewrite directory identity changed");
    }

    @FunctionalInterface interface OrdinaryRewriteStageWitness { void forced(Path staged,Path successor)throws IOException; }
    private OrdinaryRewriteStageWitness ordinaryRewriteStageWitness;
    synchronized void observeOrdinaryRewriteStage(OrdinaryRewriteStageWitness witness)throws IOException{
        requireActive();if(ordinaryRewriteStageWitness!=null)throw new IOException("ordinary rewrite stage witness already installed");
        ordinaryRewriteStageWitness=java.util.Objects.requireNonNull(witness);
    }

    private RescueJournalFile.RewriteLinkWitness ordinaryRewriteLinkWitness;
    synchronized void observeOrdinaryRewriteLink(RescueJournalFile.RewriteLinkWitness witness)throws IOException{
        requireActive();if(ordinaryRewriteLinkWitness!=null)throw new IOException("ordinary rewrite link witness already installed");
        ordinaryRewriteLinkWitness=java.util.Objects.requireNonNull(witness);
    }

    @FunctionalInterface interface OrdinaryCompactionWitness { void forced(Path successor)throws IOException; }
    private OrdinaryCompactionWitness ordinaryCompactionWitness;
    synchronized void observeOrdinaryCompaction(OrdinaryCompactionWitness witness)throws IOException{
        requireActive();
        if(ordinaryCompactionWitness!=null)throw new IOException("ordinary compaction witness already installed");
        ordinaryCompactionWitness=java.util.Objects.requireNonNull(witness);
    }

    private void syncDirectory() throws IOException {
        RescueFilesystem.syncDirectory(directory);
    }

    private List<Named> listed() throws IOException {
        var result = new ArrayList<Named>();
        var pattern = Pattern.compile(Pattern.quote(prefix) + "-([0-9]+)\\.bin");
        try (var stream = Files.newDirectoryStream(directory)) {
            for (var item : stream) {
                var match = pattern.matcher(item.getFileName().toString());
                if (!match.matches()) continue;
                try { result.add(new Named(Long.parseUnsignedLong(match.group(1)), item)); }
                catch (NumberFormatException bad) { throw new IOException("invalid journal ordinal", bad); }
            }
        }
        result.sort((a,b) -> Long.compareUnsigned(a.number, b.number));
        for (int i = 1; i < result.size(); i++)
            if (result.get(i - 1).number == result.get(i).number) throw new IOException("duplicate journal ordinal");
        return result;
    }

    static boolean spatial(String key) {
        int slash = key.lastIndexOf('/');
        if (slash < 0 || !COLUMN.matcher(key.substring(slash + 1)).matches()) return false;
        int parent = key.lastIndexOf('/', slash - 1);
        String dir = key.substring(parent + 1, slash);
        return (parent < 0 || key.startsWith("dimensions/"))
                && (dir.equals("region") || dir.equals("entities") || dir.equals("poi"));
    }

    private static Long lower(Long a, long b) {
        return a == null || Long.compareUnsigned(b, a) < 0 ? b : a;
    }

    private static long addSize(long a, long b) throws IOException {
        try { return Math.addExact(a, b); }
        catch (ArithmeticException overflow) { throw new IOException("journal size exhausted", overflow); }
    }

    private static long saturatedAdd(long a, long b) {
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    /** Nonblocking observation by the owning world's read/admission fences. */
    Throwable failure() { return failure; }

    private void requireActive() throws IOException {
        if (failure != null || closed || file == null) throw new IOException("journal is closed or fenced",failure);
    }

    /** Close while preserving all files for recovery. */
    @Override public synchronized void close() throws IOException {
        closed = true;
        if (file != null) { file.close(); file = null; }
    }
}
