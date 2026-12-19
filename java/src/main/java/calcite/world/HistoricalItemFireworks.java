package calcite.world;

// Firework componentization from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Legacy firework tags at the item component boundary. */
final class HistoricalItemFireworks {
    private static final List<String> FIELDS = List.of("Type","Colors","FadeColors","Trail","Flicker");
    private HistoricalItemFireworks() {}
    private static Tag explosion(Tag raw) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var e = new LinkedHashMap<>(c.children());
        Number n = ChunkSidecarNbt.number(e.remove("Type"));
        String[] shapes = {"small_ball","large_ball","star","creeper","burst"};
        int type = n == null ? 0 : n.intValue();
        e.put("shape",new StringTag(shapes[type >= 1 && type <= 4 ? type : 0]));
        for (String[] rename : new String[][]{{"Colors","colors"},{"FadeColors","fade_colors"},
                {"Trail","has_trail"},{"Flicker","has_twinkle"}}) {
            Tag value = e.remove(rename[0]); if (value != null) e.put(rename[1],value);
        }
        return new CompoundTag(e);
    }
    static void componentize(Map<String,Tag> tag,Map<String,Tag> components,String kind) {
        if (kind.equals("minecraft:firework_star") && tag.containsKey("Explosion")) {
            Tag raw = tag.remove("Explosion");
            components.put("minecraft:firework_explosion",explosion(raw));
            if (raw instanceof CompoundTag c) {
                var rest = new LinkedHashMap<>(c.children()); FIELDS.forEach(rest::remove);
                if (!rest.isEmpty()) tag.put("Explosion",new CompoundTag(rest));
            } else tag.put("Explosion",raw);
        } else if (kind.equals("minecraft:firework_rocket") && tag.containsKey("Fireworks")) {
            Tag raw = tag.remove("Fireworks");
            var explosions = new ArrayList<Tag>(); int flight = 0;
            if (raw instanceof CompoundTag c) {
                var rest = new LinkedHashMap<>(c.children());
                if (rest.remove("Explosions") instanceof ListTag list)
                    for (Tag v : ChunkSidecarNbt.elements(list)) explosions.add(explosion(v));
                Number n = ChunkSidecarNbt.number(rest.remove("Flight"));
                if (n != null) flight = n.intValue();
                if (!rest.isEmpty()) tag.put("Fireworks",new CompoundTag(rest));
            } else tag.put("Fireworks",raw);
            components.put("minecraft:fireworks",new CompoundTag(Map.of("explosions",ChunkSidecarNbt.mixedList(explosions),
                    "flight_duration",new ByteTag((byte)flight))));
        }
    }
}
