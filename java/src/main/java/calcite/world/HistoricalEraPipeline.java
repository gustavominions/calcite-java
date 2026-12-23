package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Composes the selected village, aquatic, effects and mount field stages in version order.
 * This is a partial typed-record pipeline. It never updates a save's DataVersion.
 * Item stacks inside records and other fixes must be handled by their owning caller.
 */
public final class HistoricalEraPipeline {
    private static final int BOUNDARY = 2537;
    private static final int AQUATIC_END = 3209;
    private static final int EFFECTS_END = 3568;
    private static final int MOUNTS_END = 3814;
    private static final int ROOT_CHUNK = 2842;
    private HistoricalEraPipeline() {}

    /**
     * A partial field stage. The NBT retains its source DataVersion. The caller must use
     * throughVersion as the start of any subsequent field stage and retain the source version.
     */
    public record Stage(CompoundTag data,int sourceVersion,int throughVersion) {}

    private static void range(int from,int to) {
        if (from < 1519 || to > 3825 || to < from)
            throw new IllegalArgumentException("outside the selected historical era pipeline");
    }

    /** Includes typed passengers and spawner entities. */
    public static Tag entity(Tag input,int from,int to) {
        if (from < HistoricalEarlyData.LAST) {
            if (to < from || to > HistoricalEarlyData.LAST)
                throw new IllegalArgumentException("outside the early entity field stages");
            if (to <= HistoricalEarlyData.FIRST) return input;
            return HistoricalEarlyData.entity(input,Math.max(from,HistoricalEarlyData.FIRST),to,0);
        }
        if (to > 3825) {
            if (to < from || from < 1343) throw new IllegalArgumentException("outside the selected entity stages");
            Tag result = from < 3825 ? entity(input,from,3825) : input;
            int start = Math.max(from,3825);
            if (start < 4769) result = HistoricalEntityFormatStages.entity(result,start,Math.min(to,4769));
            if (to > 4769) result = HistoricalModernData.entity(result,Math.max(start,4769),to);
            return result;
        }
        if (from < 1519) {
            if (to > 3825) throw new IllegalArgumentException("outside the selected historical era pipeline");
            Tag flattened = HistoricalFlattenedEntities.upgrade(input,from,Math.min(to,1519));
            if (to <= 1519) return flattened;
            input = flattened; from = 1519;
        }
        range(from,to);
        Tag result = input;
        if (from < BOUNDARY) result = HistoricalVillageEraFix.entity(result,from,Math.min(to,BOUNDARY));
        if (from < AQUATIC_END && to > BOUNDARY)
            result = HistoricalAquaticEraFix.entity(result,Math.max(from,BOUNDARY),Math.min(to,AQUATIC_END));
        if (from < EFFECTS_END && to > AQUATIC_END)
            result = HistoricalEffectsFix.entity(result,Math.max(from,AQUATIC_END),Math.min(to,EFFECTS_END));
        if (from < MOUNTS_END && to > EFFECTS_END)
            result = HistoricalMountFix.entity(result,Math.max(from,EFFECTS_END),Math.min(to,MOUNTS_END));
        if (to > MOUNTS_END) result = HistoricalBlockFormatFix.entity(result,Math.max(from,MOUNTS_END),to);
        return result;
    }

    /** Upgrade an entity and its typed item stacks, retaining the enclosing version. */
    public static Tag entityWithItems(Tag input,int from,int to) {
        typedRange(from,to);
        if (from == to || !readsEntity(input,from)) return input;
        boolean cloud = "minecraft:area_effect_cloud".equals(typedId(input));
        var original = ((CompoundTag)input).children();
        Tag particle = cloud && from < 4420 ? original.get("Particle") : null;
        Tag custom = cloud && from < 4420 ? original.get("custom_particle") : null;
        boolean wasString = from * 10 < 38184 && particle instanceof StringTag;
        boolean unreadParticle = particle != null && !(wasString || from * 10 >= 38184 && particle instanceof CompoundTag);
        if (custom != null || unreadParticle) {
            var typed = new LinkedHashMap<>(original);
            typed.remove("custom_particle");
            if (unreadParticle) typed.remove("Particle");
            input = new CompoundTag(typed);
        }
        Tag result = from < 3819 ? HistoricalLegacyTrees.entity(input,from,Math.min(to,3819),0) : input;
        if (wasString && to >= 3819) result = HistoricalParticleFix.componentizeGeneratedItem(result);
        if (to > 3819) {
            if (from < 4769) result = HistoricalTypedTrees.entity(result,Math.max(from,3819),Math.min(to,4769));
            if (to > 4769) result = HistoricalModernData.entity(result,Math.max(from,4769),to);
        }
        result = HistoricalStoredStates.entity(result,from,to,0);
        // The 4420 cast writes the typed particle into custom_particle, not its legacy remainder.
        if (custom != null || particle != null && (to >= 4420 || unreadParticle)) {
            var fields = new LinkedHashMap<>(((CompoundTag)result).children());
            if (custom != null) fields.putIfAbsent("custom_particle",custom);
            if (particle != null && (to >= 4420 || unreadParticle)) fields.put("Particle",particle);
            result = new CompoundTag(fields);
        }
        return result;
    }

    /** Upgrade a block entity and its typed item and entity fields. */
    public static Tag blockWithItems(Tag input,int from,int to) {
        return blockWithItems(input,from,to,false);
    }

    private static Tag blockWithItems(Tag input,int from,int to,boolean chunk) {
        typedRange(from,to);
        String id = typedId(input);
        if (from == to || id == null || !HistoricalFlattenedEntities.knownBlock(id,from)) return input;
        Tag result = input;
        int legacyFrom = from;
        if (chunk && from < 2970 && to >= 2970) {
            result = HistoricalLegacyTrees.block(result,from,2970,0);
            result = HistoricalItemNames.reread(result,2970,true,0);
            legacyFrom = 2970;
        }
        if (legacyFrom < Math.min(to,3819)) result = HistoricalLegacyTrees.block(result,legacyFrom,Math.min(to,3819),0);
        if (to > 3819) {
            if (from < 4769) result = HistoricalTypedTrees.block(result,Math.max(from,3819),Math.min(to,4769));
            if (to > 4769) result = HistoricalModernData.block(result,Math.max(from,4769),to);
        }
        result = HistoricalStoredStates.block(result,from,to);
        return id.equals("minecraft:decorated_pot")
                ? HistoricalDecoratedPotFix.restoreRemainder(input,result,from,to) : result;
    }

    private static void typedRange(int from,int to) {
        if (from < 1343 || to < from || to > MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("outside typed save field stages");
    }

    /** Partial entity sidecar migration with items, retaining the source DataVersion. */
    public static Stage entityChunkWithItems(CompoundTag root,int from,int to) {
        typedRange(from,to);
        if (from == to) return new Stage(root,from,to);
        var fields = new LinkedHashMap<>(root.children());
        if (fields.get("Entities") instanceof ListTag list) {
            var values = ChunkSidecarNbt.elements(list);
            if (values.stream().allMatch(v -> readsEntity(v,from))) {
                var fixed = values.stream().map(v -> HistoricalEntitySidecarFix.entity(v,from,to,0)).toList();
                if (!fixed.equals(values)) fields.put("Entities",ChunkSidecarNbt.mixedList(fixed));
            }
        }
        return new Stage(withFields(root,fields),from,to);
    }

    private static String typedId(Tag raw) {
        if (!(raw instanceof CompoundTag c) || c.children().containsKey("calcite:unread")
                || !(c.children().get("id") instanceof StringTag name)) return null;
        String id = name.value();
        if (id.equals("DUMMY")) return id;
        if (id.startsWith(":")) return "minecraft" + id;
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    /** Whether the source schema owns this entity record. */
    public static boolean readsEntity(Tag raw,int from) {
        if (from < 705) return HistoricalEarlyData.readsEntity(raw,from);
        String id = typedId(raw);
        return id != null && HistoricalFlattenedEntities.known(id,from);
    }

    public static String namespacedEarlyEntity(String id) {
        return HistoricalEarlyTables.ENTITIES.getOrDefault(id,id);
    }

    /** File-layout migration reports the underlying 111 direction exception rather than a logical load error. */
    public static String earlyHangingFailure(CompoundTag input,int from) {
        try {
            entity(input,from,111);
            return null;
        } catch (HistoricalEarlyData.RecordFailure invalid) {
            if (invalid.fileFixMessage==null) throw invalid;
            return invalid.fileFixMessage;
        }
    }

    private static CompoundTag withFields(CompoundTag old,Map<String,Tag> fields) {
        return old.children().equals(fields) ? old : new CompoundTag(fields);
    }

    /** Apply selected chunk layout and typed trees while retaining the source DataVersion. */
    public static Stage chunkWithItems(CompoundTag root,int from,int to,String dimension,String generator) {
        if (to < from || to > MinecraftProtocol.DATA_VERSION)
            throw new IllegalArgumentException("outside typed save field stages");
        HistoricalChunkBudget.before(root,from,to);
        CompoundTag fixed = root;
        int start = from;
        if (from < 1343) {
            int middle = Math.min(to,1343);
            if (middle >= 99) fixed = HistoricalEarlyData.chunk(fixed,Math.max(99,from),middle);
            fixed = HistoricalChunkStages.upgrade(fixed,from,middle,dimension,generator);
            if (middle == to) return new Stage((CompoundTag)HistoricalEarlyData.stripItemMarks(fixed),from,to);
            start = middle;
        }
        if (start < ROOT_CHUNK && to >= ROOT_CHUNK) {
            if (!(fixed.children().get("Level") instanceof CompoundTag)) return new Stage(root,from,to);
            int oldLayout = ROOT_CHUNK - 1;
            fixed = HistoricalChunkStages.upgrade(fixed,start,oldLayout,dimension,generator);
            fixed = typedChunk(fixed,start,oldLayout,true);
            fixed = dropUnreadLegacyEntities(root,fixed,Math.max(99,from));
            fixed = HistoricalChunkStages.upgrade(fixed,oldLayout,ROOT_CHUNK,dimension,generator);
            start = ROOT_CHUNK;
        }
        fixed = HistoricalChunkStages.upgrade(fixed,start,to,dimension,generator);
        fixed = typedChunk(fixed,start,to,start < ROOT_CHUNK);
        if (from < 1343) fixed = (CompoundTag)HistoricalEarlyData.stripItemMarks(fixed);
        return new Stage(fixed,from,to);
    }

    private static CompoundTag dropUnreadLegacyEntities(CompoundTag source,CompoundTag fixed,int from) {
        if (!(source.children().get("Level") instanceof CompoundTag old)
                || !(old.children().get("Entities") instanceof ListTag values)
                || ChunkSidecarNbt.elements(values).stream().allMatch(v -> readsEntity(v,from))
                || !(fixed.children().get("Level") instanceof CompoundTag level)) return fixed;
        var body = new LinkedHashMap<>(level.children());
        body.remove("Entities");
        var fields = new LinkedHashMap<>(fixed.children());
        fields.put("Level",new CompoundTag(body));
        return new CompoundTag(fields);
    }

    private static CompoundTag typedChunk(CompoundTag root,int from,int to,boolean legacy) {
        if (from == to) return root;
        var fields = new LinkedHashMap<>(root.children());
        if (legacy) {
            if (!(fields.get("Level") instanceof CompoundTag level)) return root;
            var body = new LinkedHashMap<>(level.children());
            typedChunkFields(body,"Entities","TileEntities",from,to);
            fields.put("Level",withFields(level,body));
        } else typedChunkFields(fields,"entities","block_entities",from,to);
        return withFields(root,fields);
    }

    private static void updateEntities(Map<String,Tag> fields,String key,int from,int to,boolean keepLayoutRemainder) {
        if (!(fields.get(key) instanceof ListTag list)) return;
        var values = ChunkSidecarNbt.elements(list);
        if (!values.stream().allMatch(v -> readsEntity(v,from))) return;
        var fixed = values.stream().map(v -> {
            Tag migrated = entityWithItems(v,from,to);
            if (!keepLayoutRemainder || from >= 4301 || to < 4301 || !HistoricalStructureData.stableGear(v)
                    || !(migrated instanceof CompoundTag entity)) return migrated;
            var old = ((CompoundTag)v).children();
            var remainder = new LinkedHashMap<>(entity.children());
            for (String slot : List.of("HandItems","ArmorItems"))
                if (old.containsKey(slot)) remainder.put(slot,old.get(slot));
            return withFields(entity,remainder);
        }).toList();
        if (!fixed.equals(values)) fields.put(key,ChunkSidecarNbt.mixedList(fixed));
    }

    private static void typedChunkFields(Map<String,Tag> fields,String entityKey,String blockKey,int from,int to) {
        updateEntities(fields,entityKey,from,to,from>=ROOT_CHUNK);
        if (fields.get(blockKey) instanceof ListTag list) {
            var values = ChunkSidecarNbt.elements(list);
            var fixed = values.stream().map(v -> blockWithItems(v,from,to,from>=ROOT_CHUNK)).toList();
            if (!fixed.equals(values)) fields.put(blockKey,ChunkSidecarNbt.mixedList(fixed));
        }
    }

    /** Applies the selected block fields and spawner entity stages. */
    public static CompoundTag block(CompoundTag input,String blockId,int from,int to) {
        range(from,to);
        CompoundTag result = input;
        if (from < BOUNDARY) result = HistoricalVillageEraFix.block(result,blockId,from,Math.min(to,BOUNDARY));
        if (from < AQUATIC_END && to > BOUNDARY)
            result = HistoricalAquaticEraFix.block(result,blockId,Math.max(from,BOUNDARY),Math.min(to,AQUATIC_END));
        if (from < EFFECTS_END && to > AQUATIC_END)
            result = HistoricalEffectsFix.block(result,blockId,Math.max(from,AQUATIC_END),Math.min(to,EFFECTS_END));
        if (from < MOUNTS_END && to > EFFECTS_END)
            result = HistoricalMountFix.block(result,blockId,Math.max(from,EFFECTS_END),Math.min(to,MOUNTS_END));
        if (to > MOUNTS_END) result = HistoricalBlockFormatFix.block(result,blockId,Math.max(from,MOUNTS_END),to);
        // The aquatic and effects stages already own the legacy sign-layout rules.
        return to <= EFFECTS_END ? result : HistoricalSignFix.upgrade(result,blockId,Math.max(from,EFFECTS_END),to);
    }

    /** Applies only the player's own fields. */
    public static CompoundTag player(CompoundTag input,int from,int to) {
        range(from,to);
        CompoundTag result = from < BOUNDARY ? HistoricalVillageEraFix.player(input,from,Math.min(to,BOUNDARY)) : input;
        if (from < EFFECTS_END && to > AQUATIC_END)
            result = HistoricalEffectsFix.player(result,Math.max(from,AQUATIC_END),Math.min(to,EFFECTS_END));
        if (from < MOUNTS_END && to > EFFECTS_END)
            result = HistoricalMountFix.player(result,Math.max(from,EFFECTS_END),Math.min(to,MOUNTS_END));
        return result;
    }

    /** The 102 numeric item names and 1451.4 metadata variants, shared with old player saves. */
    public static String numericItemName(int id) {
        return HistoricalLegacyItemFormat.earlyItemName(id);
    }

    public static String flattenedItemName(String name, int damage) {
        return HistoricalLegacyItemFormat.flattenedItem(name, damage);
    }

    public static boolean namedLegacyItem(String name) {
        return HistoricalLegacyItemFormat.namedLegacyItem(name);
    }

    /** Applies selected item fields, including componentization and the modern item stages. */
    public static CompoundTag item(CompoundTag input,int from,int to) {
        if (from < 1519 || to > MOUNTS_END) return HistoricalComponentItems.selectedStages(input,from,to);
        range(from,to);
        CompoundTag result = HistoricalLegacyItemFormat.upgrade(input,from,to);
        if (from < BOUNDARY && result.children().get("tag") instanceof CompoundTag tag) {
            String id = result.children().get("id") instanceof StringTag name ? name.value() : "";
            var fields = new LinkedHashMap<>(result.children());
            int villageTarget = Math.min(to,BOUNDARY);
            CompoundTag fixedTag = HistoricalVillageEraFix.itemTag(tag,id,from,villageTarget);
            fields.put("tag",fixedTag);
            result = new CompoundTag(fields);
        }
        if (from < AQUATIC_END && to > BOUNDARY)
            result = HistoricalAquaticEraFix.item(result,Math.max(from,BOUNDARY),Math.min(to,AQUATIC_END));
        if (from < EFFECTS_END && to > AQUATIC_END)
            result = HistoricalEffectsFix.item(result,Math.max(from,AQUATIC_END),Math.min(to,EFFECTS_END));
        if (to > EFFECTS_END) result = HistoricalMountFix.item(result,Math.max(from,EFFECTS_END),to);
        return result;
    }

    private static Tag mapTypedList(Tag raw,UnaryOperator<Tag> fix) {
        if (!(raw instanceof ListTag list)) return raw;
        var entries = ChunkSidecarNbt.elements(list);
        // A list with an unreadable member does not enter the schema's typed list.
        if (!entries.stream().allMatch(v -> v instanceof CompoundTag c
                && c.children().get("id") instanceof StringTag && !c.children().containsKey("calcite:unread"))) return raw;
        return ChunkSidecarNbt.mixedList(entries.stream().map(fix).toList());
    }
    private static void entities(java.util.Map<String,Tag> fields,String key,int from,int to) {
        if (fields.containsKey(key)) {
            Tag values = fields.get(key);
            fields.put(key,mapTypedList(values,v -> entity(v,from,to)));
        }
    }
    private static void blocks(java.util.Map<String,Tag> fields,String key,int from,int to) {
        if (fields.containsKey(key)) {
            Tag values = fields.get(key);
            fields.put(key,mapTypedList(values,v -> {
                CompoundTag c = (CompoundTag)v;
                String id = ((StringTag)c.children().get("id")).value();
                return block(c,id,from,to);
            }));
        }
    }

    /** Partial entity-sidecar stage, retaining the source version stamp. */
    static Stage entityChunkFields(CompoundTag root,int from,int to) {
        if (from < 1343 || to < from || to > 4769) throw new IllegalArgumentException("outside the selected entity stages");
        var fields = new LinkedHashMap<>(root.children());
        entities(fields,"Entities",from,to);
        return new Stage(new CompoundTag(fields),from,to);
    }

    /** Partial terrain stage. Chunk layout and other chunk fields remain untouched. */
    static Stage chunkFields(CompoundTag root,int from,int to) {
        if (from < HistoricalEarlyData.LAST) {
            if (to < from || to > HistoricalEarlyData.LAST)
                throw new IllegalArgumentException("outside the early chunk field stages");
            var fixed = to <= HistoricalEarlyData.FIRST ? root
                    : HistoricalEarlyData.chunk(root,Math.max(from,HistoricalEarlyData.FIRST),to);
            return new Stage(fixed,from,to);
        }
        range(from,to);
        var fields = new LinkedHashMap<>(root.children());
        if (fields.get("Level") instanceof CompoundTag level) {
            var body = new LinkedHashMap<>(level.children());
            entities(body,"Entities",from,to);
            blocks(body,"TileEntities",from,to);
            fields.put("Level",new CompoundTag(body));
        } else {
            entities(fields,"entities",from,to);
            blocks(fields,"block_entities",from,to);
        }
        return new Stage(new CompoundTag(fields),from,to);
    }
}
