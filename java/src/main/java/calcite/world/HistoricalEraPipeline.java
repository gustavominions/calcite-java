package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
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
        return result;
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

    /** Applies selected item fields, including componentization and the modern item stages. */
    public static CompoundTag item(CompoundTag input,int from,int to) {
        if (to > MOUNTS_END) return HistoricalComponentItems.selectedStages(input,from,to);
        range(from,to);
        CompoundTag result = input;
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
        if (from < 1343 || to < from || to > 3825) throw new IllegalArgumentException("outside the selected entity stages");
        var fields = new LinkedHashMap<>(root.children());
        entities(fields,"Entities",from,to);
        return new Stage(new CompoundTag(fields),from,to);
    }

    /** Partial terrain stage. Chunk layout and other chunk fields remain untouched. */
    static Stage chunkFields(CompoundTag root,int from,int to) {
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
