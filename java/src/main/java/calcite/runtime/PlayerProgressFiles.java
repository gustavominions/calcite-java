package calcite.runtime;

import calcite.data.JsonReader;
import calcite.world.HistoricalPlayerProgress;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read-time upgrades of verified players' progress documents. Does not publish or move a save. */
public final class PlayerProgressFiles {
    static final int BYTES_LIMIT = 1 << 20;

    public enum Kind {
        STATISTICS("stats"), ADVANCEMENTS("advancements");
        private final String folder;
        Kind(String folder) { this.folder = folder; }
    }

    private final Path world;

    public PlayerProgressFiles(Path world) {
        this.world = Objects.requireNonNull(world).toAbsolutePath().normalize();
    }

    public Optional<HistoricalPlayerProgress.Loaded> load(Kind kind, UUID player) throws IOException {
        Objects.requireNonNull(player);
        Path players = world.resolve("players");
        Path folder = players.resolve(Objects.requireNonNull(kind).folder);
        if (!directory(world)) throw new IOException("world folder does not exist");
        if (!directory(players) || !directory(folder)) return Optional.empty();
        return readJson(folder.resolve(player + ".json"))
                .map(document -> HistoricalPlayerProgress.load(kind == Kind.STATISTICS, document.value()));
    }

    static boolean directory(Path path) throws IOException {
        try {
            if (!Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS).isDirectory())
                throw new IOException("expected a real directory at " + path.getFileName());
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        }
    }

    // A present document may contain JSON null, which isn't an absent file.
    record Document(Object value) {}

    static Optional<Document> readJson(Path file) throws IOException {
        byte[] bytes;
        try {
            var attributes = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) throw new IOException("expected a regular progress file");
            if (attributes.size() > BYTES_LIMIT) throw new IOException("progress document exceeds read limit");
            try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                bytes = stream.readNBytes(BYTES_LIMIT + 1);
            }
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
        if (bytes.length > BYTES_LIMIT) throw new IOException("progress document exceeds read limit");
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return Optional.of(new Document(JsonReader.parseDocument(text)));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("invalid progress JSON; original retained", malformed);
        }
    }
}
