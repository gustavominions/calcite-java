package calcite.wire;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Typed protocol 779 recipe-book deltas. Whole settings remain in {@link PlayRecipePackets}. */
public final class PlayRecipeBookPackets {
    private static final int CHANGE = id(SERVERBOUND, "recipe_book_change_settings"), SEEN = id(SERVERBOUND, "recipe_book_seen_recipe"),
            ADD = id(CLIENTBOUND, "recipe_book_add"), REMOVE = id(CLIENTBOUND, "recipe_book_remove");
    static final int MAX_ENTRIES = 8192;
    static final int MAX_HOLDERS = 8192;
    private static final int MAX_SLOTS = 128, MAX_NESTING = 8;
    private static final int MAX_STEW_EFFECTS = 16;
    private static final int SUSPICIOUS_STEW = 1518, SUSPICIOUS_STEW_EFFECTS = 56;
    private PlayRecipeBookPackets() {}

    public enum Tab { CRAFTING, FURNACE, BLAST_FURNACE, SMOKER;
        private static final Tab[] BY_ID = values(); }
    public enum Category {
        CRAFTING_BUILDING_BLOCKS, CRAFTING_REDSTONE, CRAFTING_EQUIPMENT, CRAFTING_MISC,
        FURNACE_FOOD, FURNACE_BLOCKS, FURNACE_MISC, BLAST_FURNACE_BLOCKS, BLAST_FURNACE_MISC,
        SMOKER_FOOD, STONECUTTER, SMITHING, CAMPFIRE;
        private static final Category[] BY_ID = values();
    }

    public record ChangeSettings(Tab tab, PlayRecipePackets.BookTab setting) {
        public ChangeSettings { Objects.requireNonNull(tab); Objects.requireNonNull(setting); }
    }
    /** Signed display ID on the protocol. An unknown/negative display is a no-op for a book. */
    public record Seen(int displayId) {}
    public record Remove(List<Integer> displays) { public Remove { displays = List.copyOf(displays); } }

    public sealed interface Ingredient permits Items, NamedTag {}
    public record Items(List<Integer> itemIds) implements Ingredient { public Items { itemIds = List.copyOf(itemIds); } }
    public record NamedTag(String id) implements Ingredient { public NamedTag { Objects.requireNonNull(id); } }

    public sealed interface Slot permits SimpleSlot, Item, Stack, IngredientSlot, Composite,
            WithAnyPotion, OnlyWithComponent, Dyed, SmithingTrim, StewStack {}
    public enum SimpleSlot implements Slot { EMPTY, ANY_FUEL }
    public record Item(int itemId) implements Slot {}
    /** Component-free item template. */
    public record Stack(int itemId, int count) implements Slot {}
    public record StewEffect(int effectId, int duration) {}
    /** Stock suspicious-stew preview with only the effect-list component added. */
    public record StewStack(int count, List<StewEffect> effects) implements Slot {
        public StewStack { effects = List.copyOf(effects); }
    }
    public record IngredientSlot(Ingredient ingredient) implements Slot {
        public IngredientSlot { Objects.requireNonNull(ingredient); }
    }
    public record Composite(List<Slot> choices) implements Slot { public Composite { choices = List.copyOf(choices); } }
    public record WithAnyPotion(Slot input) implements Slot {
        public WithAnyPotion { Objects.requireNonNull(input); }
    }
    public record OnlyWithComponent(Slot input, int componentId) implements Slot {
        public OnlyWithComponent { Objects.requireNonNull(input); }
    }
    public record Dyed(Slot dyes, Slot target) implements Slot {
        public Dyed { Objects.requireNonNull(dyes); Objects.requireNonNull(target); }
    }

    /** The stock trim preview refers to a synchronized pattern; it does not apply a trim. */
    public record SmithingTrim(Slot base, Slot material, int patternId) implements Slot {
        public SmithingTrim { Objects.requireNonNull(base); Objects.requireNonNull(material); }
    }

    public sealed interface Display permits Shapeless, Shaped, Furnace, Stonecutter, SmithingDisplay {}
    public record Shapeless(List<Slot> ingredients, Slot result, Slot station) implements Display {
        public Shapeless { ingredients = List.copyOf(ingredients); Objects.requireNonNull(result); Objects.requireNonNull(station); }
    }
    public record Shaped(int width, int height, List<Slot> cells, Slot result, Slot station) implements Display {
        public Shaped { cells = List.copyOf(cells); Objects.requireNonNull(result); Objects.requireNonNull(station); }
    }
    public record Furnace(Slot ingredient, Slot fuel, Slot result, Slot station, int duration, float experience) implements Display {
        public Furnace { Objects.requireNonNull(ingredient); Objects.requireNonNull(fuel); Objects.requireNonNull(result); Objects.requireNonNull(station); }
    }
    public record Stonecutter(Slot ingredient, Slot result, Slot station) implements Display {
        public Stonecutter { Objects.requireNonNull(ingredient); Objects.requireNonNull(result); Objects.requireNonNull(station); }
    }

    public record SmithingDisplay(Slot template, Slot base, Slot addition, Slot result, Slot station) implements Display {
        public SmithingDisplay {
            Objects.requireNonNull(template); Objects.requireNonNull(base); Objects.requireNonNull(addition);
            Objects.requireNonNull(result); Objects.requireNonNull(station);
        }
    }

    public record Entry(int displayId, Display display, OptionalInt group, Category category,
                        Optional<List<Ingredient>> placement, boolean notification, boolean highlighted) {
        public Entry {
            Objects.requireNonNull(display); Objects.requireNonNull(group); Objects.requireNonNull(category);
            placement = placement.map(List::copyOf);
        }

        public Entry flags(boolean notification, boolean highlighted) {
            return new Entry(displayId, display, group, category, placement, notification, highlighted);
        }
    }

    public record Add(List<Entry> entries, boolean replace) {
        public Add { entries = List.copyOf(entries); }
    }

    public static byte[] writeChange(ChangeSettings setting) {
        return new PacketWriter(4).varInt(CHANGE).varInt(setting.tab().ordinal())
                .bool(setting.setting().open()).bool(setting.setting().filtering()).toByteArray();
    }

    public static ChangeSettings readChange(byte[] body) throws ProtocolException {
        var r = expect(body, CHANGE);
        int ordinal = r.varInt();
        if (ordinal < 0 || ordinal >= Tab.BY_ID.length) throw new ProtocolException("Unknown recipe book tab");
        var result = new ChangeSettings(Tab.BY_ID[ordinal], new PlayRecipePackets.BookTab(r.bool(), r.bool()));
        r.finish();
        return result;
    }

    public static byte[] writeSeen(Seen seen) { return new PacketWriter(6).varInt(SEEN).varInt(seen.displayId()).toByteArray(); }

    public static Seen readSeen(byte[] body) throws ProtocolException {
        var r = expect(body, SEEN);
        var result = new Seen(r.varInt());
        r.finish();
        return result;
    }

    public static byte[] writeRemove(Remove remove) throws ProtocolException {
        var w = new PacketWriter().varInt(REMOVE).varInt(bounded(remove.displays().size(), MAX_ENTRIES));
        for (int id : remove.displays()) w.varInt(nonnegative(id));
        return finish(w);
    }

    public static Remove readRemove(byte[] body) throws ProtocolException {
        var r = expect(body, REMOVE);
        int n = count(r, MAX_ENTRIES, 1);
        var ids = new ArrayList<Integer>(n);
        for (int i=0; i<n; i++) ids.add(nonnegative(r.varInt()));
        r.finish();
        return new Remove(ids);
    }

    public static byte[] writeAdd(Add add) throws ProtocolException {
        var w = new PacketWriter().varInt(ADD).varInt(bounded(add.entries().size(), MAX_ENTRIES));
        writeEntries(w,add.entries());
        return finish(w.bool(add.replace()));
    }

    /** Projects trusted, typed displays into the entry section used by the prepared join packets. */
    public static PlayRecipePackets.BookAdd packAdd(Add add) throws ProtocolException {
        int count = bounded(add.entries().size(),MAX_ENTRIES);
        var header = new PacketWriter().varInt(ADD).varInt(count);
        var body = new PacketWriter();
        writeEntries(body,add.entries());
        if (header.size()+body.size()+1 > MAX_PAYLOAD) throw new ProtocolException("Recipe-book packet over budget");
        return new PlayRecipePackets.BookAdd(new PlayRecipePackets.RegistryEntries(count,body.toByteArray()),add.replace());
    }

    private static void writeEntries(PacketWriter w, List<Entry> entries) throws ProtocolException {
        var budget = new EntryBudget();
        var ids = new HashSet<Integer>();
        for (var entry : entries) {
            if (!ids.add(entry.displayId())) throw new ProtocolException("Duplicate recipe display ID");
            w.varInt(nonnegative(entry.displayId()));
            writeDisplay(w, entry.display(), budget);
            int group = entry.group().isPresent() ? nonnegative(entry.group().getAsInt()) : -1;
            if (group == Integer.MAX_VALUE) throw new ProtocolException("Recipe display group overflow");
            w.varInt(group+1).varInt(entry.category().ordinal()).bool(entry.placement().isPresent());
            if (entry.placement().isPresent()) {
                var placement = entry.placement().orElseThrow();
                w.varInt(bounded(placement.size(), MAX_SLOTS));
                for (var ingredient : placement) writeIngredient(w, ingredient, budget);
            }
            w.u8((entry.notification() ? 1 : 0) | (entry.highlighted() ? 2 : 0));
            if (w.size() > MAX_PAYLOAD) throw new ProtocolException("Recipe-book packet over budget");
        }
    }

    public static Add readAdd(byte[] body) throws ProtocolException {
        var r = expect(body, ADD);
        int n = count(r, MAX_ENTRIES, 8);
        var entries = new ArrayList<Entry>(n);
        var ids = new HashSet<Integer>();
        var budget = new EntryBudget();
        for (int i=0; i<n; i++) {
            int display = nonnegative(r.varInt());
            if (!ids.add(display)) throw new ProtocolException("Duplicate recipe display ID");
            var shapes = readDisplay(r, budget);
            int group = nonnegative(r.varInt());
            int category = nonnegative(r.varInt());
            if (category >= Category.BY_ID.length) throw new ProtocolException("Unknown stock recipe category");
            Optional<List<Ingredient>> placement = Optional.empty();
            if (r.bool()) {
                int slots = count(r, MAX_SLOTS, 1);
                var values = new ArrayList<Ingredient>(slots);
                for (int j=0; j<slots; j++) values.add(readIngredient(r, budget));
                placement = Optional.of(values);
            }
            int flags = r.u8();
            if ((flags & ~3) != 0) throw new ProtocolException("Unknown recipe display flags");
            entries.add(new Entry(display, shapes, group == 0 ? OptionalInt.empty() : OptionalInt.of(group-1),
                    Category.BY_ID[category], placement, (flags&1)!=0, (flags&2)!=0));
        }
        var value = new Add(entries, r.bool());
        r.finish();
        return value;
    }

    private static void writeDisplay(PacketWriter w, Display display, EntryBudget budget) throws ProtocolException {
        switch (display) {
            case Shapeless v -> { w.varInt(0); writeSlots(w,v.ingredients(),budget,0); writeSlot(w,v.result(),budget,0); writeSlot(w,v.station(),budget,0); }
            case Shaped v -> {
                area(v.width(),v.height(),v.cells().size());
                w.varInt(1).varInt(v.width()).varInt(v.height());
                writeSlots(w,v.cells(),budget,0); writeSlot(w,v.result(),budget,0); writeSlot(w,v.station(),budget,0);
            }
            case Furnace v -> {
                w.varInt(2);
                writeSlot(w,v.ingredient(),budget,0); writeSlot(w,v.fuel(),budget,0); writeSlot(w,v.result(),budget,0); writeSlot(w,v.station(),budget,0);
                w.varInt(v.duration()).f32(v.experience());
            }
            case Stonecutter v -> {
                w.varInt(3);
                writeSlot(w,v.ingredient(),budget,0); writeSlot(w,v.result(),budget,0); writeSlot(w,v.station(),budget,0);
            }
            case SmithingDisplay v -> {
                w.varInt(4);
                writeSlot(w,v.template(),budget,0); writeSlot(w,v.base(),budget,0); writeSlot(w,v.addition(),budget,0);
                writeSlot(w,v.result(),budget,0); writeSlot(w,v.station(),budget,0);
            }
        }
    }

    private static Display readDisplay(PacketReader r, EntryBudget budget) throws ProtocolException {
        return switch (r.varInt()) {
            case 0 -> new Shapeless(readSlots(r,budget,0), readSlot(r,budget,0), readSlot(r,budget,0));
            case 1 -> {
                int width=r.varInt(), height=r.varInt();
                var slots=readSlots(r,budget,0);
                area(width,height,slots.size());
                yield new Shaped(width,height,slots,readSlot(r,budget,0),readSlot(r,budget,0));
            }
            case 2 -> new Furnace(readSlot(r,budget,0), readSlot(r,budget,0), readSlot(r,budget,0), readSlot(r,budget,0), r.varInt(), r.f32());
            case 3 -> new Stonecutter(readSlot(r,budget,0), readSlot(r,budget,0), readSlot(r,budget,0));
            case 4 -> new SmithingDisplay(readSlot(r,budget,0), readSlot(r,budget,0), readSlot(r,budget,0),
                    readSlot(r,budget,0), readSlot(r,budget,0));
            default -> throw new ProtocolException("Unsupported recipe display kind");
        };
    }

    private static void area(int width, int height, int cells) throws ProtocolException {
        if (width < 1 || height < 1 || (long)width*height != cells) throw new ProtocolException("Invalid shaped recipe size");
    }

    private static void writeSlots(PacketWriter w, List<Slot> slots, EntryBudget budget, int depth) throws ProtocolException {
        w.varInt(bounded(slots.size(), MAX_SLOTS));
        for (var slot : slots) writeSlot(w,slot,budget,depth);
    }

    private static List<Slot> readSlots(PacketReader r, EntryBudget budget, int depth) throws ProtocolException {
        int n = count(r,MAX_SLOTS,1);
        var list = new ArrayList<Slot>(n);
        for (int i=0; i<n; i++) list.add(readSlot(r,budget,depth));
        return list;
    }

    private static void writeSlot(PacketWriter w, Slot slot, EntryBudget budget, int depth) throws ProtocolException {
        budget.take(1);
        if (depth > MAX_NESTING) throw new ProtocolException("Recipe display nesting exceeds budget");
        switch (slot) {
            case SimpleSlot v -> w.varInt(v.ordinal());
            case WithAnyPotion v -> { w.varInt(2); writeSlot(w,v.input(),budget,depth+1); }
            case OnlyWithComponent v -> {
                w.varInt(3); writeSlot(w,v.input(),budget,depth+1); w.varInt(nonnegative(v.componentId()));
            }
            case Item v -> w.varInt(4).varInt(nonnegative(v.itemId()));
            case Stack v -> w.varInt(5).varInt(nonnegative(v.itemId())).varInt(positive(v.count())).varInt(0).varInt(0);
            case StewStack v -> {
                int size = bounded(v.effects().size(),MAX_STEW_EFFECTS);
                budget.take(size);
                w.varInt(5).varInt(SUSPICIOUS_STEW).varInt(positive(v.count()))
                        .varInt(1).varInt(0).varInt(SUSPICIOUS_STEW_EFFECTS).varInt(size);
                for (var effect : v.effects()) w.varInt(nonnegative(effect.effectId())).varInt(effect.duration());
            }
            case IngredientSlot v -> { w.varInt(6); writeIngredient(w,v.ingredient(),budget); }
            case Dyed v -> {
                w.varInt(7); writeSlot(w,v.dyes(),budget,depth+1); writeSlot(w,v.target(),budget,depth+1);
            }
            case SmithingTrim v -> {
                int patternId = nonnegative(v.patternId());
                if (patternId == Integer.MAX_VALUE) throw new ProtocolException("Trim pattern holder overflow");
                w.varInt(8); writeSlot(w,v.base(),budget,depth+1); writeSlot(w,v.material(),budget,depth+1);
                w.varInt(patternId+1);
            }
            case Composite v -> { w.varInt(10); writeSlots(w,v.choices(),budget,depth+1); }
        }
    }

    private static Slot readSlot(PacketReader r, EntryBudget budget, int depth) throws ProtocolException {
        budget.take(1);
        if (depth > MAX_NESTING) throw new ProtocolException("Recipe display nesting exceeds budget");
        return switch (r.varInt()) {
            case 0 -> SimpleSlot.EMPTY;
            case 1 -> SimpleSlot.ANY_FUEL;
            case 2 -> new WithAnyPotion(readSlot(r,budget,depth+1));
            case 3 -> new OnlyWithComponent(readSlot(r,budget,depth+1),nonnegative(r.varInt()));
            case 4 -> new Item(nonnegative(r.varInt()));
            case 5 -> readTemplate(r,budget);
            case 6 -> new IngredientSlot(readIngredient(r,budget));
            case 7 -> new Dyed(readSlot(r,budget,depth+1),readSlot(r,budget,depth+1));
            case 8 -> {
                var base = readSlot(r,budget,depth+1);
                var material = readSlot(r,budget,depth+1);
                int holder = nonnegative(r.varInt());
                if (holder == 0) throw new ProtocolException("Inline trim patterns are not supported");
                yield new SmithingTrim(base,material,holder-1);
            }
            case 10 -> new Composite(readSlots(r,budget,depth+1));
            default -> throw new ProtocolException("Unsupported stock recipe slot display kind");
        };
    }

    private static Slot readTemplate(PacketReader r, EntryBudget budget) throws ProtocolException {
        int item = nonnegative(r.varInt()), units = positive(r.varInt());
        int added = r.varInt(), removed = r.varInt();
        if (added == 0 && removed == 0) return new Stack(item,units);
        if (item != SUSPICIOUS_STEW || added != 1 || removed != 0 || r.varInt() != SUSPICIOUS_STEW_EFFECTS)
            throw new ProtocolException("Unsupported recipe template patch");
        int size = count(r,MAX_STEW_EFFECTS,2);
        budget.take(size);
        var effects = new ArrayList<StewEffect>(size);
        for (int i=0;i<size;i++) effects.add(new StewEffect(nonnegative(r.varInt()),r.varInt()));
        return new StewStack(units,effects);
    }

    static PlayRecipePackets.RegistryEntries stonecutterEntries(List<StockRecipeUpdate.Stonecutting> cuts)
            throws ProtocolException {
        var out = new PacketWriter();
        var budget = new EntryBudget();
        for (var cut : cuts) {
            if (cut.result().itemId() <= 0) throw new ProtocolException("stock stonecutter result must not be air");
            writeIngredient(out, cut.input(), budget);
            writeSlot(out, cut.result(), budget, 0);
            if (out.size() > MAX_PAYLOAD) throw new ProtocolException("stonecutter recipes exceed wire budget");
        }
        return new PlayRecipePackets.RegistryEntries(cuts.size(), out.toByteArray());
    }

    private static void writeIngredient(PacketWriter w, Ingredient ingredient, EntryBudget budget) throws ProtocolException {
        switch (ingredient) {
            case Items items -> {
                int n = bounded(items.itemIds().size(),MAX_HOLDERS);
                budget.take(n+1);
                w.varInt(n+1);
                for (int item : items.itemIds()) w.varInt(nonnegative(item));
            }
            case NamedTag v -> {
                budget.take(1);
                String key=ConfigurationPackets.id(v.id());
                if (key.length()>MAX_STRING || w.size()+key.length()>MAX_PAYLOAD) throw new ProtocolException("Recipe ingredient resource exceeds budget");
                w.varInt(0).string(key,MAX_STRING);
            }
        }
    }

    private static Ingredient readIngredient(PacketReader r, EntryBudget budget) throws ProtocolException {
        int n = r.count(MAX_HOLDERS+1);
        budget.take(Math.max(1,n));
        if (n==0) return new NamedTag(ConfigurationPackets.id(r.string(MAX_STRING)));
        if (n-1>r.remaining()) throw new ProtocolException("Truncated recipe ingredient holder list");
        var items=new ArrayList<Integer>(n-1);
        for (int i=1; i<n; i++) items.add(nonnegative(r.varInt()));
        return new Items(items);
    }

    private static int nonnegative(int v) throws ProtocolException {
        if (v<0) throw new ProtocolException("Negative recipe registry/display ID");
        return v;
    }

    private static int positive(int v) throws ProtocolException {
        if (v<1) throw new ProtocolException("Nonpositive recipe template count");
        return v;
    }

    private static int bounded(int n,int max) throws ProtocolException {
        if (n>max) throw new ProtocolException("Recipe book list exceeds budget");
        return n;
    }

    private static final class EntryBudget {
        private int left=131_072;
        void take(int count) throws ProtocolException {
            if (count>left) throw new ProtocolException("Recipe book nested values over budget");
            left-=count;
        }
    }
}
