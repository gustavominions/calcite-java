package calcite.world;

// Port of pinned Calcite storage.entities, distributed under MIT.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Entity chunk tags before game entities are instantiated, separate from terrain chunk NBT. */
public final class EntityChunkData {
    private EntityChunkData() {}

    public enum Placement { RIGHT, MISPLACED, UNREADABLE }
    public record Diagnostic(int level, String text) {}
    public record Decoded(Placement placement, ChunkPos storedAt, List<CompoundTag> entities, List<Diagnostic> diagnostics) {
        public Decoded {
            entities = List.copyOf(entities);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    public static Decoded readCurrent(ChunkPos expected, CompoundTag root) {
        if (ChunkSidecarNbt.version(root, -1) != MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("entity chunk needs its originating version or an explicit conversion");
        return decode(expected, root, false);
    }

    /**
     * Applies the selected historical field stages to an entity sidecar. The returned data
     * retains its source DataVersion and cannot be published as a completed upgrade.
     */
    public static HistoricalEraPipeline.Stage historicalFieldsThrough(CompoundTag root,int throughVersion) {
        int version = ChunkSidecarNbt.version(root,-1);
        return HistoricalEraPipeline.entityChunkFields(root,version,throughVersion);
    }

    /** Apply the selected typed fields and their items without publishing an upgraded sidecar. */
    public static HistoricalEraPipeline.Stage historicalFieldsWithItemsThrough(CompoundTag root,int throughVersion) {
        int version = ChunkSidecarNbt.version(root,-1);
        return HistoricalEraPipeline.entityChunkWithItems(root,version,throughVersion);
    }

    /**
     * Read-only profile for the original oracle: its 26.3 fixture shape and newer records.
     * Not an upgrade API for live worlds. Refuse older schemas or entity subtrees whose fixes
     * are outside this narrow record-codec port.
     */
    static Decoded readOracle(ChunkPos expected, CompoundTag root) {
        int version = ChunkSidecarNbt.version(root, -1);
        if (version < 4769) throw new IllegalArgumentException("historical entity chunk migration is not implemented");
        var upgraded=version<MinecraftProtocol.DATA_VERSION
                ?HistoricalModernData.entityChunk(root,version,MinecraftProtocol.DATA_VERSION):root;
        return decode(expected, upgraded, version < MinecraftProtocol.DATA_VERSION);
    }

    /** Explicit conversion for an owner that can preserve the original sidecar until publication. */
    public static CompoundTag upgrade(CompoundTag root) {
        int version=ChunkSidecarNbt.version(root,-1);
        if(version==MinecraftProtocol.DATA_VERSION)return root;
        if(version<4769||version>MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("unsupported entity chunk version "+version);
        var fixed=HistoricalModernData.entityChunk(root,version,MinecraftProtocol.DATA_VERSION);
        var fields=new java.util.LinkedHashMap<>(fixed.children());
        fields.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
        return new CompoundTag(fields);
    }

    private static Decoded decode(ChunkPos position, CompoundTag root, boolean normalizeLegacyLayout) {
        Objects.requireNonNull(position);
        var log = new ArrayList<Diagnostic>();
        ChunkPos at = null;
        Tag where = root.children().get("Position");
        if (where != null) {
            var decoded = ChunkSidecarNbt.fixedInts(where, 2);
            if (decoded.error() != null) {
                log.add(new Diagnostic(2, "Failed to read field (Position=" + ChunkSidecarNbt.render(where, true) + "): " + decoded.error()));
            }
            int[] numbers = decoded.numbers();
            if (numbers != null) at = new ChunkPos(numbers[0], numbers[1]);
        }
        Placement placement = Placement.RIGHT;
        if (at == null) {
            placement = Placement.UNREADABLE;
            log.add(new Diagnostic(1, "Failed to parse chunk " + name(position) + " position info"));
        } else if (!at.equals(position)) {
            placement = Placement.MISPLACED;
            log.add(new Diagnostic(2, "Chunk file at " + name(position)
                    + " is in the wrong location. (Expected " + name(position) + ", got " + name(at) + ")"));
        }
        var entities = new ArrayList<CompoundTag>();
        var problems = new ArrayList<String>();
        Tag members = root.children().get("Entities");
        if (members instanceof ListTag list) {
            // ENTITY_TREE read is all-or-nothing for the list itself; mixed invalid entries do
            // not cause the valid siblings to be rewritten by the legacy DataFixer.
            boolean legacyTyped = normalizeLegacyLayout;
            var items = ChunkSidecarNbt.elements(list);
            if (legacyTyped) {
                for (Tag item : items) {
                    if (!(item instanceof CompoundTag tag) || !(tag.children().get("id") instanceof StringTag)) {
                        legacyTyped = false;
                        break;
                    }
                }
            }
            for (int i = 0; i < items.size(); i++) {
                Tag item = items.get(i);
                if (item instanceof CompoundTag compound) entities.add(legacyTyped ? legacyLayout(compound) : compound);
                else problems.add("Expected list 'Entities' to contain at index " + i
                        + " value of type COMPOUND, but got " + ChunkSidecarNbt.typeName(item));
            }
        } else if (members != null) {
            problems.add("Expected field 'Entities' to contain value of type LIST, but got " + ChunkSidecarNbt.typeName(members));
        }
        if (!problems.isEmpty()) {
            var summary = new StringBuilder("[net.minecraft.world.level.chunk.storage.EntityStorage] Serialization errors:\nchunk@")
                    .append(name(position)).append(':');
            if (problems.size() == 1) summary.append(" [Warning] ").append(problems.getFirst());
            else for (String problem : problems) summary.append("\n  [Warning] ").append(problem);
            log.add(new Diagnostic(1, summary.toString()));
        }
        return new Decoded(placement, at, entities, log);
    }

    private static CompoundTag legacyLayout(CompoundTag entity) {
        var fields = entity.children();
        var out = new HashMap<String,Tag>();
        fields.forEach(out::put);
        if (fields.get("Passengers") instanceof ListTag list) {
            var riders = new ArrayList<Tag>();
            for (Tag item : ChunkSidecarNbt.elements(list)) {
                if (!(item instanceof CompoundTag rider) || !(rider.children().get("id") instanceof StringTag))
                    throw new IllegalArgumentException("legacy malformed passenger data fixes are not implemented");
                riders.add(legacyLayout(rider));
            }
            out.put("Passengers", ChunkSidecarNbt.mixedList(riders));
            var copy = new HashMap<String,Tag>((out.size() * 4 + 2) / 3);
            out.forEach(copy::put);
            return new CompoundTag(copy);
        } else if (fields.containsKey("Passengers")) {
            throw new IllegalArgumentException("legacy malformed passenger data fixes are not implemented");
        }
        return new CompoundTag(out);
    }

    static CompoundTag writeOracle(ChunkPos position, List<Tag> entities) {
        var fields = new HashMap<String, Tag>();
        fields.put("DataVersion", new IntTag(MinecraftProtocol.DATA_VERSION));
        fields.put("Entities", ChunkSidecarNbt.mixedList(entities));
        fields.put("Position", new IntArrayTag(new int[]{position.x(), position.z()}));
        return new CompoundTag(fields);
    }

    public static CompoundTag writeCurrent(ChunkPos position, List<CompoundTag> entities) {
        return writeOracle(position, new ArrayList<>(entities));
    }

    private static String name(ChunkPos position) { return "[" + position.x() + ", " + position.z() + "]"; }
}
