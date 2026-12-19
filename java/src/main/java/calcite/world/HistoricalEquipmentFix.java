package calcite.world;

// Equipment and drop chance stages from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Partial 4293, 4300, 4301 and 4312 equipment migrations for typed records. */
public final class HistoricalEquipmentFix {
    private static final List<String> HAND = List.of("mainhand", "offhand");
    private static final List<String> ARMOR = List.of("feet", "legs", "chest", "head");
    private static final Set<String> SADDLED = Set.of("minecraft:horse", "minecraft:skeleton_horse",
            "minecraft:zombie_horse", "minecraft:donkey", "minecraft:mule", "minecraft:camel",
            "minecraft:llama", "minecraft:trader_llama");
    private static final float DEFAULT_CHANCE = 0.085f;
    private HistoricalEquipmentFix() {}

    /** The player inventory must already have had its item stacks upgraded. */
    public static CompoundTag player(CompoundTag root, int from, int to) {
        if (from >= 4312 || to < 4312) return root;
        var fields = new LinkedHashMap<>(root.children());
        var worn = new LinkedHashMap<String,Tag>();
        if (fields.containsKey("Inventory")) {
            var items = ChunkSidecarNbt.elements(fields.remove("Inventory"));
            if (items != null) {
                var kept = new ArrayList<Tag>();
                for (Tag item : items) {
                    int slot = item instanceof CompoundTag stack ? integer(stack.children().get("Slot"), -1) : -1;
                    String name = switch (slot) {
                        case 100 -> "feet"; case 101 -> "legs"; case 102 -> "chest";
                        case 103 -> "head"; case -106 -> "offhand"; default -> null;
                    };
                    if (name == null) kept.add(item);
                    else {
                        var stack = new LinkedHashMap<>(((CompoundTag)item).children());
                        stack.remove("Slot");
                        worn.put(name, new CompoundTag(stack));
                    }
                }
                fields.put("Inventory", ChunkSidecarNbt.mixedList(kept));
            }
        }
        fields.put("equipment", new CompoundTag(worn));
        return new CompoundTag(fields);
    }

    /**
     * Converts equipment for one entity. The item callback upgrades the chosen stacks.
     * Historical armor and hand fields are retained as the schema remainder.
     */
    public static CompoundTag entity(CompoundTag root, String id, int from, int to, UnaryOperator<Tag> item) {
        var fields = new LinkedHashMap<>(root.children());
        Number oldSaddle = ChunkSidecarNbt.number(fields.get("Saddle"));
        boolean syntheticSaddle = from < 4300 && to >= 4300 && (id.equals("minecraft:pig") || id.equals("minecraft:strider"))
                && oldSaddle != null && oldSaddle.doubleValue() != 0;
        if (from < 4293 && to >= 4293) chances(fields);
        if (from < 4300 && to >= 4300) saddle(fields, id);
        if (from < 4301 && to >= 4301) {
            // The schema retains these original fields as its remainder when equipment is written.
            Tag oldBody = fields.get("body_armor_item");
            Tag oldSaddleItem = fields.get("saddle");
            var worn = new LinkedHashMap<String,Tag>();
            slots(worn, fields.get("HandItems"), HAND, item);
            slots(worn, fields.get("ArmorItems"), ARMOR, item);
            for (String[] slot : new String[][]{{"body_armor_item","body"},{"saddle","saddle"}}) {
                Tag value = fields.remove(slot[0]);
                if (value != null) worn.put(slot[1], syntheticSaddle && slot[1].equals("saddle") ? value : item.apply(value));
            }
            if (!worn.isEmpty()) fields.put("equipment", new CompoundTag(worn));
            if (oldBody != null) fields.put("body_armor_item", oldBody);
            if (oldSaddleItem != null) fields.put("saddle", oldSaddleItem);
        }
        return fields.equals(root.children()) ? root : new CompoundTag(fields);
    }

    private static void chances(Map<String,Tag> fields) {
        var slots = new LinkedHashMap<String,Tag>();
        chanceSlots(slots, fields.remove("ArmorDropChances"), ARMOR);
        chanceSlots(slots, fields.remove("HandDropChances"), HAND);
        Number body = ChunkSidecarNbt.number(fields.remove("body_armor_drop_chance"));
        if (body != null && body.floatValue() != DEFAULT_CHANCE) slots.put("body", new FloatTag(body.floatValue()));
        if (!slots.isEmpty()) fields.put("drop_chances", new CompoundTag(slots));
    }

    private static void chanceSlots(Map<String,Tag> slots, Tag raw, List<String> names) {
        if (!(raw instanceof ListTag list)) return;
        for (int i = 0; i < Math.min(names.size(), list.elements().size()); i++) {
            Number n = ChunkSidecarNbt.number(ChunkSidecarNbt.item(list, i));
            float value = n == null ? DEFAULT_CHANCE : n.floatValue();
            if (value != DEFAULT_CHANCE) slots.put(names.get(i), new FloatTag(value));
        }
    }

    private static void saddle(Map<String,Tag> fields, String id) {
        boolean added = false;
        if (SADDLED.contains(id)) {
            Tag saddle = fields.remove("SaddleItem");
            if (saddle != null) { fields.put("saddle", saddle); added = true; }
        } else if (id.equals("minecraft:pig") || id.equals("minecraft:strider")) {
            Number has = ChunkSidecarNbt.number(fields.remove("Saddle"));
            if (has != null && has.doubleValue() != 0) {
                fields.put("saddle", new CompoundTag(Map.of("id", new StringTag("minecraft:saddle"), "count", new IntTag(1))));
                added = true;
            }
        }
        if (added) {
            Tag prior = fields.get("drop_chances");
            if (prior != null && !(prior instanceof CompoundTag)) return;
            var drops = prior instanceof CompoundTag map ? new LinkedHashMap<>(map.children()) : new LinkedHashMap<String,Tag>();
            drops.put("saddle", new FloatTag(2.0f));
            fields.put("drop_chances", new CompoundTag(drops));
        }
    }

    private static void slots(Map<String,Tag> worn, Tag raw, List<String> names, UnaryOperator<Tag> item) {
        if (!(raw instanceof ListTag list)) return;
        for (int i = 0; i < Math.min(names.size(), list.elements().size()); i++) {
            Tag value = ChunkSidecarNbt.item(list, i);
            if (value instanceof CompoundTag stack && stack.children().containsKey("id"))
                worn.put(names.get(i), item.apply(value));
        }
    }

    private static int integer(Tag tag, int fallback) {
        Number value = ChunkSidecarNbt.number(tag);
        return value == null ? fallback : value.intValue();
    }
}
