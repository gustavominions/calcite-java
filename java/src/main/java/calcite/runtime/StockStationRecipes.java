package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.PlayerCrafting.Ingredient;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.PotionValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemOrnaments;
import calcite.wire.StockPotionContents;
import calcite.wire.StockRecipeUpdate.Heat;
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
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static calcite.runtime.StockCraftingRecipes.ingredient;
import static calcite.runtime.StockCraftingRecipes.result;
import static calcite.runtime.StockCraftingRecipes.string;
import static calcite.runtime.StockCraftingRecipes.integer;

/** Executable stock station recipes in the server's recipe registry order. */
public final class StockStationRecipes {
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String INNER = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String ROOT = "data/minecraft/recipe/";

    public record Cut(String id, Ingredient<Stack> input, Stack result) {}
    public record Cook(String id, Heat heat, Ingredient<Stack> input, Stack result, int time, float experience) {}
    public record Smith(String id, Ingredient<Stack> template, Ingredient<Stack> base,
                        Ingredient<Stack> addition, Stack result, StockItemOrnaments.Named pattern) {
        public boolean matches(Stack t, Stack b, Stack a) {
            return accepts(template,t) && b != null && base.matches(b) && accepts(addition,a);
        }
        public Stack assemble(Stack t, Stack b, Stack a) {
            if (!matches(t,b,a)) return null;
            var patch = new LinkedHashMap<Component,Change>();
            for (var c : b.patch()) patch.put(c.component(),c);
            if (pattern != null) {
                var value = ScalarItemStacks.builtin().effective(a,Component.PROVIDES_TRIM_MATERIAL);
                if (!(value instanceof StockItemOrnaments.Entry material)) return null;
                var trim = new StockItemOrnaments.Trim(material,pattern);
                if (trim.equals(ScalarItemStacks.builtin().effective(b,Component.TRIM))) return null;
                patch.put(Component.TRIM,new Change(Component.TRIM,trim));
                return new Stack(b.item(),1,List.copyOf(patch.values()));
            }
            for (var c : result.patch()) patch.put(c.component(),c);
            return new Stack(result.item(),result.count(),List.copyOf(patch.values()));
        }
        private static boolean accepts(Ingredient<Stack> ingredient,Stack stack) {
            return ingredient == null ? stack == null : stack != null && ingredient.matches(stack);
        }
    }
    public record PotionIngredient(Ingredient<Stack> items, String potion) {
        public boolean matches(Stack stack) {
            if (stack == null || !items.matches(stack)) return false;
            if (potion == null) return true;
            return ScalarItemStacks.builtin().effective(stack,Component.POTION_CONTENTS) instanceof PotionValue p
                    && potion.equals(p.potion());
        }
    }
    public record Brew(String id, PotionIngredient input, PotionIngredient reagent, Stack result) {
        public boolean matches(Stack bottle,Stack ingredient) { return input.matches(bottle) && reagent.matches(ingredient); }
    }

    private final List<Cut> cuts;
    private final List<Cook> cooks;
    private final List<Smith> smiths;
    private final List<Brew> brews;
    private final List<Integer> potionInputs;
    private final java.util.Set<String> registered;
    private final Map<String,Float> cookingExperience;

    private StockStationRecipes(List<Cut> cuts,List<Cook> cooks,List<Smith> smiths,List<Brew> brews,List<Integer> potionInputs,
                                java.util.Set<String> registered) {
        this.cuts=List.copyOf(cuts); this.cooks=List.copyOf(cooks);
        this.smiths=List.copyOf(smiths); this.brews=List.copyOf(brews); this.potionInputs=List.copyOf(potionInputs);
        this.registered=java.util.Set.copyOf(registered);
        var experience=new HashMap<String,Float>();
        for(var recipe:cooks)experience.put(recipe.id(),recipe.experience());
        cookingExperience=Map.copyOf(experience);
    }
    boolean registered(String id){return registered.contains(id);}
    Float cookingExperience(String id){return cookingExperience.get(id);}
    public List<Cut> cuts() { return cuts; }
    public List<Cook> cooks() { return cooks; }
    public List<Smith> smiths() { return smiths; }
    public List<Brew> brews() { return brews; }
    public List<Cut> cutsFor(Stack input) {
        return input == null ? List.of() : cuts.stream().filter(c->c.input().matches(input)).toList();
    }
    public Cook cooking(Heat heat,Stack input) {
        if (input == null) return null;
        for (var c : cooks) if (c.heat()==heat && c.input().matches(input)) return c;
        return null;
    }
    public Smith smithing(Stack template,Stack base,Stack addition) {
        for (var s : smiths) if (s.matches(template,base,addition)) return s;
        return null;
    }
    public Brew brewing(Stack bottle,Stack reagent) {
        for (var b : brews) if (b.matches(bottle,reagent)) return b;
        return null;
    }
    public boolean acceptsReagent(Stack stack) {
        return stack != null && brews.stream().anyMatch(b->b.reagent().items().matches(stack));
    }
    public boolean acceptsBottle(Stack stack) {
        return stack != null && (potionInputs.contains(stack.item()) || brews.stream().anyMatch(b->b.input().items().matches(stack)));
    }

    public static StockStationRecipes load(Path bundle,PinnedVanillaRegistrySnapshot registry) throws IOException {
        Objects.requireNonNull(registry);
        if (!registry.verifiedExport()) throw new ProtocolException("station recipes require the verified stock registry");
        try {
            var digest=MessageDigest.getInstance("SHA-256");
            try (var in=new DigestInputStream(Files.newInputStream(bundle),digest)) { in.transferTo(OutputStream.nullOutputStream()); }
            if (!BUNDLE_SHA.equals(HexFormat.of().formatHex(digest.digest())))
                throw new ProtocolException("unverified stock station recipe bundle");
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        var tags=new HashMap<String,List<Integer>>();
        for (var group:ConfigurationPackets.readTags(registry.tagPacket()))
            if (group.registry().equals("minecraft:item"))
                for (var tag:group.tags()) tags.put(tag.name(),tag.ids());
        byte[] server;
        try (var zip=new ZipFile(bundle.toFile())) {
            var entry=zip.getEntry(INNER);
            if (entry==null) throw new ProtocolException("stock server archive missing");
            try (var in=zip.getInputStream(entry)) { server=in.readNBytes((32<<20)+1); }
        }
        if (server.length>32<<20) throw new ProtocolException("stock server archive exceeds limit");
        var docs=new TreeMap<String,String>();
        try (var zip=new ZipInputStream(new ByteArrayInputStream(server))) {
            for (var e=zip.getNextEntry();e!=null;e=zip.getNextEntry()) {
                String path=e.getName();
                if (!path.startsWith(ROOT)||!path.endsWith(".json")) continue;
                byte[] bytes=zip.readNBytes((1<<20)+1);
                if (bytes.length>1<<20) throw new ProtocolException("stock recipe exceeds limit");
                docs.put("minecraft:"+path.substring(ROOT.length(),path.length()-5),new String(bytes,StandardCharsets.UTF_8));
            }
        }
        var cuts=new ArrayList<Cut>(); var cooks=new ArrayList<Cook>();
        var smiths=new ArrayList<Smith>(); var brews=new ArrayList<Brew>();
        for (var doc:docs.entrySet()) {
            Object parsed=JsonReader.parseTree(doc.getValue());
            if (!(parsed instanceof Map<?,?> fields)) throw new ProtocolException("invalid stock recipe document");
            try {
                String id=doc.getKey(), kind=string(fields.get("type"));
                switch (kind) {
                    case "minecraft:stonecutting" -> cuts.add(new Cut(id,ingredient(fields.get("ingredient"),tags),result(fields.get("result"))));
                    case "minecraft:smelting","minecraft:blasting","minecraft:smoking","minecraft:campfire_cooking" -> {
                        Heat heat=switch(kind) {
                            case "minecraft:smelting" -> Heat.SMELTING;
                            case "minecraft:blasting" -> Heat.BLASTING;
                            case "minecraft:smoking" -> Heat.SMOKING;
                            default -> Heat.CAMPFIRE;
                        };
                        int time=fields.containsKey("cookingtime")?integer(fields.get("cookingtime")):200;
                        float xp=fields.get("experience") instanceof JsonReader.NumberToken n ? Float.parseFloat(n.text()) : 0;
                        cooks.add(new Cook(id,heat,ingredient(fields.get("ingredient"),tags),result(fields.get("result")),time,xp));
                    }
                    case "minecraft:smithing_transform","minecraft:smithing_trim" -> {
                        StockItemOrnaments.Named pattern=null;
                        Stack output=null;
                        if (kind.equals("minecraft:smithing_trim")) {
                            pattern=StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.PATTERN,string(fields.get("pattern")));
                            if (pattern==null) throw new StockCraftingRecipes.Unsupported();
                        } else output=result(fields.get("result"));
                        smiths.add(new Smith(id,optional(fields.get("template"),tags),ingredient(fields.get("base"),tags),
                                optional(fields.get("addition"),tags),output,pattern));
                    }
                    case "minecraft:brewing" -> brews.add(new Brew(id,potion(fields.get("input"),tags),
                            potion(fields.get("reagent"),tags),result(fields.get("output"))));
                    default -> { }
                }
            } catch (StockCraftingRecipes.Unsupported | IllegalArgumentException invalid) {
                throw new ProtocolException("unsupported stock station recipe "+doc.getKey(),invalid);
            }
        }
        if (cuts.size()!=382 || cooks.size()!=116 || smiths.size()!=30 || brews.size()!=292)
            throw new ProtocolException("incorrect stock station recipe counts");
        return new StockStationRecipes(cuts,cooks,smiths,brews,tags.getOrDefault("minecraft:brewing_potion_inputs",List.of()),docs.keySet());
    }
    private static Ingredient<Stack> optional(Object value,Map<String,List<Integer>> tags)
            throws StockCraftingRecipes.Unsupported {
        return value==null?null:ingredient(value,tags);
    }
    private static PotionIngredient potion(Object value,Map<String,List<Integer>> tags)
            throws StockCraftingRecipes.Unsupported {
        if (!(value instanceof Map<?,?> fields) || !fields.keySet().stream().allMatch(k->k.equals("item")||k.equals("potion_contents")))
            throw new StockCraftingRecipes.Unsupported();
        String name=null;
        if (fields.containsKey("potion_contents")) {
            if (!(fields.get("potion_contents") instanceof Map<?,?> p) || p.size()!=1)
                throw new StockCraftingRecipes.Unsupported();
            name=string(p.get("potions"));
            if (StockPotionContents.index(name)<0) throw new StockCraftingRecipes.Unsupported();
        }
        return new PotionIngredient(ingredient(fields.get("item"),tags),name);
    }
}
