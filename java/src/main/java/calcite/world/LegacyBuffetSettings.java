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
        if (source instanceof CompoundTag biome && biome.children().get("type") instanceof StringTag type) {
            var b = new LinkedHashMap<>(biome.children());
            if (type.value().equals("minecraft:fixed")) {
                String name = "minecraft:ocean";
                if (b.get("options") instanceof CompoundTag opts && opts.children().containsKey("biomes")) {
                    var entries = ChunkSidecarNbt.elements(opts.children().get("biomes"));
                    if (!entries.isEmpty() && entries.getFirst() instanceof StringTag s) name = s.value();
                }
                b.remove("options");
                b.put("biome", new StringTag(HistoricalChunkBiomes.rename(name, 2551, 4769)));
                source = new CompoundTag(b);
            } else if (type.value().equals("minecraft:vanilla_layered")) {
                if (settings.equals("minecraft:overworld") && b.get("large_biomes") instanceof ByteTag flag && flag.value() != 0)
                    settings = "minecraft:large_biomes";
                source = new CompoundTag(Map.of("type", new StringTag("minecraft:multi_noise"),
                        "preset", new StringTag("minecraft:overworld")));
            } else if (type.value().equals("minecraft:checkerboard") && b.get("biomes") instanceof ListTag list
                    && ChunkSidecarNbt.elements(list).stream().allMatch(v -> v instanceof StringTag)) {
                var names = ChunkSidecarNbt.elements(list).stream().map(v -> (Tag)new StringTag(
                        HistoricalChunkBiomes.rename(((StringTag)v).value(), 2551, 4769))).toList();
                b.put("biomes", ChunkSidecarNbt.mixedList(names));
                source = new CompoundTag(b);
            }
        }
        return new Result(new CompoundTag(Map.of("type", new StringTag("minecraft:noise"),
                "seed", new LongTag(seed), "settings", new StringTag(settings), "biome_source", source)), caves);
    }
}
