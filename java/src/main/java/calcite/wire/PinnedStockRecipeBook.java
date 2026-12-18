package calcite.wire;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static calcite.wire.PlayRecipeBookPackets.*;

/** Explicit, authenticated catalog for the exact stock 26.4.1 recipe registry. */
public final class PinnedStockRecipeBook {
    private static final int MAX_BYTES = 512 * 1024;
    private static final int RECIPE_COUNT = 2107, DISPLAY_COUNT = 1798, SPECIAL_COUNT = 316;
    private static final String EXPORT_SHA256 = "c7d8eae60e69ff0664644d5bdfbaa271f1ce8839264ffbdfb1c46d6011f59bd0";
    private static final String DISPLAY_SHA256 = "3a6bb4aa359845f8c53717cbd8e1c03fb4cb7d1a3f8d9fb2a9c9acf60952ab03";

    private final List<PlayerRecipeBook.Recipe> recipes;
    private final PlayerRecipeBook.Catalog catalog;

    private PinnedStockRecipeBook(List<PlayerRecipeBook.Recipe> recipes) throws ProtocolException {
        this.recipes = List.copyOf(recipes);
        this.catalog = PlayerRecipeBook.Catalog.verifiedStock(this.recipes);
    }

    public static PinnedStockRecipeBook load(Path local) throws IOException {
        try (var in = Files.newInputStream(local)) { return load(in); }
    }

    public static PinnedStockRecipeBook load(InputStream source) throws IOException {
        byte[] bytes = source.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES || !EXPORT_SHA256.equals(PinnedVanillaRegistrySnapshot.sha256(bytes)))
            throw new ProtocolException("stock recipe book export SHA-256 mismatch");

        var recipes = new ArrayList<PlayerRecipeBook.Recipe>(RECIPE_COUNT);
        var global = new ArrayList<Entry>(DISPLAY_COUNT);
        String previousKey = "";
        int specials = 0;
        for (String line : new String(bytes, StandardCharsets.US_ASCII).lines().toList()) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 3) throw new ProtocolException("invalid stock recipe book row");
            String key = ConfigurationPackets.id(fields[0]);
            if (!key.equals(fields[0]) || !key.startsWith("minecraft:") || previousKey.compareTo(key) >= 0)
                throw new ProtocolException("unordered stock recipe book key");

            var sourceRow = readAdd(HexFormat.of().parseHex(fields[2]));
            boolean special = special(fields[1]);
            var entries = sourceRow.entries();
            if (sourceRow.replace() || entries.isEmpty() != special)
                throw new ProtocolException("stock recipe display presence differs from serializer kind");
            if (special) specials++;
            boolean notify = !special && entries.getFirst().notification();
            for (var entry : entries) {
                if (entry.displayId() != global.size() || entry.highlighted() || entry.notification() != notify)
                    throw new ProtocolException("stock display identity, order or notification differs");
                global.add(entry);
            }
            recipes.add(new PlayerRecipeBook.Recipe(key,special,notify,
                    entries.stream().map(entry -> entry.flags(false,false)).toList()));
            previousKey = key;
        }

        if (recipes.size() != RECIPE_COUNT || specials != SPECIAL_COUNT || global.size() != DISPLAY_COUNT ||
                !DISPLAY_SHA256.equals(PinnedVanillaRegistrySnapshot.sha256(writeAdd(new Add(global,false)))))
            throw new ProtocolException("stock recipe display catalog differs from original");
        return new PinnedStockRecipeBook(recipes);
    }

    /** Original registry order, including keys with no displays. */
    public List<PlayerRecipeBook.Recipe> recipes() { return recipes; }
    public PlayerRecipeBook.Catalog catalog() { return catalog; }

    // world/recipes.calx special(kind), not a test for a zero-size display list.
    private static boolean special(String kind) {
        return kind.startsWith("minecraft:crafting_special_") || kind.equals("minecraft:crafting_decorated_pot") ||
                kind.equals("minecraft:brewing");
    }
}
