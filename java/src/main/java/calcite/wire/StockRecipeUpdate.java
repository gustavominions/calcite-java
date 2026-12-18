package calcite.wire;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

import static calcite.wire.PlayRecipeBookPackets.*;

/** Projects already decoded stock recipe rows, not a resource loader or a full recipe catalog. */
public final class StockRecipeUpdate {
    private StockRecipeUpdate() {}

    public sealed interface Row permits Cooking, Smithing, Brewing, Stonecutting {}
    public enum Heat { SMELTING, BLASTING, SMOKING, CAMPFIRE }

    public record Cooking(Heat kind, Ingredient input) implements Row {
        public Cooking { Objects.requireNonNull(kind); Objects.requireNonNull(input); }
    }
    /** Transform recipes can omit template or addition. A present but empty ingredient is different. */
    public record Smithing(Ingredient base, Optional<Ingredient> template, Optional<Ingredient> addition) implements Row {
        public Smithing { Objects.requireNonNull(base); Objects.requireNonNull(template); Objects.requireNonNull(addition); }
    }
    public record Brewing(Ingredient input, Ingredient reagent) implements Row {
        public Brewing { Objects.requireNonNull(input); Objects.requireNonNull(reagent); }
    }
    /** A stock result without a component patch. Network IDs have already been resolved. */
    public record Stonecutting(Ingredient input, Stack result) implements Row {
        public Stonecutting { Objects.requireNonNull(input); Objects.requireNonNull(result); }
    }

    private enum Key {
        SMITHING_BASE, SMITHING_TEMPLATE, SMITHING_ADDITION,
        FURNACE_INPUT, BLAST_FURNACE_INPUT, SMOKER_INPUT, CAMPFIRE_INPUT, BREWING_INPUT, BREWING_REAGENT;

        String id() { return "minecraft:" + name().toLowerCase(java.util.Locale.ROOT); }
    }

    /**
     * Use the registry's recipe order and already-resolved item tags (no custom item remapping).
     * A missing tag has no members. Named tags are still named on the stonecutter wire.
     */
    public static PlayRecipePackets.Update project(List<Row> ordered, Map<String, List<Integer>> itemTags)
            throws ProtocolException {
        var projection = collect(ordered, itemTags);
        return new PlayRecipePackets.Update(projection.properties(), stonecutterEntries(projection.cuts()));
    }

    static List<PlayRecipePackets.ItemSet> propertySets(List<Row> ordered, Map<String, List<Integer>> itemTags)
            throws ProtocolException {
        return collect(ordered, itemTags).properties();
    }

    private record Projection(List<PlayRecipePackets.ItemSet> properties, List<Stonecutting> cuts) {}

    private static Projection collect(List<Row> ordered, Map<String, List<Integer>> itemTags)
            throws ProtocolException {
        if (ordered.size() > MAX_ENTRIES) throw new ProtocolException("too many stock recipe rows");
        Objects.requireNonNull(itemTags);
        var sets = new EnumMap<Key, TreeSet<Integer>>(Key.class);
        for (Key key : Key.values()) sets.put(key, new TreeSet<>());
        var cuts = new ArrayList<Stonecutting>();
        for (Row recipe : ordered) {
            switch (recipe) {
                case Cooking v -> sets.get(switch (v.kind()) {
                    case SMELTING -> Key.FURNACE_INPUT;
                    case BLASTING -> Key.BLAST_FURNACE_INPUT;
                    case SMOKING -> Key.SMOKER_INPUT;
                    case CAMPFIRE -> Key.CAMPFIRE_INPUT;
                }).addAll(resolve(v.input(), itemTags));
                case Smithing v -> {
                    var base = resolve(v.base(), itemTags);
                    var template = v.template().isEmpty() ? List.<Integer>of() : resolve(v.template().get(), itemTags);
                    var addition = v.addition().isEmpty() ? List.<Integer>of() : resolve(v.addition().get(), itemTags);
                    if (base.isEmpty() || v.template().isPresent() && template.isEmpty() ||
                            v.addition().isPresent() && addition.isEmpty()) continue;
                    sets.get(Key.SMITHING_BASE).addAll(base);
                    sets.get(Key.SMITHING_TEMPLATE).addAll(template);
                    sets.get(Key.SMITHING_ADDITION).addAll(addition);
                }
                case Brewing v -> {
                    // Brewing is a special recipe in the original; the two properties are independent.
                    sets.get(Key.BREWING_INPUT).addAll(resolve(v.input(), itemTags));
                    sets.get(Key.BREWING_REAGENT).addAll(resolve(v.reagent(), itemTags));
                }
                case Stonecutting v -> {
                    if (!resolve(v.input(), itemTags).isEmpty()) cuts.add(v);
                }
            }
        }
        var properties = new ArrayList<PlayRecipePackets.ItemSet>();
        for (Key key : Key.values()) properties.add(new PlayRecipePackets.ItemSet(key.id(), List.copyOf(sets.get(key))));
        return new Projection(List.copyOf(properties), cuts);
    }

    private static List<Integer> resolve(Ingredient input, Map<String, List<Integer>> tags) throws ProtocolException {
        var ids = switch (input) {
            case Items v -> v.itemIds();
            case NamedTag v -> tags.getOrDefault(ConfigurationPackets.id(v.id()), List.of());
        };
        if (ids.size() > MAX_HOLDERS) throw new ProtocolException("stock recipe ingredient over budget");
        for (int id : ids) if (id <= 0) throw new ProtocolException("stock recipe ingredient must not be air");
        return ids;
    }
}
