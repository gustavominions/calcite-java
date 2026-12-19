package calcite.game;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.FoodValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pinned stock consumable defaults. Component patches outside the scalar codec remain unsupported. */
public final class StockConsumables {
    private StockConsumables() {}
    private record Default(Map<?,?> fields, PlayerItemUse.Consumable use) {}
    private static final class Defaults {
        static final Map<Integer,Default> ALL = load();
    }

    public static PlayerItemUse.Consumable use(Stack stack) {
        var d = Defaults.ALL.get(stack.item());
        if (d == null) return null;
        var food = ScalarItemStacks.builtin().effective(stack, Component.FOOD);
        var c = d.use();
        return new PlayerItemUse.Consumable(c.seconds(), c.drinks(), c.particles(), c.sound(),
                food instanceof FoodValue f ? f : null, c.effects(), c.cooldown());
    }

    public static Stack remainder(Stack stack) {
        var d = Defaults.ALL.get(stack.item());
        if (d == null || !(d.fields().get("minecraft:use_remainder") instanceof Map<?,?> r)
                || !(r.get("id") instanceof String id)) return null;
        int count = r.get("count") instanceof JsonReader.NumberToken n ? Integer.parseInt(n.text()) : 1;
        return new Stack(StockItemData.id(id), count, List.of());
    }

    private static Map<Integer,Default> load() {
        String path = "/calcite/wire/stock-consumables-26.4.1.tsv";
        var resource = StockConsumables.class.getResourceAsStream(path);
        if (resource == null) throw new IllegalStateException("missing stock consumable defaults");
        var out = new LinkedHashMap<Integer,Default>();
        try (var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] row = line.split("\t", 2);
                if (!(JsonReader.parseTree(row[1]) instanceof Map<?,?> fields)
                        || !(fields.get("minecraft:consumable") instanceof Map<?,?> c))
                    throw new IllegalStateException("invalid stock consumable");
                float seconds = c.get("consume_seconds") instanceof JsonReader.NumberToken n ? Float.parseFloat(n.text()) : 1.6F;
                boolean drinks = "drink".equals(c.get("animation"));
                boolean particles = !Boolean.FALSE.equals(c.get("has_consume_particles"));
                var sound = c.containsKey("sound") ? ConsumeEffects.sound(tag(c.get("sound"))).orElseThrow() : null;
                List<ConsumeEffects.Effect> effects = c.containsKey("on_consume_effects")
                        ? ConsumeEffects.read(tag(c.get("on_consume_effects"))).orElseThrow() : List.of();
                PlayerItemUse.Cooldown cooldown = null;
                if (fields.get("minecraft:use_cooldown") instanceof Map<?,?> cd
                        && cd.get("seconds") instanceof JsonReader.NumberToken n)
                    cooldown = new PlayerItemUse.Cooldown(cd.get("cooldown_group") instanceof String g ? g : null,
                            Float.parseFloat(n.text()));
                out.put(Integer.parseInt(row[0]), new Default(fields,
                        new PlayerItemUse.Consumable(seconds, drinks, particles, sound, null, effects, cooldown)));
            }
        } catch (java.io.IOException failure) { throw new IllegalStateException("cannot read stock consumables", failure); }
        return Map.copyOf(out);
    }

    private static Tag tag(Object value) {
        if (value instanceof String s) return new StringTag(s);
        if (value instanceof Boolean b) return new ByteTag((byte)(b ? 1 : 0));
        if (value instanceof JsonReader.NumberToken n) {
            String text = n.text();
            return text.indexOf('.') >= 0 || text.indexOf('e') >= 0 || text.indexOf('E') >= 0
                    ? new FloatTag(Float.parseFloat(text)) : new IntTag(Integer.parseInt(text));
        }
        if (value instanceof List<?> list) {
            var tags = new ArrayList<Tag>();
            for (Object entry : list) tags.add(tag(entry));
            return new ListTag(tags.isEmpty() ? 0 : tags.getFirst().type(), tags);
        }
        if (value instanceof Map<?,?> map) {
            var fields = new LinkedHashMap<String,Tag>();
            for (var entry : map.entrySet()) fields.put((String)entry.getKey(), tag(entry.getValue()));
            return new CompoundTag(fields);
        }
        throw new IllegalArgumentException("unsupported stock consumable field");
    }
}
