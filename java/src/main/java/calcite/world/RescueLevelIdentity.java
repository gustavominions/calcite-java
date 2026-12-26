package calcite.world;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.UTFDataFormatException;
import java.util.zip.ZipException;
import calcite.wire.ProtocolException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Narrow CAL-3121 missing/damaged primary recovery, using the journal's own hash proof. */
final class RescueLevelIdentity {
    private record Source(byte[] bytes, boolean previous) {}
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
        requireCurrent(previous,"level.dat_old");
        return new Source(previous,true);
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
    static void preflight(Path world)throws IOException {
        if(absent(world.resolve("level.dat"))){
            requireCurrent(read(world.resolve("level.dat_old")),"level.dat_old");
            return;
        }
        // Preserve the existing one-read normal metadata preflight. Only a
        // failed read/parse is eligible for the distinct bounded damage test.
        try{WorldMetadataMigration.open(world,true);}
        catch(IOException failed){
            if(!source(world).previous())throw failed;
        }
    }

    /** A retirement mark attests an earlier saved primary, not a now
     * missing or damaged one. Preserve it and its logs for explicit inspection.
     * If the primary needs a journal replacement, the writer must not start
     * with the fallback identity or an unreadable file as its new base. */
    static boolean beforeRetirement(Path world,Path rescue)throws IOException {
        if(!source(world).previous())return false;
        for(String name:new String[]{"retiring.bin","retiring.bin.part"}){
            Path marker=rescue.resolve(name);
            try{
                Files.readAttributes(marker,BasicFileAttributes.class,NOFOLLOW_LINKS);
                throw new IOException("missing or damaged level.dat with pending retirement: "+marker);
            }catch(NoSuchFileException missing){
                // The retirement marker was not present.
            }
        }
        return true;
    }

    static void requireRestoredPrimary(Path world)throws IOException {
        if(source(world).previous())throw new IOException("missing or damaged level.dat requires a pending journal level write");
    }

    static RescueJournalPlan.Plan plan(Path world,String level,Map<String,byte[]> journals,
                                       boolean fingerprint)throws IOException {
        var original=source(world);
        var plan=RescueJournalPlan.plan(level,original.bytes(),journals,fingerprint,RescuePastMarks.names(world));
        if(plan.allPastMark()!=null)RescuePastMarks.requireAll(world,plan.allPastMark());
        if(plan.timedPastMark()!=null)plan=plan.withTimed(RescuePastMarks.requireTimed(world,plan.timedPastMark()));
        if(original.previous()){
            // Do not implicitly restore a backup or retire a journal that cannot restore the primary.
            // The known bytes must identify the world and a current pending level write must be present.
            var replacement=plan.files().stream().filter(row->row.key().equals("level.dat")).findFirst();
            if(replacement.isEmpty())throw new IOException("missing or damaged level.dat requires a pending journal level write");
            requireCurrent(replacement.orElseThrow().payload(),"journal level.dat");
        }
        return plan;
    }
}
