package calcite.wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Registry-neutral wire part of the two recipe synchronization formats in the pinned Calx server. */
public final class PlayRecipePackets {
    private static final int UPDATE = id(CLIENTBOUND,"update_recipes");
    private static final int SETTINGS = id(CLIENTBOUND,"recipe_book_settings");
    private static final int ADD = id(CLIENTBOUND,"recipe_book_add");
    private static final int MAX_ENTRIES = 65536;
    private PlayRecipePackets() {}

    public record ItemSet(String key, List<Integer> itemIds) {
        public ItemSet { Objects.requireNonNull(key); itemIds = List.copyOf(itemIds); }
    }
    /**
     * Body following the entry count. The caller's registry-aware serializer must produce it;
     * component, item, and tag IDs are not inferred here. Never feed untrusted opaque bytes.
     */
    public record RegistryEntries(int count, byte[] contents) {
        public RegistryEntries {
            if (count < 0 || count > MAX_ENTRIES || contents.length > MAX_PAYLOAD ||
                    (count == 0) != (contents.length == 0)) throw new IllegalArgumentException("invalid registry-entry body");
            contents = contents.clone();
        }
        @Override public byte[] contents() { return contents.clone(); }
        public static RegistryEntries empty() { return new RegistryEntries(0, new byte[0]); }
        private void writeTo(PacketWriter w) { w.varInt(count).raw(contents); }
    }
    public record Update(List<ItemSet> itemSets, RegistryEntries stonecutter) {
        public Update { itemSets = List.copyOf(itemSets); Objects.requireNonNull(stonecutter); }
    }
    public record BookTab(boolean open, boolean filtering) {}
    public record BookSettings(BookTab crafting, BookTab furnace, BookTab blastFurnace, BookTab smoker) {
        public BookSettings {
            Objects.requireNonNull(crafting); Objects.requireNonNull(furnace);
            Objects.requireNonNull(blastFurnace); Objects.requireNonNull(smoker);
        }
    }
    public record BookAdd(RegistryEntries entries, boolean replace) {
        public BookAdd { Objects.requireNonNull(entries); }
    }

    public static byte[] writeUpdate(Update v) throws ProtocolException {
        var w = new PacketWriter().varInt(UPDATE);
        writeItemSets(w, v.itemSets());
        v.stonecutter().writeTo(w);
        return finish(w);
    }

    static void writeItemSets(PacketWriter w, List<ItemSet> itemSets) throws ProtocolException {
        if (itemSets.size() > MAX_ENTRIES) throw new ProtocolException("too many item sets");
        w.varInt(itemSets.size());
        for (ItemSet itemSet : itemSets) {
            String key = ConfigurationPackets.id(itemSet.key());
            if (key.length() > MAX_STRING || itemSet.itemIds().size() > MAX_ENTRIES) throw new ProtocolException("item set exceeds wire budget");
            w.string(key,MAX_STRING).varInt(itemSet.itemIds().size());
            for (int n : itemSet.itemIds()) w.varInt(n);
            if (w.size() > MAX_PAYLOAD) throw new ProtocolException("recipe property sets exceed wire budget");
        }
    }
    public static Update readUpdate(byte[] body) throws ProtocolException {
        var r = expect(body,UPDATE);
        int n = count(r,MAX_ENTRIES,2);
        var sets = new ArrayList<ItemSet>(Math.min(n, 256));
        for (int i = 0; i < n; i++) {
            String key = ConfigurationPackets.id(r.string(MAX_STRING));
            int k = count(r,MAX_ENTRIES,1);
            var values = new ArrayList<Integer>(Math.min(k,256));
            for (int j = 0; j < k; j++) values.add(r.varInt());
            sets.add(new ItemSet(key,values));
        }
        // Upstream Stonecutting.read also supports only empty data without registry access.
        if (r.varInt() != 0) throw new ProtocolException("the stonecutter's recipes are read with the registries");
        r.finish(); return new Update(sets, RegistryEntries.empty());
    }

    public static byte[] writeBookSettings(BookSettings v) {
        var w = new PacketWriter(10).varInt(SETTINGS);
        tab(w,v.crafting()); tab(w,v.furnace()); tab(w,v.blastFurnace()); tab(w,v.smoker());
        return w.toByteArray();
    }
    public static BookSettings readBookSettings(byte[] p) throws ProtocolException {
        var r = expect(p,SETTINGS); var value = new BookSettings(tab(r),tab(r),tab(r),tab(r));
        r.finish(); return value;
    }
    private static void tab(PacketWriter w, BookTab v) { w.bool(v.open()).bool(v.filtering()); }
    private static BookTab tab(PacketReader r) throws ProtocolException { return new BookTab(r.bool(),r.bool()); }

    public static byte[] writeBookAdd(BookAdd value) throws ProtocolException {
        var w = new PacketWriter().varInt(ADD); value.entries().writeTo(w); w.bool(value.replace());
        return finish(w);
    }
    public static BookAdd readBookAdd(byte[] p) throws ProtocolException {
        var r = expect(p,ADD);
        if (r.varInt() != 0) throw new ProtocolException("the recipe book's entries are read with the registries");
        var v = new BookAdd(RegistryEntries.empty(),r.bool()); r.finish(); return v;
    }
}
