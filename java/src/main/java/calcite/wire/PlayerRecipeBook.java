package calcite.wire;

import calcite.wire.PlayRecipePackets.BookSettings;
import calcite.wire.PlayRecipePackets.BookTab;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipeBookPackets.*;

/** Detached state for one already-admitted player, bound to an owner-supplied immutable catalog. */
public final class PlayerRecipeBook {
    private static final List<String> TAB_KEYS = List.of(
            "isGuiOpen", "isFilteringCraftable",
            "isFurnaceGuiOpen", "isFurnaceFilteringCraftable",
            "isBlastingFurnaceGuiOpen", "isBlastingFurnaceFilteringCraftable",
            "isSmokerGuiOpen", "isSmokerFilteringCraftable");

    private final Catalog catalog;
    private final LinkedHashSet<String> known = new LinkedHashSet<>();
    private final LinkedHashSet<String> highlighted = new LinkedHashSet<>();
    private final LinkedHashSet<String> goneKnown = new LinkedHashSet<>();
    private final LinkedHashSet<String> goneHighlighted = new LinkedHashSet<>();
    private final PlayRecipePackets.BookTab[] tabs = new PlayRecipePackets.BookTab[4];

    /** Recipe ID is stable; each display ID is connection-catalog scoped. */
    public record Recipe(String key, boolean special, boolean notifyOnGrant, List<Entry> displays) {
        public Recipe {
            key = canonical(key);
            displays = List.copyOf(displays);
            if (special && !displays.isEmpty()) throw new IllegalArgumentException("Special recipes cannot have displays");
        }
    }

    public static final class Catalog {
        private final Map<String,Recipe> recipes;
        private final Map<Integer,String> displayOwners;
        private final boolean savedSpecials;
        private final List<String> registryOrder;
        private final List<String> commandKeys;

        public Catalog(List<Recipe> recipes) throws ProtocolException {
            this(recipes, false);
        }

        // Only the authenticated full stock loader can resolve saved keys with no display.
        static Catalog verifiedStock(List<Recipe> recipes) throws ProtocolException {
            return new Catalog(recipes, true);
        }

        private Catalog(List<Recipe> recipes, boolean savedSpecials) throws ProtocolException {
            var names = new HashMap<String,Recipe>();
            var displays = new HashMap<Integer,String>();
            var allEntries = new ArrayList<Entry>();
            for (var recipe : recipes) {
                if (names.put(recipe.key(), recipe) != null) throw new IllegalArgumentException("Duplicate recipe key");
                for (var entry : recipe.displays()) {
                    if (displays.put(entry.displayId(),recipe.key()) != null) throw new IllegalArgumentException("Duplicate recipe display ID");
                    allEntries.add(entry.flags(false,false));
                    if (allEntries.size()>MAX_ENTRIES) throw new ProtocolException("Recipe catalog exceeds wire capacity");
                }
            }
            // Prevalidate the full registered catalog, including per-entry registry-neutral shapes
            // and shared wire budgets. This never looks up an untrusted client's ID in game assets.
            writeAdd(new Add(allEntries,true));
            this.recipes=Map.copyOf(names);
            displayOwners=Map.copyOf(displays);
            this.savedSpecials=savedSpecials;
            registryOrder=recipes.stream().map(Recipe::key).toList();
            commandKeys=recipes.stream().filter(r->!r.special()).map(Recipe::key).sorted().toList();
        }
    }

    public PlayerRecipeBook(Catalog catalog) {
        this.catalog = Objects.requireNonNull(catalog);
        Arrays.fill(tabs, new PlayRecipePackets.BookTab(false,false));
    }

    /**
     * Bind already decoded known/highlight keys for this catalog; no save file or resource loading.
     * Preserve first occurrence order and allow a known catalog key to be highlighted separately,
     * as the original read processes its lists independently.
     */
    public static PlayerRecipeBook fromDecoded(Catalog catalog, List<String> known, List<String> highlighted,
                                                PlayRecipePackets.BookSettings settings) {
        var book=new PlayerRecipeBook(catalog);
        for (String raw : known) {
            String key=canonical(raw);
            if (catalog.recipes.containsKey(key)) book.known.add(key);
        }
        for (String raw : highlighted) {
            String key=canonical(raw);
            if (catalog.recipes.containsKey(key)) book.highlighted.add(key);
        }
        book.tabs[0]=settings.crafting();
        book.tabs[1]=settings.furnace();
        book.tabs[2]=settings.blastFurnace();
        book.tabs[3]=settings.smoker();
        return book;
    }

    /**
     * Bind a saved book to the owner catalog. Only a complete verified stock catalog
     * can treat an unresolved ID as absent, rather than outside a partial catalog.
     */
    public static Optional<PlayerRecipeBook> fromSaved(Catalog catalog, CompoundTag player) {
        Objects.requireNonNull(catalog);
        if (!(player.children().get("recipeBook") instanceof CompoundTag saved))
            return catalog.savedSpecials && player.children().containsKey("recipeBook")
                    ? Optional.of(new PlayerRecipeBook(catalog)) : Optional.empty();
        if(catalog.savedSpecials)return Optional.of(loadStock(catalog,saved));
        var known = savedKeys(catalog, saved.children().get("recipes"));
        var highlighted = savedKeys(catalog, saved.children().get("toBeDisplayed"));
        var settings = savedSettings(saved);
        if (known.isEmpty() || highlighted.isEmpty() || settings.isEmpty()) return Optional.empty();
        return Optional.of(fromDecoded(catalog, known.orElseThrow(), highlighted.orElseThrow(), settings.orElseThrow()));
    }

    private static PlayerRecipeBook loadStock(Catalog catalog,CompoundTag saved) {
        var fields=saved.children();
        if(!(fields.get("recipes") instanceof ListTag known)||!(fields.get("toBeDisplayed") instanceof ListTag highlighted))
            return new PlayerRecipeBook(catalog);
        var tabs=new ArrayList<BookTab>(4);
        for(int i=0;i<TAB_KEYS.size();i+=2)
            tabs.add(new BookTab(flag(fields.get(TAB_KEYS.get(i))).orElse(false),
                    flag(fields.get(TAB_KEYS.get(i+1))).orElse(false)));
        return fromDecoded(catalog,stockKeys(catalog,known),stockKeys(catalog,highlighted),
                new BookSettings(tabs.get(0),tabs.get(1),tabs.get(2),tabs.get(3)));
    }

    private static List<String> stockKeys(Catalog catalog,ListTag entries) {
        var keys=new ArrayList<String>();
        for(var value:entries.elements()) {
            if(!(value instanceof StringTag key))continue;
            String id;
            try{id=canonical(key.value());}
            catch(IllegalArgumentException invalid){continue;}
            if(catalog.recipes.containsKey(id))keys.add(id);
            else System.getLogger(PlayerRecipeBook.class.getName()).log(System.Logger.Level.WARNING,
                    "Tried to load unrecognized recipe: ResourceKey[minecraft:recipe / {0}] removed now.",id);
        }
        return List.copyOf(keys);
    }

    private static Optional<List<String>> savedKeys(Catalog catalog, Tag field) {
        if (!(field instanceof ListTag entries)) return Optional.empty();
        var keys = new ArrayList<String>();
        for (Tag value : entries.elements()) {
            if (!(value instanceof StringTag key)) return Optional.empty();
            String id;
            try {
                id = canonical(key.value());
            } catch (IllegalArgumentException invalid) {
                return Optional.empty();
            }
            var recipe = catalog.recipes.get(id);
            if (recipe == null || (recipe.displays().isEmpty() && !(catalog.savedSpecials && recipe.special())))
                return Optional.empty();
            keys.add(id);
        }
        return Optional.of(keys);
    }

    static Optional<BookSettings> savedSettings(CompoundTag saved) {
        var fields = saved.children();
        for (String name : fields.keySet())
            if (!name.equals("recipes") && !name.equals("toBeDisplayed") && !TAB_KEYS.contains(name)) return Optional.empty();

        var tabs = new ArrayList<BookTab>(4);
        for (int i = 0; i < TAB_KEYS.size(); i += 2) {
            var open = flag(fields.get(TAB_KEYS.get(i)));
            var filtering = flag(fields.get(TAB_KEYS.get(i + 1)));
            if (open.isEmpty() || filtering.isEmpty()) return Optional.empty();
            tabs.add(new BookTab(open.orElseThrow(), filtering.orElseThrow()));
        }
        return Optional.of(new BookSettings(tabs.get(0), tabs.get(1), tabs.get(2), tabs.get(3)));
    }

    private static Optional<Boolean> flag(Tag value) {
        return switch (value) {
            case null -> Optional.of(false); // Packed omits false.
            case ByteTag x -> Optional.of(x.value() != 0);
            case ShortTag x -> Optional.of(x.value() != 0);
            case IntTag x -> Optional.of(x.value() != 0);
            case LongTag x -> Optional.of(x.value() != 0);
            case FloatTag x -> Optional.of(x.value() != 0.0f);
            case DoubleTag x -> Optional.of(x.value() != 0.0);
            default -> Optional.empty();
        };
    }

    /** Client settings and seen requests never teach a recipe or award crafting results. */
    public void accept(ChangeSettings change) { tabs[change.tab().ordinal()] = change.setting(); }

    public void accept(Seen seen) {
        String owner=catalog.displayOwners.get(seen.displayId());
        if (owner!=null) highlighted.remove(owner);
    }

    public boolean knows(String key) {
        String id=canonical(key);
        return catalog.recipes.containsKey(id)?known.contains(id):goneKnown.contains(id);
    }
    public boolean highlighted(String key) { return highlighted.contains(canonical(key)); }

    /** Native RecipeCraftingHolder.setRecipeUsed: special recipes bypass the book;
     * ordinary recipes use the same registered identity as the admitted recipe book. */
    public boolean usableForLimitedCrafting(String key) {
        String id=canonical(key);
        var recipe=catalog.recipes.get(id);
        return recipe!=null&&(recipe.special()||known.contains(id));
    }

    /** Registered recipes eligible for the stock recipe command. */
    public List<String> commandKeys() {
        return catalog.commandKeys;
    }

    /** Wildcard take also visits known special rows (they have no displays). */
    public List<String> wildcardKeys(){return catalog.registryOrder;}

    public boolean commandEligible(String key) {
        var recipe = catalog.recipes.get(canonical(key));
        return recipe != null && !recipe.special();
    }

    public PlayRecipePackets.BookSettings settings() {
        return new PlayRecipePackets.BookSettings(tabs[0],tabs[1],tabs[2],tabs[3]);
    }

    public Add snapshot() {
        var entries=new ArrayList<Entry>();
        for (String key : known) {
            for (Entry entry : catalog.recipes.get(key).displays()) entries.add(entry.flags(false,highlighted.contains(key)));
        }
        return new Add(entries,true);
    }

    /** Pack the detached book resolved against this catalog, without reading or writing a player file. */
    public CompoundTag pack() {
        // Calx packs its compound with JavaHashMap, including when tab flags share a bucket.
        var fields=new HashMap<String,Tag>(16);
        fields.put("recipes",recipeKeys(known,goneKnown));
        fields.put("toBeDisplayed",recipeKeys(highlighted,goneHighlighted));
        for (int tab=0;tab<tabs.length;tab++) {
            if (tabs[tab].open()) fields.put(TAB_KEYS.get(tab*2),new ByteTag((byte)1));
            if (tabs[tab].filtering()) fields.put(TAB_KEYS.get(tab*2+1),new ByteTag((byte)1));
        }
        return new CompoundTag(fields);
    }

    private static ListTag recipeKeys(LinkedHashSet<String> active, LinkedHashSet<String> gone) {
        var tags=new ArrayList<Tag>(active.size()+gone.size());
        for(String key:active) tags.add(new StringTag(key));
        for(String key:gone) tags.add(new StringTag(key));
        return new ListTag(tags.isEmpty()?0:8,tags);
    }

    /** Switch an already resolved book to an owner-supplied catalog without teaching or forgetting keys. */
    public PlayerRecipeBook reloaded(Catalog next) {
        var book=new PlayerRecipeBook(next);
        System.arraycopy(tabs,0,book.tabs,0,tabs.length);
        switchCatalog(next,known,book.known,book.goneKnown);
        switchCatalog(next,goneKnown,book.known,book.goneKnown);
        switchCatalog(next,highlighted,book.highlighted,book.goneHighlighted);
        switchCatalog(next,goneHighlighted,book.highlighted,book.goneHighlighted);
        return book;
    }

    private static void switchCatalog(Catalog next, LinkedHashSet<String> keys, LinkedHashSet<String> active,
                                      LinkedHashSet<String> gone) {
        for(String key:keys) (next.recipes.containsKey(key)?active:gone).add(key);
    }

    /** Original initial recipe-book sequence: all four settings followed by a replacing book. */
    public List<byte[]> initialPackets() throws ProtocolException {
        return List.of(PlayRecipePackets.writeBookSettings(settings()), writeAdd(snapshot()));
    }

    /** Owner-only: learns non-special unknown recipe keys in request order and highlights every display. */
    public Optional<Add> grant(List<String> keys) {return grant(keys,ignored->{});}

    /** The owner fires each RECIPE_UNLOCKED before the next row and before
     * this batch's packet. A reward may learn another recipe in a nested batch. */
    public Optional<Add> grant(List<String> keys,java.util.function.Consumer<String> learned) {
        Objects.requireNonNull(learned);
        var entries=new ArrayList<Entry>();
        for (String raw : keys) {
            String key=canonical(raw);
            var recipe=catalog.recipes.get(key);
            if (recipe==null || recipe.special() || !known.add(key)) continue;
            highlighted.add(key);
            for (Entry entry : recipe.displays()) entries.add(entry.flags(recipe.notifyOnGrant(),true));
            learned.accept(key);
        }
        return entries.isEmpty()?Optional.empty():Optional.of(new Add(entries,false));
    }

    /** Record an owner-confirmed crafted result whose recipe disappeared after it filled the result slot. */
    public boolean learnRemovedResult(String key, boolean special) {
        if (special) return false;
        String id=canonical(key);
        if (catalog.recipes.containsKey(id) || !goneKnown.add(id)) return false;
        goneHighlighted.add(id);
        return true;
    }

    /** Owner-only: known, highlight and all sibling display IDs are removed in request order. */
    public Optional<Remove> remove(List<String> keys) {
        var entries=new ArrayList<Integer>();
        for (String raw : keys) {
            String key=canonical(raw);
            if (!known.remove(key)) continue;
            highlighted.remove(key);
            for (Entry entry : catalog.recipes.get(key).displays()) entries.add(entry.displayId());
        }
        return entries.isEmpty()?Optional.empty():Optional.of(new Remove(entries));
    }

    private static String canonical(String key) {
        try {
            String id=ConfigurationPackets.id(Objects.requireNonNull(key));
            if (id.length()>PlayPacketSupport.MAX_STRING) throw new IllegalArgumentException("Recipe key exceeds identifier budget");
            return id;
        } catch (ProtocolException ex) {
            throw new IllegalArgumentException("Invalid recipe key",ex);
        }
    }
}
