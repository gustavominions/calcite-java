package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.ProtocolException;

import java.io.EOFException;
import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;

/**
 * Current-version, gzip-compressed level.dat metadata. The caller must hold the world's
 * exclusive session lock. This path never silently migrates old or incompatible metadata,
 * follows a level.dat link, or falls back to a non-atomic replacement.
 */
public final class LevelDatFile {
    private LevelDatFile() {}

    public static LevelData readCurrent(Path world) throws IOException {
        return LevelData.parse(readData(directory(world).resolve("level.dat")));
    }

    /** Same current physical read and validation, selected typed metadata
     * only for a healthy existing ordinary clock source. */
    static LevelData readCurrentOrdinary(Path world)throws IOException{
        return LevelData.parseCurrentOrdinary(readData(directory(world).resolve("level.dat")));
    }

    /** Check a stopped source or its private copy. A readable but incompatible primary is not corruption. */
    static boolean previousRecoveryArchivesPrimary(Path world)throws IOException{
        Path dir=directory(world),current=dir.resolve("level.dat"),previous=dir.resolve("level.dat_old");
        var primary=WorldTimeFiles.Image.capture(current);
        boolean archive=primary.bytes()!=null;
        if(archive&&!definitelyDamaged(primary.bytes())){
            // A readable compound with a missing/wrong Data field, unsupported
            // version or complete alternate raw root is not a damaged gzip
            // stream. Refuse rather than selecting a different level history.
            currentData(compressedRoot(primary.bytes()));
            throw new IOException("level.dat is readable; previous recovery is not needed");
        }
        var backup=WorldTimeFiles.Image.capture(previous);
        if(backup.bytes()==null)throw new NoSuchFileException(previous.toString());
        try { readPhysicalCurrent(backup.bytes()); }
        catch(IllegalArgumentException invalid){throw new IOException("invalid previous level metadata",invalid);}
        return archive;
    }

    /** Classifies bytes already read from the actual regular primary. Keep
     * incompatible readable metadata, codec limits and arbitrary I/O
     * failures outside the fallback. Vanilla's compressed root is read
     * prefix-wise; a damaged unused gzip trailer is not corruption. */
    static boolean definitelyDamaged(byte[] bytes)throws IOException {
        boolean gzip=bytes.length>=2&&(bytes[0]&255)==31&&(bytes[1]&255)==139;
        // A non-gzip image cannot be native level.dat, but a raw named NBT
        // compound might be an unsupported alternate save. Preserve it.
        if(!gzip&&(bytes.length==0||(bytes[0]&255)!=10))return true;
        try {
            var doc=gzip?NbtCodec.readCompressedNamed(new java.io.ByteArrayInputStream(bytes),NbtCodec.DEFAULT_LIMITS)
                    :NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
            return gzip&&!(doc.tag() instanceof CompoundTag);
        }catch(ZipException|EOFException|java.io.UTFDataFormatException malformed){
            return true;
        }catch(ProtocolException malformed){
            String message=malformed.getMessage();
            if(message!=null&&(message.startsWith("unknown NBT type ")||message.equals("invalid NBT list type or count")
                    ||!gzip&&message.startsWith("Not enough bytes in buffer")))return true;
            throw malformed;
        }
    }

    private static void regular(Path file)throws IOException{
        if(!Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isRegularFile())
            throw new IOException("not a regular file: "+file);
    }

    private static final class MalformedLevelData extends IOException {
        MalformedLevelData(String message){super(message);}
    }

    /** Stage complete new bytes; publish the previous file as level.dat_old, then the replacement. */
    public static void saveCurrent(Path world, LevelData data, long lastPlayed) throws IOException {
        Objects.requireNonNull(data, "data");
        Path dir = directory(world);
        Path main = dir.resolve("level.dat");
        // Keep the root used to construct the replacement and the exact
        // previous physical image in the same immutable cut.
        var before=WorldTimeFiles.Image.capture(main);
        var priorBefore=WorldTimeFiles.Image.capture(dir.resolve("level.dat_old"));
        boolean existing=before.bytes()!=null;
        Named document=existing?compressedRoot(before.bytes()):new Named("",new CompoundTag(Map.of()));
        CompoundTag previous=existing?currentData(document):null;
        var rootFields=new java.util.LinkedHashMap<>(((CompoundTag)document.tag()).children());
        rootFields.put("Data",previous==null ? data.write(lastPlayed) : data.writePreserving(previous,lastPlayed));
        byte[] payload=NbtCodec.writeNamed(new Named(document.name(),new CompoundTag(rootFields)));
        if (payload.length > NbtCodec.DEFAULT_LIMITS.bytes()) {
            throw new IOException("level.dat exceeds the current NBT byte budget");
        }

        try (Stage replacement = new Stage(dir)) {
            try (var gzip = new GZIPOutputStream(Files.newOutputStream(replacement.path))) {
                gzip.write(payload);
            }
            force(replacement.path);
            if (existing) {
                try (Stage prior = new Stage(dir)) {
                    Files.write(prior.path,before.bytes());
                    force(prior.path);
                    before.verify();priorBefore.verify();
                    MetadataPublication.replacePair(prior.path,dir.resolve("level.dat_old"),replacement.path,main,p->{});
                }
            }else{
                before.verify();priorBefore.verify();
                replacement.publish(main);
            }
        }
    }

    private static Path directory(Path world) throws IOException {
        Path path = Objects.requireNonNull(world, "world").toAbsolutePath().normalize();
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("world directory is missing or is not a real directory");
        }
        return path;
    }

    private static Named compressedRoot(byte[] bytes)throws IOException{
        return NbtCodec.readCompressedNamed(new ByteArrayInputStream(bytes),NbtCodec.DEFAULT_LIMITS);
    }

    /** Read an already captured, bounded physical gzip root. Native
     * WorldFolder stops at the complete NBT root: an unread trailer does
     * not invalidate the current saved metadata. This is not a validator
     * for prospective journal writes or arbitrary envelopes. */
    static LevelData readPhysicalCurrent(byte[] bytes)throws IOException{
        return LevelData.parse(currentData(compressedRoot(bytes)));
    }

    private static CompoundTag readData(Path file) throws IOException {
        regular(file);
        try(var source=Files.newInputStream(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            return currentData(NbtCodec.readCompressedNamed(source,NbtCodec.DEFAULT_LIMITS));
        }
    }

    private static CompoundTag currentData(Named document)throws IOException {
        if (!(document.tag() instanceof CompoundTag top) || !(top.children().get("Data") instanceof CompoundTag data))
            throw new MalformedLevelData("level.dat root must hold a Data compound");
        try { LevelData.requireCurrent(data); }
        catch (IllegalArgumentException failure) { throw new IOException(failure.getMessage(), failure); }
        return data;
    }

    private static void force(Path path) throws IOException {
        try (FileChannel f = FileChannel.open(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            f.force(true);
        }
    }

    private static final class Stage implements AutoCloseable {
        final Path path;
        Stage(Path dir) throws IOException { path = Files.createTempFile(dir, "level-", ".pending"); }
        void publish(Path target) throws IOException {
            MetadataPublication.moveWithRetry(path,target);
            MetadataPublication.syncMoved(target);
        }
        @Override public void close() throws IOException { Files.deleteIfExists(path); }
    }
}
