package calcite.wire;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/** The explicit ordinary shaped family only; IDs and groups belong to the full stock book. */
public final class PinnedStockShapedRecipeBook {
    private static final int SIZE = 848;
    private static final int MAX_BYTES = 192 * 1024;
    private static final String EXPORT_SHA256 = "78a864ab45df22f239dac13590aa8b1dac0ee274fb373a412390ce4d98cef890";

    private final List<PlayerRecipeBook.Recipe> recipes;
    private final PlayerRecipeBook.Catalog catalog;

    private PinnedStockShapedRecipeBook(List<PlayerRecipeBook.Recipe> recipes) throws ProtocolException {
        this.recipes = List.copyOf(recipes);
        this.catalog = new PlayerRecipeBook.Catalog(this.recipes);
    }

    public static PinnedStockShapedRecipeBook load(Path local) throws IOException {
        try (var in = Files.newInputStream(local)) { return load(in); }
    }

    public static PinnedStockShapedRecipeBook load(InputStream source) throws IOException {
        byte[] bytes = source.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES || !EXPORT_SHA256.equals(PinnedVanillaRegistrySnapshot.sha256(bytes)))
            throw new ProtocolException("stock shaped book export SHA-256 mismatch");

        var recipes = new ArrayList<PlayerRecipeBook.Recipe>(SIZE);
        String previousKey = "";
        int previousId = -1;
        for (String line : new String(bytes, StandardCharsets.US_ASCII).lines().toList()) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 2) throw new ProtocolException("invalid stock shaped book row");
            String key = ConfigurationPackets.id(fields[0]);
            if (!key.equals(fields[0]) || !key.startsWith("minecraft:") || previousKey.compareTo(key) >= 0)
                throw new ProtocolException("unordered stock shaped recipe key");
            byte[] body = HexFormat.of().parseHex(fields[1]);
            var add = PlayRecipeBookPackets.readAdd(body);
            if (add.replace() || add.entries().size() != 1)
                throw new ProtocolException("stock shaped recipe must supply one catalog entry");
            var entry = add.entries().getFirst();
            if (!(entry.display() instanceof PlayRecipeBookPackets.Shaped) || entry.displayId() <= previousId ||
                    entry.highlighted() || !Arrays.equals(body, PlayRecipeBookPackets.writeAdd(add)))
                throw new ProtocolException("stock shaped book row is not the original typed entry");
            recipes.add(new PlayerRecipeBook.Recipe(key, false, entry.notification(), List.of(entry.flags(false, false))));
            previousKey = key;
            previousId = entry.displayId();
        }
        if (recipes.size() != SIZE) throw new ProtocolException("incorrect stock shaped recipe count");
        return new PinnedStockShapedRecipeBook(recipes);
    }

    /** Original registry order, skipping every other family. */
    public List<PlayerRecipeBook.Recipe> recipes() { return recipes; }

    /** Suitable only when all requested saved keys belong to this family. */
    public PlayerRecipeBook.Catalog catalog() { return catalog; }
}
