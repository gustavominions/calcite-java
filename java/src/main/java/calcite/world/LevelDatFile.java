package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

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

    /** Stage complete new bytes; publish the previous file as level.dat_old, then the replacement. */
    public static void saveCurrent(Path world, LevelData data, long lastPlayed) throws IOException {
        Objects.requireNonNull(data, "data");
        Path dir = directory(world);
        Path main = dir.resolve("level.dat");
        boolean existing = !Files.notExists(main, LinkOption.NOFOLLOW_LINKS);
        if (existing) readData(main); // Refuse to overwrite a malformed, outdated or incompatible source.
        byte[] payload = NbtCodec.writeNamed(new Named("", new CompoundTag(Map.of("Data", data.write(lastPlayed)))));
        if (payload.length > NbtCodec.DEFAULT_LIMITS.bytes()) {
            throw new IOException("level.dat exceeds the current NBT byte budget");
        }

        try (Stage replacement = new Stage(dir)) {
            try (var gzip = new GZIPOutputStream(Files.newOutputStream(replacement.path))) {
                gzip.write(payload);
            }
            force(replacement.path);
            if (existing) {
                try (Stage previous = new Stage(dir)) {
                    Files.copy(main, previous.path, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS);
                    force(previous.path);
                    previous.publish(dir.resolve("level.dat_old"));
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
            throw new IOException("level.dat root must hold a Data compound");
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
