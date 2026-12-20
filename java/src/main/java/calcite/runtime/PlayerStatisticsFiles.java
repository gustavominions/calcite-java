package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import calcite.world.HistoricalPlayerProgress;
import calcite.data.JsonReader;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.runtime.PlayerProgressFiles.BYTES_LIMIT;
import static calcite.runtime.PlayerProgressFiles.directory;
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
        saveSnapshot(verifiedPlayer,Objects.requireNonNull(current).saveJson(),bytes -> {});
    }

    @FunctionalInterface public interface BeforePublish { void accept(byte[] bytes)throws IOException; }

    /** Publish a detached owner snapshot, with an optional recovery journal witness. */
    public synchronized void saveSnapshot(UUID verifiedPlayer,String json,BeforePublish witness)throws IOException {
        Path file = file(verifiedPlayer);
        byte[] data = Objects.requireNonNull(json).getBytes(StandardCharsets.UTF_8);
        Object parsed;
        try { parsed=JsonReader.parseDocument(json); }
        catch(IllegalArgumentException invalid){throw new IOException("invalid statistics snapshot",invalid);}
        if(!Objects.equals(PlayerStatistics.dataVersion(parsed),MinecraftProtocol.DATA_VERSION)
                || !PlayerStatistics.fromTree(parsed,file.getFileName().toString(),false).diagnostics().isEmpty())
            throw new IOException("invalid statistics snapshot");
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
            Objects.requireNonNull(witness).accept(data);
            Files.move(temporary, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Path file(UUID verifiedPlayer) { return stats.resolve(Objects.requireNonNull(verifiedPlayer) + ".json"); }

    private static Optional<PlayerStatistics> read(Path file, boolean scoring) throws IOException {
        var document = PlayerProgressFiles.readJson(file);
        if (document.isEmpty()) return Optional.empty();
        Object parsed = document.get().value();
        var fixed=HistoricalPlayerProgress.load(true,parsed);
        if(fixed.version()!=null && fixed.version()>MinecraftProtocol.DATA_VERSION)
            throw new IOException("statistics file is newer than this server; original retained");
        if(fixed.fallback()!=HistoricalPlayerProgress.Fallback.NONE)
            throw new IOException("statistics data could not be upgraded; original retained");
        var loaded = PlayerStatistics.fromTree(fixed.data(), file.getFileName().toString(), scoring);
        if (!loaded.diagnostics().isEmpty())
            throw new IOException("invalid statistics data; original retained: " + loaded.diagnostics().getFirst());
        return Optional.of(loaded.stats());
    }
}
