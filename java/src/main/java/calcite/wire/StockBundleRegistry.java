package calcite.wire;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Actual empty bundle prototypes and bundle_contents network ID for the pinned stock registry. */
final class StockBundleRegistry {
    private static final String RESOURCE = "/calcite/wire/stock-bundles-26.4.1.tsv";
    static final StockBundleRegistry BUILTIN = load();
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
        if (!key.equals(itemKey)) throw new IllegalArgumentException("bundle prototype item key differs");
        return true;
    }
    private static StockBundleRegistry load() {
        var bytes = StockBundleRegistry.class.getResourceAsStream(RESOURCE);
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(bytes, RESOURCE), StandardCharsets.UTF_8))) {
            var info = row(r.readLine(), 4);
            require(info[0].equals("R") && info[1].equals("26.4.1") && info[2].equals("1686") && info[3].equals("123"), "bundle registry dimensions");
            var c = row(r.readLine(), 3);
            int component = Integer.parseInt(c[1]);
            require(c[0].equals("C") && c[2].equals("minecraft:bundle_contents") && component >= 0 && component < 123, "bundle component ID");
            var items = new String[1686];
            int count = 0;
            for (String line; (line = r.readLine()) != null;) {
                var f = row(line, 3);
                int id = Integer.parseInt(f[1]);
                require(f[0].equals("I") && id >= 0 && id < items.length && items[id] == null, "bundle stock item ID");
                items[id] = f[2];
                count++;
            }
            require(count == 17, "bundle stock prototype count");
            return new StockBundleRegistry(component, items);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Pinned bundle registry did not load", e);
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
