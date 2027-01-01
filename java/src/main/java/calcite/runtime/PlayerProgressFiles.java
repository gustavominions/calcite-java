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
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.READ;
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

    /**
     * Native locateStatsFile (CAL-164) for the admitted, exclusively reserved
     * player's real save owner. A successful old-name migration updates the
     * UUID path before the first load. An unavailable migration is not a license
     * to publish a second copy at a different path.
     */
    public synchronized Optional<HistoricalPlayerProgress.Loaded> loadOwnedStatistics(UUID player,String playerName)throws IOException{
        var located=locateStats(player,playerName);
        if(located.warning().isPresent())throw new IOException(located.warning().orElseThrow());
        return readJson(located.path()).map(document->HistoricalPlayerProgress.load(true,document.value()));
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
        prepareAdvancementsSnapshot(player,bytes).publish(witness);
    }

    /** Verify the authorized snapshot and its current target before a coupled journal batch. */
    public synchronized PreparedSnapshot prepareAdvancementsSnapshot(UUID player,byte[] bytes)throws IOException {
        var players=world.resolve("players");
        var folder=players.resolve(Kind.ADVANCEMENTS.folder);
        var file=folder.resolve(Objects.requireNonNull(player)+".json");
        if(bytes.length>BYTES_LIMIT)throw new IOException("advancement snapshot exceeds limit");
        bytes=bytes.clone();
        checkedAdvancements(bytes);
        prepareFolder(world,players,folder);
        var before=readJson(file);
        if(before.isPresent()){
            var loaded=HistoricalPlayerProgress.load(false,before.get().value());
            if(loaded.fallback()!=HistoricalPlayerProgress.Fallback.NONE||loaded.version()==null
                    ||loaded.version()>MinecraftProtocol.DATA_VERSION)
                throw new IOException("existing advancements cannot be upgraded; original retained");
            try{SavedAdvancementProgress.read(loaded.data());}
            catch(IllegalArgumentException bad){throw new IOException("existing advancements invalid; original retained",bad);}
        }

        return new PreparedSnapshot(folder,file,before,bytes);
    }

    private static Object checkedAdvancements(byte[] bytes)throws IOException{
        if(bytes.length>BYTES_LIMIT)throw new IOException("advancement snapshot exceeds limit");
        try{
            Object parsed=JsonReader.parseDocument(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            if(!Objects.equals(HistoricalPlayerProgress.version(parsed),MinecraftProtocol.DATA_VERSION))
                throw new IllegalArgumentException("invalid advancement version");
            SavedAdvancementProgress.read(parsed);
            return parsed;
        }catch(IllegalArgumentException bad){throw new IOException("invalid advancement snapshot",bad);}
    }

    /** Parse an immutable kept advancement document with the same exact input
     * validation used by the writer, rather than a disk or legacy fallback. */
    public static HistoricalPlayerProgress.Loaded readPendingAdvancements(byte[] bytes)throws IOException{
        return HistoricalPlayerProgress.load(false,checkedAdvancements(Objects.requireNonNull(bytes)));
    }

    /** A detached exact before/after image. Publication still rechecks the target under the world lease. */
    public static final class PreparedSnapshot {
        private final Path folder,target;
        private final Optional<Document> before;
        private final byte[] bytes;
        private final boolean changed;
        private boolean used;

        PreparedSnapshot(Path folder,Path target,Optional<Document> before,byte[] bytes){
            this.folder=folder;this.target=target;this.before=before;this.bytes=bytes;
            changed=before.isEmpty()||!Arrays.equals(before.orElseThrow().bytes(),bytes);
        }
        public void verify()throws IOException{verifyWritable(target,before);}
        public byte[] changedBytes(){return changed?bytes.clone():null;}
        /** Only the owner-supplied plan for this exact typed file may be
         * included in an ordinary complete player family. */
        public boolean targetIs(Path expected){return target.equals(expected.toAbsolutePath().normalize());}
        /** Exact physical readback after the actual durable publication,
         * including an unchanged progress document. No new write or read
         * of another player's records. */
        public void verifyPublished()throws IOException{
            if(!used||!Arrays.equals(readJson(target).map(Document::bytes).orElse(null),bytes))
                throw new IOException("player progress physical receipt differs");
        }
        public void publish(BeforePublish witness)throws IOException{
            if(used)throw new IOException("progress plan already used");
            used=true;
            publishSnapshot(folder,target,before,bytes,witness);
        }
    }

    static void prepareFolder(Path world,Path players,Path folder)throws IOException{
        if(!directory(world))throw new IOException("world folder does not exist");
        if(!directory(players)){
            Files.createDirectory(players);
            syncDirectory(world);
        }
        if(!directory(folder)){
            Files.createDirectory(folder);
            syncDirectory(players);
        }
    }

    /** storage/world.calx replace_file: check write access, skip exact no-op, sync renamed data. */
    static void publishSnapshot(Path folder,Path target,Optional<Document> before,byte[] bytes,
                                BeforePublish witness)throws IOException {
        Objects.requireNonNull(witness);
        verifyWritable(target,before);
        if(before.isPresent()&&Arrays.equals(before.orElseThrow().bytes(),bytes))return;
        var staged=Files.createTempFile(folder,"progress-",".pending");
        try{
            try(var out=FileChannel.open(staged,WRITE,TRUNCATE_EXISTING,NOFOLLOW_LINKS)){
                var data=ByteBuffer.wrap(bytes);
                while(data.hasRemaining())if(out.write(data)<=0)throw new IOException("progress write made no progress");
                out.force(true);
            }
            // The complete temp body is durable and the journal gets its exact bytes before publication.
            witness.accept(bytes.clone());
            verifyWritable(target,before);
            Files.move(staged,target,ATOMIC_MOVE,REPLACE_EXISTING);
            syncDirectory(folder);
        }finally{Files.deleteIfExists(staged);}
    }

    private static void verifyWritable(Path target,Optional<Document> before)throws IOException{
        if(before.isEmpty()){
            if(attributes(target).isPresent())throw new IOException("progress file appeared before publication");
            return;
        }
        var expected=before.orElseThrow().bytes();
        if(!attributes(target).map(BasicFileAttributes::isRegularFile).orElse(false))
            throw new IOException("progress file changed before publication");
        // POSIX rename can replace even a read-only file. Native replace_file opens it
        // to write first; check this even for byte-identical saves and recheck after witness.
        try(var file=FileChannel.open(target,READ,WRITE,NOFOLLOW_LINKS)){
            if(file.size()!=expected.length)throw new IOException("progress file changed before publication");
            var block=ByteBuffer.allocate(Math.min(8192,expected.length));
            int offset=0;
            while(offset<expected.length){
                block.clear();block.limit(Math.min(block.capacity(),expected.length-offset));
                int read=file.read(block);
                if(read<=0||!Arrays.equals(block.array(),0,read,expected,offset,offset+read))
                    throw new IOException("progress file changed before publication");
                offset+=read;
            }
            if(file.size()!=expected.length)throw new IOException("progress file changed before publication");
        }
    }

    static void syncDirectory(Path folder)throws IOException{
        try(var channel=FileChannel.open(folder,READ,NOFOLLOW_LINKS)){
            channel.force(true);
        }catch(AccessDeniedException denied){
            // Same limitation as the rescue journal: Windows NIO cannot open a directory for fsync.
            if(!System.getProperty("os.name","").toLowerCase(java.util.Locale.ROOT).startsWith("windows")
                    ||!directory(folder))throw denied;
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
        if (presence.isEmpty()) {
            boolean moved;
            try {Files.move(legacy,current);moved=true;}
            catch(IOException failedMove){moved=false;}
            if(moved){
                // The name, and not only the prior file contents, must be durable
                // before a checkpoint treats the UUID file as its saved baseline.
                syncDirectory(folder);
                return new StatsLocation(current,Optional.empty());
            }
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
    record Document(Object value,byte[] bytes) {}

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
            return Optional.of(new Document(JsonReader.parseDocument(text),bytes));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("invalid progress JSON; original retained", malformed);
        }
    }
}
