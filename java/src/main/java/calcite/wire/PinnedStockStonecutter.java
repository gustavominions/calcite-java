package calcite.wire;

import calcite.world.StockItemData;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static calcite.wire.PlayRecipeBookPackets.*;

/** Explicit local export of the 26.4.1 stock stonecutter subcatalog; not a complete recipe update. */
public final class PinnedStockStonecutter {
    public static final int SIZE = 382;
    private static final int MAX_BYTES = 64 * 1024;
    private static final String ROWS_HASH = "260c3f30ca6852616b781eb6f0b71966d1045ea6ad07a3ceda0648f9b7ea3b72";
    private static final String WIRE_HASH = "190ee0019d742084a4f15d1899110c7ed3cf4ccc0ac509efe36d2d84f577d04f";

    public record Entry(String recipe, StockRecipeUpdate.Stonecutting cutting) {}
    private final List<Entry> rows;
    private final PlayRecipePackets.RegistryEntries wire;

    private PinnedStockStonecutter(List<Entry> rows, PlayRecipePackets.RegistryEntries wire) {
        this.rows = List.copyOf(rows);
        this.wire = wire;
    }

    public static PinnedStockStonecutter load(Path local) throws IOException {
        try (var in = Files.newInputStream(local)) { return load(in); }
    }

    public static PinnedStockStonecutter load(InputStream source) throws IOException {
        byte[] bytes = source.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new ProtocolException("stock stonecutter export exceeds 64 KiB");
        if (!ROWS_HASH.equals(PinnedVanillaRegistrySnapshot.sha256(bytes)))
            throw new ProtocolException("stock stonecutter export SHA-256 mismatch");

        var rows = new ArrayList<Entry>(SIZE);
        String previous = "";
        for (String line : new String(bytes, StandardCharsets.US_ASCII).lines().toList()) {
            String[] fields = line.split("\t", -1);
            if (fields.length != 4) throw new ProtocolException("invalid stock stonecutter row");
            String key = stockName(fields[0]);
            if (previous.compareTo(key) >= 0) throw new ProtocolException("unordered stock stonecutter row");
            previous = key;
            try {
                int input = StockItemData.id(stockName(fields[1]));
                int result = StockItemData.id(stockName(fields[2]));
                int count = Integer.parseInt(fields[3]);
                if (input <= 0 || result <= 0 || count < 1 || count > 99)
                    throw new ProtocolException("stock stonecutter row outside item bounds");
                rows.add(new Entry(key, new StockRecipeUpdate.Stonecutting(new Items(List.of(input)), new Stack(result, count))));
            } catch (IllegalArgumentException invalid) {
                throw new ProtocolException("invalid stock stonecutter item or count", invalid);
            }
        }
        if (rows.size() != SIZE) throw new ProtocolException("incorrect stock stonecutter row count");
        var wire = stonecutterEntries(rows.stream().map(Entry::cutting).toList());
        byte[] payload = new PacketWriter().varInt(wire.count()).raw(wire.contents()).toByteArray();
        if (!WIRE_HASH.equals(PinnedVanillaRegistrySnapshot.sha256(payload)))
            throw new ProtocolException("stock stonecutter wire SHA-256 mismatch");
        return new PinnedStockStonecutter(rows, wire);
    }

    public List<Entry> rows() { return rows; }
    public PlayRecipePackets.RegistryEntries wireEntries() { return wire; }

    private static String stockName(String name) throws ProtocolException {
        if (!name.startsWith("minecraft:") || name.length() == 10 || !name.equals(ConfigurationPackets.id(name)))
            throw new ProtocolException("invalid stock stonecutter name");
        return name;
    }
}
