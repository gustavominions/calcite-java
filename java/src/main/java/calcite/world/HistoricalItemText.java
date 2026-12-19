package calcite.world;

// Selected 4290–4292 text stages from pinned Calcite datafix/text.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Selected item text stages, including typed interaction events. */
public final class HistoricalItemText {
    private HistoricalItemText() {}

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }

    // JSON null cannot be represented in NBT. The unflatten fix keeps the original string then.
    private static Tag json(Object value) {
        if (value == null) return null;
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte)(b ? 1 : 0));
        if (value instanceof JsonReader.NumberToken n) {
            BigDecimal number = new BigDecimal(n.text());
            try { return new ByteTag(number.byteValueExact()); } catch (ArithmeticException ignored) { }
            try { return new ShortTag(number.shortValueExact()); } catch (ArithmeticException ignored) { }
            try { return new IntTag(number.intValueExact()); } catch (ArithmeticException ignored) { }
            try { return new LongTag(number.longValueExact()); } catch (ArithmeticException ignored) { }
            double d = number.doubleValue();
            if (!Double.isFinite(d)) throw new UnsupportedOperationException("text number exceeds NBT range");
            float f = (float)d;
            return (double)f == d ? new FloatTag(f) : new DoubleTag(d);
        }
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
        throw new UnsupportedOperationException("unknown JSON text value");
    }

    private static final Set<String> INTERACTION_KEYS = Set.of("clickEvent","hoverEvent","click_event","hover_event");

    /** Only admit detached legacy text with no interaction fields, including lenient JSON spellings. */
    public static boolean passiveFlattened(String raw) {
        return passiveJson(raw,true) && passiveJson(raw,false);
    }

    private static boolean passiveJson(String raw,boolean exact) {
        try { return passiveJson(parsed(raw,exact)); }
        catch (IllegalArgumentException invalid) {
            // An unreadable line stays opaque. Do not admit something that could be an old event.
            return INTERACTION_KEYS.stream().noneMatch(raw::contains);
        }
    }

    private static boolean passiveJson(Object node) {
        if (node instanceof List<?> list) return list.stream().allMatch(HistoricalItemText::passiveJson);
        if (!(node instanceof Map<?,?> map)) return true;
        return map.keySet().stream().noneMatch(INTERACTION_KEYS::contains)
                && map.values().stream().allMatch(HistoricalItemText::passiveJson);
    }

    /** 4290 rejects flattened numeric and boolean text without evaluating text events. */
    public static boolean rejectedPrimitive(Tag raw,int from,int to) {
        return rejectedPrimitive(raw,from,to,false);
    }

    static boolean rejectedPrimitive(Tag raw,int from,int to,boolean exact) {
        if (!crosses(from,to,4290) || !(raw instanceof StringTag text)) return false;
        try {
            Object parsed = parsed(text.value(),exact);
            return parsed instanceof JsonReader.NumberToken || parsed instanceof Boolean;
        } catch (IllegalArgumentException invalidJson) {
            return false;
        }
    }

    /** Upgrade one text value, retaining the source where JSON cannot be read. */
    public static Tag text(Tag raw,int from,int to) {
        return text(raw,from,to,false);
    }

    private static Object parsed(String raw,boolean exact) {
        return exact ? HistoricalLenientText.parseExact(raw) : HistoricalLenientText.parse(raw);
    }

    static Tag text(Tag raw,int from,int to,boolean exact) {
        if (to < 4290 || to == from) return raw;
        Tag result = raw;
        if (crosses(from,to,4290) && raw instanceof StringTag s) {
            Object parsed;
            try { parsed = parsed(s.value(),exact); }
            catch (IllegalArgumentException invalid) { return raw; }
            Tag converted = json(parsed);
            if (converted == null) return raw;
            converted = readText(converted);
            if (converted == null)
                throw new UnsupportedOperationException("text does not read as a text component");
            result = converted;
        }
        if (crosses(from,to,4291)) {
            result = HistoricalTextEvents.stage(result,1);
            result = HistoricalTextEvents.stage(result,2);
        }
        if (crosses(from,to,4292)) result = HistoricalTextEvents.stage(result,3);
        return HistoricalTextEvents.items(result,from,to);
    }

    private static Tag readText(Tag raw) {
        if (raw instanceof StringTag || raw instanceof CompoundTag) return raw;
        if (!(raw instanceof ListTag list)) return null;
        var out = new ArrayList<Tag>();
        for (Tag value : ChunkSidecarNbt.elements(list)) {
            Tag text = readText(value);
            if (text != null) out.add(text);
        }
        return ChunkSidecarNbt.mixedList(out);
    }

    static void entityFields(Map<String,Tag> fields,String kind,int from,int to) {
        for (String key : switch (kind) {
            case "minecraft:text_display" -> List.of("CustomName","text");
            case "minecraft:command_block_minecart" -> List.of("CustomName","LastOutput");
            default -> List.of("CustomName");
        }) if (fields.containsKey(key)) fields.put(key,text(fields.get(key),from,to));
    }

    static void blockFields(Map<String,Tag> fields,String kind,int from,int to) {
        List<String> keys = HistoricalTypedTrees.nameableBlock(kind) ? List.of("CustomName") : switch (kind) {
            case "minecraft:skull" -> List.of("custom_name");
            case "minecraft:command_block" -> List.of("CustomName","LastOutput");
            default -> List.of();
        };
        for (String key : keys) if (fields.containsKey(key)) fields.put(key,text(fields.get(key),from,to));
        if (kind.equals("minecraft:test_instance_block")) {
            if (fields.get("data") instanceof CompoundTag data) {
                var d = new LinkedHashMap<>(data.children());
                if (d.containsKey("error_message")) d.put("error_message",text(d.get("error_message"),from,to));
                fields.put("data",new CompoundTag(d));
            }
            if (fields.get("errors") instanceof ListTag errors) {
                var out = new ArrayList<Tag>();
                for (Tag e : ChunkSidecarNbt.elements(errors)) {
                    if (e instanceof CompoundTag error && error.children().containsKey("text")) {
                        var d = new LinkedHashMap<>(error.children());
                        d.put("text",text(d.get("text"),from,to));
                        out.add(new CompoundTag(d));
                    } else out.add(e);
                }
                fields.put("errors",ChunkSidecarNbt.mixedList(out));
            }
        }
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
