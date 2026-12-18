package calcite.wire;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Actual empty bundle/container prototypes and component network IDs for the pinned stock registry. */
final class StockBundleRegistry {
    static final StockBundleRegistry BUILTIN = load("/calcite/wire/stock-bundles-26.4.1.tsv", "minecraft:bundle_contents", 17);
    static final StockBundleRegistry CONTAINERS = load("/calcite/wire/stock-containers-26.4.1.tsv", "minecraft:container", 45);
    static final StockBundleRegistry DISPLAY_PROFILES = load("/calcite/wire/stock-display-profile-26.4.1.tsv", "minecraft:profile", 0);
    private final int component;
    private final String[] prototypes;
    private StockBundleRegistry(int component, String[] prototypes) {
        this.component = component;
        this.prototypes = prototypes;
    }
    int component() { return component; }
    boolean hasDefault(int item, String itemKey) {
        String key = prototypes[item];
        if (key == null) return false;
        if (!key.equals(itemKey)) throw new IllegalArgumentException("item container prototype key differs");
        return true;
    }
    private static StockBundleRegistry load(String resource, String key, int expectedItems) {
        var bytes = StockBundleRegistry.class.getResourceAsStream(resource);
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(bytes, resource), StandardCharsets.UTF_8))) {
            var info = row(r.readLine(), 4);
            require(info[0].equals("R") && info[1].equals("26.4.1") && info[2].equals("1686") && info[3].equals("123"), "bundle registry dimensions");
            var c = row(r.readLine(), 3);
            int component = Integer.parseInt(c[1]);
            require(c[0].equals("C") && c[2].equals(key) && component >= 0 && component < 123, "bundle component ID");
            var items = new String[1686];
            int count = 0;
            for (String line; (line = r.readLine()) != null;) {
                var f = row(line, 3);
                int id = Integer.parseInt(f[1]);
                require(f[0].equals("I") && id >= 0 && id < items.length && items[id] == null, "bundle stock item ID");
                items[id] = f[2];
                count++;
            }
            require(count == expectedItems, "bundle stock prototype count");
            return new StockBundleRegistry(component, items);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Pinned template component registry did not load", e);
        }
    }
    private static String[] row(String line, int fields) {
        require(line != null, "truncated bundle stock table");
        var result = line.split("\t", -1);
        require(result.length == fields, "bundle stock row width");
        return result;
    }
    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }
}
