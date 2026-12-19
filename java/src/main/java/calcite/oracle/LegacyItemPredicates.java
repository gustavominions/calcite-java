package calcite.oracle;

// CanDestroy/CanPlaceOn stages from pinned Calcite datafix/{fixes,flattening}.calx (MIT).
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
import java.util.NavigableMap;
import java.util.TreeMap;

/** Converts legacy item block lists to the 3818.5 predicate component format. */
final class LegacyItemPredicates {
    private static final NavigableMap<Integer,String> IDS = loadIds();
    private LegacyItemPredicates() {}

    static CompoundTag component(Tag raw,int version,boolean hidden) {
        List<Tag> input = raw instanceof ListTag list ? list.elements() : List.of();
        var names = new ArrayList<Tag>();
        boolean untyped = false;
        for (Tag value : input) {
            if (value instanceof StringTag text) names.add(new StringTag(namespaced(text.value())));
            else if (value instanceof IntTag && version <= 1451) names.add(value);
            else untyped = true;
        }
        var predicates = new ArrayList<Tag>();
        for (Tag value : names) {
            if (!untyped) {
                if (version <= 1451) {
                    if (value instanceof IntTag id) {
                        var entry = id.value() < 0 || id.value() >= 4096 ? null : IDS.floorEntry(id.value());
                        value = new StringTag(entry == null ? "minecraft:air" : entry.getValue());
                    } else if (value instanceof StringTag name) {
                        value = new StringTag(LegacyProgressTables.flatten("legacy_block",name.value()));
                    }
                }
                if (value instanceof StringTag name) {
                    String renamed = LegacyProgressTables.rename("block",name.value(),Math.max(14514,version * 10));
                    if (version < 2700) renamed = switch (renamed) {
                        case "minecraft:cave_vines_head" -> "minecraft:cave_vines";
                        case "minecraft:cave_vines_body" -> "minecraft:cave_vines_plant";
                        default -> renamed;
                    };
                    if (version < 2717 && renamed.equals("minecraft:azalea_leaves_flowers"))
                        renamed = "minecraft:flowering_azalea_leaves";
                    if (version < 3692 && renamed.equals("minecraft:grass")) renamed = "minecraft:short_grass";
                    value = new StringTag(renamed);
                }
            }
            predicates.add(value instanceof StringTag name ? predicate(name.value()) : value);
        }
        var fields = new LinkedHashMap<String,Tag>();
        fields.put("predicates",list(predicates));
        if (hidden) fields.put("show_in_tooltip",new ByteTag((byte)0));
        return new CompoundTag(fields);
    }

    private static CompoundTag predicate(String written) {
        int props = written.indexOf('['), nbt = written.indexOf('{');
        int end = written.length();
        if (props >= 0) end = props;
        if (nbt >= 0) end = Math.min(end,nbt);
        var out = new LinkedHashMap<String,Tag>();
        out.put("blocks",new StringTag(written.substring(0,end).trim()));
        int close = written.indexOf(']');
        if (props >= 0 && close >= 0) {
            var state = new LinkedHashMap<String,Tag>();
            if (close > props) for (String part : written.substring(props + 1,close).split(",",-1)) {
                int equals = part.indexOf('=');
                if (equals >= 0)
                    state.put(part.substring(0,equals).trim(),new StringTag(part.substring(equals + 1).trim()));
            }
            out.put("state",new CompoundTag(state));
        }
        close = written.indexOf('}');
        if (nbt >= 0 && close >= nbt) out.put("nbt",new StringTag(written.substring(nbt,close + 1)));
        return new CompoundTag(out);
    }

    private static String namespaced(String id) {
        if (id.equals("DUMMY")) return id;
        int colon = id.indexOf(':');
        return colon < 0 ? "minecraft:" + id : colon == 0 ? "minecraft" + id : id;
    }

    private static ListTag list(List<Tag> items) {
        if (items.isEmpty()) return new ListTag(0,List.of());
        int kind = items.getFirst().type();
        if (items.stream().allMatch(t -> t.type() == kind)) return new ListTag(kind,items);
        var wrapped = new ArrayList<Tag>();
        for (Tag t : items)
            wrapped.add(t instanceof CompoundTag c && !(c.children().size() == 1 && c.children().containsKey(""))
                    ? t : new CompoundTag(Map.of("",t)));
        return new ListTag(10,wrapped);
    }

    private static NavigableMap<Integer,String> loadIds() {
        var ids = new TreeMap<Integer,String>();
        try (var stream = LegacyItemPredicates.class.getResourceAsStream("/calcite/oracle/legacy-predicate-block-ids.tsv")) {
            if (stream == null) throw new IOException("missing legacy block name projection");
            try (var reader = new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    if (line.isBlank() || line.startsWith("#")) continue;
                    String[] row = line.split("\t",-1);
                    if (row.length != 2) throw new IOException("invalid legacy block name projection");
                    ids.put(Integer.parseInt(row[0]),row[1]);
                }
            }
        } catch (IOException bad) {
            throw new IllegalStateException("cannot read legacy block name projection",bad);
        }
        return ids;
    }
}
