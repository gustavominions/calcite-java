package calcite.wire;

import calcite.wire.NbtCodec.StringTag;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A stock named behavior reference, not an action or a dispenser implementation. */
public record StockDispenseName(String name) implements ScalarItemStacks.Value {
    private static final Set<String> NAMES = Set.of("armor_stand", "boat", "bone_meal", "brush", "carved_pumpkin",
            "chest", "default", "default_projectile", "dropper", "empty_bucket", "equipment", "filled_bucket",
            "fire_charge", "firework_rocket", "flint_and_steel", "glass_bottle", "glowstone", "honeycomb",
            "minecart", "potion", "shears", "shulker_box", "spawn_egg", "thrown_potion", "tnt", "wind_charge",
            "wither_skeleton_skull");
    private static final NbtCodec.Limits BOUNDS = new NbtCodec.Limits(1,1,256,1);
    private static final StockDispenseName DEFAULT = new StockDispenseName("minecraft:default");
    private static final Map<Integer,StockDispenseName> CUSTOM = load();

    public StockDispenseName {
        if (!known(name)) throw new IllegalArgumentException("unregistered stock dispense behavior name");
    }
    public static StockDispenseName parse(String name) { return known(name) ? new StockDispenseName(name) : null; }
    private static boolean known(String name) {
        return name != null && name.startsWith("minecraft:") && NAMES.contains(name.substring(10));
    }
    static StockDispenseName forItem(int item) { return CUSTOM.getOrDefault(item,DEFAULT); }
    public StringTag saved() { return new StringTag(name); }

    static StockDispenseName read(PacketReader r) throws ProtocolException {
        try {
            if (NbtCodec.readNetwork(r,BOUNDS) instanceof StringTag value) {
                String name = value.value();
                if (!name.contains(":")) name = "minecraft:" + name;
                else if (name.startsWith(":")) name = "minecraft" + name;
                var behavior = parse(name);
                if (behavior != null) return behavior;
            }
        } catch (IOException outside) { }
        throw new ProtocolException("only named stock dispense behaviors are projected");
    }

    void write(PacketWriter w) throws ProtocolException {
        try { w.raw(NbtCodec.writeNetwork(saved())); }
        catch (IOException outside) { throw new ProtocolException("cannot encode stock dispense behavior"); }
    }

    private static Map<Integer,StockDispenseName> load() {
        var out = new HashMap<Integer,StockDispenseName>();
        try (var input = StockDispenseName.class.getResourceAsStream("/calcite/wire/stock-item-dispense-26.4.1.tsv");
             var lines = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input),StandardCharsets.US_ASCII))) {
            int previous = -1;
            for (String row; (row=lines.readLine())!=null;) {
                var fields = row.split("\t",-1);
                if (fields.length!=2) throw new IOException("invalid stock dispense prototype");
                int id = Integer.parseInt(fields[0]);
                var behavior = new StockDispenseName(fields[1]);
                if (id<=previous || id>=1686 || DEFAULT.equals(behavior)) throw new IOException("invalid stock dispense prototype");
                out.put(id,behavior);
                previous = id;
            }
            if (out.size()!=254) throw new IOException("incomplete stock dispense prototype table");
        } catch (IOException | IllegalArgumentException invalid) {
            throw new IllegalStateException("cannot load stock dispense prototypes",invalid);
        }
        return Map.copyOf(out);
    }
}
