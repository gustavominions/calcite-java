package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Entity-sidecar storage under an exclusively owned world lease. Unknown entities are retained. */
public final class ItemEntityAnvil {
    public record Snapshot(ChunkPos position, Optional<String> digest, CompoundTag root, List<CompoundTag> entities) {
        public Snapshot {
            Objects.requireNonNull(position); Objects.requireNonNull(digest); Objects.requireNonNull(root);
            entities = List.copyOf(entities);
        }
    }
    private final Path directory;
    public ItemEntityAnvil(Path directory) { this.directory = Objects.requireNonNull(directory).toAbsolutePath().normalize(); }

    public synchronized Snapshot read(ChunkPos pos) throws IOException {
        var bytes = bytes(pos);
        if (bytes.isEmpty()) {
            var root = EntityChunkData.writeCurrent(pos, List.of());
            return new Snapshot(pos, Optional.empty(), root, List.of());
        }
        var named = NbtCodec.readNamed(bytes.orElseThrow(), NbtCodec.DEFAULT_LIMITS);
        if (!(named.tag() instanceof CompoundTag root)) throw new IOException("entity sidecar root is not a compound");
        try {
            var decoded = EntityChunkData.readCurrent(pos, root);
            if (decoded.placement() != EntityChunkData.Placement.RIGHT || !decoded.diagnostics().isEmpty()
                    || !(root.children().get("Entities") instanceof ListTag list)
                    || list.elements().size() != decoded.entities().size()
                    || (!list.elements().isEmpty() && list.elementType() != 10))
                throw new IOException("unsafe entity sidecar at " + pos);
            return new Snapshot(pos, Optional.of(SavedWorldWritePlan.digest(bytes.orElseThrow())), root, decoded.entities());
        } catch (IllegalArgumentException invalid) { throw new IOException("unsupported entity sidecar at " + pos, invalid); }
    }
    /** Install generated entities only into an absent sidecar, preserving every existing section. */
    public synchronized boolean initializeIfAbsent(ChunkPos pos,List<CompoundTag> entities,int timestamp,
                                                   Runnable beginWrite)throws IOException {
        var prior=read(pos);
        if(prior.digest().isPresent())return false;
        write(Map.of(pos,prior),Map.of(pos,List.copyOf(entities)),timestamp,beginWrite);
        return true;
    }
    private Optional<byte[]> bytes(ChunkPos pos) throws IOException {
        try (var region = AnvilRegionFile.openReadOnly(directory, pos.regionX(), pos.regionZ())) {
            if (!region.diagnostics().isEmpty()) throw new IOException("unsafe entity region at " + pos);
            return region.read(pos);
        } catch (NoSuchFileException missing) {
            Path region = directory.resolve("r." + pos.regionX() + "." + pos.regionZ() + ".mca");
            if (!Files.notExists(region, LinkOption.NOFOLLOW_LINKS)) throw missing;
            return Optional.empty();
        }
    }
    /**
     * Compare all inputs and prepare all compressed bodies before writing any member. A failed
     * multi-region write can be partial and must be treated as an uncertain world save.
     */
    public synchronized Map<ChunkPos,Snapshot> write(Map<ChunkPos,Snapshot> before,
            Map<ChunkPos,List<CompoundTag>> entities, int timestamp, Runnable beginWrite) throws IOException {
        if (!before.keySet().equals(entities.keySet())) throw new IllegalArgumentException("entity write keys differ");
        Objects.requireNonNull(beginWrite);
        var ordered = before.keySet().stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList();
        var roots = new LinkedHashMap<ChunkPos,CompoundTag>();
        var payloads = new HashMap<ChunkPos,byte[]>();
        for (var pos : ordered) {
            var prior = before.get(pos);
            if (!pos.equals(prior.position()) || !read(pos).digest().equals(prior.digest()))
                throw new IOException("entity sidecar changed before save at " + pos);
            var fields = new LinkedHashMap<String,Tag>(prior.root().children());
            var rows = new ArrayList<Tag>(entities.get(pos));
            fields.put("Entities", new ListTag(rows.isEmpty() ? 0 : 10, rows));
            var root = new CompoundTag(fields);
            byte[] body = NbtCodec.writeNamed(new NbtCodec.Named("", root));
            NbtCodec.readNamed(body, NbtCodec.DEFAULT_LIMITS);
            roots.put(pos, root);
            payloads.put(pos, AnvilCompression.DEFLATE.compress(body));
        }
        record Region(int x, int z) {}
        var regions = new LinkedHashMap<Region,AnvilRegionFile>();
        try {
            for (var pos : ordered) {
                var key = new Region(pos.regionX(), pos.regionZ());
                var region = regions.get(key);
                if (region == null) {
                    region = AnvilRegionFile.open(directory, key.x(), key.z(), true);
                    regions.put(key, region);
                    if (!region.diagnostics().isEmpty()) throw new IOException("unsafe writable entity region");
                }
                region.checkEncodedReplacePreflight(pos, payloads.get(pos).length, AnvilCompression.DEFLATE);
            }
            // Recheck after obtaining the writable handles, before the first payload.
            for (var pos : ordered) {
                var region = regions.get(new Region(pos.regionX(), pos.regionZ()));
                var actual = region.read(pos).map(SavedWorldWritePlan::digest);
                if (!actual.equals(before.get(pos).digest())) throw new IOException("entity region changed at " + pos);
            }
            if (!ordered.isEmpty()) beginWrite.run();
            for (var pos : ordered) regions.get(new Region(pos.regionX(), pos.regionZ()))
                    .writePreflightCompressed(pos, payloads.get(pos), AnvilCompression.DEFLATE, timestamp);
        } finally {
            IOException failure = null;
            for (var region : regions.values()) try { region.close(); }
            catch (IOException error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
            if (failure != null) throw failure;
        }
        var result = new LinkedHashMap<ChunkPos,Snapshot>();
        for (var pos : ordered) result.put(pos, read(pos));
        return Map.copyOf(result);
    }
}
