package calcite.world;

// Attribute stages from pinned Calcite datafix/{older,fixes}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Historical attribute names, format and modifier IDs for typed players and entities. */
public final class HistoricalAttributeFix {
    private static final Map<String,double[]> FOLLOW = Map.of(
            "minecraft:villager", new double[]{48,16}, "minecraft:bee", new double[]{48,16},
            "minecraft:allay", new double[]{48,16}, "minecraft:llama", new double[]{40,16},
            "minecraft:piglin_brute", new double[]{16,12}, "minecraft:warden", new double[]{16,24});
    private HistoricalAttributeFix() {}

    /** A null entity ID selects player rules. Other schema stages remain the caller's responsibility. */
    public static CompoundTag upgrade(CompoundTag root, String entityId, int from, int to) {
        var fields = new LinkedHashMap<>(root.children());
        if (crosses(from,to,2523)) mapNames(fields,"Attributes","Name", name ->
                HistoricalAttributeNames.LEGACY.getOrDefault(name,name),true);
        if (crosses(from,to,2533) && "minecraft:villager".equals(entityId)) {
            Tag old = fields.remove("Attributes");
            if (old != null) {
                var items = ChunkSidecarNbt.elements(old);
                fields.put("Attributes", ChunkSidecarNbt.mixedList(items == null ? List.of() : items.stream().map(item -> {
                    if (!(item instanceof CompoundTag a)) return item;
                    var attr = new LinkedHashMap<>(a.children());
                    if (new StringTag("generic.follow_range").equals(attr.get("Name"))
                            && number(attr.get("Base")) == 16.0) attr.put("Base",new DoubleTag(48));
                    return (Tag)new CompoundTag(attr);
                }).toList()));
            }
        }
        if (crosses(from,to,3814)) mapNames(fields,"Attributes","Name", name ->
                namespaced(name).equals("minecraft:horse.jump_strength") ? "minecraft:generic.jump_strength" : name,true);
        if (crosses(from,to,3945) && fields.containsKey("Attributes")) {
            Tag old = fields.remove("Attributes");
            fields.put("attributes", old instanceof ListTag list ? mapList(list, HistoricalAttributeFix::attribute) : old);
        }
        if (crosses(from,to,4055)) mapNames(fields,"attributes","id",HistoricalAttributeFix::prefixFree,false);
        if (crosses(from,to,4187) && entityId != null && FOLLOW.containsKey(entityId) && fields.containsKey("attributes")) {
            Tag old = fields.remove("attributes");
            var items = ChunkSidecarNbt.elements(old);
            double[] range = FOLLOW.get(entityId);
            fields.put("attributes",ChunkSidecarNbt.mixedList(items == null ? List.of() : items.stream().map(item -> {
                if (!(item instanceof CompoundTag a)) return item;
                var attr = new LinkedHashMap<>(a.children());
                if (attr.get("id") instanceof StringTag id && namespaced(id.value()).equals("minecraft:follow_range")) {
                    double base = number(attr.get("base"));
                    attr.put("base",new DoubleTag(base == range[0] ? range[1] : base));
                }
                return (Tag)new CompoundTag(attr);
            }).toList()));
        }
        if (crosses(from,to,4888)) mapNames(fields,"attributes","id", name ->
                name.equals("minecraft:nameplate_distance") ? "minecraft:name_tag_distance" : name,false);
        return fields.equals(root.children()) ? root : new CompoundTag(fields);
    }

    private static boolean crosses(int from,int to,int step) { return from < step && to >= step; }

    private static Tag attribute(Tag raw) {
        if (!(raw instanceof CompoundTag a)) return raw;
        var fields = new LinkedHashMap<>(a.children());
        rename(fields,"Name","id"); rename(fields,"Base","base");
        if (fields.containsKey("Modifiers")) {
            Tag mods = fields.remove("Modifiers");
            if (mods instanceof ListTag list) {
                var converted = new ArrayList<Tag>();
                for (Tag item : ChunkSidecarNbt.elements(list)) converted.add(modifier(item));
                mods = modifierIds(converted);
            }
            fields.put("modifiers",mods);
        }
        return new CompoundTag(fields);
    }

    private static Tag modifier(Tag raw) {
        if (!(raw instanceof CompoundTag m)) return raw;
        var fields = new LinkedHashMap<>(m.children());
        rename(fields,"UUID","uuid"); rename(fields,"Name","name"); rename(fields,"Amount","amount");
        if (fields.containsKey("Operation")) {
            Number op = ChunkSidecarNbt.number(fields.remove("Operation"));
            String operation = switch (op == null ? 0 : op.intValue()) {
                case 0 -> "add_value"; case 1 -> "add_multiplied_base";
                case 2 -> "add_multiplied_total"; default -> "invalid";
            };
            fields.put("operation",new StringTag(operation));
        }
        return new CompoundTag(fields);
    }

    static ListTag modifierIds(List<Tag> modifiers) {
        var result = new LinkedHashMap<String,CompoundTag>();
        for (Tag raw : modifiers) {
            var fields = raw instanceof CompoundTag c ? new LinkedHashMap<>(c.children()) : new LinkedHashMap<String,Tag>();
            String uuid = uuid(fields.get("uuid"));
            String known = uuid == null ? null : HistoricalAttributeNames.UUIDS.get(uuid);
            String named = fields.get("name") instanceof StringTag n ? HistoricalAttributeNames.NAMES.get(n.value()) : null;
            String id = known != null ? known : named != null ? named : "minecraft:" + (uuid == null ? "unknown" : uuid);
            if (known == null && named != null && result.containsKey(id)) {
                var previous = new LinkedHashMap<>(result.get(id).children());
                previous.put("amount",new DoubleTag(number(previous.get("amount")) + number(fields.get("amount"))));
                result.put(id,new CompoundTag(previous));
            } else {
                fields.put("id",new StringTag(id));
                fields.remove("uuid"); fields.remove("name");
                result.put(id,new CompoundTag(fields));
            }
        }
        return ChunkSidecarNbt.mixedList(new ArrayList<>(result.values()));
    }

    private static String uuid(Tag raw) {
        var ints = ChunkSidecarNbt.elements(raw);
        if (ints == null || ints.size() != 4) return null;
        long[] values = new long[4];
        for (int i = 0; i < 4; i++) {
            Number n = ChunkSidecarNbt.number(ints.get(i));
            if (n == null) return null;
            values[i] = Integer.toUnsignedLong(n.intValue());
        }
        return new UUID((values[0]<<32)|values[1],(values[2]<<32)|values[3]).toString();
    }

    private static void mapNames(Map<String,Tag> fields,String listKey,String fieldKey,
                                 java.util.function.UnaryOperator<String> rename,boolean acceptArrays) {
        Tag raw = fields.get(listKey);
        List<Tag> items = raw instanceof ListTag || acceptArrays ? ChunkSidecarNbt.elements(raw) : null;
        if (items == null) return;
        fields.put(listKey,ChunkSidecarNbt.mixedList(items.stream().map(item -> {
            if (!(item instanceof CompoundTag a)) return item;
            var attr = new LinkedHashMap<>(a.children());
            if (attr.get(fieldKey) instanceof StringTag name) attr.put(fieldKey,new StringTag(rename.apply(name.value())));
            return (Tag)new CompoundTag(attr);
        }).toList()));
    }

    private static ListTag mapList(ListTag list, java.util.function.UnaryOperator<Tag> fn) {
        return ChunkSidecarNbt.mixedList(ChunkSidecarNbt.elements(list).stream().map(fn).toList());
    }
    private static String namespaced(String id) {
        if (id.equals("DUMMY")) return id;
        int colon = id.indexOf(':');
        return colon < 0 ? "minecraft:" + id : colon == 0 ? "minecraft" + id : id;
    }
    static String prefixFree(String id) {
        String full = namespaced(id);
        for (String prefix : List.of("generic.","horse.","player.","zombie.")) {
            String start = "minecraft:" + prefix;
            if (full.startsWith(start)) return "minecraft:" + full.substring(start.length());
        }
        return id;
    }
    private static double number(Tag raw) {
        Number n = ChunkSidecarNbt.number(raw);
        return n == null ? 0 : n.doubleValue();
    }
    private static void rename(Map<String,Tag> fields,String from,String to) {
        Tag value = fields.remove(from);
        if (value != null) fields.put(to,value);
    }
}
