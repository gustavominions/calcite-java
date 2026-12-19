package calcite.plugin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Fixed built-in registries; no pack selection, custom entries or registry mutations. */
final class CalciteV1StockRegistries {
    private static final Map<Integer, Table> TABLES = load();

    private CalciteV1StockRegistries() {}

    static Table table(int registry) { return TABLES.get(registry); }

    record Table(List<String> names, Map<String, Integer> ids) {
        int id(String name) { return ids.getOrDefault(name, -1); }
        String name(int id) { return id < 0 || id >= names.size() ? null : names.get(id); }
    }

    private static Map<Integer, Table> load() {
        var tables = new HashMap<Integer, Table>();
        try (var bytes = CalciteV1StockRegistries.class.getResourceAsStream("/calcite/runtime/stock-builtin-registries-26.4.1.txt");
             var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(bytes), StandardCharsets.US_ASCII))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                var fields = line.split("\\t", -1);
                if (fields.length != 4 || !fields[0].equals("R")) throw new IOException("invalid registry header");
                int registry = Integer.parseInt(fields[1]), count = Integer.parseInt(fields[2]);
                if (registry < 0 || registry > 24 || count < 1 || count > 2048)
                    throw new IOException("invalid registry or count");
                var names = new ArrayList<String>(count);
                var ids = new HashMap<String, Integer>();
                for (int id = 0; id < count; id++) {
                    String name = reader.readLine();
                    if (name == null || !name.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+") || ids.putIfAbsent(name, id) != null)
                        throw new IOException("invalid registry entry");
                    names.add(name);
                }
                if (tables.putIfAbsent(registry, new Table(List.copyOf(names), Map.copyOf(ids))) != null)
                    throw new IOException("duplicate registry");
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw new IllegalStateException("invalid stock plugin registry data", invalid);
        }
        return Map.copyOf(tables);
    }
}
