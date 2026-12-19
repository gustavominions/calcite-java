package calcite.game;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Counts recipe inputs and assigns distinct available items to ingredients (world/stacked.calx). */
public final class StackedItemContents {
    public record Ingredient(Set<String> items) {
        public Ingredient { items = Set.copyOf(items); }
    }

    private final LinkedHashMap<String, Integer> counts = new LinkedHashMap<>();

    public void account(String item, int count) {
        counts.merge(Objects.requireNonNull(item), count, Integer::sum);
    }

    /** Each ingredient must be supplied by a single item type for all repetitions. */
    public boolean canPick(List<Ingredient> ingredients, int amount) {
        return pick(ingredients, amount) != null;
    }

    /** Returns item IDs in ingredient order, or null if no assignment exists. */
    public List<String> pick(List<Ingredient> ingredients, int amount) {
        Objects.requireNonNull(ingredients);
        if (amount <= 0) return List.of();
        var candidates = new ArrayList<String>();
        var available = new ArrayList<Integer>();
        for (var entry : counts.entrySet()) {
            if (entry.getValue() <= 0) continue;
            for (Ingredient ingredient : ingredients) {
                if (ingredient.items().contains(entry.getKey())) {
                    candidates.add(entry.getKey());
                    available.add(entry.getValue());
                    break;
                }
            }
        }
        int[] assigned = new int[ingredients.size()];
        Arrays.fill(assigned, -1);
        int[] used = new int[candidates.size()];
        int matched = 0;
        while (matched < ingredients.size()) {
            boolean[] seenItems = new boolean[candidates.size()];
            boolean[] seenIngredients = new boolean[ingredients.size()];
            boolean found = false;
            for (int item = 0; item < candidates.size(); item++) {
                if (available.get(item) - used[item] * (long)amount < amount) continue;
                if (augment(item, candidates, ingredients, assigned, seenItems, seenIngredients)) {
                    used[item]++;
                    matched++;
                    found = true;
                    break;
                }
            }
            if (!found) return null;
        }
        var result = new ArrayList<String>(assigned.length);
        for (int item : assigned) result.add(candidates.get(item));
        return List.copyOf(result);
    }

    // Follow alternating ingredient and item edges until an unassigned ingredient is found.
    private static boolean augment(int item, List<String> candidates, List<Ingredient> ingredients,
                                   int[] assigned, boolean[] seenItems, boolean[] seenIngredients) {
        if (seenItems[item]) return false;
        seenItems[item] = true;
        for (int i = 0; i < ingredients.size(); i++) {
            if (seenIngredients[i] || assigned[i] == item || !ingredients.get(i).items().contains(candidates.get(item))) continue;
            seenIngredients[i] = true;
            int previous = assigned[i];
            if (previous < 0 || augment(previous, candidates, ingredients, assigned, seenItems, seenIngredients)) {
                assigned[i] = item;
                return true;
            }
        }
        return false;
    }

    /** Maximum number of complete crafts, bounded by the caller's limit. */
    public int mostPicks(List<Ingredient> ingredients, int limit) {
        if (limit <= 0) return 0;
        int upper = limit;
        for (Ingredient ingredient : ingredients) {
            int most = 0;
            for (String item : ingredient.items()) most = Math.max(most, counts.getOrDefault(item, 0));
            upper = Math.min(upper, most);
        }
        int lower = 0;
        while (lower < upper) {
            int mid = lower + (int)(((long)upper - lower + 1) / 2);
            if (canPick(ingredients, mid)) lower = mid;
            else upper = mid - 1;
        }
        return lower;
    }
}
