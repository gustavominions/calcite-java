package calcite.world;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.ItemLiteral;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Plain item text inputs in the detached items probe. */
final class StockItemText {
    private StockItemText() {}
    record Parsed(ItemLiteral text, String error) {}

    // null is an unsupported shape, not a result from the original codec
    static Parsed read(Object raw, boolean nbt) {
        String first = string(raw);
        if (first != null) return literal(first, List.of());
        var array = elements(raw, nbt);
        if (array != null) return sequence(raw, array, nbt);

        Map<?,?> fields = raw instanceof CompoundTag tag ? tag.children() : raw instanceof Map<?,?> map ? map : null;
        if (fields != null) {
            if (!fields.containsKey("text") || fields.size() > (fields.containsKey("extra") ? 2 : 1)) return null;
            Object text = fields.get("text");
            var plain = string(text);
            if (plain == null) return scalar(text) && fields.size() == 1
                    ? new Parsed(null, neither(raw, nbt, notList(raw, nbt), "No matching codec found")) : null;
            if (!fields.containsKey("extra")) return literal(plain, List.of());
            var extra = elements(fields.get("extra"), nbt);
            if (extra == null || extra.size() > ScalarItemStacks.ITEM_LITERAL_SIBLINGS) return null;
            if (extra.isEmpty()) return new Parsed(null, "List must have contents");
            var siblings = new ArrayList<String>(extra.size());
            for (var item : extra) {
                var entry = string(item);
                if (entry == null) return null;
                siblings.add(entry);
            }
            return literal(plain, siblings);
        }
        if (!scalar(raw)) return null;
        return new Parsed(null, neither(raw, nbt, notList(raw, nbt), notMap(raw, nbt)));
    }

    static List<?> elements(Object raw, boolean nbt) {
        if (nbt && raw instanceof ListTag tag) return ChunkSidecarNbt.elements(tag);
        return !nbt && raw instanceof List<?> list ? list : null;
    }

    static String notList(Object raw, boolean nbt) {
        return (nbt ? "Not a list: " : "Not a json array: ") + StockItemData.display(raw, nbt);
    }

    private static Parsed sequence(Object raw, List<?> elements, boolean nbt) {
        if (elements.size() > ScalarItemStacks.ITEM_LITERAL_SIBLINGS + 1) return null;
        if (elements.isEmpty()) return new Parsed(null, neither(raw, nbt, "List must have contents", notMap(raw, nbt)));
        var good = new ArrayList<String>();
        String errors = null;
        for (var element : elements) {
            // nested legacy lists aren't needed to represent flat plain text
            if (elements(element, nbt) != null) return null;
            var item = read(element, nbt);
            if (item == null || item.text() != null && !item.text().siblings().isEmpty()) return null;
            if (item.error() != null) errors = prepend(errors, item.error());
            else good.add(item.text().text());
        }
        if (good.isEmpty()) return new Parsed(null, neither(raw, nbt, errors + "; List must have contents", notMap(raw, nbt)));
        if (errors != null) return new Parsed(null, errors);
        return literal(good.getFirst(), good.subList(1, good.size()));
    }

    static String prepend(String earlier, String later) { return earlier == null ? later : later + "; " + earlier; }

    private static Parsed literal(String first, List<String> siblings) {
        if (!ScalarItemStacks.itemLiteralAllowed(first) || !siblings.stream().allMatch(ScalarItemStacks::itemLiteralAllowed))
            return null;
        return new Parsed(new ItemLiteral(first, siblings), null);
    }

    private static boolean scalar(Object raw) {
        return raw instanceof NumberToken || raw instanceof Boolean || raw instanceof ByteTag ||
                raw instanceof ShortTag || raw instanceof IntTag || raw instanceof LongTag ||
                raw instanceof FloatTag || raw instanceof DoubleTag;
    }

    private static String string(Object raw) {
        return raw instanceof String s ? s : raw instanceof StringTag s ? s.value() : null;
    }

    private static String notMap(Object raw, boolean nbt) {
        return (nbt ? "Not a map: " : "Not a JSON object: ") + StockItemData.display(raw, nbt);
    }

    private static String neither(Object raw, boolean nbt, String listError, String mapError) {
        String stringError = nbt ? "Not a string" : "Not a string: " + StockItemData.display(raw, false);
        return "Failed to parse either. First: Failed to parse either. First: " + stringError
                + "; Second: " + listError + "; Second: " + mapError;
    }
}
