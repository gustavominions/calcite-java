package calcite.world;

// TrialSpawnerConfigFix and TrialSpawnerConfigInRegistryFix from Calcite datafix/trial.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Converts trial configurations using the pinned vanilla registry definitions. */
final class HistoricalTrialSpawner {
    private HistoricalTrialSpawner() {}
    private static final List<String> CONFIG_FIELDS = List.of("spawn_range","total_mobs","simultaneous_mobs",
            "total_mobs_added_per_player","simultaneous_mobs_added_per_player","ticks_between_spawn",
            "spawn_potentials","loot_tables_to_eject","items_to_drop_when_ominous");
    private record Config(String name,CompoundTag normal,CompoundTag ominous,CompoundTag merged,CompoundTag reduced) {}
    private static final class Holder { static final List<Config> CONFIGS = load(); }
    private static CompoundTag parse(String text) {
        var parsed = CommandSnbtPrefix.read(text,0).orElseThrow(() -> new IllegalStateException("invalid trial configuration"));
        if (!(parsed.value() instanceof CompoundTag c) || parsed.end() != text.length())
            throw new IllegalStateException("invalid trial configuration");
        return c;
    }
    private static List<Config> load() {
        var configs = new ArrayList<Config>();
        try (var stream = HistoricalTrialSpawner.class.getResourceAsStream("trial-configs.tsv")) {
            if (stream == null) throw new IOException("missing trial configuration table");
            try (var reader = new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("#")) continue;
                    String[] row = line.split("\\t",-1);
                    if (row.length != 3) throw new IOException("invalid trial configuration row");
                    CompoundTag normal = parse(row[1]), ominous = parse(row[2]);
                    var merged = merge(normal,ominous);
                    configs.add(new Config(row[0],normal,ominous,merged,withoutDefaults(merged)));
                }
            }
        } catch (IOException | RuntimeException failure) { throw new ExceptionInInitializerError(failure); }
        return List.copyOf(configs);
    }
    private static CompoundTag merge(CompoundTag a,CompoundTag b) {
        var result = new LinkedHashMap<>(a.children());
        b.children().forEach((key,value) -> {
            Tag old = result.get(key);
            result.put(key,old instanceof CompoundTag x && value instanceof CompoundTag y ? merge(x,y) : value);
        });
        return new CompoundTag(result);
    }
    private static CompoundTag withoutDefaults(CompoundTag c) {
        var m = new LinkedHashMap<>(c.children());
        Map<String,Float> defaults = Map.of("total_mobs",6f,"simultaneous_mobs",2f,
                "total_mobs_added_per_player",2f,"simultaneous_mobs_added_per_player",1f,
                "spawn_range",4f,"ticks_between_spawn",40f);
        defaults.forEach((key,value) -> {
            Number n = ChunkSidecarNbt.number(m.get(key));
            if (n != null && n.floatValue() == value) m.remove(key);
        });
        return new CompoundTag(m);
    }
    private static Tag forgetEntity(Tag raw,int depth) {
        if (depth > 64) throw new IllegalArgumentException("trial spawner entity tree exceeds depth budget");
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        for (String mark : Set.of("calcite:remainder","calcite:particle","calcite:untyped_particle",
                "calcite:untyped_custom_particle")) m.remove(mark);
        if (m.get("Passengers") instanceof ListTag passengers) {
            var out = new ArrayList<Tag>();
            for (Tag p : ChunkSidecarNbt.elements(passengers)) out.add(forgetEntity(p,depth + 1));
            m.put("Passengers",ChunkSidecarNbt.mixedList(out));
        }
        return new CompoundTag(m);
    }
    private static Tag forgetSpawn(Tag raw) {
        if (!(raw instanceof CompoundTag c) || !c.children().containsKey("entity")) return raw;
        var m = new LinkedHashMap<>(c.children());
        m.put("entity",forgetEntity(m.get("entity"),0));
        return new CompoundTag(m);
    }
    static CompoundTag upgrade(CompoundTag raw,int from,int to) {
        var m = new LinkedHashMap<>(raw.children());
        if (from < 3825 && to >= 3825) {
            if (m.get("spawn_potentials") instanceof ListTag list) {
                var out = new ArrayList<Tag>();
                for (Tag value : ChunkSidecarNbt.elements(list)) {
                    if (value instanceof CompoundTag c && c.children().containsKey("data")) {
                        var e = new LinkedHashMap<>(c.children()); e.put("data",forgetSpawn(e.get("data")));
                        out.add(new CompoundTag(e));
                    } else out.add(value);
                }
                m.put("spawn_potentials",ChunkSidecarNbt.mixedList(out));
            }
            var config = new LinkedHashMap<String,Tag>();
            for (String key : CONFIG_FIELDS) {
                Tag value = m.remove(key);
                if (value != null) config.put(key,value);
            }
            if (!config.isEmpty()) m.put("normal_config",new CompoundTag(config));
            if (m.containsKey("spawn_data")) m.put("spawn_data",forgetSpawn(m.get("spawn_data")));
        }
        if (from < 4061 && to >= 4061 && m.get("normal_config") instanceof CompoundTag normal
                && m.get("ominous_config") instanceof CompoundTag ominous) {
            for (Config config : Holder.CONFIGS) {
                if (normal.equals(config.normal()) && (ominous.equals(config.ominous())
                        || ominous.equals(config.merged()) || ominous.equals(config.reduced()))) {
                    m.put("normal_config",new StringTag("minecraft:" + config.name() + "/normal"));
                    m.put("ominous_config",new StringTag("minecraft:" + config.name() + "/ominous"));
                    break;
                }
            }
        }
        return new CompoundTag(m);
    }
}
