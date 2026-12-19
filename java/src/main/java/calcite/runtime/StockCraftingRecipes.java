package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.PlayerCrafting.Ingredient;
import calcite.game.PlayerCrafting.Recipe;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.DyeColor;
import calcite.wire.ScalarItemStacks.DyedColor;
import calcite.world.StockItemData;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** Ordinary shaped and shapeless recipes from the pinned server bundle. */
public final class StockCraftingRecipes {
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String SERVER = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String ROOT = "data/minecraft/recipe/";
    private final List<Recipe<Stack>> recipes;
    private final List<Dynamic> dynamic;
    private final int unsupported;

    private StockCraftingRecipes(List<Recipe<Stack>> recipes, List<Dynamic> dynamic, int unsupported) {
        this.recipes = List.copyOf(recipes);
        this.dynamic = List.copyOf(dynamic);
        this.unsupported = unsupported;
    }

    public static StockCraftingRecipes load(Path bundle, PinnedVanillaRegistrySnapshot registry) throws IOException {
        if (!registry.verifiedExport()) throw new ProtocolException("crafting requires the verified stock registry");
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = new DigestInputStream(Files.newInputStream(bundle), digest)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            if (!BUNDLE_SHA.equals(HexFormat.of().formatHex(digest.digest())))
                throw new ProtocolException("unverified stock crafting bundle");
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        var tags = new HashMap<String,List<Integer>>();
        for (var group : ConfigurationPackets.readTags(registry.tagPacket())) {
            if (!group.registry().equals("minecraft:item")) continue;
            for (var tag : group.tags()) tags.put(tag.name(), tag.ids());
        }
        byte[] server;
        try (var zip = new ZipFile(bundle.toFile())) {
            var entry = zip.getEntry(SERVER);
            if (entry == null) throw new ProtocolException("stock server archive missing");
            try (var in = zip.getInputStream(entry)) { server = in.readNBytes((32 << 20) + 1); }
        }
        if (server.length > 32 << 20) throw new ProtocolException("stock server archive exceeds limit");
        var documents = new TreeMap<String,String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(server))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (!name.startsWith(ROOT) || !name.endsWith(".json")) continue;
                byte[] bytes = zip.readNBytes((1 << 20) + 1);
                if (bytes.length > 1 << 20) throw new ProtocolException("stock recipe exceeds limit");
                documents.put(name, new String(bytes, StandardCharsets.UTF_8));
            }
        }
        if (documents.isEmpty()) throw new ProtocolException("stock recipe documents missing");
        var recipes = new ArrayList<Recipe<Stack>>();
        var dynamic = new ArrayList<Dynamic>();
        int unsupported = 0;
        for (String document : documents.values()) {
            try {
                Object parsed = JsonReader.parseTree(document);
                if (!(parsed instanceof Map<?,?> fields)) throw new Unsupported();
                String kind = string(fields.get("type"));
                if (kind.equals("minecraft:crafting_dye")) {
                    dynamic.add(new Dye(ingredient(fields.get("target"), tags), ingredient(fields.get("dye"), tags),
                            result(fields.get("result"))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_transmute")) {
                    var template = fields.get("result");
                    if (!(template instanceof Map<?,?> out) || out.containsKey("components") &&
                            (!(out.get("components") instanceof Map<?,?> c) || !c.isEmpty())) throw new Unsupported();
                    Integer item = out.containsKey("id") ? StockItemData.id(string(out.get("id"))) : null;
                    int count = out.containsKey("count") ? integer(out.get("count")) : 1;
                    int min = 1, max = 1;
                    if (fields.containsKey("material_count")) {
                        Object range = fields.get("material_count");
                        if (range instanceof Map<?,?> r) {
                            min = r.containsKey("min") ? integer(r.get("min")) : 1;
                            max = r.containsKey("max") ? integer(r.get("max")) : 8;
                        } else min = max = integer(range);
                    }
                    if (count < 1 || count > 99 || min < 1 || max < min || max > 8) throw new Unsupported();
                    dynamic.add(new Transmute(ingredient(fields.get("input"), tags), ingredient(fields.get("material"), tags),
                            item, count, min, max, Boolean.TRUE.equals(fields.get("add_material_count_to_result"))));
                    continue;
                }
                if (!kind.equals("minecraft:crafting_shaped") && !kind.equals("minecraft:crafting_shapeless")) continue;
                Stack result = result(fields.get("result"));
                if (kind.equals("minecraft:crafting_shapeless")) {
                    var ingredients = new ArrayList<Ingredient<Stack>>();
                    for (Object value : list(fields.get("ingredients"))) ingredients.add(ingredient(value, tags));
                    recipes.add(new Recipe<>(1, 1, ingredients, true, result));
                } else {
                    var keys = new HashMap<Character,Ingredient<Stack>>();
                    if (!(fields.get("key") instanceof Map<?,?> key)) throw new Unsupported();
                    for (var entry : key.entrySet()) {
                        String symbol = string(entry.getKey());
                        if (symbol.length() != 1 || symbol.charAt(0) == ' ') throw new Unsupported();
                        keys.put(symbol.charAt(0), ingredient(entry.getValue(), tags));
                    }
                    var pattern = new ArrayList<String>();
                    for (Object row : list(fields.get("pattern"))) pattern.add(string(row));
                    int top = 0, bottom = pattern.size(), left = Integer.MAX_VALUE, right = 0;
                    while (top < bottom && pattern.get(top).isBlank()) top++;
                    while (bottom > top && pattern.get(bottom - 1).isBlank()) bottom--;
                    for (int y = top; y < bottom; y++) {
                        String row = pattern.get(y);
                        for (int x = 0; x < row.length(); x++) if (row.charAt(x) != ' ') {
                            left = Math.min(left, x); right = Math.max(right, x + 1);
                        }
                    }
                    if (right <= left || right - left > 3 || bottom - top > 3) throw new Unsupported();
                    var cells = new ArrayList<Ingredient<Stack>>();
                    for (int y = top; y < bottom; y++) for (int x = left; x < right; x++) {
                        char symbol = x < pattern.get(y).length() ? pattern.get(y).charAt(x) : ' ';
                        if (symbol == ' ') cells.add(Ingredient.empty());
                        else if (keys.containsKey(symbol)) cells.add(keys.get(symbol));
                        else throw new Unsupported();
                    }
                    recipes.add(new Recipe<>(right - left, bottom - top, cells, false, result));
                }
            } catch (Unsupported | IllegalArgumentException unavailable) { unsupported++; }
        }
        return new StockCraftingRecipes(recipes, dynamic, unsupported);
    }

    public List<Recipe<Stack>> recipes() { return recipes; }
    public int unsupportedOrdinaryRecipes() { return unsupported; }

    Stack special(List<Stack> grid) {
        for (Dynamic recipe : dynamic) {
            Stack result = recipe.make(grid);
            if (result != null) return result;
        }
        return null;
    }

    private interface Dynamic { Stack make(List<Stack> grid); }

    /** TransmuteRecipe preserves the input patch and counts material slots, not stack quantities. */
    private record Transmute(Ingredient<Stack> input, Ingredient<Stack> material, Integer item, int count,
                             int min, int max, boolean addMaterials) implements Dynamic {
        public Stack make(List<Stack> grid) {
            Stack found = null;
            int materials = 0;
            for (Stack stack : grid) {
                if (stack == null) continue;
                if (input.matches(stack)) {
                    if (found != null) return null;
                    found = stack;
                } else if (!material.matches(stack) || ++materials > max) return null;
            }
            if (found == null || materials < min) return null;
            int amount = count + (addMaterials ? materials : 0);
            if (amount > 99) return null;
            int target = item == null ? found.item() : item;
            if (amount == 1 && target == found.item()) return null;
            return new Stack(target, amount, found.patch());
        }
    }

    /** DyeRecipe mixes texture colors with the existing dyed color and retains the target patch. */
    private record Dye(Ingredient<Stack> target, Ingredient<Stack> dye, Stack result) implements Dynamic {
        private static final int[] TEXTURE = {16383998,16351261,13061821,3847130,16701501,8439583,15961002,4673362,
                10329495,1481884,8991416,3949738,8606770,6192150,11546150,1908001};
        public Stack make(List<Stack> grid) {
            var items = ScalarItemStacks.builtin();
            Stack base = null;
            var colors = new ArrayList<Integer>();
            for (Stack stack : grid) {
                if (stack == null) continue;
                if (target.matches(stack)) {
                    if (base != null) return null;
                    base = stack;
                } else {
                    if (!dye.matches(stack) || !(items.effective(stack, Component.DYE) instanceof DyeColor color)) return null;
                    colors.add(TEXTURE[color.ordinal()]);
                }
            }
            if (base == null || colors.isEmpty()) return null;
            if (items.effective(base, Component.DYED_COLOR) instanceof DyedColor old) colors.add(old.rgb());
            int red = 0, green = 0, blue = 0, brightness = 0;
            for (int rgb : colors) {
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                red += r; green += g; blue += b; brightness += Math.max(r, Math.max(g, b));
            }
            int n = colors.size(); red /= n; green /= n; blue /= n;
            int most = Math.max(red, Math.max(green, blue));
            int rgb = most == 0 ? 0 : ((int)(red * ((float)brightness / n) / most) << 16)
                    | ((int)(green * ((float)brightness / n) / most) << 8) | (int)(blue * ((float)brightness / n) / most);
            var changes = new LinkedHashMap<Component,Change>();
            for (Change change : base.patch()) changes.put(change.component(), change);
            changes.put(Component.DYED_COLOR, new Change(Component.DYED_COLOR, new DyedColor(rgb)));
            return new Stack(result.item(), result.count(), List.copyOf(changes.values()));
        }
    }

    private static Ingredient<Stack> ingredient(Object value, Map<String,List<Integer>> tags) throws Unsupported {
        var ids = new HashSet<Integer>();
        collect(value, tags, ids);
        if (ids.isEmpty()) throw new Unsupported();
        Set<Integer> fixed = Set.copyOf(ids);
        return new Ingredient<>(stack -> fixed.contains(stack.item()));
    }
    private static void collect(Object value, Map<String,List<Integer>> tags, Set<Integer> out) throws Unsupported {
        if (value instanceof List<?> values) {
            for (Object one : values) collect(one, tags, out);
        } else if (value instanceof Map<?,?> fields) {
            if (fields.size() != 1) throw new Unsupported();
            if (fields.containsKey("item")) collect(fields.get("item"), tags, out);
            else if (fields.containsKey("tag")) collect("#" + string(fields.get("tag")), tags, out);
            else throw new Unsupported();
        } else {
            String name = string(value);
            if (name.startsWith("#")) {
                var members = tags.get(name.substring(1));
                if (members == null) throw new Unsupported();
                out.addAll(members);
            } else out.add(StockItemData.id(name));
        }
    }
    private static Stack result(Object value) throws Unsupported {
        if (value instanceof String name) return new Stack(StockItemData.id(name), 1, List.of());
        if (!(value instanceof Map<?,?> fields) || !fields.keySet().stream().allMatch(Set.of("id", "item", "count", "components")::contains)
                || fields.containsKey("components") && (!(fields.get("components") instanceof Map<?,?> c) || !c.isEmpty()))
            throw new Unsupported();
        String name = string(fields.containsKey("id") ? fields.get("id") : fields.get("item"));
        int count = 1;
        if (fields.containsKey("count")) {
            count = integer(fields.get("count"));
        }
        if (count < 1 || count > 99) throw new Unsupported();
        return new Stack(StockItemData.id(name), count, List.of());
    }
    private static String string(Object value) throws Unsupported {
        if (value instanceof String s) return s;
        throw new Unsupported();
    }
    private static int integer(Object value) throws Unsupported {
        if (value instanceof JsonReader.NumberToken n) {
            try { return Integer.parseInt(n.text()); } catch (NumberFormatException invalid) { throw new Unsupported(); }
        }
        throw new Unsupported();
    }
    private static List<?> list(Object value) throws Unsupported {
        if (value instanceof List<?> l) return l;
        throw new Unsupported();
    }
    private static final class Unsupported extends Exception {}
}
