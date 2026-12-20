package calcite.world;

// Typed equipment rereads from pinned Calcite datafix/fixes.calx and datafix/names.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.List;
import java.util.Set;

final class HistoricalEquipmentReread {
    private static final List<String> SLOTS = List.of("HandItems","ArmorItems");
    private static final Set<String> NAMEABLE = Set.of("banner","beacon","brewing_stand","chest","dispenser","dropper",
            "enchanting_table","furnace","hopper","shulker_box","trapped_chest");
    private static final Set<String> PIG_FIELDS = Set.of("id","CustomName","Equipment","HandItems","ArmorItems","Saddle");

    private HistoricalEquipmentReread() {}

    static boolean keepsMigratedSlots(Tag fixed,int to) {
        return to >= 4301 && fixed instanceof CompoundTag entity
                && new StringTag("minecraft:pig").equals(entity.children().get("id"));
    }

    static boolean supportsPig(Tag raw,int from) {
        if (!(raw instanceof CompoundTag entity) || from >= 3819) return false;
        var m = entity.children();
        if (!PIG_FIELDS.containsAll(m.keySet()) || !(m.get("id") instanceof StringTag id)
                || !(from < 705 ? id.value().equals("Pig") : qualify(id.value()).equals("minecraft:pig"))) return false;
        return (m.containsKey("Equipment") || SLOTS.stream().anyMatch(m::containsKey))
                && simpleList(m.get("Equipment")) && SLOTS.stream().allMatch(key -> simpleList(m.get(key)));
    }

    private static boolean simpleList(Tag raw) {
        return raw == null || raw instanceof ListTag list
                && ChunkSidecarNbt.elements(list).stream().allMatch(v -> {
                    if (!(v instanceof CompoundTag stack)) return false;
                    Tag tag = stack.children().get("tag");
                    if (tag == null) return true;
                    if (!(tag instanceof CompoundTag data)
                            || data.children().keySet().stream().anyMatch(k -> !k.equals("BlockEntityTag"))) return false;
                    Tag be = data.children().get("BlockEntityTag");
                    return be == null || be instanceof CompoundTag b
                            && b.children().keySet().stream().allMatch(k -> k.equals("id") || k.equals("Lock"));
                });
    }

    static boolean failsEmptyName(CompoundTag entity,int from,int to) {
        if (from >= 1458 || to < 1458 || !new StringTag("").equals(entity.children().get("CustomName"))
                || !(from < 1343 ? HistoricalEarlyData.readsEntity(entity,from) : HistoricalEraPipeline.readsEntity(entity,from)))
            return false;
        int oldSlots = 0;
        if (from < 100) {
            var equipment = list(entity.children().get("Equipment"));
            if (equipment != null) {
                oldSlots = equipment.size();
                if (equipment.stream().limit(5).anyMatch(v -> nameableItem(v,from))) return true;
            }
        }
        for (String slot : SLOTS) {
            if (oldSlots >= (slot.equals("HandItems") ? 1 : 2)) continue;
            var stacks = list(entity.children().get(slot));
            if (stacks != null && stacks.stream().anyMatch(v -> nameableItem(v,from))) return true;
        }
        return false;
    }

    private static List<Tag> list(Tag raw) {
        if (!(raw instanceof ListTag list)) return null;
        var values = ChunkSidecarNbt.elements(list);
        return values.stream().allMatch(v -> v instanceof CompoundTag) ? values : null;
    }

    private static boolean nameableItem(Tag raw,int from) {
        var stack = (CompoundTag)raw;
        if (ChunkSidecarNbt.number(stack.children().get("Count")) == null
                || !(stack.children().get("tag") instanceof CompoundTag oldTag)
                || !(oldTag.children().get("BlockEntityTag") instanceof CompoundTag)) return false;
        if (from < 1343) stack = (CompoundTag)HistoricalEarlyData.item(stack,from,1343);
        var fixed = HistoricalLegacyItemFormat.upgrade(stack,Math.max(1343,from),1458);
        if (!(fixed.children().get("id") instanceof StringTag id)
                || !(fixed.children().get("tag") instanceof CompoundTag data)
                || !(data.children().get("BlockEntityTag") instanceof CompoundTag block)) return false;
        if (block.children().containsKey("calcite:unread")) return false;
        String inferred = HistoricalItemNames.block(qualify(id.value()),1458);
        if (inferred != null) inferred = inferred.substring(10);
        if (inferred != null) return NAMEABLE.contains(inferred);
        return block.children().get("id") instanceof StringTag name && stock(name.value(),NAMEABLE);
    }

    private static String qualify(String id) {
        return id.startsWith(":") ? "minecraft"+id : id.indexOf(':') < 0 ? "minecraft:"+id : id;
    }

    private static boolean stock(String name,Set<String> paths) {
        String qualified = qualify(name);
        return qualified.startsWith("minecraft:") && paths.contains(qualified.substring(10));
    }
}
