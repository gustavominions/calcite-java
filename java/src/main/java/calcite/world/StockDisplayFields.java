package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.DisplayProfile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static calcite.world.StockItemData.display;

/** Document forms of decorative item fields. No profile service or skin resolution. */
final class StockDisplayFields {
    record Result(DisplayProfile value, String error) {}

    static Result read(Object raw, boolean nbt) {
        if (raw == null) return null;
        String printed = display(raw, nbt);
        String notString = nbt ? "Not a string" : "Not a string: " + printed;
        var fields = fields(raw);
        if (fields == null) {
            String name = text(raw);
            String error = name == null ? notString : nameError(name, 16, true);
            return error == null ? null : error((nbt ? "Not a map: " : "Not a JSON object: ") + printed, error);
        }
        if (!Set.of("name", "id", "properties").containsAll(fields.keySet()) || fields.values().stream().anyMatch(java.util.Objects::isNull)) return null;
        var problems = new LinkedHashMap<String,String>();
        String name = text(fields.get("name"));
        if (fields.containsKey("name")) {
            String error = name == null ? (nbt ? "Not a string" : "Not a string: " + display(fields.get("name"), false))
                    : nameError(name, 16, true);
            if (error != null) problems.put("name", error);
        }

        UUID id = null;
        boolean hasIdValue = false;
        if (fields.containsKey("id")) {
            var value = fields.get("id");
            if (value == null) return null;
            if (nbt && value instanceof Tag tag) {
                var parsed = ChunkSidecarNbt.fixedInts(tag, 4);
                hasIdValue = parsed.numbers() != null;
                if (parsed.error() != null) problems.put("id", parsed.error());
                else if (tag instanceof ByteArrayTag || tag instanceof LongArrayTag) {
                    if (tag instanceof LongArrayTag longs)
                        for (long part : longs.value()) if ((int)part != part) return null;
                    int[] words = parsed.numbers();
                    id = new UUID((long)words[0] << 32 | Integer.toUnsignedLong(words[1]),
                            (long)words[2] << 32 | Integer.toUnsignedLong(words[3]));
                } else id = StockItemData.uuid(value, true);
            } else if (value instanceof List<?> items) {
                for (Object element : items) {
                    if (StockItemData.intValue(element, false) == null) {
                        problems.put("id", "Some elements are not ints: " + display(value, false));
                        break;
                    }
                }
                hasIdValue = !problems.containsKey("id") && items.size() >= 4;
                if (items.size() != 4) problems.putIfAbsent("id", "Input is not a list of 4 ints");
                if (!problems.containsKey("id")) id = StockItemData.uuid(value, false);
            } else problems.put("id", StockItemText.notList(value, false));
            if (id == null && !problems.containsKey("id")) return null;
        }
        if (fields.containsKey("properties")) {
            var property = propertyProblem(fields.get("properties"), nbt);
            if (property == null) return null;
            problems.put("properties", property);
        }
        if (!problems.isEmpty()) {
            var reasons = new ArrayList<String>();
            for (String key : List.of("properties","id","name"))
                if (problems.containsKey(key)) reasons.add(problems.get(key));
            for (String key : List.of("properties","name","id")) {
                if (problems.containsKey(key)) reasons.add(problems.get(key));
                else if (!fields.containsKey(key) && !key.equals("properties"))
                    reasons.add("No key " + key + " in MapLike[" + printed + "]");
            }
            String detail = String.join("; ", reasons);
            // A partial stored record survives the outer Either; its error is not wrapped again.
            if (hasIdValue && name != null && !problems.containsKey("name")) return new Result(null, detail);
            return error(detail, notString);
        }
        return id == null ? null : new Result(new DisplayProfile(name, id, name != null), null);
    }

    private static String propertyProblem(Object raw, boolean nbt) {
        var map = fields(raw);
        if (map != null) {
            var missed = new LinkedHashMap<String,Object>();
            var errors = new ArrayList<String>();
            for (var e : map.entrySet()) {
                if (!(e.getKey() instanceof String key)) return null;
                var values = StockItemText.elements(e.getValue(), nbt);
                if (values == null) {
                    missed.put(key, e.getValue()); errors.add(StockItemText.notList(e.getValue(), nbt));
                } else for (var v : values) if (text(v) == null) return null;
            }
            if (!errors.isEmpty()) {
                if (map.size() > 16) return null;
                return String.join("; ", errors.reversed()) + " missed input: " + StockItemData.displayMap(missed, nbt);
            }
            return map.size() <= 16 ? null : either("Cannot have more than 16 properties, but was " + map.size(),
                    StockItemText.notList(raw, nbt));
        }
        var rows = StockItemText.elements(raw, nbt);
        if (rows == null) return null;
        var errors = new ArrayList<String>();
        for (var row : rows) {
            var fields = fields(row);
            if (fields == null || !fields.keySet().equals(Set.of("name","value"))) return null;
            String name = text(fields.get("name")), value = text(fields.get("value"));
            if (name == null || value == null) return null;
            String badName = nameError(name, 64, false), badValue = nameError(value, 32767, false);
            if (badName != null && badValue != null) return null;
            if (badName != null || badValue != null) errors.add(badName != null ? badName : badValue);
        }
        if (rows.size() > 16) return errors.isEmpty() ? "List is too long: " + rows.size() + ", expected range [0-16]" : null;
        return errors.isEmpty() ? null : String.join("; ",errors.reversed());
    }

    private static String nameError(String name, int limit, boolean playerName) {
        if (name == null) return null;
        if (name.length() > limit)
            return "String \"" + name + "\" is too long: " + name.length() + ", expected range [0-" + limit + "]";
        if (playerName && name.chars().anyMatch(c -> c < 33 || c > 126))
            return "Player name contained disallowed characters: '" + name + "'";
        return null;
    }
    private static Result error(String first, String second) { return new Result(null, either(first,second)); }
    private static String either(String first, String second) { return "Failed to parse either. First: " + first + "; Second: " + second; }
    private static Map<?,?> fields(Object value) { return value instanceof CompoundTag t ? t.children() : value instanceof Map<?,?> m ? m : null; }
    private static String text(Object value) { return value instanceof StringTag t ? t.value() : value instanceof String s ? s : null; }
    private StockDisplayFields() {}
}
