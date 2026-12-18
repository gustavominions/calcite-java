package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Current-version entity and POI sidecars in separately owner-opened Anvil regions.
 * No migration, live entity loading, automatic repair or filesystem discovery.
 * Pass the correct file for each sidecar type and the region's exclusive owner.
 */
public final class ChunkSidecarFiles {
    private final AnvilRegionFile entityRegion;
    private final AnvilRegionFile poiRegion;

    public ChunkSidecarFiles(AnvilRegionFile entityRegion, AnvilRegionFile poiRegion) {
        this.entityRegion = Objects.requireNonNull(entityRegion);
        this.poiRegion = Objects.requireNonNull(poiRegion);
        if (entityRegion == poiRegion) throw new IllegalArgumentException("entity and POI region owners must be distinct");
    }

    public Optional<EntityChunkData.Decoded> readEntities(ChunkPos position) throws IOException {
        return entities(entityRegion.read(position), position);
    }

    public Optional<PoiChunkData.Decoded> readPoi(ChunkPos position, int minSection, int sectionCount) throws IOException {
        return poi(poiRegion.read(position), minSection, sectionCount);
    }

    public synchronized void writeEntities(ChunkPos position, List<CompoundTag> records, int timestamp) throws IOException {
        if (!entityRegion.diagnostics().isEmpty()) throw new IOException("unsafe entity region header; not replaced");
        var previous = entityRegion.read(position);
        if (previous.isPresent()) {
            var decoded = entities(previous, position).orElseThrow();
            if (decoded.placement() != EntityChunkData.Placement.RIGHT || !decoded.diagnostics().isEmpty()
                    || !ChunkSidecarNbt.read(previous.get()).equals(EntityChunkData.writeCurrent(position, decoded.entities())))
                throw new IOException("malformed, misplaced or unmodeled current entity record; not replaced");
        }
        byte[] bytes = ChunkSidecarNbt.write(EntityChunkData.writeCurrent(position, records));
        entityRegion.write(position, bytes, AnvilCompression.DEFLATE, timestamp);
    }

    public synchronized void writePoi(ChunkPos position, PoiChunkData.Chunk chunk, int timestamp) throws IOException {
        if (!poiRegion.diagnostics().isEmpty()) throw new IOException("unsafe POI region header; not replaced");
        for (var entry : chunk.sections().entrySet()) {
            var slots = new HashSet<Integer>();
            for (var record : entry.getValue().records()) {
                if (record.x() >> 4 != position.x() || record.z() >> 4 != position.z() || record.y() >> 4 != entry.getKey()
                        || !slots.add(record.key()))
                    throw new IOException("out-of-section or duplicate POI record; not replaced");
            }
        }
        var previous = poiRegion.read(position);
        if (previous.isPresent()) {
            var decoded = poi(previous, chunk.minSection(), chunk.sectionCount()).orElseThrow();
            if (!decoded.diagnostics().isEmpty()
                    || !equivalentPoi(ChunkSidecarNbt.read(previous.get()), PoiChunkData.writeCurrent(decoded.chunk())))
                throw new IOException("malformed or unmodeled current POI record; not replaced");
        }
        byte[] bytes = ChunkSidecarNbt.write(PoiChunkData.writeCurrent(chunk));
        poiRegion.write(position, bytes, AnvilCompression.DEFLATE, timestamp);
    }

    // The native table may enumerate records in another order after reload; only their
    // membership is significant here. Compound keys outside the modeled schema are not dropped.
    private static boolean equivalentPoi(CompoundTag candidate, CompoundTag canonical) {
        if (!candidate.children().keySet().equals(canonical.children().keySet())
                || !canonical.children().get("DataVersion").equals(candidate.children().get("DataVersion"))
                || !(candidate.children().get("Sections") instanceof CompoundTag seen)
                || !(canonical.children().get("Sections") instanceof CompoundTag expected)
                || !seen.children().keySet().equals(expected.children().keySet())) return false;
        for (var entry : expected.children().entrySet()) {
            if (!(entry.getValue() instanceof CompoundTag e) || !(seen.children().get(entry.getKey()) instanceof CompoundTag a)
                    || !e.children().keySet().equals(a.children().keySet())
                    || !Objects.equals(e.children().get("Valid"), a.children().get("Valid"))
                    || !(e.children().get("Records") instanceof ListTag eRecords)
                    || !(a.children().get("Records") instanceof ListTag aRecords)
                    || aRecords.elements().size() != eRecords.elements().size()
                    || !new HashSet<>(aRecords.elements()).equals(new HashSet<>(eRecords.elements()))) return false;
        }
        return true;
    }

    private static Optional<EntityChunkData.Decoded> entities(Optional<byte[]> data, ChunkPos pos) throws IOException {
        if (data.isEmpty()) return Optional.empty();
        try {
            return Optional.of(EntityChunkData.readCurrent(pos, ChunkSidecarNbt.read(data.get())));
        } catch (IllegalArgumentException wrongVersion) {
            throw new IOException(wrongVersion.getMessage(), wrongVersion);
        }
    }

    private static Optional<PoiChunkData.Decoded> poi(Optional<byte[]> data, int min, int count) throws IOException {
        if (data.isEmpty()) return Optional.empty();
        try {
            return Optional.of(PoiChunkData.readCurrent(min, count, ChunkSidecarNbt.read(data.get())));
        } catch (IllegalArgumentException wrongVersion) {
            throw new IOException(wrongVersion.getMessage(), wrongVersion);
        }
    }
}
