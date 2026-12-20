package calcite.world;

// Buffet generator reconstruction from pinned Calcite datafix/world_gen.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;
import java.util.Map;

/** Reconstructs the old buffet generator before the biome-source migration. */
final class LegacyBuffetSettings {
    record Result(CompoundTag generator, boolean caves) {}
    private LegacyBuffetSettings() {}

    static Result generator(long seed, Tag options) {
        var fields = options instanceof CompoundTag c ? c.children() : Map.<String, Tag>of();
        String kind = "minecraft:surface";
        if (fields.get("chunk_generator") instanceof CompoundTag g
                && g.children().get("type") instanceof StringTag t) kind = t.value();
        boolean caves = kind.equals("minecraft:caves");
        String settings = caves || kind.equals("minecraft:floating_islands") ? kind : "minecraft:overworld";
        Tag source = fields.getOrDefault("biome_source", new CompoundTag(Map.of("type", new StringTag("minecraft:fixed"))));
        if (source instanceof CompoundTag biome
                && new StringTag("minecraft:fixed").equals(biome.children().get("type"))) {
            var b = new LinkedHashMap<>(biome.children());
            String name = "minecraft:ocean";
            if (b.remove("options") instanceof CompoundTag opts) {
                var entries = ChunkSidecarNbt.elements(opts.children().get("biomes"));
                if (entries != null && !entries.isEmpty() && entries.getFirst() instanceof StringTag s)
                    name = s.value();
            }
            b.put("biome", new StringTag(name));
            source = new CompoundTag(b);
        }
        return new Result(new CompoundTag(Map.of("type", new StringTag("minecraft:noise"),
                "seed", new LongTag(seed), "settings", new StringTag(settings), "biome_source", source)), caves);
    }
}
