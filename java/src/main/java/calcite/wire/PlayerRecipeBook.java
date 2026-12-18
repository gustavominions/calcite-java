package calcite.wire;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.PlayRecipeBookPackets.*;

/** Detached state for one already-admitted player, bound to an owner-supplied immutable catalog. */
public final class PlayerRecipeBook {
    private final Catalog catalog;
    private final LinkedHashSet<String> known = new LinkedHashSet<>();
    private final HashSet<String> highlighted = new HashSet<>();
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

        public Catalog(List<Recipe> recipes) throws ProtocolException {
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

    /** Client settings and seen requests never teach a recipe or award crafting results. */
    public void accept(ChangeSettings change) { tabs[change.tab().ordinal()] = change.setting(); }

    public void accept(Seen seen) {
        String owner=catalog.displayOwners.get(seen.displayId());
        if (owner!=null) highlighted.remove(owner);
    }

    public boolean knows(String key) { return known.contains(canonical(key)); }
    public boolean highlighted(String key) { return highlighted.contains(canonical(key)); }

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

    /** Original initial recipe-book sequence: all four settings followed by a replacing book. */
    public List<byte[]> initialPackets() throws ProtocolException {
        return List.of(PlayRecipePackets.writeBookSettings(settings()), writeAdd(snapshot()));
    }

    /** Owner-only: learns non-special unknown recipe keys in request order and highlights every display. */
    public Optional<Add> grant(List<String> keys) {
        var entries=new ArrayList<Entry>();
        for (String raw : keys) {
            String key=canonical(raw);
            var recipe=catalog.recipes.get(key);
            if (recipe==null || recipe.special() || !known.add(key)) continue;
            highlighted.add(key);
            for (Entry entry : recipe.displays()) entries.add(entry.flags(recipe.notifyOnGrant(),true));
        }
        return entries.isEmpty()?Optional.empty():Optional.of(new Add(entries,false));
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
