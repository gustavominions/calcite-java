package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * One owner-requested missing column beside previously saved stock Void terrain.
 * Publishes storage only; the level still owns holders, packet readiness and live bodies.
 */
public final class VoidChunkFrontier {
    public enum Completion { EXISTING, GENERATED }

    /** Identity binds a staged column to one demand, even if the same position is requested again. */
    public static final class Request {
        private final ChunkPos position;
        private Request(ChunkPos position) { this.position = position; }
        public ChunkPos position() { return position; }
    }

    private static final SavedChunkFeed.Dimension VOID = new SavedChunkFeed.Dimension(-64, 24, true);
    private final Thread owner = Thread.currentThread();
    private final SavedWorldStart world;
    private final VoidChunkGeneration generation;
    private Request active;
    private Plan plan;

    private record Plan(Completion kind, Map<ChunkPos, ChunkNbtDocument> parked,
                        Map<ChunkPos, String> snapshots, byte[] compressed) {}
    private record Checked(ChunkNbtDocument document, ChunkPacket packet) {}

    VoidChunkFrontier(SavedWorldStart world, VoidChunkGeneration generation) {
        this.world = world;
        this.generation = generation;
    }

    /** Reflects the original save lease only; reopening the same path cannot reactivate this frontier. */
    public boolean leaseActive() {
        owner();
        return world.acceptsVoidFrontier(this);
    }

    /** Offer fresh work after the world owner decides that a full chunk is wanted. */
    public Request request(ChunkPos position) {
        owner();
        VoidChunkGeneration.requireBounds(Objects.requireNonNull(position), 1);
        plan = null;
        return active = new Request(position);
    }

    public void cancel(Request request) {
        owner();
        if (request == active) {
            active = null;
            plan = null;
        }
    }

    /**
     * Distinguish an existing column from a genuinely absent one, then stage a canonical lit
     * center off disk. Rejection does not create a region or modify a neighboring column.
     */
    public boolean stage(Request request) throws IOException {
        owner();
        if (request == null || request != active) return false;
        plan = null;
        synchronized (world) {
            var paths = world.voidFrontierPaths(this, generation);
            var at = request.position();
            var saved = read(paths.region(), at);
            if (saved.isPresent()) {
                var bytes = saved.get();
                validateFull(paths, at, bytes);
                plan = new Plan(Completion.EXISTING, Map.of(), Map.of(at, SavedWorldWritePlan.digest(bytes)), null);
                return true;
            }
            var parked = new LinkedHashMap<ChunkPos, ChunkNbtDocument>();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var pos = new ChunkPos(at.x() + dx, at.z() + dz);
                parked.put(pos, generation.park(pos));
            }
            var snapshots = inspectFrontier(paths, at, parked);
            var finished = VoidChunkFinalization.finish(at, parked::get);
            var bytes = AnvilCompression.DEFLATE.compress(finished.bytes());
            plan = new Plan(Completion.GENERATED, parked, snapshots, bytes);
            return true;
        }
    }

    /**
     * After checking the holder's demand again, commit only the center to its unused slot.
     * A completion is a storage result, never permission to send or tick the chunk.
     */
    public Optional<Completion> commit(Request request, int timestamp) throws IOException {
        owner();
        if (request == null || request != active || plan == null) return Optional.empty();
        var staged = plan;
        cancel(request);
        synchronized (world) {
            var paths = world.voidFrontierPaths(this, generation);
            var at = request.position();
            if (staged.kind() == Completion.EXISTING) {
                var bytes = read(paths.region(), at);
                if (bytes.isEmpty() || !staged.snapshots().get(at).equals(SavedWorldWritePlan.digest(bytes.get())))
                    throw new IOException("Void frontier existing column changed after staging");
                return Optional.of(Completion.EXISTING);
            }
            if (!inspectFrontier(paths, at, staged.parked()).equals(staged.snapshots()))
                throw new IOException("Void frontier neighborhood changed after staging");
            try (var output = AnvilRegionFile.open(paths.region(), at.regionX(), at.regionZ(), true)) {
                if (!output.diagnostics().isEmpty() || output.hasChunk(at))
                    throw new IOException("Void frontier output slot is no longer unused");
                output.writePreflightCompressed(at, staged.compressed(), AnvilCompression.DEFLATE, timestamp);
            } catch (IOException | RuntimeException failure) {
                throw world.fenceVoidFrontier(failure);
            }
            return Optional.of(Completion.GENERATED);
        }
    }

    /** Owner-only, read-only reopen. It never requests or generates a missing column. */
    public Optional<ChunkPacket> reopenSaved(ChunkPos at) throws IOException {
        owner();
        synchronized (world) {
            var paths = world.voidFrontierPaths(this, generation);
            var raw = read(paths.region(), at);
            if (raw.isEmpty()) return Optional.empty();
            return Optional.of(decodeFull(paths, at, raw.orElseThrow()).packet());
        }
    }

    private static Map<ChunkPos, String> inspectFrontier(SavedWorldStart.VoidFrontierPaths paths, ChunkPos target,
                                                         Map<ChunkPos, ChunkNbtDocument> parked) throws IOException {
        if (read(paths.region(), target).isPresent()) throw new IOException("Void frontier target already exists");
        if (read(paths.entities(), target).isPresent() || read(paths.poi(), target).isPresent())
            throw new IOException("Void frontier target has an entity or POI sidecar");
        var snapshots = new LinkedHashMap<ChunkPos, String>();
        for (var entry : parked.entrySet()) {
            var pos = entry.getKey();
            if (pos.equals(target)) continue;
            var raw = read(paths.region(), pos);
            if (raw.isEmpty()) continue;
            var current = validateFull(paths, pos, raw.get());
            // A neighboring FULL column may be used only if its blocks and biomes match the
            // canonical parked column. Saved light, heightmaps and timestamp aren't reused.
            for (var section : entry.getValue().sections()) {
                var actual = current.section(section.y()).orElseThrow(() -> new IOException("missing Void frontier section: " + pos));
                var originalFields = section.tag().children();
                var actualFields = actual.tag().children();
                if (!Objects.equals(originalFields.get("block_states"), actualFields.get("block_states"))
                        || !Objects.equals(originalFields.get("biomes"), actualFields.get("biomes")))
                    throw new IOException("Void frontier declines an edited neighbor: " + pos);
            }
            snapshots.put(pos, SavedWorldWritePlan.digest(raw.get()));
        }
        if (snapshots.isEmpty()) throw new IOException("Void frontier requires an existing canonical FULL neighbor");
        return Map.copyOf(snapshots);
    }

    private static ChunkNbtDocument validateFull(SavedWorldStart.VoidFrontierPaths paths, ChunkPos at,
                                                 byte[] bytes) throws IOException {
        return decodeFull(paths, at, bytes).document();
    }

    private static Checked decodeFull(SavedWorldStart.VoidFrontierPaths paths, ChunkPos at, byte[] bytes) throws IOException {
        try {
            var document = ChunkNbtDocument.read(bytes);
            if (!document.position().equals(at)) throw new IOException("Void frontier saved chunk position differs");
            var feed = SavedChunkFeed.vanilla(paths.region(), VOID, (ignored, entity) -> Optional.empty());
            return new Checked(document, feed.fromDocument(document));
        } catch (IllegalArgumentException malformed) {
            throw new IOException("invalid Void frontier saved chunk: " + at, malformed);
        }
    }

    static Optional<byte[]> read(Path folder, ChunkPos at) throws IOException {
        var file = folder.resolve(at.regionFilename());
        Optional<byte[]> result = Optional.empty();
        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(file, BasicFileAttributes.class, NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            attrs = null;
        }
        if (attrs != null) {
            // Native open can leave a regular zero-byte region with no allocated slots.
            if (!attrs.isRegularFile() || (attrs.size() != 0 && attrs.size() < AnvilRegionFile.HEADER_BYTES))
                throw new IOException("invalid Void frontier region: " + file);
            try (var region = AnvilRegionFile.openReadOnly(folder, at.regionX(), at.regionZ())) {
                if (!region.diagnostics().isEmpty()) throw new IOException("unsafe Void frontier Anvil allocation: " + file);
                result = region.read(at);
            }
        }
        if (result.isEmpty() && !Files.notExists(folder.resolve(at.externalFilename()), NOFOLLOW_LINKS))
            throw new IOException("Void frontier slot has an orphaned external stream: " + at);
        return result;
    }

    private void owner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Void frontier is confined to its world owner");
    }
}
