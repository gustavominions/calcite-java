package calcite.runtime;

import static calcite.data.JavaEscapes.escape;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Registry vocabulary and numeric IDs for base 26.4.1 statistics, not custom data packs. */
public final class StatisticRegistry {
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]*");
    private static final Pattern PATH = Pattern.compile("[a-z0-9/_.-]*");
    private static final String CUSTOM_TYPE = "minecraft:custom";
    private static final List<String> REGISTRY_ORDER = List.of("stat_type", "block", "item", "entity_type", "custom_stat");
    private static final List<Integer> EXPECTED_SIZES = List.of(9, 1311, 1686, 163, 78);
    private static final List<String> TYPE_REGISTRIES = List.of(
            "block", "item", "item", "item", "item", "item", "entity_type", "entity_type", "custom_stat");

    public static final StatisticRegistry VANILLA_26_4_1 = new StatisticRegistry();

    private final Map<String, Map<String, Integer>> ids;
    private final Map<String, List<String>> names;
    private final List<String> types;
    private final Map<String,Map<String,StatKey>> statKeys;
    private final Map<String,StatKey> customKeys;

    private StatisticRegistry() {
        var tables = new LinkedHashMap<String, Map<String,Integer>>();
        try (var resource = StatisticRegistry.class.getResourceAsStream("stat-registries-26.4.1.txt");
             var reader = new BufferedReader(new InputStreamReader(
                     Objects.requireNonNull(resource, "26.4.1 statistic registry"), StandardCharsets.US_ASCII))) {
            Map<String, Integer> current = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("#")) continue;
                if (line.startsWith("[") && line.endsWith("]")) {
                    current = new LinkedHashMap<>();
                    if (tables.putIfAbsent(line.substring(1, line.length() - 1), current) != null)
                        throw new IOException("repeated statistics registry");
                } else {
                    if (line.isEmpty() || current == null || current.putIfAbsent(identifier(line, ':'), current.size()) != null)
                        throw new IOException("invalid statistics registry key");
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("cannot load built-in 26.4.1 statistics registries", ex);
        }
        if (!List.copyOf(tables.keySet()).equals(REGISTRY_ORDER)) throw new IllegalStateException("invalid statistics registries");
        for (int i = 0; i < REGISTRY_ORDER.size(); i++) {
            if (tables.get(REGISTRY_ORDER.get(i)).size() != EXPECTED_SIZES.get(i))
                throw new IllegalStateException("invalid statistics registry size");
        }
        types = List.copyOf(tables.get("stat_type").keySet());
        ids = new HashMap<>();
        var namesByRegistry = new HashMap<String,List<String>>();
        tables.forEach((key, entries) -> {
            ids.put(key, Map.copyOf(entries));
            namesByRegistry.put(key, List.copyOf(entries.keySet()));
        });
        names = Map.copyOf(namesByRegistry);
        // The stock registry is immutable. Format each typed statistic's persistent key
        // once instead of allocating/validating it on every player award.
        var typed=new HashMap<String,Map<String,StatKey>>();
        var custom=new HashMap<String,StatKey>();
        for(int t=0;t<types.size();t++){
            String type=types.get(t);
            var values=names.get(TYPE_REGISTRIES.get(t));
            var keys=new HashMap<String,StatKey>((values.size()*4+2)/3);
            for(int v=0;v<values.size();v++){
                String value=values.get(v);
                var key=new StatKey(type,value,name(type,value),t,v);
                keys.put(value,key);
                if(type.equals(CUSTOM_TYPE)&&value.startsWith("minecraft:"))custom.put(value.substring(10),key);
            }
            typed.put(type,Map.copyOf(keys));
        }
        statKeys=Map.copyOf(typed);
        customKeys=Map.copyOf(custom);
    }

    public record Ids(int type, int value) {}
    record StatKey(String type,String value,String name,int typeId,int valueId) {}
    StatKey stockKey(String type,String value){
        var keys=statKeys.get(type);
        return keys==null?null:keys.get(value);
    }
    StatKey customKey(String path){
        var key=path==null?null:customKeys.get(path);
        if(key==null)throw new IllegalArgumentException("unknown custom statistic " + path);
        return key;
    }

    public int entityTypeId(String name){
        int id=lookup("entity_type",identifier(name,':'));
        if(id<0)throw new IllegalArgumentException("unknown entity type " + name);
        return id;
    }

    public enum Builtin {
        BLOCK("block"), ITEM("item"), ENTITY_TYPE("entity_type");
        private final String key;
        Builtin(String key) { this.key = key; }
    }

    /** Lookup uses canonical names and returns -1 for an unregistered entry. */
    public int builtinId(Builtin registry, String name) { return lookup(registry.key, name); }

    public Optional<String> builtinName(Builtin registry, int id) {
        var entries = names.get(registry.key);
        return id < 0 || id >= entries.size() ? Optional.empty() : Optional.of(entries.get(id));
    }

    /** Canonical name of a base entity-type registry entry. */
    public String entityTypeName(int id) {
        return builtinName(Builtin.ENTITY_TYPE, id)
                .orElseThrow(() -> new IllegalArgumentException("unknown entity type ID"));
    }

    /** Numeric IDs from the corresponding base registries, with canonical full ID inputs. */
    public Optional<Ids> find(String type, String value) {
        int typeId = lookup("stat_type", type);
        if (typeId < 0) return Optional.empty();
        int valueId = lookup(TYPE_REGISTRIES.get(typeId), value);
        return valueId < 0 ? Optional.empty() : Optional.of(new Ids(typeId, valueId));
    }

    public String customValue(String path) {
        String key = "minecraft:" + path;
        if (find(CUSTOM_TYPE, key).isEmpty()) throw new IllegalArgumentException("unknown custom statistic " + path);
        return key;
    }

    public static String name(String type, String value) {
        return type.replace(':', '.') + ":" + value.replace(':', '.');
    }

    /** Translate a scoreboard stat criterion to its canonical name if its two entries exist. */
    public Optional<String> criterion(String criterion) {
        int split = criterion.indexOf(':');
        if (split < 0) return Optional.empty();
        String type = identifier(criterion.substring(0, split), '.');
        if (lookup("stat_type", type) < 0) return Optional.empty();
        String value = identifier(criterion.substring(split + 1), '.');
        return find(type, value).map(ignored -> name(type, value));
    }

    /** Exact native stat type order followed by each value registry's ID order. */
    List<String> criterionNames() {
        var all=new java.util.ArrayList<String>();
        for(String type:types)for(String value:names.get(registryOf(type)))all.add(name(type,value));
        return List.copyOf(all);
    }

    List<String> types() { return types; }

    String registryOf(String canonicalType) { return TYPE_REGISTRIES.get(lookup("stat_type", canonicalType)); }

    String requireCodecKey(String registry, String raw) {
        final String id;
        try {
            id = identifier(raw, ':');
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Not a valid resource location: " + raw + " " + ex.getMessage(), ex);
        }
        if (lookup(registry, id) < 0)
            throw new IllegalArgumentException("Unknown registry key in ResourceKey[minecraft:root / minecraft:" + registry + "]: " + id);
        return id;
    }

    private int lookup(String table, String key) { return ids.get(table).getOrDefault(key, -1); }

    private static String identifier(String text, char separator) {
        int i = text.indexOf(separator);
        String namespace = i <= 0 ? "minecraft" : text.substring(0, i);
        String path = i < 0 ? text : text.substring(i + 1);
        String joined = namespace + ":" + path;
        if (namespace.equals("..") || !NAMESPACE.matcher(namespace).matches())
            throw new IllegalArgumentException(escape("Non [a-z0-9_.-] character in namespace of identifier: " + joined));
        if (!PATH.matcher(path).matches())
            throw new IllegalArgumentException(escape("Non [a-z0-9/._-] character in path of location: " + joined));
        return joined;
    }
}
