package calcite.world;

// BlockEntitySignDoubleSidedEditableTextFix and DropInvalidSignDataFix, from Calcite fixes.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Historical sign block-entity fields, including filtered text and text components. */
final class HistoricalSignFix {
    private static final String[] LEGACY = {"Text1","Text2","Text3","Text4",
            "FilteredText1","FilteredText2","FilteredText3","FilteredText4","Color","GlowingText"};
    private static final StringTag EMPTY = new StringTag("{\"text\":\"\"}");

    private HistoricalSignFix() { }

    static final class UnreadableSign extends UnsupportedOperationException {
        UnreadableSign() { super("sign line does not read as a text component"); }
    }

    private static boolean crosses(int from,int to,int version) { return from < version && to >= version; }

    static CompoundTag upgrade(CompoundTag input,String id,int from,int to) {
        boolean sign = "minecraft:sign".equals(id), hanging = "minecraft:hanging_sign".equals(id);
        if (!sign && !hanging) return input;
        var fields = new LinkedHashMap<>(input.children());
        if (sign && crosses(from,to,3097))
            for (int i = 1; i <= 4; i++) fields.remove("FilteredText" + i);
        if (crosses(from,to,3439)) doubleSided(fields);
        if (crosses(from,to,3564)) {
            if (truthy(fields.get("_filtered_correct"))) fields.remove("_filtered_correct");
            else {
                for (String side : List.of("front_text","back_text")) {
                    if (fields.get(side) instanceof CompoundTag c) {
                        var text = new LinkedHashMap<>(c.children());
                        fixFiltered(text);
                        fields.put(side,new CompoundTag(text));
                    }
                }
                for (String field : LEGACY) fields.remove(field);
            }
        }
        if (to >= 4290 && from != to) {
            for (String side : List.of("front_text","back_text")) {
                if (!(fields.get(side) instanceof CompoundTag c)) continue;
                var text = new LinkedHashMap<>(c.children());
                for (String key : List.of("messages","filtered_messages")) {
                    if (!(text.get(key) instanceof ListTag lines)) continue;
                    var values = ChunkSidecarNbt.elements(lines);
                    // 4290 only reads a whole list of strings. Leave mixed lists to later text-field fixes.
                    int start = crosses(from,to,4290) && values.stream().anyMatch(v -> !(v instanceof StringTag))
                            ? 4290 : from;
                    var converted = new ArrayList<Tag>();
                    for (Tag line : values) {
                        boolean exact = crosses(start,to,4290) && line instanceof StringTag textLine
                                && HistoricalItemText.passiveFlattened(textLine.value());
                        if (HistoricalItemText.rejectedPrimitive(line,start,to,exact)) throw new UnreadableSign();
                        converted.add(HistoricalItemText.text(line,start,to,exact));
                    }
                    text.put(key,ChunkSidecarNbt.mixedList(converted));
                }
                fields.put(side,new CompoundTag(text));
            }
        }
        return new CompoundTag(fields);
    }

    private static boolean truthy(Tag value) {
        if (value instanceof ByteTag n) return n.value() != 0;
        if (value instanceof ShortTag n) return n.value() != 0;
        if (value instanceof IntTag n) return n.value() != 0;
        if (value instanceof LongTag n) return n.value() != 0;
        return false;
    }

    private static void doubleSided(Map<String,Tag> fields) {
        var lines = new ArrayList<Tag>();
        var filtered = new ArrayList<Tag>();
        boolean anyFiltered = false;
        for (int i = 1; i <= 4; i++) {
            Tag line = fields.getOrDefault("Text" + i,EMPTY);
            lines.add(line);
            if (fields.containsKey("FilteredText" + i)) anyFiltered = true;
            filtered.add(fields.getOrDefault("FilteredText" + i,line));
        }
        var front = new LinkedHashMap<String,Tag>();
        front.put("messages",ChunkSidecarNbt.mixedList(lines));
        front.put("color",fields.getOrDefault("Color",new StringTag("black")));
        front.put("has_glowing_text",fields.getOrDefault("GlowingText",new ByteTag((byte)0)));
        if (anyFiltered) front.put("filtered_messages",ChunkSidecarNbt.mixedList(filtered));
        var back = new LinkedHashMap<String,Tag>();
        back.put("messages",ChunkSidecarNbt.mixedList(List.of(EMPTY,EMPTY,EMPTY,EMPTY)));
        back.put("color",new StringTag("black"));
        back.put("has_glowing_text",new ByteTag((byte)0));
        fields.put("front_text",new CompoundTag(front));
        fields.put("back_text",new CompoundTag(back));
        fields.put("is_waxed",new ByteTag((byte)0));
        fields.put("_filtered_correct",new ByteTag((byte)1));
        for (String field : LEGACY) fields.remove(field);
    }

    private static void fixFiltered(Map<String,Tag> side) {
        if (!(side.get("filtered_messages") instanceof ListTag filtered)) return;
        List<Tag> lines = side.get("messages") instanceof ListTag messages ? ChunkSidecarNbt.elements(messages) : List.of();
        var fixed = new ArrayList<Tag>();
        for (Tag line : ChunkSidecarNbt.elements(filtered)) {
            int index = fixed.size();
            fixed.add(EMPTY.equals(line) ? (index < lines.size() ? lines.get(index) : EMPTY) : line);
        }
        if (fixed.equals(lines)) side.remove("filtered_messages");
        else side.put("filtered_messages",ChunkSidecarNbt.mixedList(fixed));
    }
}
