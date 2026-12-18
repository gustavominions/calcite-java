package calcite.world;

// Detached read/write ordering port from pinned Calcite storage.chunk (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.function.Consumer;

/** Compatibility validation around the ordinary, bounded RuntimePalette. */
final class ChunkNbtPalettes {
    private static final VanillaWorldRegistries WORLD = VanillaWorldRegistries.v26_4_1();
    private static final int PLAINS = WORLD.biomes().decode(new StringTag("minecraft:plains"));

    private ChunkNbtPalettes() {}

    record Parsed(CompoundTag tag, ChunkNbtSnapshot.Problem delayed) {}

    static Parsed parse(Tag input, RuntimePalette.Kind kind, String section, Consumer<String> log) {
        boolean block = kind == RuntimePalette.Kind.BLOCK_STATES;
        var registry = block ? WORLD.blockStates() : WORLD.biomes();
        int fallback = block ? 0 : PLAINS;
        if (!(input instanceof CompoundTag fields)) return new Parsed(output(new RuntimePalette(kind, registry.size(), fallback), registry), null);
        var paletteTag = fields.children().get("palette");
        if (paletteTag == null) throw unreadable(section, ChunkNbtSnapshot.missing("palette", fields), log);
        var palette = ChunkSidecarNbt.elements(paletteTag);
        if (palette == null) throw unreadable(section, "Not a list: " + ChunkSidecarNbt.render(paletteTag, false), log);
        var entryErrors = new ArrayDeque<String>();
        int[] ids = new int[palette.size()];
        for (int i = 0; i < ids.length; i++) {
            Tag item = palette.get(i);
            try {
                ids[i] = block ? block(item) : registry.decode(new StringTag(ChunkNbtSnapshot.registered(item, "worldgen/biome",
                        key -> knownBiome(new StringTag(key)))));
            } catch (IllegalArgumentException ex) {
                ids[i] = fallback;
                entryErrors.addFirst("(" + ex.getMessage() + " -> using default)");
            }
        }
        if (ids.length == 0) return broken(new ChunkNbtSnapshot.Problem("IllegalStateException", "Missing Palette entry for id 0."));
        long[] words = ChunkNbtSnapshot.longs(fields.children().get("data"));
        if (ids.length > 1) {
            int bits = Math.max(kind.minBits, Integer.SIZE - Integer.numberOfLeadingZeros(ids.length - 1));
            if (words == null) throw unreadable(section, errorsThen(entryErrors, "Missing values for non-zero storage"), log);
            BitStorage packed;
            try { packed = new BitStorage(bits, kind.entries(), words); }
            catch (IllegalArgumentException ex) { throw unreadable(section, errorsThen(entryErrors, "Failed to read PalettedContainer: " + ex.getMessage()), log); }
            int bad = -1;
            for (int i = 0; i < kind.entries(); i++) if (packed.get(i) >= ids.length) { bad = packed.get(i); break; }
            if (bad >= 0) {
                if (bits > kind.localMaxBits) throw missing(bad);
                if (!entryErrors.isEmpty()) log.accept(prefix(section) + String.join("; ", entryErrors));
                if (block) bad = firstCounted(packed, ids.length);
                return broken(missing(bad));
            }
        }
        if (!entryErrors.isEmpty()) log.accept(prefix(section) + String.join("; ", entryErrors));
        var runtime = RuntimePalette.unpack(kind, registry.size(), new RuntimePalette.DiskData(ids, words));
        return new Parsed(output(runtime, registry), null);
    }

    private static Parsed broken(ChunkNbtSnapshot.Problem issue) { return new Parsed(null, issue); }

    private static boolean knownBiome(StringTag key) {
        try { WORLD.biomes().decode(key); return true; }
        catch (IllegalArgumentException unknown) { return false; }
    }

    private static boolean knownBlock(String key) { return WORLD.definedBlock(key) != null; }

    private static int block(Tag tag) {
        String first = "Not a string";
        String second;
        if (tag instanceof StringTag) {
            try { return WORLD.blockStates().decode(new StringTag(ChunkNbtSnapshot.registered(tag, "block", ChunkNbtPalettes::knownBlock))); }
            catch (IllegalArgumentException invalid) { first = invalid.getMessage(); }
            second = "Not a map: " + ChunkSidecarNbt.render(tag, false);
        } else if (tag instanceof CompoundTag c) {
            try {
                var name = c.children().get("id");
                if (name == null) throw new IllegalArgumentException(ChunkNbtSnapshot.missing("id", c));
                var corrected = new HashMap<String, Tag>(c.children());
                corrected.put("id", new StringTag(ChunkNbtSnapshot.registered(name, "block", ChunkNbtPalettes::knownBlock)));
                return WORLD.blockStates().decode(new CompoundTag(corrected));
            } catch (IllegalArgumentException invalid) { second = invalid.getMessage(); }
        } else second = "Not a map: " + ChunkSidecarNbt.render(tag, false);
        throw new IllegalArgumentException("Failed to parse either. First: " + first + "; Second: " + second);
    }

    private static CompoundTag output(RuntimePalette palette, ChunkSectionNbt.Registry registry) {
        var data = palette.pack();
        var entries = new ArrayList<Tag>();
        for (int i : data.palette()) entries.add(registry.encode(i));
        var fields = new HashMap<String,Tag>();
        fields.put("palette", ChunkSidecarNbt.mixedList(entries));
        if (data.data() != null) fields.put("data", new LongArrayTag(data.data()));
        return new CompoundTag(fields);
    }

    private static ChunkNbtSnapshot.Problem missing(int id) {
        return new ChunkNbtSnapshot.Problem("MissingPaletteEntryException", "Missing Palette entry for index " + id + ".");
    }

    private static ChunkNbtSnapshot.Problem unreadable(String section, String detail, Consumer<String> log) {
        log.accept(prefix(section) + detail);
        return new ChunkNbtSnapshot.Problem("ChunkReadException", detail);
    }

    private static String prefix(String point) { return "Recoverable errors when loading section " + point + ": "; }

    private static String errorsThen(ArrayDeque<String> errors, String suffix) {
        return errors.isEmpty() ? suffix : String.join("; ", errors) + "; " + suffix;
    }

    /** Int2IntOpenHashMap scans from the top after counting; the special zero key cannot be invalid. */
    private static int firstCounted(BitStorage values, int count) {
        int[] table = new int[32];
        int size = 0;
        boolean zero = false;
        for (int i = 0; i < values.capacity(); i++) {
            int n = values.get(i);
            if (n == 0) {
                if (zero) continue;
                zero = true;
            } else {
                int at = hashSlot(table, n);
                if (table[at] == n) continue;
                table[at] = n;
            }
            if (size++ >= table.length * 3 / 4) {
                var bigger = new int[table.length * 2];
                for (int j = table.length - 1; j >= 0; j--) if (table[j] != 0) bigger[hashSlot(bigger, table[j])] = table[j];
                table = bigger;
            }
        }
        for (int i = table.length - 1; i >= 0; i--) if (table[i] >= count) return table[i];
        throw new IllegalStateException("palette count did not retain its invalid index");
    }

    private static int hashSlot(int[] entries, int key) {
        int hash = key * 0x9e3779b9;
        int mask = entries.length - 1;
        int at = (hash ^ (hash >>> 16)) & mask;
        while (entries[at] != 0 && entries[at] != key) at = (at + 1) & mask;
        return at;
    }
}
