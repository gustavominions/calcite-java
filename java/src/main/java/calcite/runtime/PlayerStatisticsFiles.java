package calcite.runtime;

import calcite.data.JsonReader;
import calcite.wire.MinecraftProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * Current-version world players/stats/&lt;verified UUID&gt;.json boundary. Pass an owner-controlled
 * world directory and serialize the player's reconnect/save sequence. Missing statistics do not
 * create directories. No historical username migration, plugin registry changes or data fixing.
 */
public final class PlayerStatisticsFiles {
    private static final int BYTES_LIMIT = 1 << 20;
    private final Path world;
    private final Path players;
    private final Path stats;

    public PlayerStatisticsFiles(Path worldDirectory) throws IOException {
        world = Objects.requireNonNull(worldDirectory).toAbsolutePath().normalize();
        if (!directory(world)) throw new IOException("world folder does not exist");
        players = world.resolve("players");
        stats = players.resolve("stats");
    }

    /** Read only the requested verified-id file, without following a symlink. */
    public synchronized Optional<PlayerStatistics> load(UUID verifiedPlayer, boolean scoring) throws IOException {
        var file = file(verifiedPlayer);
        if (!directory(world)) throw new IOException("world folder does not exist");
        if (!directory(players) || !directory(stats)) return Optional.empty();
        return read(file, scoring);
    }

    /** Commit a fully valid new document atomically after confirming an existing one is safe to replace. */
    public synchronized void save(UUID verifiedPlayer, PlayerStatistics current) throws IOException {
        Path file = file(verifiedPlayer);
        byte[] data = Objects.requireNonNull(current).saveJson().getBytes(StandardCharsets.UTF_8);
        if (data.length > BYTES_LIMIT) throw new IOException("statistics document exceeds write limit");
        if (!directory(world)) throw new IOException("world folder does not exist");
        if (!directory(players)) Files.createDirectory(players);
        if (!directory(stats)) Files.createDirectory(stats);
        read(file, false);
        var temporary = Files.createTempFile(stats, "stats-", ".pending");
        try {
            try (var out = FileChannel.open(temporary, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS)) {
                var bytes = ByteBuffer.wrap(data);
                while (bytes.hasRemaining()) out.write(bytes);
                out.force(true);
            }
            Files.move(temporary, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Path file(UUID verifiedPlayer) { return stats.resolve(Objects.requireNonNull(verifiedPlayer) + ".json"); }

    private static boolean directory(Path path) throws IOException {
        try {
            if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isDirectory())
                throw new IOException("expected a real directory at " + path.getFileName());
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    private static Optional<PlayerStatistics> read(Path file, boolean scoring) throws IOException {
        byte[] bytes;
        try {
            var attributes = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) throw new IOException("expected a regular statistics file");
            if (attributes.size() > BYTES_LIMIT) throw new IOException("statistics document exceeds read limit");
            try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                bytes = stream.readNBytes(BYTES_LIMIT + 1);
            }
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
        if (bytes.length > BYTES_LIMIT) throw new IOException("statistics document exceeds read limit");

        Object parsed;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            parsed = JsonReader.parseDocument(text);
        } catch (IllegalArgumentException ex) {
            throw new IOException("invalid statistics JSON; original retained", ex);
        }
        Integer version = PlayerStatistics.dataVersion(parsed);
        if (version == null || version != MinecraftProtocol.DATA_VERSION)
            throw new IOException("statistics file requires conversion or is not the current data version");
        var loaded = PlayerStatistics.fromTree(parsed, file.getFileName().toString(), scoring);
        if (!loaded.diagnostics().isEmpty())
            throw new IOException("invalid statistics data; original retained: " + loaded.diagnostics().getFirst());
        return Optional.of(loaded.stats());
    }
}
