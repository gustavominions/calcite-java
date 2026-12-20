package calcite.oracle;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalAquaticEraFix;
import calcite.world.HistoricalBlockState;
import calcite.world.HistoricalEraPipeline;
import calcite.world.HistoricalItemText;
import calcite.world.HistoricalStructureData;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached templates with ordinary typed block entity or entity data. */
final class HistoricalStructureDataFixOracle {
    private HistoricalStructureDataFixOracle() {}

    static Map<String,Object> run(Map<String,Object> input,List<byte[]> blobs) {
        try {
            var decoded = SavedDataFixOracle.decode(input,blobs);
            var root = decoded.root();
            var fields = root.children();
            int from = !input.containsKey("version") && !fields.containsKey("DataVersion") ? 500 : Math.max(99,decoded.version());
            int to = MinecraftProtocol.DATA_VERSION;
            if (from >= to
                    || !triple(fields.get("size"),true) || !(fields.get("blocks") instanceof ListTag blocks)
                    || interactiveWithout(fields,"blocks")) throw outside();

            int last = -1;
            boolean nbt = false;
            boolean unsupportedChoice = false;
            for (Tag value : blocks.elements()) {
                if (!(value instanceof CompoundTag row) || !triple(row.children().get("pos"),false)
                        || !(row.children().get("state") instanceof IntTag state) || state.value() < 0
                        || interactiveWithout(row.children(),"nbt"))
                    throw outside();
                last = Math.max(last,state.value());
                if (row.children().containsKey("nbt")) {
                    if (!(row.children().get("nbt") instanceof CompoundTag typed)
                            || !supportedBlock(typed,from)
                            || HistoricalTerrainDataFixOracle.interactive(typed) && !ownedBlockText(typed,from)) throw outside();
                    nbt = true;
                }
            }
            if (fields.containsKey("entities")) {
                if (!(fields.get("entities") instanceof ListTag entities)) throw outside();
                for (Tag value : entities.elements()) {
                    if (!(value instanceof CompoundTag row) || !triple(row.children().get("blockPos"),false))
                        throw outside();
                    unsupportedChoice |= !supportedEntity(row.children().get("nbt"),from);
                    nbt = true;
                }
            }
            if (!nbt && from >= HistoricalBlockState.FIRST_VERSION) throw outside();
            if (fields.containsKey("palettes")) {
                if (!(fields.get("palettes") instanceof ListTag all) || all.elements().isEmpty()) throw outside();
                for (Tag palette : all.elements()) if (!palette(palette,last)) throw outside();
                if (fields.containsKey("palette") && !palette(fields.get("palette"),-1)) throw outside();
            } else if (!palette(fields.get("palette"),last)) throw outside();

            CompoundTag fixed;
            try {
                if (unsupportedChoice) {
                    HistoricalStructureData.requireReadableEntities(root,from,to);
                    throw outside();
                }
                fixed = HistoricalStructureData.upgrade(root,from,to);
            }
            catch (HistoricalStructureData.UnloadableTemplate | HistoricalAquaticEraFix.UnloadableEntity malformed) {
                return Map.of("loads",false);
            }
            return Map.of("snbt",CommandSnbtPrefix.print(fixed));
        } catch (IllegalArgumentException malformed) {
            throw outside();
        }
    }

    private static String id(CompoundTag record) {
        if (!(record.children().get("id") instanceof StringTag name)) return "";
        String id = name.value();
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id.startsWith(":") ? id.substring(1) : id;
    }

    private static boolean supportedBlock(CompoundTag block,int from) {
        String kind = id(block);
        if (from < 1343) {
            return HistoricalStructureData.supportedEarlyBlock(block,from)
                    && ordinaryItems(block,from) && simpleEarlyTags(block,from)
                    && (!kind.equalsIgnoreCase("sign") || simpleSign(block,from));
        }
        if (kind.isEmpty()) return block.children().keySet().equals(Set.of("CustomName"))
                && block.children().get("CustomName") instanceof StringTag;
        if (kind.indexOf(':') >= 0) return false;
        if (kind.equals("beehive") && !ordinaryBees(block,from)) return false;
        if ((kind.equals("chest") || kind.equals("trapped_chest")) && !ordinaryItems(block,from)) return false;
        if (kind.equals("sign") || kind.equals("hanging_sign"))
            return simpleSign(block,from) || ownedBlockText(block,from);
        if (kind.equals("banner") && block.children().get("CustomName") instanceof StringTag name && from < 4290)
            return HistoricalItemText.passiveFlattened(name.value());
        return true;
    }

    private static boolean ordinaryBees(CompoundTag hive,int from) {
        Tag entries = hive.children().get(from < 3818 ? "Bees" : "bees");
        if (entries == null) return true;
        if (!(entries instanceof ListTag bees)) return false;
        String data = from < 3818 ? "EntityData" : "entity_data";
        return bees.elements().stream().allMatch(v -> v instanceof CompoundTag bee
                && (!bee.children().containsKey(data)
                || HistoricalTerrainDataFixOracle.supportedEntity(bee.children().get(data),from)));
    }

    private static boolean ordinaryItems(Tag raw,int from) {
        return ordinaryItems(raw,from,false);
    }

    private static boolean ordinaryItems(Tag raw,int from,boolean itemBlock) {
        if (raw instanceof CompoundTag compound) {
            var fields = compound.children();
            if (fields.containsKey("Items") && (!(fields.get("Items") instanceof ListTag items)
                    || !itemBlock && !items.elements().stream().allMatch(v -> v instanceof CompoundTag c
                    && !c.children().containsKey("")))) return false;
            if (fields.containsKey("EntityTag") && from >= 1458 && !simpleItemEntity(fields.get("EntityTag")))
                return false;
            return fields.entrySet().stream().allMatch(e -> ordinaryItems(e.getValue(),from,e.getKey().equals("BlockEntityTag")));
        }
        return !(raw instanceof ListTag list) || list.elements().stream().allMatch(v -> ordinaryItems(v,from,false));
    }

    private static boolean simpleItemEntity(Tag raw) {
        if (!(raw instanceof CompoundTag entity)) return false;
        var fields = entity.children();
        return Set.of("id","Health","Invisible").containsAll(fields.keySet())
                && (!fields.containsKey("id") || fields.get("id") instanceof StringTag);
    }

    private static boolean interactiveWithout(Map<String,Tag> fields,String... ignored) {
        var remainder = new LinkedHashMap<>(fields);
        for (String key : ignored) remainder.remove(key);
        return HistoricalTerrainDataFixOracle.interactive(new CompoundTag(remainder));
    }

    /** Interactions within typed sign lines and test errors are handled by the text fixes. */
    private static boolean ownedBlockText(CompoundTag block,int from) {
        String kind = id(block);
        if (from >= 3439 && (kind.equals("sign") || kind.equals("hanging_sign"))) {
            if (interactiveWithout(block.children(),"front_text","back_text")) return false;
            for (String key : List.of("front_text","back_text")) {
                Tag raw = block.children().get(key);
                if (raw == null) continue;
                if (!(raw instanceof CompoundTag side)
                        || interactiveWithout(side.children(),"messages","filtered_messages")) return false;
                for (String lines : List.of("messages","filtered_messages"))
                    if (side.children().containsKey(lines) && !(side.children().get(lines) instanceof ListTag)) return false;
            }
            return true;
        }
        if (from >= 4302 && kind.equals("test_instance_block")) {
            if (interactiveWithout(block.children(),"data","errors")) return false;
            if (block.children().get("data") instanceof CompoundTag data
                    && interactiveWithout(data.children(),"error_message")) return false;
            if (block.children().get("errors") instanceof ListTag errors)
                for (Tag error : errors.elements())
                    if (error instanceof CompoundTag c && interactiveWithout(c.children(),"text")) return false;
            return true;
        }
        return false;
    }

    private static boolean passiveSignHovers(CompoundTag block,int from) {
        String kind=id(block);
        if (from < 3439 || !(kind.equals("sign") || kind.equals("hanging_sign"))
                || interactiveWithout(block.children(),"front_text","back_text")) return false;
        boolean hovered=false;
        for (String key : List.of("front_text","back_text")) {
            if (!block.children().containsKey(key)) continue;
            if (!(block.children().get(key) instanceof CompoundTag side)
                    || interactiveWithout(side.children(),"messages","filtered_messages")) return false;
            for (String lines : List.of("messages","filtered_messages")) {
                if (!side.children().containsKey(lines)) continue;
                if (!(side.children().get(lines) instanceof ListTag list)) return false;
                for (Tag line : list.elements()) {
                    if (line instanceof CompoundTag wrapped && wrapped.children().size()==1 && wrapped.children().containsKey(""))
                        line = wrapped.children().get("");
                    if (HistoricalItemText.passiveDetachedHover(line,from)) hovered=true;
                    else if (!simpleLine(line,from) || HistoricalTerrainDataFixOracle.interactive(line)) return false;
                }
            }
        }
        return hovered;
    }

    private static boolean simpleSign(CompoundTag sign,int from) {
        var fields = sign.children();
        for (int i = 1; i <= 4; i++)
            for (String key : List.of("Text"+i,"FilteredText"+i))
                if (!simpleLine(fields.get(key),from)) return false;
        for (String key : List.of("front_text","back_text")) {
            if (!fields.containsKey(key)) continue;
            if (!(fields.get(key) instanceof CompoundTag side)) return false;
            for (String lines : List.of("messages","filtered_messages")) {
                if (!side.children().containsKey(lines)) continue;
                if (!(side.children().get(lines) instanceof ListTag list)) return false;
                if (!list.elements().stream().allMatch(line -> simpleLine(line,from))) return false;
            }
        }
        return true;
    }

    private static boolean simpleLine(Tag line,int from) {
        if (line == null) return true;
        if (from >= 4290) return line instanceof StringTag || line instanceof CompoundTag c
                && c.children().size() == 1 && c.children().get("text") instanceof StringTag;
        if (line instanceof StringTag text) return HistoricalItemText.passiveFlattened(text.value());
        return from < 1343 && !(line instanceof ListTag || line instanceof CompoundTag);
    }

    private static final Set<String> EARLY_ITEM_TAG = Set.of("Potion","display","EntityTag","BlockEntityTag",
            "Items","ChargedProjectiles","CanDestroy","CanPlaceOn","title","author","resolved","generation","pages");

    private static boolean simpleEarlyTags(Tag raw,int from) {
        if (raw instanceof CompoundTag c) {
            if (id(c).equalsIgnoreCase("sign") && !simpleSign(c,from)) return false;
            if (c.children().containsKey("tag")) {
                if (!(c.children().get("id") instanceof StringTag) || id(c).indexOf(':') >= 0
                        || !(c.children().get("tag") instanceof CompoundTag tag)
                        || !EARLY_ITEM_TAG.containsAll(tag.children().keySet())) return false;
                for (String key : List.of("EntityTag","BlockEntityTag"))
                    if (tag.children().containsKey(key) && !(tag.children().get(key) instanceof CompoundTag)) return false;
                if (tag.children().containsKey("pages") && !passiveLegacyLines(tag.children().get("pages"))) return false;
                if (tag.children().containsKey("display")) {
                    if (!(tag.children().get("display") instanceof CompoundTag display)
                            || !Set.of("Name","Lore").containsAll(display.children().keySet())
                            || !simpleLine(display.children().get("Name"),from)
                            || display.children().containsKey("Lore") && !passiveLegacyLines(display.children().get("Lore"))) return false;
                }
            }
            return c.children().values().stream().allMatch(v -> simpleEarlyTags(v,from));
        }
        return !(raw instanceof ListTag list) || list.elements().stream().allMatch(v -> simpleEarlyTags(v,from));
    }

    private static boolean passiveLegacyLines(Tag raw) {
        return raw instanceof ListTag list && list.elements().stream().allMatch(v -> {
            if (v instanceof CompoundTag c && c.children().size()==1 && c.children().containsKey("")) v = c.children().get("");
            return !(v instanceof StringTag text) || HistoricalItemText.passiveFlattened(text.value());
        });
    }

    private static boolean supportedEntity(Tag raw,int from) {
        if (HistoricalStructureData.supportsPigEquipment(raw,from)) return true;
        if (from < 1343) {
            if (HistoricalStructureData.unreadEarlyEntity(raw,from)) return true;
            return HistoricalStructureData.readsEarlyEntity(raw,from) && simpleEarlyTags(raw,from);
        }
        if (!(raw instanceof CompoundTag entity)) return false;
        if (!HistoricalEraPipeline.readsEntity(raw,from))
            return entity.children().get("id") instanceof StringTag && !entity.children().containsKey("calcite:unread");
        if (!HistoricalTerrainDataFixOracle.supportedEntity(raw,from) && !ordinaryStableGear(entity)
                && !(from >= 1519 && ordinaryEquipmentTree(entity,from))
                && !ordinaryLegacyArrow(entity,from)) return false;
        return true;
    }

    private static boolean ordinaryEquipmentTree(CompoundTag entity,int from) {
        var fields = entity.children();
        if (fields.containsKey("Riding") || fields.containsKey("Trident") || fields.containsKey("Potion")) return false;
        for (String key : List.of("ArmorItems","HandItems")) {
            Tag slots = fields.get(key);
            if (slots != null && (!(slots instanceof ListTag list) || !list.elements().stream().allMatch(v ->
                    v instanceof CompoundTag item && !item.children().containsKey("")))) return false;
        }
        Tag riders = fields.get("Passengers");
        return riders == null || riders instanceof ListTag list && list.elements().stream().allMatch(v ->
                v instanceof CompoundTag rider && HistoricalEraPipeline.readsEntity(rider,from)
                        && ordinaryEquipmentTree(rider,from));
    }

    private static boolean ordinaryLegacyArrow(CompoundTag entity,int from) {
        if (from >= 3685 || !id(entity).equals("arrow") || !(entity.children().get("Potion") instanceof StringTag))
            return false;
        // Only override the old projectile exclusion for the now-ported potion field.
        var remainder = new LinkedHashMap<>(entity.children());
        remainder.remove("Potion");
        return HistoricalTerrainDataFixOracle.supportedEntity(new CompoundTag(remainder),from);
    }

    private static boolean ordinaryStableGear(CompoundTag entity) {
        if (!HistoricalStructureData.stableGear(entity) || entity.children().containsKey("Riding")
                || entity.children().containsKey("Passengers")) return false;
        for (String key : List.of("ArmorItems","HandItems")) {
            Tag slots = entity.children().get(key);
            if (slots != null && (!(slots instanceof ListTag list)
                    || !list.elements().stream().allMatch(v -> v instanceof CompoundTag))) return false;
        }
        return true;
    }

    private static boolean palette(Tag tag,int last) {
        return tag instanceof ListTag list && last < list.elements().size()
                && list.elements().stream().allMatch(v -> v instanceof CompoundTag);
    }

    private static boolean triple(Tag value,boolean positive) {
        return value instanceof ListTag list && list.elements().size() == 3
                && list.elements().stream().allMatch(x -> x instanceof IntTag n && (!positive || n.value() > 0));
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the historical typed structure slice");
    }
}
