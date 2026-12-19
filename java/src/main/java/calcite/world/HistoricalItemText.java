package calcite.world;

// Selected 4290–4292 text stages from pinned Calcite datafix/text.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Selected item text stages. Text with interaction events needs a separate migration. */
public final class HistoricalItemText {
    private static final Set<String> FLAGS = Set.of("bold","italic","underlined","strikethrough","obfuscated");
    private static final Set<String> EVENTS = Set.of("hoverEvent","clickEvent","hover_event","click_event");
    private HistoricalItemText() {}

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }

    // JSON null cannot be represented in NBT. The unflatten fix keeps the original string then.
    private static Tag json(Object value) {
        if (value == null) return null;
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte)(b ? 1 : 0));
        if (value instanceof List<?> list) {
            var out = new ArrayList<Tag>();
            for (Object v : list) { Tag t = json(v); if (t == null) return null; out.add(t); }
            return ChunkSidecarNbt.mixedList(out);
        }
        if (value instanceof Map<?,?> map) {
            var out = new LinkedHashMap<String,Tag>();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) throw new UnsupportedOperationException("non-string text key");
                Tag t = json(entry.getValue()); if (t == null) return null; out.put(key,t);
            }
            return new CompoundTag(out);
        }
        throw new UnsupportedOperationException("numeric JSON text requires numeric NBT conversion");
    }

    private static void rejectEvents(Tag tag) {
        if (tag instanceof CompoundTag c) {
            for (var entry : c.children().entrySet()) {
                if (EVENTS.contains(entry.getKey()))
                    throw new UnsupportedOperationException("text interaction event requires its own migration");
                rejectEvents(entry.getValue());
            }
        } else if (tag instanceof ListTag list)
            for (Tag item : ChunkSidecarNbt.elements(list)) rejectEvents(item);
    }

    private static Tag flags(Tag tag) {
        if (tag instanceof ListTag list) {
            var out = new ArrayList<Tag>();
            for (Tag item : ChunkSidecarNbt.elements(list)) out.add(flags(item));
            return ChunkSidecarNbt.mixedList(out);
        }
        if (!(tag instanceof CompoundTag c)) return tag;
        var out = new LinkedHashMap<>(c.children());
        for (String flag : FLAGS) if (out.get(flag) instanceof StringTag s)
            out.put(flag,new ByteTag((byte)(s.value().equalsIgnoreCase("true") ? 1 : 0)));
        for (String key : List.of("extra","separator")) if (out.containsKey(key)) out.put(key,flags(out.get(key)));
        return new CompoundTag(out);
    }

    /** Upgrade one text value, retaining the source where JSON cannot be read. */
    public static Tag text(Tag raw,int from,int to) {
        if (to < 4290 || to == from) return raw;
        Tag result = raw;
        if (crosses(from,to,4290) && raw instanceof StringTag s) {
            Object parsed;
            try { parsed = JsonReader.parseTree(s.value()); }
            catch (IllegalArgumentException invalid) { return raw; }
            Tag converted = json(parsed);
            if (converted == null) return raw;
            if (!(converted instanceof StringTag || converted instanceof CompoundTag || converted instanceof ListTag))
                throw new UnsupportedOperationException("text does not read as a text component");
            result = converted;
        }
        rejectEvents(result);
        return crosses(from,to,4291) ? flags(result) : result;
    }

    /** Apply text stages to the item components whose fields contain text. */
    public static Map<String,Tag> components(Map<String,Tag> components,int from,int to) {
        if (to < 4290 || to == from) return components;
        var out = new LinkedHashMap<>(components);
        for (String key : List.of("minecraft:custom_name","minecraft:item_name"))
            if (out.containsKey(key)) out.put(key,text(out.get(key),from,to));
        if (out.get("minecraft:lore") instanceof ListTag lore) {
            var lines = new ArrayList<Tag>();
            for (Tag line : ChunkSidecarNbt.elements(lore)) lines.add(text(line,from,to));
            out.put("minecraft:lore",ChunkSidecarNbt.mixedList(lines));
        }
        if (out.get("minecraft:written_book_content") instanceof CompoundTag book) {
            var b = new LinkedHashMap<>(book.children());
            if (b.get("pages") instanceof ListTag pages) {
                var lines = new ArrayList<Tag>();
                for (Tag page : ChunkSidecarNbt.elements(pages)) {
                    if (page instanceof CompoundTag p && (p.children().containsKey("raw") || p.children().containsKey("filtered"))) {
                        var fields = new LinkedHashMap<>(p.children());
                        for (String key : List.of("raw","filtered")) if (fields.containsKey(key)) fields.put(key,text(fields.get(key),from,to));
                        lines.add(new CompoundTag(fields));
                    } else lines.add(text(page,from,to));
                }
                b.put("pages",ChunkSidecarNbt.mixedList(lines));
            }
            out.put("minecraft:written_book_content",new CompoundTag(b));
        }
        return out;
    }
}
