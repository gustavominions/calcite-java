package calcite.world;

// Literal label rules from pinned Calcite datafix/text.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

public final class HistoricalTextLabels {
    private static final Set<String> FLAGS = Set.of("bold", "italic", "underlined", "strikethrough", "obfuscated");
    private static final Set<String> CONTENT_FIELDS = Set.of("text", "translate", "keybind", "selector", "score", "nbt");
    private enum Phase { STRING_FLAGS, LEGACY_HOVER, EVENT_FIELDS }

    private HistoricalTextLabels() {}

    public static Tag upgrade(Tag tag, int from, boolean oldDisplayName) {
        return upgrade(tag, from, Integer.MAX_VALUE, oldDisplayName);
    }

    public static Tag upgrade(Tag tag, int from, int to, boolean oldDisplayName) {
        if (oldDisplayName && tag instanceof StringTag raw) return new CompoundTag(Map.of("text", raw));
        if (from < 4290 && to >= 4290 && tag instanceof StringTag raw) tag = unwrap(raw);
        if (tag instanceof CompoundTag || tag instanceof ListTag) validate(tag);
        if (from < 4291 && to >= 4291) tag = step(step(tag, Phase.STRING_FLAGS), Phase.LEGACY_HOVER);
        if (from < 4292 && to >= 4292) tag = step(tag, Phase.EVENT_FIELDS);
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
        Tag converted = nbt(json);
        // A null anywhere prevents JsonOps from converting the component to NBT.
        if (converted == null) return raw;
        Tag text = readText(converted);
        if (text == null) throw outside();
        return text;
    }

    private static Tag nbt(Object json) {
        if (json == null) return null;
        if (json instanceof String text) return new StringTag(text);
        if (json instanceof Boolean value) return new ByteTag((byte)(value ? 1 : 0));
        if (json instanceof JsonReader.NumberToken token) {
            String text = token.text();
            if (text.length() > 10000) throw outside();
            BigDecimal decimal;
            try { decimal = new BigDecimal(text); }
            catch (NumberFormatException invalid) { throw outside(); }
            try {
                long value = decimal.longValueExact();
                if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) return new ByteTag((byte)value);
                if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) return new ShortTag((short)value);
                if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) return new IntTag((int)value);
                return new LongTag(value);
            } catch (ArithmeticException fractionalOrLarge) {
                double value = decimal.doubleValue();
                float single = (float)value;
                return (double)single == value ? new FloatTag(single) : new DoubleTag(value);
            }
        }
        if (json instanceof Map<?, ?> members) {
            var fields = new LinkedHashMap<String, Tag>();
            for (var member : members.entrySet()) {
                Tag value = nbt(member.getValue());
                if (value == null) return null;
                fields.put((String)member.getKey(), value);
            }
            return new CompoundTag(fields);
        }
        if (json instanceof java.util.List<?> items) {
            var values = new ArrayList<Tag>();
            for (Object item : items) {
                Tag value = nbt(item);
                if (value == null) return null;
                values.add(value);
            }
            return mixed(values);
        }
        throw outside();
    }

    private static Tag readText(Tag tag) {
        if (tag instanceof StringTag || tag instanceof CompoundTag) return tag;
        if (!(tag instanceof ListTag list)) return null;
        var values = new ArrayList<Tag>();
        for (Tag element : list.elements()) {
            Tag value = element instanceof CompoundTag wrapper && wrapper.children().size() == 1
                    && wrapper.children().containsKey("") ? wrapper.children().get("") : element;
            Tag text = readText(value);
            if (text != null) values.add(text);
        }
        return mixed(values);
    }

    private static ListTag mixed(java.util.List<Tag> values) {
        int type = values.isEmpty() ? 0 : values.getFirst().type();
        if (values.stream().allMatch(value -> value.type() == type)) return new ListTag(type, values);
        var wrapped = new ArrayList<Tag>();
        for (Tag value : values) {
            wrapped.add(value instanceof CompoundTag compound && !(compound.children().size() == 1
                    && compound.children().containsKey("")) ? value : new CompoundTag(Map.of("", value)));
        }
        return new ListTag(10, wrapped);
    }

    private static void validate(Tag tag) {
        if (tag instanceof ListTag texts) {
            for (Tag text : texts.elements()) validate(unpack(text));
        } else if (tag instanceof CompoundTag text) {
            var fields = text.children();
            if (CONTENT_FIELDS.stream().noneMatch(fields::containsKey)) throw outside();
            for (String child : Set.of("extra", "separator")) if (fields.containsKey(child)) validate(fields.get(child));
            for (String hover : Set.of("hoverEvent", "hover_event")) if (fields.containsKey(hover)) {
                if (!(fields.get(hover) instanceof CompoundTag event)
                        || !(event.children().get("action") instanceof StringTag action)) throw outside();
                if (action.value().equals("show_text")) {
                    for (String label : Set.of("contents", "value"))
                        if (event.children().containsKey(label)) validate(event.children().get(label));
                } else if (action.value().equals("show_entity")) {
                    // Entity names in hover events are not visited by the text fixes.
                    if (event.children().containsKey("value")) throw outside();
                } else throw outside();
            }
        } else if (!(tag instanceof StringTag)) throw outside();
    }

    private static Tag step(Tag tag, Phase phase) {
        if (tag instanceof ListTag list)
            return mixed(list.elements().stream().map(t -> step(unpack(t), phase)).toList());
        if (!(tag instanceof CompoundTag text)) return tag;
        var fields = new LinkedHashMap<>(text.children());
        for (String nested : Set.of("extra", "separator")) fields.computeIfPresent(nested, (key, child) -> step(child, phase));
        if (fields.get("hoverEvent") instanceof CompoundTag hover) {
            var event = new LinkedHashMap<>(hover.children());
            boolean showText = new StringTag("show_text").equals(event.get("action"));
            if (phase == Phase.LEGACY_HOVER && event.containsKey("value") && showText) move(event, "value", "contents");
            else if (showText) event.computeIfPresent("contents", (key, label) -> step(label, phase));
            if (phase == Phase.EVENT_FIELDS) {
                if (showText) move(event, "contents", "value");
                else if (new StringTag("show_entity").equals(event.get("action"))) {
                    Tag contents = event.remove("contents");
                    if (contents instanceof CompoundTag entity) {
                        for (String key : Set.of("id", "type", "name"))
                            if (entity.children().containsKey(key)) event.put(key, entity.children().get(key));
                    }
                    move(event, "id", "uuid");
                    if (event.get("type") instanceof StringTag type) {
                        String name = type.value();
                        if (!name.equals("DUMMY") && name.indexOf(':') <= 0)
                            event.put("type", new StringTag("minecraft" + (name.startsWith(":") ? "" : ":") + name));
                    }
                    move(event, "type", "id");
                }
                fields.remove("hoverEvent");
                fields.put("hover_event", new CompoundTag(event));
            } else fields.put("hoverEvent", new CompoundTag(event));
        }
        if (phase == Phase.STRING_FLAGS) for (String flag : FLAGS)
            if (fields.get(flag) instanceof StringTag literal)
                fields.put(flag, new ByteTag((byte)(Boolean.parseBoolean(literal.value()) ? 1 : 0)));
        if (phase == Phase.EVENT_FIELDS && fields.containsKey("clickEvent")) {
            Tag click = click(fields.remove("clickEvent"));
            if (click != null) fields.put("click_event", click);
        }
        return new CompoundTag(fields);
    }

    private static Tag click(Tag tag) {
        if (!(tag instanceof CompoundTag data) || !(data.children().get("action") instanceof StringTag action)) return tag;
        var event = new LinkedHashMap<>(data.children());
        Tag raw = event.get("value");
        String value = raw instanceof StringTag text ? text.value() : "";
        switch (action.value()) {
            case "run_command", "suggest_command" -> {
                if (value.chars().anyMatch(c -> c == 167 || c < 32 || c == 127)) return null;
                move(event, "value", "command");
            }
            case "open_url" -> {
                URI uri;
                try { uri = URI.create(value); }
                catch (IllegalArgumentException invalid) { return null; }
                if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) return null;
                move(event, "value", "url");
            }
            case "open_file" -> move(event, "value", "path");
            case "change_page" -> {
                Integer page = null;
                if (raw instanceof StringTag text) {
                    try { page = Integer.valueOf(text.value()); }
                    catch (NumberFormatException invalid) { return null; }
                } else if (raw instanceof calcite.wire.NbtCodec.IntTag n) page = n.value();
                else if (raw instanceof calcite.wire.NbtCodec.ByteTag n) page = (int)n.value();
                else if (raw instanceof calcite.wire.NbtCodec.ShortTag n) page = (int)n.value();
                else if (raw instanceof calcite.wire.NbtCodec.LongTag n) page = (int)n.value();
                else if (raw instanceof calcite.wire.NbtCodec.FloatTag n) page = (int)n.value();
                else if (raw instanceof calcite.wire.NbtCodec.DoubleTag n) page = (int)n.value();
                if (page == null) return null;
                event.remove("value");
                event.put("page", new calcite.wire.NbtCodec.IntTag(Math.max(1, page)));
            }
            default -> { }
        }
        return new CompoundTag(event);
    }

    private static void move(Map<String, Tag> map, String from, String to) {
        Tag value = map.remove(from);
        if (value != null) map.put(to, value);
    }

    private static Tag unpack(Tag tag) {
        return tag instanceof CompoundTag wrapper && wrapper.children().size() == 1 && wrapper.children().containsKey("")
                ? wrapper.children().get("") : tag;
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the historical literal text label slice");
    }
}
