package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.random.RandomGenerator;

/** Random growth of age-based plants outside the crop family. */
public final class VanillaAgeTick {
    public record Result(int state, boolean blockChangeEvent) {}
    private record Rule(int maxAge, int chance, boolean light, boolean hanging) {}
    private static final Map<String, Rule> RULES = Map.of(
            "minecraft:sweet_berry_bush", new Rule(3, 5, true, false),
            "minecraft:nether_wart", new Rule(3, 10, false, false),
            "minecraft:cocoa", new Rule(2, 5, false, false),
            "minecraft:mangrove_propagule", new Rule(4, 1, false, true));
    private static final Map<Integer, Rule> BY_TYPE = rulesByType();

    private static Map<Integer, Rule> rulesByType() {
        var registry = VanillaWorldRegistries.v26_4_1();
        var result = new HashMap<Integer, Rule>();
        RULES.forEach((name, rule) -> result.put(registry.blockTypeId(name), rule));
        return Map.copyOf(result);
    }

    private VanillaAgeTick() {}

    /** Brightness is raw brightness immediately above the plant. */
    public static Result tick(int state, IntSupplier brightness, RandomGenerator random) {
        var registry = VanillaWorldRegistries.v26_4_1();
        Rule rule = BY_TYPE.get(registry.blockType(state));
        if (rule == null) return new Result(state, false);
        String text = registry.commandText(state);
        int bracket = text.indexOf('[');
        if (bracket < 0) return new Result(state, false);
        String name = text.substring(0, bracket);
        var props = new HashMap<String, StringTag>();
        for (String part : text.substring(bracket + 1, text.length() - 1).split(",")) {
            int eq = part.indexOf('=');
            if (eq > 0) props.put(part.substring(0, eq), new StringTag(part.substring(eq + 1)));
        }
        StringTag ageTag = props.get("age");
        if (ageTag == null) return new Result(state, false);
        int age = Integer.parseInt(ageTag.value());
        if (name.equals("minecraft:cocoa") && random.nextInt(rule.chance) != 0) return new Result(state, false);
        if (age >= rule.maxAge || rule.hanging && !new StringTag("true").equals(props.get("hanging")))
            return new Result(state, false);
        if (!name.equals("minecraft:cocoa") && rule.chance > 1 && random.nextInt(rule.chance) != 0)
            return new Result(state, false);
        if (rule.light && brightness.getAsInt() < 9) return new Result(state, false);
        props.put("age", new StringTag(Integer.toString(age + 1)));
        int next = registry.blockStates().decode(new CompoundTag(Map.of(
                "id", new StringTag(name), "properties", new CompoundTag(new HashMap<>(props)))));
        return new Result(next, name.equals("minecraft:sweet_berry_bush"));
    }
}
