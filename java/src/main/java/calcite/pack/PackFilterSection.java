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
        if (rows.size() > 64) throw outside();
        var blocks = new ArrayList<PackResourceStacks.Block>(rows.size());
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> parts)) return unreadable(packId);
            try {
                blocks.add(new PackResourceStacks.Block(pattern(parts.get("namespace")), pattern(parts.get("path"))));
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

    private static Pattern pattern(Object value) {
        if (value == null) return null;
        String expression;
        if (value instanceof String s) expression = s;
        else if (value instanceof NumberToken number) expression = number.text();
        else throw new IllegalArgumentException("expected a string");

        // Captured names are bounded ASCII. Accept a leading optional literal directory too.
        if (expression.length() > 256) throw outside();
        boolean wildcard = false;
        int first = expression.startsWith("^") ? 1 : 0;
        if (expression.startsWith("(", first)) {
            int end = expression.indexOf(")?", first + 1);
            if (end < 0 || !expression.substring(first + 1, end).matches("[a-zA-Z0-9_-]+/")) throw outside();
            first = end + 2;
        } else first = 0;
        for (int i = first; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (c == '^' && i == 0 || c == '$' && i == expression.length() - 1) continue;
            if (c == '\\' && i + 1 < expression.length() && expression.charAt(i + 1) == '.') { i++; continue; }
            if (c == '.' && i + 1 < expression.length() && expression.charAt(i + 1) == '*') {
                if (wildcard) throw outside();
                wildcard = true;
                i++;
                continue;
            }
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' ||
                    "-_./:".indexOf(c) != -1) continue;
            throw outside();
        }
        return Pattern.compile(expression);
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the captured pack filter slice");
    }
}
