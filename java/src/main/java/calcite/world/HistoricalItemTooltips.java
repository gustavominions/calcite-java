package calcite.world;

// TooltipDisplayComponentFix from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The 4307 tooltip component rewrite for detached item migrations. */
public final class HistoricalItemTooltips {
    private static final String M = "minecraft:";
    private static final List<String> SIMPLE = List.of("trim","unbreakable");
    private static final Map<String,String> WRAPPED = Map.of(
            "dyed_color","rgb","attribute_modifiers","modifiers","enchantments","levels",
            "stored_enchantments","levels","jukebox_playable","song");
    private static final List<String> ADDITIONAL = List.of(
            "banner_patterns","bees","block_entity_data","block_state","bundle_contents",
            "charged_projectiles","container","container_loot","firework_explosion","fireworks",
            "instrument","map_id","painting/variant","pot_decorations","potion_contents",
            "tropical_fish/pattern","written_book_content");
    private HistoricalItemTooltips() {}

    public static Map<String,Tag> upgrade(Map<String,Tag> components,int from,int to) {
        if (from >= 4307 || to < 4307) return components;
        var out = new LinkedHashMap<>(components);
        var hidden = new HashSet<String>();
        for (String id : List.of("can_place_on","can_break")) {
            String key = M + id;
            if (out.get(key) instanceof CompoundTag c && c.children().containsKey("predicates")) {
                if (!shown(c)) hidden.add(key);
                out.put(key,c.children().get("predicates"));
            }
        }
        for (String id : SIMPLE) unwrap(out,hidden,M + id,null);
        for (String id : List.of("dyed_color","attribute_modifiers","enchantments","stored_enchantments","jukebox_playable"))
            unwrap(out,hidden,M + id,WRAPPED.get(id));
        boolean hide = out.remove(M + "hide_tooltip") != null;
        if (out.remove(M + "hide_additional_tooltip") != null)
            for (String id : ADDITIONAL) if (out.containsKey(M + id)) hidden.add(M + id);
        if (hide || !hidden.isEmpty()) {
            var entries = new ArrayList<Tag>();
            for (String id : hidden) entries.add(new StringTag(id));
            out.put(M + "tooltip_display",new CompoundTag(Map.of("hide_tooltip",new ByteTag((byte)(hide ? 1 : 0)),
                    "hidden_components",new ListTag(entries.isEmpty() ? 0 : 8,entries))));
        }
        return out;
    }

    private static boolean shown(CompoundTag c) {
        Number n = ChunkSidecarNbt.number(c.children().get("show_in_tooltip"));
        return n == null || n.intValue() != 0;
    }

    private static void unwrap(Map<String,Tag> out,HashSet<String> hidden,String key,String inner) {
        if (!(out.get(key) instanceof CompoundTag c)) return;
        if (!shown(c)) hidden.add(key);
        var fields = new LinkedHashMap<>(c.children());
        fields.remove("show_in_tooltip");
        out.put(key,inner != null && fields.containsKey(inner) ? fields.get(inner) : new CompoundTag(fields));
    }
}
