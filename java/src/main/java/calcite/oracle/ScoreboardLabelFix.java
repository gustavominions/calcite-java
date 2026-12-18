package calcite.oracle;

// Literal label rules from pinned Calcite datafix/text.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

final class ScoreboardLabelFix {
    private static final Set<String> FLAGS = Set.of("bold", "italic", "underlined", "strikethrough", "obfuscated");
    private static final Set<String> LITERAL_FIELDS = Set.of("text", "color", "font", "insertion", "extra", "separator",
            "bold", "italic", "underlined", "strikethrough", "obfuscated", "clickEvent", "hoverEvent", "click_event", "hover_event");
    private enum Phase { STRING_FLAGS, LEGACY_HOVER, EVENT_FIELDS }

    private ScoreboardLabelFix() {}

    static Tag upgrade(Tag tag, int from, boolean oldDisplayName) {
        if (oldDisplayName && tag instanceof StringTag raw) return new CompoundTag(Map.of("text", raw));
        if (from < 4290 && tag instanceof StringTag raw) tag = unwrap(raw);
        if (tag instanceof CompoundTag || tag instanceof ListTag) validate(tag);
        if (from < 4291) tag = step(step(tag, Phase.STRING_FLAGS), Phase.LEGACY_HOVER);
        if (from < 4292) tag = step(tag, Phase.EVENT_FIELDS);
        return tag;
    }

    private static Tag unwrap(StringTag raw) {
        Object json;
        try { json = JsonReader.parseDocument(raw.value()); }
        catch (IllegalArgumentException notStrict) {
            String text = raw.value().strip();
            if (Set.of("[", "]", "").contains(text)) return raw;
            if (text.matches("[a-zA-Z_][a-zA-Z0-9_.-]*")
                    && !Set.of("true", "false", "null").contains(text.toLowerCase(java.util.Locale.ROOT))) return new StringTag(text);
            throw outside();
        }
        if (json == null) return raw;
        if (!(json instanceof Map<?, ?> || json instanceof String || json instanceof java.util.List<?>)) throw outside();
        return nbt(json);
    }

    private static Tag nbt(Object json) {
        if (json instanceof String text) return new StringTag(text);
        if (json instanceof Boolean value) return new ByteTag((byte)(value ? 1 : 0));
        if (json instanceof Map<?, ?> members) {
            var fields = new LinkedHashMap<String, Tag>();
            members.forEach((key, value) -> fields.put((String)key, nbt(value)));
            return new CompoundTag(fields);
        }
        if (json instanceof java.util.List<?> items) {
            var values = new ArrayList<Tag>();
            for (Object value : items) values.add(nbt(value));
            int type = values.isEmpty() ? 0 : values.getFirst().type();
            if (values.stream().anyMatch(value -> value.type() != type)) throw outside();
            return new ListTag(type, values);
        }
        throw outside();
    }

    private static void validate(Tag tag) {
        if (tag instanceof ListTag texts) {
            for (Tag text : texts.elements()) validate(text);
        } else if (tag instanceof CompoundTag text) {
            var fields = text.children();
            if (!(fields.get("text") instanceof StringTag) || !LITERAL_FIELDS.containsAll(fields.keySet())) throw outside();
            for (String child : Set.of("extra", "separator")) if (fields.containsKey(child)) validate(fields.get(child));
            for (String hover : Set.of("hoverEvent", "hover_event")) if (fields.containsKey(hover)) {
                if (!(fields.get(hover) instanceof CompoundTag event)
                        || !new StringTag("show_text").equals(event.children().get("action"))) throw outside();
                for (String label : Set.of("contents", "value"))
                    if (event.children().containsKey(label)) validate(event.children().get(label));
            }
        } else if (!(tag instanceof StringTag)) throw outside();
    }

    private static Tag step(Tag tag, Phase phase) {
        if (tag instanceof ListTag list) return new ListTag(list.elementType(), list.elements().stream().map(t -> step(t, phase)).toList());
        if (!(tag instanceof CompoundTag text)) return tag;
        var fields = new LinkedHashMap<>(text.children());
        for (String nested : Set.of("extra", "separator")) fields.computeIfPresent(nested, (key, child) -> step(child, phase));
        if (fields.get("hoverEvent") instanceof CompoundTag hover) {
            var event = new LinkedHashMap<>(hover.children());
            if (phase == Phase.LEGACY_HOVER && event.containsKey("value")) move(event, "value", "contents");
            else event.computeIfPresent("contents", (key, label) -> step(label, phase));
            if (phase == Phase.EVENT_FIELDS) {
                move(event, "contents", "value");
                fields.remove("hoverEvent");
                fields.put("hover_event", new CompoundTag(event));
            } else fields.put("hoverEvent", new CompoundTag(event));
        }
        if (phase == Phase.STRING_FLAGS) for (String flag : FLAGS)
            if (fields.get(flag) instanceof StringTag literal)
                fields.put(flag, new ByteTag((byte)(Boolean.parseBoolean(literal.value()) ? 1 : 0)));
        if (phase == Phase.EVENT_FIELDS && fields.containsKey("clickEvent"))
            fields.put("click_event", click(fields.remove("clickEvent")));
        return new CompoundTag(fields);
    }

    private static Tag click(Tag tag) {
        if (!(tag instanceof CompoundTag data) || !(data.children().get("action") instanceof StringTag action)
                || !(data.children().get("value") instanceof StringTag value)) throw outside();
        var event = new LinkedHashMap<>(data.children());
        switch (action.value()) {
            case "run_command", "suggest_command" -> {
                if (value.value().chars().anyMatch(c -> c == 167 || c < 32 || c == 127)) throw outside();
                move(event, "value", "command");
            }
            case "open_url" -> {
                URI uri;
                try { uri = URI.create(value.value()); }
                catch (IllegalArgumentException invalid) { throw outside(); }
                if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                        || uri.getHost() == null) throw outside();
                move(event, "value", "url");
            }
            default -> throw outside();
        }
        return new CompoundTag(event);
    }

    private static void move(Map<String, Tag> map, String from, String to) {
        Tag value = map.remove(from);
        if (value != null) map.put(to, value);
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the historical literal scoreboard label slice");
    }
}
