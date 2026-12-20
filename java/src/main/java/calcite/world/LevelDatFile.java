package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.ProtocolException;

import java.io.EOFException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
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

    /** Check a stopped source or its private copy. A readable but incompatible primary is not corruption. */
    static boolean previousRecoveryArchivesPrimary(Path world)throws IOException{
        Path dir=directory(world),current=dir.resolve("level.dat"),previous=dir.resolve("level.dat_old");
        boolean archive;
        try{
            regular(current);
            try {
                readData(current);
                throw new IOException("level.dat is readable; previous recovery is not needed");
            }catch(ZipException|EOFException|ProtocolException|MalformedLevelData corrupt){
                archive=true;
            }
        }catch(NoSuchFileException missing){
            archive=false;
        }
        regular(previous);
        try { LevelData.parse(readData(previous)); }
        catch(IllegalArgumentException invalid){throw new IOException("invalid previous level metadata",invalid);}
        return archive;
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
        boolean existing = !Files.notExists(main, LinkOption.NOFOLLOW_LINKS);
        CompoundTag previous=existing ? readData(main) : null; // Validate before replacing an existing source.
        Named document=existing ? WorldTimeFiles.document(WorldTimeFiles.Image.capture(main))
                : new Named("",new CompoundTag(Map.of()));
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
                    Files.copy(main, prior.path, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS);
                    force(prior.path);
                    prior.publish(dir.resolve("level.dat_old"));
                }
            }
            replacement.publish(main);
        }
    }

    private static Path directory(Path world) throws IOException {
        Path path = Objects.requireNonNull(world, "world").toAbsolutePath().normalize();
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("world directory is missing or is not a real directory");
        }
        return path;
    }

    private static CompoundTag readData(Path file) throws IOException {
        int max = NbtCodec.DEFAULT_LIMITS.bytes();
        byte[] bytes;
        try (var source = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             var gzip = new GZIPInputStream(source)) {
            bytes = gzip.readNBytes(max + 1);
        }
        if (bytes.length > max) throw new IOException("decompressed level.dat exceeds the NBT byte budget");
        var root = NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
        if (!(root instanceof CompoundTag top) || !(top.children().get("Data") instanceof CompoundTag data)) {
            throw new MalformedLevelData("level.dat root must hold a Data compound");
        }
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
            Files.move(path, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        @Override public void close() throws IOException { Files.deleteIfExists(path); }
    }
}
