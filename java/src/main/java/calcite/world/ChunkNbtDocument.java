package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Named-root Anvil chunk document with structured section access. Unmodified data and its order
 * are preserved. Version conversion, world data packs and game-level loading policy are external.
 */
public final class ChunkNbtDocument {
    public static final int DATA_VERSION_26_4_1 = 5141;
    private final String name;
    private final CompoundTag root;
    // Only an allocation hint, never retained encoded chunk bytes. An edited
    // document normally changes little from the loaded or last saved root.
    private volatile int encodedBytesHint;

    private ChunkNbtDocument(String name, CompoundTag root) {
        this(name,root,0);
    }

    private ChunkNbtDocument(String name, CompoundTag root, int encodedBytesHint) {
        this.name = name;
        this.root = root;
        this.encodedBytesHint = encodedBytesHint;
    }

    public static ChunkNbtDocument read(byte[] bytes) throws IOException {
        Named named = NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS);
        if (!(named.tag() instanceof CompoundTag root)) throw new IOException("Anvil chunk root is not a compound");
        return new ChunkNbtDocument(named.name(), root, bytes.length);
    }

    public static ChunkNbtDocument createFull(ChunkPos pos, int minSection) {
        var fields = new LinkedHashMap<String, Tag>();
        var emptyList = new ListTag(0, List.of());
        var emptyCompound = new CompoundTag(Map.of());
        // The pinned vanilla HashMap order is specified by upstream's join_chunk_sections writer.
        fields.put("zPos", new IntTag(pos.z()));
        fields.put("block_entities", emptyList);
        fields.put("yPos", new IntTag(minSection));
        fields.put("LastUpdate", new LongTag(0));
        fields.put("structures", emptyCompound);
        fields.put("InhabitedTime", new LongTag(0));
        fields.put("xPos", new IntTag(pos.x()));
        fields.put("Heightmaps", emptyCompound);
        fields.put("sections", emptyList);
        fields.put("block_ticks", emptyList);
        fields.put("PostProcessing", emptyList);
        fields.put("DataVersion", new IntTag(DATA_VERSION_26_4_1));
        fields.put("fluid_ticks", emptyList);
        fields.put("status", new StringTag("minecraft:full"));
        return new ChunkNbtDocument("", new CompoundTag(fields));
    }

    public CompoundTag tag() { return root; }
    /** A detached field stage with the source version retained in the document. */
    public record HistoricalFields(ChunkNbtDocument document,int sourceVersion,int throughVersion) {}

    /**
     * Apply selected historical entity and block-entity fields. This leaves the chunk layout,
     * terrain and DataVersion unchanged and does not produce a fully upgraded chunk.
     * Saves older than 1343 can use the selected early fields through 1343.
     */
    public HistoricalFields historicalFieldsThrough(int throughVersion) {
        int version = ChunkSidecarNbt.version(root,-1);
        var stage = HistoricalEraPipeline.chunkFields(root,version,throughVersion);
        return new HistoricalFields(withTag(stage.data()),stage.sourceVersion(),stage.throughVersion());
    }

    /** A detached chunk-layout stage. Nested entity and item migrations remain separate. */
    public record HistoricalChunkFields(ChunkNbtDocument document,int sourceVersion,int throughVersion) {}

    /** Apply the selected 1343–1519 chunk-layout stages while retaining DataVersion. */
    public HistoricalChunkFields historicalFlatteningFieldsThrough(int throughVersion) {
        int version = ChunkSidecarNbt.version(root,-1);
        CompoundTag data = HistoricalFlatteningChunk.upgrade(root,version,throughVersion);
        return new HistoricalChunkFields(withTag(data),version,throughVersion);
    }

    /** Apply selected chunk-layout stages, retaining the source DataVersion. */
    public HistoricalChunkFields historicalChunkFieldsThrough(int throughVersion,String dimension) {
        return historicalChunkFieldsThrough(throughVersion,dimension,null);
    }

    /** Supply the saved generator name for 2832 blending and below-zero retrogen. */
    public HistoricalChunkFields historicalChunkFieldsThrough(int throughVersion,String dimension,String generator) {
        int version = ChunkSidecarNbt.version(root,-1);
        CompoundTag data = HistoricalChunkStages.upgrade(root,version,throughVersion,dimension,generator);
        return new HistoricalChunkFields(withTag(data),version,throughVersion);
    }
    /** Apply the selected typed fields, items and chunk layout, retaining the original DataVersion. */
    public HistoricalChunkFields historicalChunkWithItemsThrough(int throughVersion,String dimension,String generator) {
        int version = ChunkSidecarNbt.version(root,-1);
        var stage = HistoricalEraPipeline.chunkWithItems(root,version,throughVersion,dimension,generator);
        return new HistoricalChunkFields(withTag(stage.data()),stage.sourceVersion(),stage.throughVersion());
    }

    public byte[] bytes() throws IOException {
        byte[] encoded = NbtCodec.writeNamed(new Named(name, root),encodedBytesHint);
        encodedBytesHint = encoded.length;
        return encoded;
    }
    byte[] bytesChecked() throws IOException { return NbtCodec.writeNamedChecked(new Named(name, root)); }

    public Optional<String> status() {
        return root.children().get("status") instanceof StringTag tag ? Optional.of(tag.value()) : Optional.empty();
    }
    public ChunkPos position() {
        if (root.children().get("xPos") instanceof IntTag x && root.children().get("zPos") instanceof IntTag z)
            return new ChunkPos(x.value(), z.value());
        throw new IllegalArgumentException("chunk xPos and zPos must be ints");
    }
    public List<ChunkSectionNbt> sections() {
        Tag sections = root.children().get("sections");
        if (sections == null) return List.of();
        if (!(sections instanceof ListTag list) || (list.elementType() != 10 && !list.elements().isEmpty()))
            throw new IllegalArgumentException("chunk sections must be a list of compounds");
        var out = new ArrayList<ChunkSectionNbt>(list.elements().size());
        for (Tag value : list.elements()) out.add(new ChunkSectionNbt((CompoundTag) value));
        return List.copyOf(out);
    }

    /** Keeps the original root name when patching known fields. */
    public ChunkNbtDocument withTag(CompoundTag fields) { return new ChunkNbtDocument(name,fields,encodedBytesHint); }

    /** Replaces a unique matching section at its original position, or appends a new section. */
    public ChunkNbtDocument withSection(ChunkSectionNbt updated) {
        Objects.requireNonNull(updated, "updated section");
        var values = new ArrayList<Tag>();
        boolean found = false;
        for (ChunkSectionNbt existing : sections()) {
            if (existing.y() != updated.y()) values.add(existing.tag());
            else {
                if (found) throw new IllegalArgumentException("duplicate chunk section at y=" + updated.y());
                values.add(updated.tag());
                found = true;
            }
        }
        if (!found) values.add(updated.tag());
        var copy = new LinkedHashMap<>(root.children());
        copy.put("sections", new ListTag(10, values));
        return new ChunkNbtDocument(name,new CompoundTag(copy),encodedBytesHint);
    }

    /** Batch edits with the same ordering and duplicate checks as successive section replacements. */
    SectionEdits editSections() { return new SectionEdits(this); }

    static final class SectionEdits {
        private final ChunkNbtDocument original;
        private ArrayList<ChunkSectionNbt> values;
        // A section Y is a byte. Zero denotes no entry, positive values are offsets + 1,
        // and negative values record a duplicate while retaining the first lookup position.
        private int[] offsets;
        private boolean changed;

        private SectionEdits(ChunkNbtDocument original) { this.original = original; }

        private void initialize() {
            if (values != null) return;
            values = new ArrayList<>(original.sections());
            offsets = new int[256];
            for (int i = 0; i < values.size(); i++) {
                int key = values.get(i).y() + 128;
                offsets[key] = offsets[key] == 0 ? i + 1 : -Math.abs(offsets[key]);
            }
        }

        Optional<ChunkSectionNbt> section(int y) {
            initialize();
            if (y < Byte.MIN_VALUE || y > Byte.MAX_VALUE || offsets[y + 128] == 0) return Optional.empty();
            return Optional.of(values.get(Math.abs(offsets[y + 128]) - 1));
        }

        void replace(ChunkSectionNbt updated) {
            Objects.requireNonNull(updated, "updated section");
            initialize();
            int key = updated.y() + 128;
            int position = offsets[key];
            if (position < 0) throw new IllegalArgumentException("duplicate chunk section at y=" + updated.y());
            if (position == 0) {
                values.add(updated);
                offsets[key] = values.size();
            } else {
                values.set(position - 1, updated);
            }
            changed = true;
        }

        ChunkNbtDocument finish() {
            if (!changed) return original;
            var tags = new ArrayList<Tag>(values.size());
            for (var section : values) tags.add(section.tag());
            var copy = new LinkedHashMap<>(original.root.children());
            copy.put("sections", new ListTag(10, tags));
            return new ChunkNbtDocument(original.name, new CompoundTag(copy));
        }
    }

    public Optional<ChunkSectionNbt> section(int y) {
        return sections().stream().filter(section -> section.y() == y).findFirst();
    }

    public void writeTo(AnvilRegionFile region, AnvilCompression compression, int timestamp) throws IOException {
        region.write(position(), bytes(), compression, timestamp);
    }

    public static Optional<ChunkNbtDocument> readFrom(AnvilRegionFile region, ChunkPos pos) throws IOException {
        var bytes = region.read(pos);
        if (bytes.isEmpty()) return Optional.empty();
        var document = read(bytes.get());
        if (!document.position().equals(pos)) throw new IOException("chunk position does not match its Anvil slot");
        return Optional.of(document);
    }
}
