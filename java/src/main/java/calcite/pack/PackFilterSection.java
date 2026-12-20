package calcite.pack;

import calcite.data.JsonReader.NumberToken;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** The filter section read when a captured pack opens, not when its metadata is discovered. */
public final class PackFilterSection {
    private PackFilterSection() {}

    public record Result(List<PackResourceStacks.Block> blocks, List<PackOrder.Line> logs) {
        public Result { blocks = List.copyOf(blocks); logs = List.copyOf(logs); }
    }

    public static Result read(String packId, Map<?, ?> metadata) {
        if (!metadata.containsKey("filter")) return new Result(List.of(), List.of());
        if (!(metadata.get("filter") instanceof Map<?, ?> section) || !(section.get("block") instanceof List<?> rows))
            return unreadable(packId);
        var blocks = new ArrayList<PackResourceStacks.Block>(rows.size());
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> parts)) return unreadable(packId);
            try {
                blocks.add(new PackResourceStacks.Block(pattern(parts, "namespace"), pattern(parts, "path")));
            } catch (IllegalArgumentException invalid) {
                return unreadable(packId);
            }
        }
        return new Result(blocks, List.of());
    }

    private static Result unreadable(String packId) {
        return new Result(List.of(), List.of(new PackOrder.Line(PackOrder.Level.ERROR,
                "Failed to get filter section from pack " + packId)));
    }

    private static Pattern pattern(Map<?, ?> parts, String key) {
        if (!parts.containsKey(key)) return null;
        Object value = parts.get(key);
        String expression;
        if (value instanceof String s) expression = s;
        else if (value instanceof NumberToken number) expression = number.text();
        else throw new IllegalArgumentException("expected a string");
        return Pattern.compile(expression);
    }
}
