package calcite.world;

// Selected block predicate componentization from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Conversion of the legacy block predicate strings at the item component boundary. */
final class HistoricalItemPredicates {
    private HistoricalItemPredicates() {}

    private static Tag predicate(String written) {
        int props = written.indexOf('['), nbt = written.indexOf('{');
        int end = written.length();
        if (props >= 0) end = props;
        if (nbt >= 0) end = Math.min(end,nbt);
        var out = new LinkedHashMap<String,Tag>();
        out.put("blocks",new StringTag(written.substring(0,end).trim()));
        int close = written.indexOf(']');
        if (props >= 0 && close >= 0) {
            var state = new LinkedHashMap<String,Tag>();
            if (close > props) for (String part : written.substring(props + 1,close).split(",")) {
                int eq = part.indexOf('=');
                if (eq >= 0) state.put(part.substring(0,eq).trim(),new StringTag(part.substring(eq + 1).trim()));
            }
            out.put("state",new CompoundTag(state));
        }
        close = written.indexOf('}');
        if (nbt >= 0 && close >= nbt) out.put("nbt",new StringTag(written.substring(nbt,close + 1)));
        return new CompoundTag(out);
    }

    static void componentize(Map<String,Tag> tag,Map<String,Tag> components,String key,String component,boolean hidden) {
        Tag old = tag.remove(key);
        if (old == null) return;
        var predicates = new ArrayList<Tag>();
        if (old instanceof ListTag list) for (Tag value : ChunkSidecarNbt.elements(list))
            predicates.add(value instanceof StringTag s ? predicate(s.value()) : value);
        var out = new LinkedHashMap<String,Tag>();
        out.put("predicates",ChunkSidecarNbt.mixedList(predicates));
        if (hidden) out.put("show_in_tooltip",new ByteTag((byte)0));
        components.put(component,new CompoundTag(out));
    }
}
