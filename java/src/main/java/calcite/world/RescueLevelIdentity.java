package calcite.world;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Narrow CAL-3121 recovery of a level.dat replacement cut, using the journal's own hash proof. */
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

    private static Source source(Path world)throws IOException {
        Path primary=world.resolve("level.dat");
        // Missing at the metadata lookup only. An existing but unreadable primary is not absent.
        if(!absent(primary))return new Source(read(primary),false);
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

    /** Existing metadata migration precondition, except at a genuine missing-primary cut. */
    static void preflight(Path world)throws IOException {
        if(!absent(world.resolve("level.dat")))WorldMetadataMigration.open(world,true);
        else requireCurrent(read(world.resolve("level.dat_old")),"level.dat_old");
    }

    /** A retirement mark attests an earlier saved primary, not the present missing one.
     * Leave both the mark and its logs untouched for explicit inspection instead of deleting them. */
    static void beforeRetirement(Path world,Path rescue)throws IOException {
        if(!absent(world.resolve("level.dat")))return;
        for(String name:new String[]{"retiring.bin","retiring.bin.part"}){
            Path marker=rescue.resolve(name);
            try{
                Files.readAttributes(marker,BasicFileAttributes.class,NOFOLLOW_LINKS);
                throw new IOException("missing level.dat with pending retirement: "+marker);
            }catch(NoSuchFileException missing){
                // The retirement marker was not present.
            }
        }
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
            if(replacement.isEmpty())throw new IOException("missing level.dat requires a pending journal level write");
            requireCurrent(replacement.orElseThrow().payload(),"journal level.dat");
        }
        return plan;
    }
}
