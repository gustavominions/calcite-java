package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.PlayerCrafting.Computed;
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
import calcite.wire.ScalarItemStacks.FireworkShape;
import calcite.wire.ScalarItemStacks.FireworkExplosion;
import calcite.wire.ScalarItemStacks.Fireworks;
import calcite.wire.StockItemOrnaments.Banner;
import calcite.wire.StockItemContents.Pot;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** Ordinary shaped and shapeless recipes from the pinned server bundle. */
public final class StockCraftingRecipes {
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String SERVER = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String ROOT = "data/minecraft/recipe/";
    private final List<Recipe<Stack>> recipes;
    private final Map<Recipe<Stack>,String> names;
    private final List<DynamicEntry> dynamic;
    private final int unsupported;
    private final StockStationRecipes stations;

    private StockCraftingRecipes(List<Recipe<Stack>> recipes, Map<Recipe<Stack>,String> names,
            List<DynamicEntry> dynamic, int unsupported, StockStationRecipes stations) {
        this.recipes = List.copyOf(recipes);
        this.names = Collections.unmodifiableMap(new IdentityHashMap<>(names));
        this.dynamic = List.copyOf(dynamic);
        this.unsupported = unsupported;
        this.stations = stations;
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
        var names = new IdentityHashMap<Recipe<Stack>,String>();
        var dynamic = new ArrayList<DynamicEntry>();
        int unsupported = 0;
        for (var document : documents.entrySet()) {
            try {
                Object parsed = JsonReader.parseTree(document.getValue());
                if (!(parsed instanceof Map<?,?> fields)) throw new Unsupported();
                String kind = string(fields.get("type"));
                String path = document.getKey();
                String id = "minecraft:"+path.substring(ROOT.length(),path.length()-5);
                // Computed recipes also include non-special serializers such as transmute.
                // Keep their keys so the owner can account for a successful craft.
                String specialId = id;
                if (kind.equals("minecraft:crafting_special_firework_rocket")) {
                    dynamic.add(new DynamicEntry(specialId,new Rocket(ingredient(fields.get("shell"), tags), ingredient(fields.get("fuel"), tags),
                            ingredient(fields.get("star"), tags), result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_special_firework_star")) {
                    if (!(fields.get("shapes") instanceof Map<?,?> shapeFields)) throw new Unsupported();
                    var shapes = new LinkedHashMap<FireworkShape,Ingredient<Stack>>();
                    for (var entry : shapeFields.entrySet()) shapes.put(FireworkShape.named(string(entry.getKey())), ingredient(entry.getValue(), tags));
                    dynamic.add(new DynamicEntry(specialId,new Star(shapes, ingredient(fields.get("trail"), tags), ingredient(fields.get("twinkle"), tags),
                            ingredient(fields.get("fuel"), tags), ingredient(fields.get("dye"), tags), result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_special_firework_star_fade")) {
                    dynamic.add(new DynamicEntry(specialId,new StarFade(ingredient(fields.get("target"), tags), ingredient(fields.get("dye"), tags),
                            result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_decorated_pot")) {
                    dynamic.add(new DynamicEntry(specialId,new DecoratedPot(ingredient(fields.get("back"),tags), ingredient(fields.get("left"),tags),
                            ingredient(fields.get("right"),tags), ingredient(fields.get("front"),tags), result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_special_bannerduplicate")) {
                    dynamic.add(new DynamicEntry(specialId,new BannerCopy(ingredient(fields.get("banner"),tags),result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_special_mapextending")) {
                    var map = ingredient(fields.containsKey("map") ? fields.get("map") : "minecraft:filled_map", tags);
                    var material = ingredient(fields.containsKey("material") ? fields.get("material") : "minecraft:paper", tags);
                    Object rawOutput = fields.get("result");
                    if (rawOutput instanceof Map<?,?> out && !out.containsKey("id") && !out.containsKey("item")) {
                        var resolved = new LinkedHashMap<Object,Object>(out);
                        resolved.put("id", "minecraft:filled_map");
                        rawOutput = resolved;
                    }
                    Stack output = result(rawOutput);
                    dynamic.add(new DynamicEntry(specialId, new MapExtending(map, material, output)));
                    continue;
                }
                if (kind.equals("minecraft:crafting_special_shielddecoration")) {
                    dynamic.add(new DynamicEntry(specialId,new ShieldDecoration(ingredient(fields.get("banner"),tags),
                            ingredient(fields.get("target"),tags),result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_imbue")) {
                    dynamic.add(new DynamicEntry(specialId,new Imbue(ingredient(fields.get("source"), tags),ingredient(fields.get("material"), tags),
                            result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_dye")) {
                    dynamic.add(new DynamicEntry(specialId,new Dye(ingredient(fields.get("target"), tags), ingredient(fields.get("dye"), tags),
                            result(fields.get("result")))));
                    continue;
                }
                if (kind.equals("minecraft:crafting_transmute")) {
                    var template = fields.get("result");
                    if (template instanceof String name) template = Map.of("id", name);
                    if (!(template instanceof Map<?,?> out) || !out.keySet().stream()
                            .allMatch(Set.of("id", "count", "components")::contains)) throw new Unsupported();
                    Integer item = out.containsKey("id") ? StockItemData.id(string(out.get("id"))) : null;
                    int count = out.containsKey("count") ? integer(out.get("count")) : 1;
                    // Decode the explicit template patch even when its item is supplied by the input.
                    var resolved = new LinkedHashMap<Object,Object>(out);
                    if (item == null) resolved.put("id", "minecraft:stone");
                    Stack decoded = result(resolved);
                    int min = 1, max = 1;
                    if (fields.containsKey("material_count")) {
                        Object range = fields.get("material_count");
                        if (range instanceof Map<?,?> r) {
                            min = r.containsKey("min") ? integer(r.get("min")) : 1;
                            max = r.containsKey("max") ? integer(r.get("max")) : 8;
                        } else min = max = integer(range);
                    }
                    if (count < 1 || count > 99 || min < 1 || max < min || max > 8) throw new Unsupported();
                    dynamic.add(new DynamicEntry(specialId,new Transmute(ingredient(fields.get("input"), tags), ingredient(fields.get("material"), tags),
                            item, count, min, max, Boolean.TRUE.equals(fields.get("add_material_count_to_result")), decoded.patch())));
                    continue;
                }
                if (!kind.equals("minecraft:crafting_shaped") && !kind.equals("minecraft:crafting_shapeless")) continue;
                Stack result;
                if (kind.equals("minecraft:crafting_shapeless") && document.getKey().startsWith(ROOT + "suspicious_stew_from_")) {
                    if (!(fields.get("result") instanceof Map<?,?> stew)) throw new Unsupported();
                    result = playableResult(StockItemData.fromPinnedStewResult(stew));
                } else result = result(fields.get("result"));
                Recipe<Stack> recipe;
                if (kind.equals("minecraft:crafting_shapeless")) {
                    var ingredients = new ArrayList<Ingredient<Stack>>();
                    for (Object value : list(fields.get("ingredients"))) ingredients.add(ingredient(value, tags));
                    recipe = new Recipe<>(1, 1, ingredients, true, result);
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
                    recipe = new Recipe<>(right - left, bottom - top, cells, false, result);
                }
                recipes.add(recipe);
                names.put(recipe,id);
            } catch (Unsupported | IllegalArgumentException unavailable) { unsupported++; }
        }
        return new StockCraftingRecipes(recipes, names, dynamic, unsupported, StockStationRecipes.load(bundle,registry));
    }

    public List<Recipe<Stack>> recipes() { return recipes; }
    public StockStationRecipes stations() { return stations; }
    String recipeId(Recipe<Stack> recipe) { return names.get(recipe); }
    public int unsupportedOrdinaryRecipes() { return unsupported; }

    Computed<Stack> computed(List<Stack> grid) {
        return computed(grid, grid.size() == 9 ? 3 : 2, grid.size() == 9 ? 3 : 2, ignored -> null);
    }

    Computed<Stack> computed(List<Stack> grid, int width, int height, IntFunction<Integer> mapScales) {
        for (DynamicEntry entry : dynamic) {
            Stack result = entry.recipe() instanceof MapExtending map
                    ? StockMapExtending.make(grid, width, height, map.map(), map.material(), map.result(), mapScales)
                    : entry.recipe().make(grid);
            if (result != null) return new Computed<>(result,entry.specialId());
        }
        return null;
    }

    private interface Dynamic { Stack make(List<Stack> grid); }
    private record DynamicEntry(String specialId,Dynamic recipe) {}

    private record MapExtending(Ingredient<Stack> map, Ingredient<Stack> material, Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) { return null; }
    }

    Stack retainedBanner(Stack stack,List<Stack> grid) {
        for (DynamicEntry entry:dynamic) {
            if (stack!=null && entry.recipe() instanceof BannerCopy copy && copy.source(grid)==stack)
                return new Stack(stack.item(),1,stack.patch());
        }
        return null;
    }

    private record DecoratedPot(Ingredient<Stack> back, Ingredient<Stack> left, Ingredient<Stack> right,
                                Ingredient<Stack> front, Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) {
            if (grid.size() != 9 || grid.get(0) != null || grid.get(2) != null || grid.get(4) != null
                    || grid.get(6) != null || grid.get(8) != null) return null;
            var b = sherd(back, grid.get(1));
            var l = sherd(left, grid.get(3));
            var r = sherd(right, grid.get(5));
            var f = sherd(front, grid.get(7));
            if (b == null || l == null || r == null || f == null) return null;
            var pot = new Pot(b, l, r, f);
            var base = ScalarItemStacks.builtin().effective(result, Component.POT_DECORATIONS);
            return pot.equals(base) ? result : componentResult(result, List.of(), Component.POT_DECORATIONS, pot);
        }

        private static Stack sherd(Ingredient<Stack> ingredient, Stack stack) {
            if (!ingredient.matches(stack) || !stack.patch().isEmpty()) return null;
            return new Stack(stack.item(), 1, List.of());
        }
    }

    private record BannerCopy(Ingredient<Stack> banner,Stack result) implements Dynamic {
        Stack source(List<Stack> grid) {
            var items=ScalarItemStacks.builtin();
            Stack patterned=null,blank=null;
            for (Stack entry:grid) {
                if (entry==null) continue;
                if (!banner.matches(entry)||entry.item()!=result.item()) return null;
                var effective=items.effective(entry,Component.BANNER_PATTERNS);
                if (effective instanceof Banner layers && !layers.layers().isEmpty()) {
                    if (patterned!=null||layers.layers().size()>6||!layers.namedLayers()) return null;
                    patterned=entry;
                } else {
                    if (blank!=null) return null;
                    blank=entry;
                }
            }
            return blank==null?null:patterned;
        }

        public Stack make(List<Stack> grid) {
            Stack source=source(grid);
            if (source==null) return null;
            var patch=new LinkedHashMap<Component,Change>();
            for (var part:source.patch()) patch.put(part.component(),part);
            for (var part:result.patch()) patch.put(part.component(),part);
            return new Stack(result.item(),result.count(),List.copyOf(patch.values()));
        }
    }

    private record ShieldDecoration(Ingredient<Stack> banner,Ingredient<Stack> target,Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) {
            var items=ScalarItemStacks.builtin();
            Stack shield=null;
            DyeColor base=null;
            Banner patterns=null;
            for (Stack entry:grid) {
                if (entry==null) continue;
                if (banner.matches(entry)) {
                    if (base!=null) return null;
                    String id=StockItemData.name(entry.item());
                    if (!id.startsWith("minecraft:")||!id.endsWith("_banner")) return null;
                    base=DyeColor.fromSaved(id.substring(10,id.length()-"_banner".length()));
                    if (base==null) return null;
                    if (items.effective(entry,Component.BANNER_PATTERNS) instanceof Banner layers) {
                        if (!layers.namedLayers()) return null;
                        patterns=layers;
                    }
                } else if (target.matches(entry)) {
                    if (shield!=null||items.effective(entry,Component.BANNER_PATTERNS) instanceof Banner layers
                            && !layers.layers().isEmpty()) return null;
                    shield=entry;
                } else return null;
            }
            if (shield==null||base==null) return null;
            var decorated=componentResult(result,shield.patch(),Component.BANNER_PATTERNS,patterns);
            return componentResult(decorated,List.of(),Component.BASE_COLOR,base);
        }
    }


    private static final int[] FIREWORK_COLORS = {15790320,15435844,12801229,6719955,14602026,4312372,14188952,4408131,
            11250603,2651799,8073150,2437522,5320730,3887386,11743532,1973019};
    private static Integer fireworkColor(Stack stack) {
        return ScalarItemStacks.builtin().effective(stack, Component.DYE) instanceof DyeColor dye ? FIREWORK_COLORS[dye.ordinal()] : null;
    }
    private static Stack componentResult(Stack result, List<Change> original, Component component, ScalarItemStacks.Value value) {
        var patch = new LinkedHashMap<Component,Change>();
        for (var c : original) patch.put(c.component(), c);
        for (var c : result.patch()) patch.put(c.component(), c);
        patch.put(component, new Change(component, value));
        return new Stack(result.item(), result.count(), List.copyOf(patch.values()));
    }
    private record Rocket(Ingredient<Stack> shell, Ingredient<Stack> fuel, Ingredient<Stack> star, Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) {
            boolean foundShell = false;
            int fuelCount = 0;
            var explosions = new ArrayList<FireworkExplosion>();
            for (Stack stack : grid) {
                if (stack == null) continue;
                if (shell.matches(stack)) { if (foundShell) return null; foundShell = true; }
                else if (fuel.matches(stack)) { if (++fuelCount > 3) return null; }
                else if (star.matches(stack)) {
                    if (ScalarItemStacks.builtin().effective(stack, Component.FIREWORK_EXPLOSION) instanceof FireworkExplosion e) explosions.add(e);
                } else return null;
            }
            if (!foundShell || fuelCount == 0) return null;
            var fireworks = new Fireworks(fuelCount, explosions);
            return fireworks.equals(ScalarItemStacks.builtin().effective(result, Component.FIREWORKS)) ? result
                    : componentResult(result, List.of(), Component.FIREWORKS, fireworks);
        }
    }
    private record Star(Map<FireworkShape,Ingredient<Stack>> shapes, Ingredient<Stack> trail, Ingredient<Stack> twinkle,
                        Ingredient<Stack> fuel, Ingredient<Stack> dye, Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) {
            boolean hasFuel = false, hasTrail = false, hasTwinkle = false;
            FireworkShape shape = null;
            var colors = new ArrayList<Integer>();
            for (Stack stack : grid) {
                if (stack == null) continue;
                if (twinkle.matches(stack)) { if (hasTwinkle) return null; hasTwinkle = true; }
                else if (trail.matches(stack)) { if (hasTrail) return null; hasTrail = true; }
                else if (fuel.matches(stack)) { if (hasFuel) return null; hasFuel = true; }
                else if (dye.matches(stack) && fireworkColor(stack) != null) colors.add(fireworkColor(stack));
                else {
                    FireworkShape found = null;
                    for (var entry : shapes.entrySet()) if (entry.getValue().matches(stack)) { found = entry.getKey(); break; }
                    if (found == null || shape != null) return null;
                    shape = found;
                }
            }
            if (!hasFuel || colors.isEmpty()) return null;
            return componentResult(result, List.of(), Component.FIREWORK_EXPLOSION,
                    new FireworkExplosion(shape == null ? FireworkShape.SMALL_BALL : shape, colors, List.of(), hasTrail, hasTwinkle));
        }
    }
    private record StarFade(Ingredient<Stack> target, Ingredient<Stack> dye, Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) {
            Stack base = null;
            var colors = new ArrayList<Integer>();
            for (Stack stack : grid) {
                if (stack == null) continue;
                if (dye.matches(stack)) {
                    Integer color = fireworkColor(stack);
                    if (color == null) return null;
                    colors.add(color);
                } else if (target.matches(stack) && base == null) base = stack;
                else return null;
            }
            if (base == null || colors.isEmpty()) return null;
            var changes = new LinkedHashMap<Component,Change>();
            for (var c : base.patch()) changes.put(c.component(), c);
            for (var c : result.patch()) changes.put(c.component(), c);
            Stack merged = new Stack(result.item(), result.count(), List.copyOf(changes.values()));
            var existing = ScalarItemStacks.builtin().effective(merged, Component.FIREWORK_EXPLOSION);
            FireworkExplosion e = existing instanceof FireworkExplosion explosion ? explosion
                    : new FireworkExplosion(FireworkShape.SMALL_BALL, List.of(), List.of(), false, false);
            return componentResult(merged, List.of(), Component.FIREWORK_EXPLOSION,
                    new FireworkExplosion(e.shape(), e.colors(), colors, e.trail(), e.twinkle()));
        }
    }

    /** ImbueRecipe uses a 3x3 grid, copying the center's potion contents to its result. */
    private record Imbue(Ingredient<Stack> source,Ingredient<Stack> material,Stack result) implements Dynamic {
        public Stack make(List<Stack> grid) {
            if(grid.size()!=9||grid.get(4)==null||!source.matches(grid.get(4)))return null;
            for(int i=0;i<9;i++)if(i!=4&&(grid.get(i)==null||!material.matches(grid.get(i))))return null;
            var potion=ScalarItemStacks.builtin().effective(grid.get(4),Component.POTION_CONTENTS);
            var patch=new LinkedHashMap<Component,Change>();
            for(var change:result.patch())patch.put(change.component(),change);
            patch.put(Component.POTION_CONTENTS,new Change(Component.POTION_CONTENTS,potion));
            return new Stack(result.item(),result.count(),List.copyOf(patch.values()));
        }
    }

    /** TransmuteRecipe preserves the input patch and counts material slots, not stack quantities. */
    record Transmute(Ingredient<Stack> input, Ingredient<Stack> material, Integer item, int count,
                             int min, int max, boolean addMaterials, List<Change> templatePatch) implements Dynamic {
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
            var patch = new LinkedHashMap<Component,Change>();
            for (Change change : found.patch()) patch.put(change.component(), change);
            for (Change change : templatePatch) patch.put(change.component(), change);
            Stack result = new Stack(target, amount, List.copyOf(patch.values()));
            if (amount == 1 && target == found.item()) {
                var items = ScalarItemStacks.builtin();
                boolean same = true;
                for (Component component : Component.values()) {
                    if (!Objects.equals(items.effective(found, component), items.effective(result, component))) {
                        same = false;
                        break;
                    }
                }
                if (same) return null;
            }
            return result;
        }
    }

    /** DyeRecipe mixes texture colors with the existing dyed color and retains the target patch. */
    record Dye(Ingredient<Stack> target, Ingredient<Stack> dye, Stack result) implements Dynamic {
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
            for (Change change : result.patch()) changes.put(change.component(), change);
            changes.put(Component.DYED_COLOR, new Change(Component.DYED_COLOR, new DyedColor(rgb)));
            return new Stack(result.item(), result.count(), List.copyOf(changes.values()));
        }
    }

    static Ingredient<Stack> ingredient(Object value, Map<String,List<Integer>> tags) throws Unsupported {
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
    static Stack result(Object value) throws Unsupported {
        if (value instanceof String name) return new Stack(StockItemData.id(name), 1, List.of());
        if (!(value instanceof Map<?,?> fields) || !fields.keySet().stream().allMatch(Set.of("id", "item", "count", "components")::contains)
                || fields.containsKey("components") && !(fields.get("components") instanceof Map<?,?>))
            throw new Unsupported();
        String name = string(fields.containsKey("id") ? fields.get("id") : fields.get("item"));
        var input=new LinkedHashMap<String,Object>();
        input.put("id",name);
        if(fields.containsKey("count"))input.put("count",fields.get("count"));
        if(fields.containsKey("components"))input.put("components",fields.get("components"));
        return playableResult(StockItemData.fromDataPack(input));
    }
    private static Stack playableResult(StockItemData.Read decoded) throws Unsupported {
        if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null)throw new Unsupported();
        try{StockItemData.toSavedPlay(decoded.stack());}
        catch(ProtocolException invalid){throw new Unsupported();}
        return decoded.stack();
    }
    static String string(Object value) throws Unsupported {
        if (value instanceof String s) return s;
        throw new Unsupported();
    }
    static int integer(Object value) throws Unsupported {
        if (value instanceof JsonReader.NumberToken n) {
            try { return Integer.parseInt(n.text()); } catch (NumberFormatException invalid) { throw new Unsupported(); }
        }
        throw new Unsupported();
    }
    private static List<?> list(Object value) throws Unsupported {
        if (value instanceof List<?> l) return l;
        throw new Unsupported();
    }
    static final class Unsupported extends Exception {}
}
