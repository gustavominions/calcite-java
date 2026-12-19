package calcite.world;

// Typed equipment rereads from pinned Calcite datafix/fixes.calx and datafix/names.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class HistoricalEquipmentReread {
    private static final List<String> SLOTS = List.of("HandItems","ArmorItems");
    private static final Set<String> NAMEABLE = Set.of("banner","beacon","brewing_stand","chest","dispenser","dropper",
            "enchanting_table","furnace","hopper","shulker_box","trapped_chest");
    private static final Map<String,String> ITEM_TO_BLOCK = Map.ofEntries(
            Map.entry("furnace","furnace"), Map.entry("lit_furnace","furnace"), Map.entry("chest","chest"),
            Map.entry("trapped_chest","chest"), Map.entry("ender_chest","ender_chest"), Map.entry("jukebox","jukebox"),
            Map.entry("dispenser","dispenser"), Map.entry("dropper","dropper"), Map.entry("sign","sign"),
            Map.entry("mob_spawner","mob_spawner"), Map.entry("spawner","mob_spawner"), Map.entry("noteblock","noteblock"),
            Map.entry("brewing_stand","brewing_stand"), Map.entry("enhanting_table","enchanting_table"), Map.entry("command_block","command_block"),
            Map.entry("beacon","beacon"), Map.entry("skull","skull"), Map.entry("daylight_detector","daylight_detector"),
            Map.entry("hopper","hopper"), Map.entry("banner","banner"), Map.entry("flower_pot","flower_pot"),
            Map.entry("repeating_command_block","command_block"), Map.entry("chain_command_block","command_block"), Map.entry("shulker_box","shulker_box"),
            Map.entry("white_shulker_box","shulker_box"), Map.entry("orange_shulker_box","shulker_box"), Map.entry("magenta_shulker_box","shulker_box"),
            Map.entry("light_blue_shulker_box","shulker_box"), Map.entry("yellow_shulker_box","shulker_box"), Map.entry("lime_shulker_box","shulker_box"),
            Map.entry("pink_shulker_box","shulker_box"), Map.entry("gray_shulker_box","shulker_box"), Map.entry("silver_shulker_box","shulker_box"),
            Map.entry("cyan_shulker_box","shulker_box"), Map.entry("purple_shulker_box","shulker_box"), Map.entry("blue_shulker_box","shulker_box"),
            Map.entry("brown_shulker_box","shulker_box"), Map.entry("green_shulker_box","shulker_box"), Map.entry("red_shulker_box","shulker_box"),
            Map.entry("black_shulker_box","shulker_box"), Map.entry("bed","bed"), Map.entry("light_gray_shulker_box","shulker_box"),
            Map.entry("white_banner","banner"), Map.entry("orange_banner","banner"), Map.entry("magenta_banner","banner"),
            Map.entry("light_blue_banner","banner"), Map.entry("yellow_banner","banner"), Map.entry("lime_banner","banner"),
            Map.entry("pink_banner","banner"), Map.entry("gray_banner","banner"), Map.entry("silver_banner","banner"),
            Map.entry("light_gray_banner","banner"), Map.entry("cyan_banner","banner"), Map.entry("purple_banner","banner"),
            Map.entry("blue_banner","banner"), Map.entry("brown_banner","banner"), Map.entry("green_banner","banner"),
            Map.entry("red_banner","banner"), Map.entry("black_banner","banner"), Map.entry("standing_sign","sign"),
            Map.entry("wall_sign","sign"), Map.entry("piston_head","piston"), Map.entry("daylight_detector_inverted","daylight_detector"),
            Map.entry("unpowered_comparator","comparator"), Map.entry("powered_comparator","comparator"), Map.entry("wall_banner","banner"),
            Map.entry("standing_banner","banner"), Map.entry("structure_block","structure_block"), Map.entry("end_portal","end_portal"),
            Map.entry("end_gateway","end_gateway"), Map.entry("shield","banner"), Map.entry("white_bed","bed"),
            Map.entry("orange_bed","bed"), Map.entry("magenta_bed","bed"), Map.entry("light_blue_bed","bed"),
            Map.entry("yellow_bed","bed"), Map.entry("lime_bed","bed"), Map.entry("pink_bed","bed"),
            Map.entry("gray_bed","bed"), Map.entry("silver_bed","bed"), Map.entry("light_gray_bed","bed"),
            Map.entry("cyan_bed","bed"), Map.entry("purple_bed","bed"), Map.entry("blue_bed","bed"),
            Map.entry("brown_bed","bed"), Map.entry("green_bed","bed"), Map.entry("red_bed","bed"),
            Map.entry("black_bed","bed"), Map.entry("oak_sign","sign"), Map.entry("spruce_sign","sign"),
            Map.entry("birch_sign","sign"), Map.entry("jungle_sign","sign"), Map.entry("acacia_sign","sign"),
            Map.entry("dark_oak_sign","sign"), Map.entry("crimson_sign","sign"), Map.entry("warped_sign","sign"),
            Map.entry("skeleton_skull","skull"), Map.entry("wither_skeleton_skull","skull"), Map.entry("zombie_head","skull"),
            Map.entry("player_head","skull"), Map.entry("creeper_head","skull"), Map.entry("dragon_head","skull"),
            Map.entry("barrel","barrel"), Map.entry("conduit","conduit"), Map.entry("smoker","smoker"),
            Map.entry("blast_furnace","blast_furnace"), Map.entry("lectern","lectern"), Map.entry("bell","bell"),
            Map.entry("jigsaw","jigsaw"), Map.entry("campfire","campfire"), Map.entry("bee_nest","beehive"),
            Map.entry("beehive","beehive"), Map.entry("sculk_sensor","sculk_sensor"), Map.entry("decorated_pot","decorated_pot"),
            Map.entry("crafter","crafter"));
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
        String inferred = itemToBlock(id.value());
        if (inferred != null) inferred = inferred.substring(10);
        if (inferred != null) return NAMEABLE.contains(inferred);
        return block.children().get("id") instanceof StringTag name && stock(name.value(),NAMEABLE);
    }

    static String itemToBlock(String id) {
        String item = qualify(id);
        String name = item.startsWith("minecraft:") ? ITEM_TO_BLOCK.get(item.substring(10)) : null;
        return name == null ? null : "minecraft:" + name;
    }

    private static String qualify(String id) {
        return id.startsWith(":") ? "minecraft"+id : id.indexOf(':') < 0 ? "minecraft:"+id : id;
    }

    private static boolean stock(String name,Set<String> paths) {
        String qualified = qualify(name);
        return qualified.startsWith("minecraft:") && paths.contains(qualified.substring(10));
    }
}
