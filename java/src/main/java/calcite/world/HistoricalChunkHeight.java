package calcite.world;

// Port of pinned Calcite datafix/chunk.calx, ChunkHeightAndBiomeFix (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The 2832 Level conversion. The caller supplies the dimension and optional generator name. */
final class HistoricalChunkHeight {
    private HistoricalChunkHeight() {}
    private static final Map<Integer,String> BIOMES = Map.ofEntries(
            Map.entry(0,"minecraft:ocean"),
            Map.entry(1,"minecraft:plains"),
            Map.entry(2,"minecraft:desert"),
            Map.entry(3,"minecraft:mountains"),
            Map.entry(4,"minecraft:forest"),
            Map.entry(5,"minecraft:taiga"),
            Map.entry(6,"minecraft:swamp"),
            Map.entry(7,"minecraft:river"),
            Map.entry(8,"minecraft:nether_wastes"),
            Map.entry(9,"minecraft:the_end"),
            Map.entry(10,"minecraft:frozen_ocean"),
            Map.entry(11,"minecraft:frozen_river"),
            Map.entry(12,"minecraft:snowy_tundra"),
            Map.entry(13,"minecraft:snowy_mountains"),
            Map.entry(14,"minecraft:mushroom_fields"),
            Map.entry(15,"minecraft:mushroom_field_shore"),
            Map.entry(16,"minecraft:beach"),
            Map.entry(17,"minecraft:desert_hills"),
            Map.entry(18,"minecraft:wooded_hills"),
            Map.entry(19,"minecraft:taiga_hills"),
            Map.entry(20,"minecraft:mountain_edge"),
            Map.entry(21,"minecraft:jungle"),
            Map.entry(22,"minecraft:jungle_hills"),
            Map.entry(23,"minecraft:jungle_edge"),
            Map.entry(24,"minecraft:deep_ocean"),
            Map.entry(25,"minecraft:stone_shore"),
            Map.entry(26,"minecraft:snowy_beach"),
            Map.entry(27,"minecraft:birch_forest"),
            Map.entry(28,"minecraft:birch_forest_hills"),
            Map.entry(29,"minecraft:dark_forest"),
            Map.entry(30,"minecraft:snowy_taiga"),
            Map.entry(31,"minecraft:snowy_taiga_hills"),
            Map.entry(32,"minecraft:giant_tree_taiga"),
            Map.entry(33,"minecraft:giant_tree_taiga_hills"),
            Map.entry(34,"minecraft:wooded_mountains"),
            Map.entry(35,"minecraft:savanna"),
            Map.entry(36,"minecraft:savanna_plateau"),
            Map.entry(37,"minecraft:badlands"),
            Map.entry(38,"minecraft:wooded_badlands_plateau"),
            Map.entry(39,"minecraft:badlands_plateau"),
            Map.entry(40,"minecraft:small_end_islands"),
            Map.entry(41,"minecraft:end_midlands"),
            Map.entry(42,"minecraft:end_highlands"),
            Map.entry(43,"minecraft:end_barrens"),
            Map.entry(44,"minecraft:warm_ocean"),
            Map.entry(45,"minecraft:lukewarm_ocean"),
            Map.entry(46,"minecraft:cold_ocean"),
            Map.entry(47,"minecraft:deep_warm_ocean"),
            Map.entry(48,"minecraft:deep_lukewarm_ocean"),
            Map.entry(49,"minecraft:deep_cold_ocean"),
            Map.entry(50,"minecraft:deep_frozen_ocean"),
            Map.entry(127,"minecraft:the_void"),
            Map.entry(129,"minecraft:sunflower_plains"),
            Map.entry(130,"minecraft:desert_lakes"),
            Map.entry(131,"minecraft:gravelly_mountains"),
            Map.entry(132,"minecraft:flower_forest"),
            Map.entry(133,"minecraft:taiga_mountains"),
            Map.entry(134,"minecraft:swamp_hills"),
            Map.entry(140,"minecraft:ice_spikes"),
            Map.entry(149,"minecraft:modified_jungle"),
            Map.entry(151,"minecraft:modified_jungle_edge"),
            Map.entry(155,"minecraft:tall_birch_forest"),
            Map.entry(156,"minecraft:tall_birch_hills"),
            Map.entry(157,"minecraft:dark_forest_hills"),
            Map.entry(158,"minecraft:snowy_taiga_mountains"),
            Map.entry(160,"minecraft:giant_spruce_taiga"),
            Map.entry(161,"minecraft:giant_spruce_taiga_hills"),
            Map.entry(162,"minecraft:modified_gravelly_mountains"),
            Map.entry(163,"minecraft:shattered_savanna"),
            Map.entry(164,"minecraft:shattered_savanna_plateau"),
            Map.entry(165,"minecraft:eroded_badlands"),
            Map.entry(166,"minecraft:modified_wooded_badlands_plateau"),
            Map.entry(167,"minecraft:modified_badlands_plateau"),
            Map.entry(168,"minecraft:bamboo_jungle"),
            Map.entry(169,"minecraft:bamboo_jungle_hills"),
            Map.entry(170,"minecraft:soul_sand_valley"),
            Map.entry(171,"minecraft:crimson_forest"),
            Map.entry(172,"minecraft:warped_forest"),
            Map.entry(173,"minecraft:basalt_deltas"),
            Map.entry(174,"minecraft:dripstone_caves"),
            Map.entry(175,"minecraft:lush_caves"),
            Map.entry(177,"minecraft:meadow"),
            Map.entry(178,"minecraft:grove"),
            Map.entry(179,"minecraft:snowy_slopes"),
            Map.entry(180,"minecraft:snowcapped_peaks"),
            Map.entry(181,"minecraft:lofty_peaks"),
            Map.entry(182,"minecraft:stony_peaks")
    );
    private static final Set<String> BEFORE_FEATURES = Set.of("minecraft:air","minecraft:basalt","minecraft:bedrock","minecraft:blackstone","minecraft:calcite","minecraft:cave_air","minecraft:coarse_dirt","minecraft:crimson_nylium","minecraft:dirt","minecraft:end_stone","minecraft:grass_block","minecraft:gravel","minecraft:ice","minecraft:lava","minecraft:mycelium","minecraft:nether_wart_block","minecraft:netherrack","minecraft:orange_terracotta","minecraft:packed_ice","minecraft:podzol","minecraft:powder_snow","minecraft:red_sand","minecraft:red_sandstone","minecraft:sand","minecraft:sandstone","minecraft:snow_block","minecraft:soul_sand","minecraft:soul_soil","minecraft:stone","minecraft:terracotta","minecraft:warped_nylium","minecraft:warped_wart_block","minecraft:water","minecraft:white_terracotta");
    private static final Set<String> LATE = Set.of("surface","carvers","liquid_carvers","features",
            "light","spawn","heightmaps","full");
    private static final Set<String> NOISE = Set.of("noise","surface","carvers","liquid_carvers",
            "features","light","spawn","heightmaps","full");
    private static final List<String> HEIGHTMAPS = List.of("WORLD_SURFACE_WG","WORLD_SURFACE",
            "WORLD_SURFACE_IGNORE_SNOW","OCEAN_FLOOR_WG","OCEAN_FLOOR","MOTION_BLOCKING","MOTION_BLOCKING_NO_LEAVES");

    static CompoundTag upgrade(CompoundTag root,String dimension,String generator) {
        if (!(root.children().get("Level") instanceof CompoundTag level)) return root;
        var l = new LinkedHashMap<>(level.children());
        boolean overworld = "minecraft:overworld".equals(dimension);
        int min = overworld ? -4 : 0;
        List<CompoundTag> biomes = biomeContainers(l,overworld);
        boolean increased = numericValues(l.get("Biomes")).size() == 1536;
        var blocks = new java.util.LinkedHashSet<String>();
        CompoundTag bedrock = null;
        if (l.get("Sections") instanceof ListTag sections) {
            var out = new ArrayList<Tag>();
            var done = new java.util.HashSet<Integer>();
            for (Tag section : ChunkSidecarNbt.elements(sections)) {
                if (!(section instanceof CompoundTag c))
                    throw new IllegalArgumentException("2832 requires compound sections");
                var s = new LinkedHashMap<>(c.children());
                int y = integer(s.get("Y"),0);
                int index = y - min;
                if (index >= 0 && index < biomes.size()) s.put("biomes",biomes.get(index));
                done.add(y);
                Tag palette = s.remove("Palette"), data = s.remove("BlockStates");
                CompoundTag states = air();
                if (palette instanceof ListTag p) {
                    for (Tag entry : ChunkSidecarNbt.elements(p)) {
                        String name = entry instanceof CompoundTag b && b.children().get("Name") instanceof StringTag n
                                ? n.value() : "minecraft:air";
                        blocks.add(name);
                    }
                    if (data != null) states = optimized(p,data);
                }
                s.put("block_states",states);
                if (integer(c.children().get("Y"),Integer.MAX_VALUE) == 0) bedrock = states;
                out.add(new CompoundTag(s));
            }
            for (int i = 0; i < biomes.size(); i++) {
                int y = i + min;
                if (done.add(y)) out.add(new CompoundTag(Map.of("Y",new IntTag(y),
                        "block_states",air(),"biomes",biomes.get(i))));
            }
            l.put("Sections",ChunkSidecarNbt.mixedList(out));
        }
        if (overworld) predictStatus(l,blocks);
        l.remove("Biomes");
        if (!overworld || increased) {
            carvingMasks(l,overworld ? 24 : 16,0);
            return withLevel(root,l);
        }
        if (l.get("Heightmaps") instanceof CompoundTag heights) {
            var h = new LinkedHashMap<>(heights.children());
            for (String name : HEIGHTMAPS) if (h.containsKey(name)) {
                long[] words = longs(h.get(name)), raised = new long[words.length];
                for (int i = 0; i < words.length; i++) for (int bit = 0; bit + 9 <= 64; bit += 9) {
                    long old = (words[i] >>> bit) & 511;
                    raised[i] |= (old == 0 ? 0 : Math.min(511,old + 64)) << bit;
                }
                h.put(name,new LongArrayTag(raised));
            }
            l.put("Heightmaps",new CompoundTag(h));
        }
        for (String key : List.of("LiquidsToBeTicked","PostProcessing","ToBeTicked")) {
            List<Tag> old = l.get(key) instanceof ListTag list ? ChunkSidecarNbt.elements(list) : List.of();
            if (old.size() == 24) continue;
            var padded = new ArrayList<Tag>();
            for (int i = 0; i < 4; i++) padded.add(new ListTag(0,List.of()));
            padded.addAll(old);
            for (int i = 0; i < 4; i++) padded.add(new ListTag(0,List.of()));
            l.put(key,ChunkSidecarNbt.mixedList(padded));
        }
        carvingMasks(l,24,4);
        if (l.get("UpgradeData") instanceof CompoundTag upgrade) {
            var u = new LinkedHashMap<>(upgrade.children());
            if (u.get("Indices") instanceof CompoundTag indices) {
                var shifted = new LinkedHashMap<String,Tag>();
                indices.children().forEach((key,value) -> {
                    try { shifted.put(Integer.toString(Integer.parseInt(key) + 4),value); }
                    catch (NumberFormatException ignored) { }
                });
                u.put("Indices",new CompoundTag(shifted));
            } else u.remove("Indices");
            l.put("UpgradeData",new CompoundTag(u));
        }
        if (!"minecraft:noise".equals(generator) || !l.containsKey("Status")) return withLevel(root,l);
        String last = l.get("Status") instanceof StringTag s ? s.value() : "";
        if (last.equals("empty")) return withLevel(root,l);
        l.put("blending_data",new CompoundTag(Map.of("old_noise",new ByteTag((byte)(NOISE.contains(last) ? 1 : 0)))));
        if (bedrock == null) return withLevel(root,l);
        long[] missing = new long[4];
        boolean anyBedrock = last.equals("noise");
        int airCount = 0;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            String block = blockAt(bedrock,x,0,z);
            if ("minecraft:air".equals(block)) {
                int bit = z * 16 + x;
                missing[bit / 64] |= 1L << (bit % 64);
                airCount++;
            }
            if ("minecraft:bedrock".equals(block)) anyBedrock = true;
        }
        if (anyBedrock && airCount != 256) {
            int length = missing.length;
            while (length > 0 && missing[length - 1] == 0) length--;
            l.put("below_zero_retrogen",new CompoundTag(Map.of("target_status",
                    last.equals("full") ? new StringTag("heightmaps") : l.get("Status"),
                    "missing_bedrock",new LongArrayTag(java.util.Arrays.copyOf(missing,length)))));
            l.put("Status",new StringTag("empty"));
        }
        l.put("isLightOn",new ByteTag((byte)0));
        return withLevel(root,l);
    }

    private static CompoundTag withLevel(CompoundTag root,Map<String,Tag> level) {
        var out = new LinkedHashMap<>(root.children());
        out.put("Level",new CompoundTag(level));
        return new CompoundTag(out);
    }

    private static void predictStatus(Map<String,Tag> level,Set<String> blocks) {
        if (!level.containsKey("Status")) return;
        String status = level.get("Status") instanceof StringTag s ? s.value() : "empty";
        if (LATE.contains(status)) return;
        boolean nonAir = blocks.stream().anyMatch(b -> !b.equals("minecraft:air"));
        boolean feature = blocks.stream().anyMatch(b -> !b.equals("minecraft:air") && !BEFORE_FEATURES.contains(b));
        if (feature) level.put("Status",new StringTag("liquid_carvers"));
        else if (status.equals("noise") || nonAir) level.put("Status",new StringTag("noise"));
        else if (status.equals("biomes")) level.put("Status",new StringTag("structure_references"));
    }

    private static List<CompoundTag> biomeContainers(Map<String,Tag> level,boolean overworld) {
        List<Integer> ids = numericValues(level.get("Biomes"));
        var out = new ArrayList<CompoundTag>();
        if (ids.size() == 1536) {
            for (int y = 0; y < 24; y++) out.add(biomes(ids.subList(y * 64,y * 64 + 64)));
        } else if (ids.size() == 1024) {
            if (overworld) {
                var below = new ArrayList<Integer>();
                for (int i = 0; i < 64; i++) below.add(ids.get(i % 16));
                for (int i = 0; i < 4; i++) out.add(biomes(below));
            }
            for (int y = 0; y < 16; y++) out.add(biomes(ids.subList(y * 64,y * 64 + 64)));
            if (overworld) {
                var above = new ArrayList<Integer>();
                for (int i = 0; i < 64; i++) above.add(ids.get(i % 16 + 1008));
                for (int i = 0; i < 4; i++) out.add(biomes(above));
            }
        } else for (int i = 0; i < (overworld ? 24 : 16); i++)
            out.add(new CompoundTag(Map.of("palette",new ListTag(8,List.of(new StringTag("minecraft:plains"))))));
        return out;
    }

    private static CompoundTag biomes(List<Integer> ids) {
        var order = new LinkedHashMap<Integer,Integer>();
        for (int id : ids) order.computeIfAbsent(id & 255,k -> order.size());
        var names = new ArrayList<Tag>();
        for (int id : order.keySet()) names.add(new StringTag(BIOMES.getOrDefault(id,"minecraft:plains")));
        var fields = new LinkedHashMap<String,Tag>();
        fields.put("palette",ChunkSidecarNbt.mixedList(names));
        int bits = ceilLog2(order.size());
        if (bits > 0) {
            int perLong = 64 / bits;
            long[] packed = new long[(64 + perLong - 1) / perLong];
            for (int i = 0; i < ids.size(); i++)
                packed[i / perLong] |= (long)order.get(ids.get(i) & 255) << ((i % perLong) * bits);
            fields.put("data",new LongArrayTag(packed));
        }
        return new CompoundTag(fields);
    }

    private static CompoundTag air() {
        return new CompoundTag(Map.of("palette",new ListTag(10,List.of(
                new CompoundTag(Map.of("Name",new StringTag("minecraft:air")))))));
    }

    private static int ceilLog2(int n) { return n <= 1 ? 0 : 32 - Integer.numberOfLeadingZeros(n - 1); }

    private static CompoundTag optimized(ListTag palette,Tag data) {
        var entries = new ArrayList<>(ChunkSidecarNbt.elements(palette));
        if (entries.size() == 1) return new CompoundTag(Map.of("palette",palette));
        int estimated = (int)((long)longs(data).length * 64 / 4096);
        if (estimated > ceilLog2(entries.size())) {
            if (estimated > 16) throw new IllegalArgumentException("oversized legacy block palette");
            int minimum = (1 << (estimated - 1)) + 1;
            while (entries.size() < minimum)
                entries.add(new CompoundTag(Map.of("Name",new StringTag("minecraft:air"))));
        }
        return new CompoundTag(Map.of("palette",ChunkSidecarNbt.mixedList(entries),"data",data));
    }

    private static String blockAt(CompoundTag states,int x,int y,int z) {
        if (!(states.children().get("palette") instanceof ListTag palette)) return null;
        List<Tag> entries = ChunkSidecarNbt.elements(palette);
        if (entries.isEmpty()) return null;
        int index = 0;
        if (entries.size() > 1) {
            int bits = Math.max(4,ceilLog2(entries.size())), perLong = 64 / bits;
            if (perLong == 0) return null;
            long[] data = longs(states.children().get("data"));
            int pos = (y << 8) | (z << 4) | x;
            if (pos / perLong >= data.length) return null;
            index = (int)((data[pos / perLong] >>> ((pos % perLong) * bits)) & ((1L << bits) - 1));
        }
        if (index >= entries.size() || !(entries.get(index) instanceof CompoundTag state)
                || !(state.children().get("Name") instanceof StringTag n)) return null;
        return n.value();
    }

    private static void carvingMasks(Map<String,Tag> level,int sections,int below) {
        Tag raw = level.getOrDefault("CarvingMasks",new CompoundTag(Map.of()));
        if (!(raw instanceof CompoundTag masks)) return;
        var out = new LinkedHashMap<String,Tag>();
        masks.children().forEach((key,value) -> {
            long[] bytes = numericValues(value).stream().mapToLong(Integer::longValue).toArray();
            int length = bytes.length;
            while (length > 0 && (bytes[length - 1] & 255) == 0) length--;
            long[] words = new long[sections * 64];
            int offset = below * 64;
            if ((length + 7) / 8 > words.length - offset)
                throw new IllegalArgumentException("carving mask exceeds chunk height");
            for (int i = 0; i < length; i++) words[offset + i / 8] |= (bytes[i] & 255) << ((i % 8) * 8);
            out.put(key,new LongArrayTag(words));
        });
        level.put("CarvingMasks",new CompoundTag(out));
    }

    private static List<Integer> numericValues(Tag tag) {
        if (!(tag instanceof ListTag || tag instanceof ByteArrayTag || tag instanceof IntArrayTag || tag instanceof LongArrayTag))
            return List.of();
        var out = new ArrayList<Integer>();
        for (Tag item : ChunkSidecarNbt.elements(tag)) {
            Number n = ChunkSidecarNbt.number(item);
            if (n == null) return List.of();
            out.add(n.intValue());
        }
        return out;
    }

    private static long[] longs(Tag tag) {
        if (tag instanceof LongArrayTag a) return a.value();
        if (!(tag instanceof ListTag || tag instanceof ByteArrayTag || tag instanceof IntArrayTag)) return new long[0];
        var out = new ArrayList<Long>();
        for (Tag item : ChunkSidecarNbt.elements(tag)) {
            Number n = ChunkSidecarNbt.number(item);
            if (n == null) return new long[0];
            out.add(n.longValue());
        }
        long[] result = new long[out.size()];
        for (int i = 0; i < result.length; i++) result[i] = out.get(i);
        return result;
    }

    private static int integer(Tag tag,int fallback) {
        Number n = ChunkSidecarNbt.number(tag);
        return n == null ? fallback : n.intValue();
    }
}
