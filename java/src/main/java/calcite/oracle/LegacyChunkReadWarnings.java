package calcite.oracle;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/** The legacy chunk item-name read hooks from datafix/names.calx and chunk.calx. */
final class LegacyChunkReadWarnings {
    private static final List<String> READ_FIRST=List.of("Riding","Passengers","Equipment","ArmorItems","HandItems",
            "body_armor_item","saddle","EntityTag","BlockEntityTag","Items","ChargedProjectiles");
    private static final Set<String> NAMEABLE=Set.of("banner","beacon","brewing_stand","chest","dispenser","dropper",
            "enchanting_table","furnace","hopper","shulker_box","trapped_chest");
    private static final Set<String> BLOCK_ENTITY_ITEMS=Set.of(
            "furnace", "lit_furnace", "chest", "trapped_chest", "ender_chest", "jukebox", "dispenser",
            "dropper", "sign", "mob_spawner", "spawner", "noteblock", "brewing_stand", "enhanting_table",
            "command_block", "beacon", "skull", "daylight_detector", "hopper", "banner", "flower_pot",
            "repeating_command_block", "chain_command_block", "shulker_box", "white_shulker_box",
            "orange_shulker_box", "magenta_shulker_box", "light_blue_shulker_box", "yellow_shulker_box",
            "lime_shulker_box", "pink_shulker_box", "gray_shulker_box", "silver_shulker_box",
            "cyan_shulker_box", "purple_shulker_box", "blue_shulker_box", "brown_shulker_box",
            "green_shulker_box", "red_shulker_box", "black_shulker_box", "bed", "light_gray_shulker_box",
            "white_banner", "orange_banner", "magenta_banner", "light_blue_banner", "yellow_banner",
            "lime_banner", "pink_banner", "gray_banner", "silver_banner", "light_gray_banner", "cyan_banner",
            "purple_banner", "blue_banner", "brown_banner", "green_banner", "red_banner", "black_banner",
            "standing_sign", "wall_sign", "piston_head", "daylight_detector_inverted", "unpowered_comparator",
            "powered_comparator", "wall_banner", "standing_banner", "structure_block", "end_portal",
            "end_gateway", "shield", "white_bed", "orange_bed", "magenta_bed", "light_blue_bed", "yellow_bed",
            "lime_bed", "pink_bed", "gray_bed", "silver_bed", "light_gray_bed", "cyan_bed", "purple_bed",
            "blue_bed", "brown_bed", "green_bed", "red_bed", "black_bed", "oak_sign", "spruce_sign",
            "birch_sign", "jungle_sign", "acacia_sign", "dark_oak_sign", "crimson_sign", "warped_sign",
            "skeleton_skull", "wither_skeleton_skull", "zombie_head", "player_head", "creeper_head",
            "dragon_head", "barrel", "conduit", "smoker", "blast_furnace", "lectern", "bell", "jigsaw",
            "campfire", "bee_nest", "beehive", "sculk_sensor", "decorated_pot", "crafter");

    private LegacyChunkReadWarnings() {}

    static void read(CompoundTag level,int from,List<String> lines) {
        pass(level,from,false,lines);
        if (from<1451) pass(level,1451,false,lines);
        if (from<1458) pass(level,1458,true,lines);
        if (from<1466) pass(level,1466,false,lines);
    }

    private static void pass(CompoundTag level,int version,boolean nameableOnly,List<String> lines) {
        if (!nameableOnly && level.children().get("Entities") instanceof ListTag entities) {
            for (Tag tag:entities.elements())
                if (calcite.world.HistoricalEraPipeline.readsEntity(tag,version)) visit(tag,version,true,lines,0);
        }
        if (level.children().get("TileEntities") instanceof ListTag blocks) {
            for (Tag tag:blocks.elements()) if (tag instanceof CompoundTag be) {
                Tag id=be.children().get("id");
                if (id instanceof StringTag name) {
                    String kind=vanillaPath(name.value());
                    if (kind==null || nameableOnly && !NAMEABLE.contains(kind)) continue;
                } else if (id!=null) continue;
                visit(be,version,false,lines,0);
            }
        }
    }

    private static void visit(Tag tag,int version,boolean riders,List<String> lines,int depth) {
        if (depth>32) throw new UnsupportedOperationException("legacy chunk item read depth");
        if (tag instanceof ListTag list) {
            for (Tag child:list.elements()) visit(child,version,true,lines,depth+1);
            return;
        }
        if (!(tag instanceof CompoundTag map) || map.children().containsKey("calcite:unread")) return;
        var fields=map.children();
        if (fields.get("id") instanceof StringTag item && fields.containsKey("Count")
                && fields.get("tag") instanceof CompoundTag patch && patch.children().containsKey("BlockEntityTag")) {
            String kind=vanillaPath(item.value());
            if (kind==null || !kind.equals("air") && !BLOCK_ENTITY_ITEMS.contains(kind)) {
                String name=kind==null?item.value():"minecraft:"+kind;
                lines.add("WARN Unable to resolve BlockEntity for ItemStack: "+name);
            }
        }
        var order=new ArrayList<>(READ_FIRST);
        for (String key:new HashMap<>(fields).keySet()) if (!READ_FIRST.contains(key)) order.add(key);
        for (String key:order) {
            if (key.startsWith("calcite:") || key.equals("Equipment") && version>=100
                    || key.equals("Riding") && (version>=135 || !riders) || key.equals("Passengers")&&!riders) continue;
            Tag value=fields.get(key);
            if (value!=null) visit(value,version,true,lines,depth+1);
        }
    }

    private static String vanillaPath(String id) {
        if(id.startsWith("minecraft:")) return id.substring(10);
        if(id.startsWith(":")) return id.substring(1);
        return id.indexOf(':')<0?id:null;
    }
}
