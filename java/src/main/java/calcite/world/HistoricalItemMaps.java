package calcite.world;

// Legacy map decoration componentization from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;

final class HistoricalItemMaps {
    private static final String[] TYPES = {"player","frame","red_marker","blue_marker","target_x","target_point",
            "player_off_map","player_off_limits","mansion","monument","banner_white","banner_orange","banner_magenta",
            "banner_light_blue","banner_yellow","banner_lime","banner_pink","banner_gray","banner_light_gray",
            "banner_cyan","banner_purple","banner_blue","banner_brown","banner_green","banner_red","banner_black",
            "red_x","village_desert","village_plains","village_savanna","village_snowy","village_taiga","jungle_temple","swamp_hut"};
    private HistoricalItemMaps() {}
    private static double number(CompoundTag c,String key) {
        Number n = ChunkSidecarNbt.number(c.children().get(key)); return n == null ? 0 : n.doubleValue();
    }
    static void componentize(Map<String,Tag> tag,Map<String,Tag> components) {
        Tag raw = tag.remove("Decorations");
        if (!(raw instanceof ListTag list)) return;
        var decorations = new LinkedHashMap<String,Tag>();
        for (Tag value : ChunkSidecarNbt.elements(list)) {
            CompoundTag c = value instanceof CompoundTag v ? v : new CompoundTag(Map.of());
            String id = c.children().get("id") instanceof StringTag s ? s.value() : "";
            int kind = (int)number(c,"type");
            var d = new LinkedHashMap<String,Tag>();
            d.put("type",new StringTag(TYPES[kind >= 1 && kind < TYPES.length ? kind : 0]));
            d.put("x",new DoubleTag(number(c,"x"))); d.put("z",new DoubleTag(number(c,"z")));
            d.put("rotation",new FloatTag((float)number(c,"rot")));
            decorations.putIfAbsent(id,new CompoundTag(d));
        }
        if (!decorations.isEmpty()) components.put("minecraft:map_decorations",new CompoundTag(decorations));
    }
}
