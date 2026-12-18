package calcite.wire;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** The vanilla data pack's 26.4.1 enchantment registry and actual empty patch defaults. */
public final class StockEnchantmentRegistry {
    private static final String RESOURCE = "/calcite/wire/stock-enchantments-26.4.1.tsv";
    private static final StockEnchantmentRegistry BUILTIN = load();

    private final String[] names;
    private final Map<String, Integer> ids;
    private final int enchantmentsType, storedType;
    private final boolean[] enchantments, stored;

    private StockEnchantmentRegistry(String[] names, Map<String, Integer> ids, int enchantmentsType, int storedType,
                                     boolean[] enchantments, boolean[] stored) {
        this.names = names; this.ids = ids;
        this.enchantmentsType = enchantmentsType; this.storedType = storedType;
        this.enchantments = enchantments; this.stored = stored;
    }

    public static StockEnchantmentRegistry builtin() { return BUILTIN; }
    public int size() { return names.length; }
    public int index(String key) { return ids.getOrDefault(key, -1); }
    public String name(int id) {
        if (id < 0 || id >= names.length) throw new IllegalArgumentException("unknown stock enchantment ID");
        return names[id];
    }
    int typeId(boolean storedType) { return storedType ? this.storedType : enchantmentsType; }
    boolean hasDefault(int item, boolean storedType) { return (storedType ? stored : enchantments)[item]; }

    private static StockEnchantmentRegistry load() {
        var input = StockEnchantmentRegistry.class.getResourceAsStream(RESOURCE);
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input, RESOURCE), StandardCharsets.UTF_8))) {
            var header = row(r.readLine(), 5);
            require(header[0].equals("R") && header[1].equals("26.4.1"), "stock enchantment snapshot");
            int items = Integer.parseInt(header[2]), components = Integer.parseInt(header[3]), count = Integer.parseInt(header[4]);
            require(items == 1686 && components == 123 && count == 43, "stock enchantment registry dimensions");
            int a = type(r.readLine(), "minecraft:enchantments", components);
            int b = type(r.readLine(), "minecraft:stored_enchantments", components);
            require(a != b, "unique enchantment patch type IDs");
            var ids = new HashMap<String, Integer>();
            var names = new String[count];
            for (int n = 0; n < count; n++) {
                var field = row(r.readLine(), 3);
                require(field[0].equals("E") && Integer.parseInt(field[1]) == n && field[2].startsWith("minecraft:"),
                        "dense stock enchantment network IDs");
                require(ids.put(field[2], n) == null, "unique stock enchantment name");
                names[n] = field[2];
            }
            var hasEnchantments = new boolean[items];
            Arrays.fill(hasEnchantments, true);
            var hasStored = new boolean[items];
            var seen = new boolean[items];
            for (String line; (line = r.readLine()) != null;) {
                var field = row(line, 4);
                int item = Integer.parseInt(field[1]);
                require(field[0].equals("I") && item >= 0 && item < items && !seen[item], "stock item enchantment defaults");
                seen[item] = true;
                hasEnchantments[item] = flag(field[2]);
                hasStored[item] = flag(field[3]);
            }
            return new StockEnchantmentRegistry(names, Map.copyOf(ids), a, b, hasEnchantments, hasStored);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Pinned enchantment registry did not load", e);
        }
    }

    private static int type(String line, String wanted, int bound) {
        var field = row(line, 3);
        int id = Integer.parseInt(field[1]);
        require(field[0].equals("C") && field[2].equals(wanted) && id >= 0 && id < bound, "stock enchantment component ID");
        return id;
    }
    private static boolean flag(String s) {
        require(s.equals("true") || s.equals("false"), "stock enchantment default flag");
        return s.equals("true");
    }
    private static String[] row(String line, int fields) {
        require(line != null, "truncated stock enchantment registry");
        var pieces = line.split("\t", -1);
        require(pieces.length == fields, "stock enchantment registry line");
        return pieces;
    }
    private static void require(boolean v, String error) {
        if (!v) throw new IllegalArgumentException(error);
    }
}
