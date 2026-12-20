package calcite.runtime;

import calcite.data.JsonReader;
import calcite.data.ProgressJson;
import calcite.wire.MinecraftProtocol;
import calcite.world.HistoricalPlayerProgress;
import calcite.world.SavedAdvancementProgress;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/** Read-time upgrades and explicit storage operations for verified players' progress documents. */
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

    /** A read-only admission can read the old username file without moving it. */
    public Optional<HistoricalPlayerProgress.Loaded> loadStatistics(UUID player,String playerName)throws IOException {
        Path players=world.resolve("players");
        Path folder=players.resolve(Kind.STATISTICS.folder);
        Path current=folder.resolve(Objects.requireNonNull(player)+".json");
        String legacyName=Objects.requireNonNull(playerName)+".json";
        if(!directory(world))throw new IOException("world folder does not exist");
        if(!directory(players)||!directory(folder))return Optional.empty();
        Path source=current;
        if(attributes(current).isEmpty()&&legacyName.matches("[a-z0-9._-]+")) {
            Path legacy=folder.resolve(legacyName);
            if(attributes(legacy).map(BasicFileAttributes::isRegularFile).orElse(false))source=legacy;
        }
        return readJson(source).map(document->HistoricalPlayerProgress.load(true,document.value()));
    }

    public record TypedAdvancements(List<SavedAdvancementProgress.Progress> progress,Integer sourceVersion,
                                    HistoricalPlayerProgress.Fallback fallback) {
        public TypedAdvancements { progress=List.copyOf(progress); }
    }

    /** Read typed saved claims without granting awards or binding anything to a live registry. */
    public Optional<TypedAdvancements> loadAdvancements(UUID player)throws IOException {
        var loaded=load(Kind.ADVANCEMENTS,player).orElse(null);
        if (loaded==null) return Optional.empty();
        try {
            return Optional.of(new TypedAdvancements(SavedAdvancementProgress.read(loaded.data()),
                    loaded.version(),loaded.fallback()));
        }
        catch (IllegalArgumentException malformed) {
            throw new IOException("Couldn't parse player advancements for "+player,malformed);
        }
    }

    /** Publish a complete ordered advancement snapshot. Caller holds the exclusive world save owner. */
    public synchronized void saveAdvancements(UUID player,Map<String,?> members)throws IOException {
        byte[] bytes;
        try { bytes=ProgressJson.advancements(Objects.requireNonNull(members),MinecraftProtocol.DATA_VERSION,BYTES_LIMIT); }
        catch(IllegalArgumentException bad) { throw new IOException("invalid advancement snapshot",bad); }
        saveAdvancementsSnapshot(player,bytes,body->{});
    }

    @FunctionalInterface public interface BeforePublish { void accept(byte[] bytes)throws IOException; }

    public synchronized void saveAdvancementsSnapshot(UUID player,byte[] bytes,BeforePublish witness)throws IOException {
        var players=world.resolve("players");
        var folder=players.resolve(Kind.ADVANCEMENTS.folder);
        var file=folder.resolve(Objects.requireNonNull(player)+".json");
        if(bytes.length>BYTES_LIMIT)throw new IOException("advancement snapshot exceeds limit");
        Object parsed;
        try{
            parsed=JsonReader.parseDocument(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            if(!Objects.equals(HistoricalPlayerProgress.version(parsed),MinecraftProtocol.DATA_VERSION))
                throw new IllegalArgumentException("invalid advancement version");
            SavedAdvancementProgress.read(parsed);
        }catch(IllegalArgumentException bad){throw new IOException("invalid advancement snapshot",bad);}
        if (!directory(world)) throw new IOException("world folder does not exist");
        if (!directory(players)) Files.createDirectory(players);
        if (!directory(folder)) Files.createDirectory(folder);
        var before=readJson(file);
        if(before.isPresent()){
            var loaded=HistoricalPlayerProgress.load(false,before.get().value());
            if(loaded.fallback()!=HistoricalPlayerProgress.Fallback.NONE||loaded.version()==null
                    ||loaded.version()>MinecraftProtocol.DATA_VERSION)
                throw new IOException("existing advancements cannot be upgraded; original retained");
            try{SavedAdvancementProgress.read(loaded.data());}
            catch(IllegalArgumentException bad){throw new IOException("existing advancements invalid; original retained",bad);}
        }

        var staged=Files.createTempFile(folder,"advancements-",".pending");
        try {
            try(var out=FileChannel.open(staged,WRITE,TRUNCATE_EXISTING,NOFOLLOW_LINKS)) {
                var body=ByteBuffer.wrap(bytes);
                while(body.hasRemaining())out.write(body);
                out.force(true);
            }
            Objects.requireNonNull(witness).accept(bytes);
            Files.move(staged,file,ATOMIC_MOVE,REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    public record StatsLocation(Path path, Optional<String> warning) {}

    /** Locate a legacy username save under an exclusive world save owner; do not replace an entry. */
    public synchronized StatsLocation locateStats(UUID player, String playerName) throws IOException {
        Path players = world.resolve("players");
        Path folder = players.resolve(Kind.STATISTICS.folder);
        Path current = folder.resolve(Objects.requireNonNull(player) + ".json");
        String fileName = Objects.requireNonNull(playerName) + ".json";
        if (!directory(world)) throw new IOException("world folder does not exist");
        if (!directory(players) || !directory(folder)) return new StatsLocation(current, Optional.empty());
        var presence = attributes(current);
        if (presence.isPresent() && !presence.get().isSymbolicLink())
            return new StatsLocation(current, Optional.empty());
        if (!fileName.matches("[a-z0-9._-]+")) return new StatsLocation(current, Optional.empty());
        Path legacy = folder.resolve(fileName);
        if (!attributes(legacy).map(BasicFileAttributes::isRegularFile).orElse(false))
            return new StatsLocation(current, Optional.empty());
        try {
            if (presence.isEmpty()) {
                Files.move(legacy,current);
                return new StatsLocation(current, Optional.empty());
            }
        } catch (IOException failedMove) {
            // The original file remains the read source if the owner couldn't move it.
        }
        return new StatsLocation(legacy, Optional.of("Failed to copy file " + fileName + " to " + current));
    }

    private static Optional<BasicFileAttributes> attributes(Path path) throws IOException {
        try { return Optional.of(Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS)); }
        catch (NoSuchFileException missing) { return Optional.empty(); }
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
