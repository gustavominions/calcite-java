package calcite.world;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Query the same registry, parser and full state codec as other consumers of the port. */
public final class BlockStateOracle {
    private BlockStateOracle() {}

    public static Map<String, Object> run(Map<String, Object> input) {
        var registry = VanillaWorldRegistries.v26_4_1();
        String action = string(input.get("op"), "op");
        return switch (action) {
            case "by_id", "blocks" -> {
                int first = integer(input.get("from"), "from");
                int count = integer(input.get("count"), "count");
                if (count < 0 || count > 4096) throw new IllegalArgumentException("count must be from zero to 4096");
                yield action.equals("by_id") ? states(registry, first, count) : blocks(registry, first, count);
            }
            case "parse" -> {
                String text = string(input.get("input"), "input");
                if (!(input.get("nbt") instanceof Boolean readNbt)) throw new IllegalArgumentException("nbt must be a boolean");
                try {
                    var parsed = BlockStateSyntax.parse(registry, text, readNbt);
                    var described = describe(registry, parsed.state());
                    described.put("given", parsed.given());
                    described.put("nbt", parsed.blockEntitySnbt());
                    described.put("cursor", parsed.cursor());
                    yield described;
                } catch (SnbtText.SyntaxError error) {
                    yield Map.of("exception", "CommandSyntaxException", "error", error.getMessage());
                }
            }
            case "from_nbt" -> describe(registry, BlockStateSyntax.decodePalette(registry, string(input.get("snbt"), "snbt")));
            default -> throw new IllegalArgumentException("unknown op: " + action);
        };
    }

    private static Map<String, Object> states(VanillaWorldRegistries registry, int first, int count) {
        var text = new ArrayList<String>(count);
        var defaults = new ArrayList<Integer>();
        var mismatches = new ArrayList<Integer>();
        for (long i = first, end = (long)first + count; i < end; i++) {
            if (i < 0 || i >= registry.blockStates().size()) {
                text.add(null);
                continue;
            }
            int state = (int)i;
            String printed = registry.commandText(state);
            text.add(printed);
            if (registry.defaultState(state)) defaults.add(state);
            int parsed = BlockStateSyntax.parse(registry, printed, false).state();
            int reloaded = BlockStateSyntax.decodePalette(registry, BlockStateSyntax.encodeFull(registry, state));
            if (parsed != state || reloaded != state) mismatches.add(state);
        }
        return Map.of("states", text, "defaults", defaults, "round_trip_mismatches", mismatches);
    }

    private static Map<String, Object> blocks(VanillaWorldRegistries registry, int first, int count) {
        var out = new ArrayList<Map<String, Object>>(count);
        for (long i = first, end = (long)first + count; i < end; i++) {
            if (i < 0 || i >= registry.blockTypeCount()) {
                out.add(null);
                continue;
            }
            var block = registry.definitionAt((int)i);
            var properties = new ArrayList<Map<String, Object>>();
            int states = 1;
            for (var prop : block.props()) {
                properties.add(Map.of("name", prop.name(), "values", List.of(prop.options())));
                states *= prop.options().length;
            }
            out.add(Map.of("name", block.name(), "first_state", block.first(), "state_count", states,
                           "default_state", block.first() + block.defaultOffset(), "properties", properties));
        }
        return Map.of("blocks", out);
    }

    private static Map<String, Object> describe(VanillaWorldRegistries registry, int state) {
        var result = new LinkedHashMap<String, Object>();
        result.put("id", state);
        result.put("state", registry.commandText(state));
        result.put("written", BlockStateSyntax.encodeFull(registry, state));
        return result;
    }

    private static String string(Object value, String field) {
        if (!(value instanceof String text)) throw new IllegalArgumentException(field + " must be a string");
        return text;
    }

    private static int integer(Object value, String field) {
        if (!(value instanceof Long n) || n < Integer.MIN_VALUE || n > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(field + " must be an int");
        }
        return n.intValue();
    }
}
