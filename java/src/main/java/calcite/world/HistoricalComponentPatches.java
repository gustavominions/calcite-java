package calcite.world;

// Component patch keys from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Remaps stored component IDs, including removal patches and hidden tooltip entries. */
final class HistoricalComponentPatches {
    private static final String TOOLTIP = "minecraft:tooltip_display";
    private HistoricalComponentPatches() {}

    static void remap(Map<String,Tag> fields,String old,List<String> targets,boolean values) {
        if (fields.get(TOOLTIP) instanceof CompoundTag tooltip) {
            var display = new LinkedHashMap<>(tooltip.children());
            var hidden = ChunkSidecarNbt.elements(display.get("hidden_components"));
            if (hidden != null) {
                var updated = new ArrayList<Tag>();
                for (Tag entry : hidden) {
                    if (!(entry instanceof StringTag name)) updated.add(entry);
                    else if (qualified(name.value()).equals(old)) {
                        for (String target : targets) updated.add(new StringTag(target));
                    } else updated.add(new StringTag(qualified(name.value())));
                }
                display.put("hidden_components",ChunkSidecarNbt.mixedList(updated));
            }
            fields.remove(TOOLTIP);
            fields.put(TOOLTIP,new CompoundTag(display));
        }
        var prior = new HashMap<String,Tag>();
        fields.forEach(prior::put);
        fields.clear();
        prior.forEach((key,value) -> {
            boolean absent = key.startsWith("!");
            if (!absent && !values) {
                fields.put(key,value);
                return;
            }
            String id = qualified(absent ? key.substring(1) : key);
            String prefix = absent ? "!" : "";
            if (id.equals(old)) {
                for (String target : targets) fields.put(prefix + target,value);
            } else fields.put(prefix + id,value);
        });
    }

    private static String qualified(String id) {
        if (id.equals("DUMMY")) return id;
        return id.startsWith(":") ? "minecraft" + id : id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    static int nextRead(int from,int to) {
        if (from < 5007 && to > 5007) return 5007;
        return from < 5008 && to > 5008 ? 5008 : to;
    }

    static void modern(Map<String,Tag> fields,int from,int to) {
        if (from < 5007 && to >= 5007)
            remap(fields,"minecraft:swing_animation",List.of("minecraft:attack_animation","minecraft:interact_animation"),true);
        if (from < 5008 && to >= 5008) remap(fields,"minecraft:map_color",List.of(),true);
        if (from < 5014 && to >= 5014) fields.remove("minecraft:block_transformer");
        if (from < 5125 && to >= 5125) {
            defaultSounds(fields,"minecraft:equippable",Map.of(
                    "equip_sound","minecraft:item.armor.equip_generic","shearing_sound","minecraft:item.shears.snip"));
            defaultSounds(fields,"minecraft:consumable",Map.of("sound","minecraft:entity.generic.eat"));
        }
    }

    private static void defaultSounds(Map<String,Tag> fields,String key,Map<String,String> defaults) {
        if (!(fields.get(key) instanceof CompoundTag component)) return;
        var values = new LinkedHashMap<>(component.children());
        defaults.forEach((name,sound) -> values.putIfAbsent(name,new StringTag(sound)));
        fields.put(key,new CompoundTag(values));
    }
}
