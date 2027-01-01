package calcite.world;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.InterruptedIOException;
import java.io.UTFDataFormatException;
import java.util.zip.ZipException;
import calcite.wire.ProtocolException;
import java.nio.file.Files;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.channels.FileLock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Objects;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Narrow CAL-3121 missing/damaged primary recovery, using the journal's own hash proof. */
final class RescueLevelIdentity {
    private record Source(byte[] bytes, boolean previous) {}
    /** Actual captured input identities retained until the exclusive startup publishes the fallback. */
    record Fallback(String primaryDigest,String previousDigest) {}
    private static final DateTimeFormatter ARCHIVE_DATE=DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss",java.util.Locale.ROOT);
    private RescueLevelIdentity() {}

    private static boolean absent(Path path)throws IOException {
        try {
            if(!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("stock rescue expects a regular file: "+path);
            return false;
        }catch(NoSuchFileException missing){
            return true;
        }
    }

    private static byte[] read(Path path)throws IOException {
        if(absent(path))throw new NoSuchFileException(path.toString());
        try(var input=Files.newInputStream(path,NOFOLLOW_LINKS)){
            return AnvilCompression.readBounded(input,AnvilCompression.MAX_COMPRESSED_BYTES);
        }
    }

    /** Native check_level distinguishes a readable but damaged compressed
     * root from an I/O refusal, a valid different NBT world, and a bounded
     * decoder refusal. The bytes must first have been read successfully
     * from the actual regular file. Never infer damage from a denied read. */
    private static boolean damaged(byte[] bytes)throws IOException {
        try{
            NbtCodec.readCompressedNamed(new ByteArrayInputStream(bytes),NbtCodec.DEFAULT_LIMITS);
            return false;
        }catch(ZipException|EOFException|UTFDataFormatException malformed){
            return true;
        }catch(ProtocolException malformed){
            // Keep quotas and other policy/structural refusals hard. Only
            // definite malformed NBT tag/list syntax is considered damage.
            String message=malformed.getMessage();
            if(message!=null&&(message.startsWith("unknown NBT type ")||message.equals("invalid NBT list type or count")))return true;
            throw malformed;
        }
    }

    private static Source source(Path world)throws IOException {
        Path primary=world.resolve("level.dat");
        // Missing at metadata lookup or positively damaged after a complete
        // bounded read. An existing unreadable/incompatible primary is not absent.
        if(!absent(primary)){
            byte[] bytes=read(primary);
            if(!damaged(bytes))return new Source(bytes,false);
        }
        byte[] previous=read(world.resolve("level.dat_old"));
        requirePhysicalCurrent(previous,"level.dat_old");
        return new Source(previous,true);
    }

    private static void requirePhysicalCurrent(byte[] bytes,String name)throws IOException{
        try { LevelDatFile.readPhysicalCurrent(bytes); }
        catch(IllegalArgumentException invalid){throw new IOException(name+" is not current level metadata",invalid);}
    }

    private static void requireCurrent(byte[] bytes,String name)throws IOException {
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(bytes),NbtCodec.DEFAULT_LIMITS);
        if(!(doc.tag() instanceof NbtCodec.CompoundTag root)||
                !(root.children().get("Data") instanceof NbtCodec.CompoundTag data))
            throw new IOException(name+" is not current level metadata");
        try {
            LevelData.requireCurrent(data);
            LevelData.parse(data);
        }catch(IllegalArgumentException invalid){
            throw new IOException(name+" is not current level metadata",invalid);
        }
    }

    /** Existing metadata migration precondition, except at a genuine missing/damaged-primary cut. */
    private static void preflight(Path world,boolean windows)throws IOException {
        if(absent(world.resolve("level.dat"))){
            requirePhysicalCurrent(read(world.resolve("level.dat_old")),"level.dat_old");
            return;
        }
        // Preserve the existing one-read normal metadata preflight. Only a
        // failed read/parse is eligible for the distinct bounded damage test.
        try{WorldMetadataMigration.open(world,true);}
        catch(IOException failed){
            // A denied read isn't malformed metadata. Retry the read-only
            // startup preflight as a whole rather than choosing a backup.
            if(retryableStartupRead(world,failed,windows)||!source(world).previous())throw failed;
        }
    }

    /** Only the actual exclusive startup owner waits for temporarily held
     * level metadata (CAL-3121). Both validation and fallback capture are
     * read-only here; never retry a partially applied journal or writer. */
    static Fallback startup(Path world,Path rescue,FileLock lease)throws IOException {
        boolean windows=System.getProperty("os.name","").startsWith("Windows");
        long budget=TimeUnit.SECONDS.toNanos(windows?60:5);
        long first=0;boolean waited=false;
        for(;;){
            if(!lease.isValid()||lease.isShared())throw new IOException("level startup requires the exclusive world lease");
            try{
                preflight(world,windows);
                return beforeRetirement(world,rescue);
            }catch(IOException failure){
                if(!retryableStartupRead(world,failure,windows))throw failure;
                long now=System.nanoTime();
                if(!waited){first=now;waited=true;}
                long left=budget-(now-first);
                if(left<=0)throw failure;
                try{TimeUnit.NANOSECONDS.sleep(Math.min(left,TimeUnit.MILLISECONDS.toNanos(250)));}
                catch(InterruptedException interrupted){
                    Thread.currentThread().interrupt();
                    var stopped=new InterruptedIOException("recovery level read interrupted");
                    stopped.initCause(interrupted);stopped.addSuppressed(failure);throw stopped;
                }
            }
        }
    }

    /** NIO's exact access denial / Windows sharing reason on just the two
     * level input names. Unknown IO, invalid NBT, structural/policy refusal,
     * journal/directory denial and no-such-file stay immediate failures. */
    static boolean retryableStartupRead(Path world,IOException failure,boolean windows){
        if(!(failure instanceof FileSystemException file))return false;
        String path=file.getFile();
        if(!world.resolve("level.dat").toString().equals(path)&&!world.resolve("level.dat_old").toString().equals(path))return false;
        if(failure instanceof AccessDeniedException)return true;
        if(!windows)return false;
        String reason=file.getReason();
        return reason!=null&&(reason.equalsIgnoreCase("The process cannot access the file because it is being used by another process")
                ||reason.equalsIgnoreCase("The process cannot access the file because another process has locked a portion of the file"));
    }

    /** A retirement mark attests an earlier saved primary, not a now
     * missing or damaged one. Preserve it and its logs for explicit inspection.
     * If the primary needs a journal replacement, the writer must not start
     * with the fallback identity or an unreadable file as its new base. */
    private static Fallback beforeRetirement(Path world,Path rescue)throws IOException {
        var source=source(world);
        if(!source.previous())return null;
        for(String name:new String[]{"retiring.bin","retiring.bin.part"}){
            Path marker=rescue.resolve(name);
            try{
                Files.readAttributes(marker,BasicFileAttributes.class,NOFOLLOW_LINKS);
                throw new IOException("missing or damaged level.dat with pending retirement: "+marker);
            }catch(NoSuchFileException missing){
                // The retirement marker was not present.
            }
        }
        var primary=WorldTimeFiles.Image.capture(world.resolve("level.dat"));
        var previous=WorldTimeFiles.Image.capture(world.resolve("level.dat_old"));
        if(!Arrays.equals(previous.bytes(),source.bytes())||
                primary.bytes()!=null&&!damaged(primary.bytes()))
            throw new IOException("fallback level source changed during capture");
        return new Fallback(primary.digest(),previous.digest());
    }

    /** Native recovery may leave missing/damaged primary untouched when
     * its journal has no level write. Only after replay has finished, the
     * actual level loader publishes the already validated previous data.
     * Keep the valid previous bytes at their old name as well (copy-first),
     * and durably archive a corrupt primary before its name is replaced. */
    static void finishFallback(Path world,Fallback fallback,FileLock lease)throws IOException {
        if(fallback==null)return;
        if(!lease.isValid()||lease.isShared())throw new IOException("level fallback requires the exclusive world lease");
        var chosen=source(world);
        if(!chosen.previous()){
            // A pending current level record or a preceding fallback stage
            // has already published the primary; never replace it again.
            requireCurrent(chosen.bytes(),"level.dat");
            return;
        }
        var primary=WorldTimeFiles.Image.capture(world.resolve("level.dat"));
        var previous=WorldTimeFiles.Image.capture(world.resolve("level.dat_old"));
        if(!Objects.equals(primary.digest(),fallback.primaryDigest())||
                !Objects.equals(previous.digest(),fallback.previousDigest())||
                !Arrays.equals(previous.bytes(),chosen.bytes())||
                primary.bytes()!=null&&!damaged(primary.bytes()))
            throw new IOException("fallback level source changed before publication");
        Path archive=null;
        if(primary.bytes()!=null){
            String prefix="level.dat_corrupted_"+ARCHIVE_DATE.format(LocalDateTime.now());
            archive=world.resolve(prefix);
            // Do not replace a prior corruption archive. Same-second cuts
            // can keep another exact before-image with a private suffix.
            if(!absent(archive))archive=world.resolve(prefix+"_"+java.util.UUID.randomUUID().toString());
        }
        WorldTimeFiles.publishPreviousLevel(primary,previous,archive);
        requirePhysicalCurrent(read(primary.path()),"level.dat");
    }

    static RescueJournalPlan.Plan plan(Path world,String level,Map<String,byte[]> journals,
                                       boolean fingerprint)throws IOException {
        var original=source(world);
        var plan=RescueJournalPlan.plan(level,original.bytes(),journals,fingerprint,RescuePastMarks.names(world));
        if(plan.allPastMark()!=null)RescuePastMarks.requireAll(world,plan.allPastMark());
        if(plan.timedPastMark()!=null)plan=plan.withTimed(RescuePastMarks.requireTimed(world,plan.timedPastMark()));
        if(plan.timedHasOmitted()||plan.unmarkedOversizedEntity()){
            if(original.previous())throw new IOException("native bounded oversized recovery requires the existing current level identity");
            requireCurrent(original.bytes(),"level.dat");
        }
        if(original.previous()){
            // Native recovery leaves the primary as-is when there is no
            // level record. Exact journal identity still uses the known
            // valid backup; the actual startup loader handles fallback later.
            if(plan.batches()==0)throw new IOException("no complete journal batches for previous level recovery");
            var replacement=plan.files().stream().filter(row->row.key().equals("level.dat")).findFirst();
            if(replacement.isPresent())requireCurrent(replacement.orElseThrow().payload(),"journal level.dat");
        }
        return plan;
    }
}
