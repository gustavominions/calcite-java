package calcite.world;

// Typed paths from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.List;

/** Tracks the values read into the remainder, independently of the typed equipment fields. */
final class HistoricalEntitySidecarFix {
    private static final List<String> GEAR = List.of("ArmorItems","HandItems","body_armor_item","saddle");

    private HistoricalEntitySidecarFix() {}

    static Tag entity(Tag input,int from,int to,int depth) {
        if (depth > 64) throw new IllegalArgumentException("historical entity tree exceeds depth budget");
        if (!HistoricalEraPipeline.readsEntity(input,from) || !(input instanceof CompoundTag original)) return input;
        var fields = new LinkedHashMap<>(original.children());
        var passengers = fields.remove("Passengers");
        var id = ((StringTag)fields.get("id")).value();
        var kind = id.startsWith(":") ? "minecraft" + id : id.indexOf(':') < 0 ? "minecraft:" + id : id;
        var source = new CompoundTag(fields);
        var migrated = (CompoundTag)HistoricalEraPipeline.entityWithItems(source,from,to);
        fields = new LinkedHashMap<>(migrated.children());
        if (from < 4301 && to >= 4301) {
            var read = source;
            int reread = gearReread(kind);
            if (from < reread) read = (CompoundTag)HistoricalEraPipeline.entityWithItems(source,from,reread);
            for (String key : GEAR) {
                if (read.children().containsKey(key)) fields.put(key,read.children().get(key));
                else fields.remove(key);
            }
        }
        if (kind.equals("minecraft:trident") && from < 3685 && to >= 3685 && source.children().containsKey("Trident"))
            fields.put("Trident",source.children().get("Trident"));
        // A rider outside the source schema does not prevent the owning entity from migrating.
        if (passengers instanceof ListTag list) {
            var values = ChunkSidecarNbt.elements(list);
            var fixed = values.stream().map(v -> entity(v,from,to,depth + 1)).toList();
            fields.put("Passengers",fixed.equals(values) ? list : ChunkSidecarNbt.mixedList(fixed));
        } else if (passengers != null) fields.put("Passengers",passengers);
        return fields.equals(original.children()) ? input : new CompoundTag(fields);
    }

    private static int gearReread(String kind) {
        return switch (kind) {
            case "minecraft:tnt" -> 3683;
            case "minecraft:arrow","minecraft:spectral_arrow" -> 3938;
            case "minecraft:horse","minecraft:skeleton_horse","minecraft:zombie_horse","minecraft:donkey",
                    "minecraft:mule","minecraft:camel","minecraft:llama","minecraft:trader_llama",
                    "minecraft:pig","minecraft:strider" -> 4300;
            default -> 0;
        };
    }
}
