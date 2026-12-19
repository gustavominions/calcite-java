package calcite.world;

// Item attribute stages from pinned Calcite datafix/{older,fixes}.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Historical item attribute modifiers, including their component and tooltip formats. */
public final class HistoricalItemAttributes {
    private static final String ATTR = "minecraft:attribute_modifiers";
    private HistoricalItemAttributes() {}

    /** Convert the old item tag through UUID, attribute-name and component stages. */
    public static Map<String,Tag> legacy(Tag raw, int version, boolean hidden, int to) {
        List<Tag> values = raw instanceof ListTag || version < 2514
                ? ChunkSidecarNbt.elements(raw) : null;
        if (values == null) values = List.of();
        var modifiers = new ArrayList<Tag>();
        for (Tag value : values) {
            var old = value instanceof CompoundTag c ? new LinkedHashMap<>(c.children()) : new LinkedHashMap<String,Tag>();
            if (version < 2514) {
                Number most = ChunkSidecarNbt.number(old.get("UUIDMost"));
                Number least = ChunkSidecarNbt.number(old.get("UUIDLeast"));
                if (most != null && least != null && most.longValue() != 0 && least.longValue() != 0) {
                    long m = most.longValue(), l = least.longValue();
                    old.remove("UUIDMost"); old.remove("UUIDLeast");
                    old.put("UUID",new IntArrayTag(new int[]{(int)(m >>> 32),(int)m,(int)(l >>> 32),(int)l}));
                }
            }
            if (old.get("AttributeName") instanceof StringTag name) {
                String id = name.value();
                if (version < 2523) id = HistoricalAttributeNames.LEGACY.getOrDefault(id,id);
                if (version < 3814 && (id.equals("horse.jump_strength") || id.equals("minecraft:horse.jump_strength")))
                    id = "minecraft:generic.jump_strength";
                old.put("AttributeName",new StringTag(id));
            }
            var out = new LinkedHashMap<String,Tag>();
            out.put("name",new StringTag(""));
            out.put("amount",new DoubleTag(0));
            out.put("operation",new StringTag("add_value"));
            for (String[] pair : new String[][]{{"AttributeName","type"},{"Slot","slot"},{"UUID","uuid"},
                    {"Name","name"},{"Amount","amount"}})
                if (old.containsKey(pair[0])) out.put(pair[1],old.get(pair[0]));
            Number op = ChunkSidecarNbt.number(old.get("Operation"));
            if (op != null) out.put("operation",new StringTag(switch (op.intValue()) {
                case 1 -> "add_multiplied_base"; case 2 -> "add_multiplied_total"; default -> "add_value";
            }));
            modifiers.add(new CompoundTag(out));
        }
        var component = new LinkedHashMap<String,Tag>();
        component.put("modifiers",ChunkSidecarNbt.mixedList(modifiers));
        if (hidden) component.put("show_in_tooltip",new ByteTag((byte)0));
        return upgrade(Map.of(ATTR,new CompoundTag(component)),3818,to);
    }

    /** Upgrade only the attribute component of an already componentized item. */
    public static Map<String,Tag> upgrade(Map<String,Tag> components, int from, int to) {
        if (components.get(ATTR) instanceof ListTag list && from < 4888 && to >= 4888) {
            var result = new LinkedHashMap<>(components);
            var wrapper = new LinkedHashMap<String,Tag>();
            wrapper.put("modifiers",list);
            mapTypes(wrapper,HistoricalItemAttributes::nameTag);
            result.put(ATTR,wrapper.get("modifiers"));
            return result;
        }
        if (!(components.get(ATTR) instanceof CompoundTag component)) return components;
        var result = new LinkedHashMap<>(components);
        var fields = new LinkedHashMap<>(component.children());
        if (from < 3945 && to >= 3945 && fields.get("modifiers") instanceof ListTag list)
            fields.put("modifiers",HistoricalAttributeFix.modifierIds(ChunkSidecarNbt.elements(list)));
        if (from < 4055 && to >= 4055)
            mapTypes(fields,HistoricalAttributeFix::prefixFree);
        if (from < 4888 && to >= 4888) mapTypes(fields,HistoricalItemAttributes::nameTag);
        result.put(ATTR,new CompoundTag(fields));
        return result;
    }

    private static String nameTag(String id) {
        return id.equals("minecraft:nameplate_distance") ? "minecraft:name_tag_distance" : id;
    }

    private static void mapTypes(Map<String,Tag> fields, java.util.function.UnaryOperator<String> rename) {
        if (!(fields.get("modifiers") instanceof ListTag list)) return;
        var out = new ArrayList<Tag>();
        for (Tag item : ChunkSidecarNbt.elements(list)) {
            if (item instanceof CompoundTag c && c.children().get("type") instanceof StringTag type) {
                var copy = new LinkedHashMap<>(c.children());
                copy.put("type",new StringTag(rename.apply(type.value())));
                item = new CompoundTag(copy);
            }
            out.add(item);
        }
        fields.put("modifiers",ChunkSidecarNbt.mixedList(out));
    }
}
