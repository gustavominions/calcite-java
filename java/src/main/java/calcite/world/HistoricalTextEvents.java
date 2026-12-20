package calcite.world;

// TextComponentStringifiedFlagsFix, LegacyHoverEventFix and TextComponentHoverAndClickEventFix.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The typed text paths and event conversions of versions 4291 and 4292. */
final class HistoricalTextEvents {
    private static final Set<String> FLAGS = Set.of("bold","italic","underlined","strikethrough","obfuscated");
    private static final Set<String> HOVER = Set.of("show_text","show_item","show_entity");
    private static final ThreadLocal<Integer> ITEM_DEPTH = ThreadLocal.withInitial(() -> 0);
    private HistoricalTextEvents() { }

    private static String string(Tag value) { return value instanceof StringTag s ? s.value() : ""; }
    private static boolean typed(Tag t) {
        return t instanceof CompoundTag c && HOVER.contains(string(c.children().get("action")));
    }
    private static boolean whole(Tag t) {
        if (t instanceof StringTag || t instanceof CompoundTag) return true;
        return t instanceof ListTag list && ChunkSidecarNbt.elements(list).stream().allMatch(HistoricalTextEvents::whole);
    }
    private static Tag rename(Map<String,Tag> fields,String from,String to) {
        Tag value = fields.remove(from);
        if (value != null) fields.put(to,value);
        return value;
    }

    /** Visit only text fields recognized by the text schema. */
    static Tag stage(Tag raw,int stage) {
        if (raw instanceof ListTag list) {
            var out = new ArrayList<Tag>();
            for (Tag v : ChunkSidecarNbt.elements(list)) out.add(whole(v) ? stage(v,stage) : v);
            return ChunkSidecarNbt.mixedList(out);
        }
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        for (String key : List.of("extra","separator"))
            if (m.containsKey(key) && whole(m.get(key))
                    && (stage == 2 || !key.equals("extra") || m.get(key) instanceof ListTag))
                m.put(key,stage(m.get(key),stage));
        if (typed(m.get("hoverEvent")) && m.get("hoverEvent") instanceof CompoundTag h) {
            var hover = new LinkedHashMap<>(h.children());
            if (string(hover.get("action")).equals("show_text") && (stage != 2 || !hover.containsKey("value"))
                    && hover.containsKey("contents") && whole(hover.get("contents")))
                hover.put("contents",stage(hover.get("contents"),stage));
            m.put("hoverEvent",new CompoundTag(hover));
        }
        if (stage == 1) {
            for (String key : FLAGS) if (m.get(key) instanceof StringTag s)
                m.put(key,new ByteTag((byte)(s.value().equalsIgnoreCase("true") ? 1 : 0)));
        } else if (stage == 2) {
            // LegacyHoverEventFix also rewrites events whose action is unknown.
            if (m.get("hoverEvent") instanceof CompoundTag h) {
                var hover = new LinkedHashMap<>(h.children());
                if (hover.containsKey("value")) {
                    if (string(hover.get("action")).equals("show_text")) {
                        rename(hover,"value","contents");
                        m.put("hoverEvent",new CompoundTag(hover));
                    } else {
                        String description = "Legacy hoverEvent: " + stable(h);
                        m.put("hoverEvent",new CompoundTag(Map.of("action",new StringTag("show_text"),
                                "contents",new CompoundTag(Map.of("text",new StringTag(description))))));
                    }
                }
            }
        } else if (stage == 3 && (typed(m.get("hoverEvent")) || m.containsKey("clickEvent"))) {
            Tag hover = m.remove("hoverEvent");
            if (hover != null) m.put("hover_event",hoverEvent(hover));
            Tag click = m.remove("clickEvent");
            if (click != null) {
                Tag fixed = clickEvent(click);
                if (fixed != null) m.put("click_event",fixed);
            }
        }
        return new CompoundTag(m);
    }

    private static Tag hoverEvent(Tag raw) {
        if (!(raw instanceof CompoundTag h)) return raw;
        var m = new LinkedHashMap<>(h.children());
        String action = string(m.get("action"));
        if (action.equals("show_text")) rename(m,"contents","value");
        else if (action.equals("show_item") || action.equals("show_entity")) {
            Tag value = m.remove("contents");
            Map<String,Tag> contents = value instanceof CompoundTag c ? c.children() : Map.of();
            var fields = new LinkedHashMap<>(contents);
            if (action.equals("show_item") && value instanceof StringTag s) {
                fields.put("id",s); fields.put("count",new IntTag(1));
            }
            String named = action.equals("show_item") ? "id" : "type";
            if (fields.get(named) instanceof StringTag s) fields.put(named,new StringTag(qualified(s.value())));
            for (String key : action.equals("show_item") ? List.of("id","count","components") : List.of("id","type","name"))
                if (fields.containsKey(key)) m.put(key,fields.get(key));
            if (action.equals("show_entity")) {
                Tag uuid = m.remove("id"), type = m.remove("type");
                if (uuid != null) m.put("uuid",uuid);
                if (type != null) m.put("id",type);
            }
        }
        return new CompoundTag(m);
    }

    private static String qualified(String id) {
        return id.startsWith(":") ? "minecraft" + id : id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    private static Tag clickEvent(Tag raw) {
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        String action = string(m.get("action")), value = string(m.get("value"));
        switch (action) {
            case "open_url" -> {
                try {
                    String scheme = URI.create(value).getScheme();
                    if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) return null;
                } catch (IllegalArgumentException invalid) { return null; }
                rename(m,"value","url");
            }
            case "open_file" -> rename(m,"value","path");
            case "run_command", "suggest_command" -> {
                if (value.chars().anyMatch(ch -> ch == 167 || ch < 32 || ch == 127)) return null;
                rename(m,"value","command");
            }
            case "change_page" -> {
                Tag old = m.remove("value");
                Number n = ChunkSidecarNbt.number(old);
                int page;
                try { page = n != null ? n.intValue() : Integer.parseInt(string(old)); }
                catch (NumberFormatException invalid) { return null; }
                m.put("page",new IntTag(Math.max(1,page)));
            }
            default -> { }
        }
        return new CompoundTag(m);
    }

    private static String stable(Tag tag) {
        if (tag instanceof StringTag s) return quote(s.value());
        if (tag instanceof CompoundTag c) {
            var parts = new ArrayList<String>();
            c.children().keySet().stream().sorted(HistoricalLenientText::compareKeys)
                    .forEach(k -> parts.add(quote(k) + ":" + stable(c.children().get(k))));
            return "{" + String.join(",",parts) + "}";
        }
        if (tag instanceof ListTag || tag instanceof ByteArrayTag || tag instanceof IntArrayTag || tag instanceof LongArrayTag) {
            var parts = new ArrayList<String>();
            for (Tag v : ChunkSidecarNbt.elements(tag)) parts.add(stable(v));
            return "[" + String.join(",",parts) + "]";
        }
        Number n = ChunkSidecarNbt.number(tag);
        return n == null ? "null" : n.toString();
    }

    private static String quote(String value) {
        var out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\""); case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b"); case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n"); case '\r' -> out.append("\\r"); case '\t' -> out.append("\\t");
                default -> { if (ch < 32 || ch == '\u2028' || ch == '\u2029') out.append(String.format("\\u%04x",(int)ch)); else out.append(ch); }
            }
        }
        return out.append('"').toString();
    }

    /** Reach item stacks inside hover events after their enclosing text has been converted. */
    static Tag items(Tag raw,int from,int to,boolean modern) {
        if (to <= Math.max(4290,from)) return raw;
        if (raw instanceof ListTag list) {
            var out = new ArrayList<Tag>();
            for (Tag v : ChunkSidecarNbt.elements(list)) out.add(whole(v) ? items(v,from,to,modern) : v);
            return ChunkSidecarNbt.mixedList(out);
        }
        if (!(raw instanceof CompoundTag c)) return raw;
        var m = new LinkedHashMap<>(c.children());
        for (String key : List.of("extra","separator"))
            if (m.containsKey(key) && whole(m.get(key))) m.put(key,items(m.get(key),from,to,modern));
        String key = modern ? "hover_event" : "hoverEvent";
        if (typed(m.get(key)) && m.get(key) instanceof CompoundTag h) {
            var hover = new LinkedHashMap<>(h.children());
            String action = string(hover.get("action"));
            if (action.equals("show_text")) {
                String textKey = modern ? "value" : "contents";
                if (hover.containsKey(textKey) && whole(hover.get(textKey))) hover.put(textKey,items(hover.get(textKey),from,to,modern));
            } else if (action.equals("show_item")) {
                if (modern) hover = upgradeItem(hover,from,to);
                else if (hover.get("contents") instanceof CompoundTag stack)
                    hover.put("contents",new CompoundTag(upgradeItem(stack.children(),from,to)));
            }
            m.put(key,new CompoundTag(hover));
        }
        return new CompoundTag(m);
    }

    private static LinkedHashMap<String,Tag> upgradeItem(Map<String,Tag> fields,int from,int to) {
        int depth = ITEM_DEPTH.get();
        if (depth >= 64) throw new IllegalArgumentException("hover item tree exceeds depth budget");
        ITEM_DEPTH.set(depth + 1);
        try {
            return new LinkedHashMap<>(HistoricalComponentItems.selected(new CompoundTag(fields),Math.max(4290,from),to,depth + 1).children());
        } finally {
            if (depth == 0) ITEM_DEPTH.remove(); else ITEM_DEPTH.set(depth);
        }
    }
}
