package calcite.wire;

import calcite.wire.PlayCreativeSlotPackets.StackDecoder;
import calcite.wire.PlayCreativeSlotPackets.UnsupportedStack;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Four registry-backed scalar item components for the pinned 26.4.1 protocols.
 * Unknown or nested components never become empty items or opaque pass-through bytes.
 */
public final class ScalarItemStacks {
    private static final int PATCH_BUDGET = 16;
    private static final String RESOURCE = "/calcite/wire/scalar-item-defaults-26.4.1.tsv";

    public enum Component {
        DAMAGE("damage"), REPAIR_COST("repair_cost"), UNBREAKABLE("unbreakable"), GLINT_OVERRIDE("enchantment_glint_override");
        private final String key;
        Component(String key) { this.key = "minecraft:" + key; }
        public String key() { return key; }
    }

    public sealed interface Value permits NumberValue, FlagValue, UnitValue {}
    public record NumberValue(int value) implements Value {}
    public record FlagValue(boolean value) implements Value {}
    public enum UnitValue implements Value { INSTANCE }

    /** Null value removes the supported component rather than setting a default. */
    public record Change(Component component, Value value) {
        public Change { Objects.requireNonNull(component); }
    }

    public record Stack(int item, int count, List<Change> patch) {
        public Stack {
            if (item < 0 || count < 1 || count > 99) throw new IllegalArgumentException("bad scalar stack item/count");
            patch = List.copyOf(patch);
            if (patch.size() > PATCH_BUDGET) throw new IllegalArgumentException("scalar component patch exceeds bound");
        }
    }

    public record ItemFacts(String key, int maximumStack, int maximumDamage, Map<Component, Value> defaults) {
        public ItemFacts {
            Objects.requireNonNull(key);
            if (maximumStack < 1 || maximumStack > 99 || maximumDamage < 0) throw new IllegalArgumentException("bad item defaults");
            defaults = Map.copyOf(defaults);
        }
    }

    private final ItemFacts[] items;
    private final Component[] componentsById;
    private final Map<Component, Integer> componentIds;
    private final int air;

    private ScalarItemStacks(ItemFacts[] items, Component[] componentsById, Map<Component, Integer> componentIds, int air) {
        this.items = items;
        this.componentsById = componentsById;
        this.componentIds = Map.copyOf(componentIds);
        this.air = air;
    }

    public static ScalarItemStacks builtin() {
        return Builtin.INSTANCE;
    }

    private static final class Builtin {
        static final ScalarItemStacks INSTANCE = load();
    }

    public int itemCount() { return items.length; }
    public int componentCount() { return componentsById.length; }
    public int componentId(Component component) { return componentIds.get(component); }
    public ItemFacts item(int networkId) {
        if (networkId < 0 || networkId >= items.length) throw new IllegalArgumentException("unknown item ID");
        return items[networkId];
    }

    public Value effective(Stack stack, Component component) {
        for (int i = stack.patch().size() - 1; i >= 0; i--) {
            Change change = stack.patch().get(i);
            if (change.component() == component) return change.value();
        }
        return item(stack.item()).defaults().get(component);
    }

    /** Untrusted creative input uses a length for every added value. */
    public StackDecoder<Stack> creativeDecoder() { return r -> readStack(r, true); }

    /** Ordinary slot/cursor contents use the undelimited component patch format. */
    public PlayContainerPackets.StackCodec<Stack> slotCodec() {
        return new PlayContainerPackets.StackCodec<>() {
            @Override public Stack read(PacketReader reader) throws ProtocolException {
                try {
                    return readStack(reader, false);
                } catch (UnsupportedStack e) {
                    throw new ProtocolException(e.getMessage());
                }
            }
            @Override public void write(PacketWriter writer, Stack value) throws ProtocolException {
                writeStack(writer, value, false);
            }
        };
    }

    public byte[] writeCreative(short slot, Stack stack) throws ProtocolException {
        var w = new PacketWriter().varInt(PlayCreativeSlotPackets.CREATIVE_SLOT).i16(slot);
        writeStack(w, stack, true);
        return PlayPacketSupport.finish(w);
    }

    /** Apply the actual vanilla item defaults; update values preserve first-seen component order. */
    public Stack normalize(Stack stack) throws ProtocolException {
        if (stack == null) return null;
        ItemFacts defaults = knownItem(stack.item());
        var changes = new LinkedHashMap<Component, Value>();
        for (Change c : stack.patch()) changes.put(c.component(), c.value());
        return normalize(stack.item(), stack.count(), defaults, changes);
    }

    private Stack readStack(PacketReader r, boolean delimited) throws ProtocolException, UnsupportedStack {
        int count = r.varInt();
        if (count <= 0) return null;
        int item = r.varInt();
        ItemFacts defaults = knownItem(item);
        int adding = r.count(PATCH_BUDGET), removing = r.count(PATCH_BUDGET);
        if (adding + removing > PATCH_BUDGET) throw new ProtocolException("scalar component patch exceeds bound");
        var changes = new LinkedHashMap<Component, Value>();
        for (int n = 0; n < adding; n++) {
            Component type = knownComponent(r.varInt());
            Value value;
            if (delimited) {
                int maximum = switch (type) {
                    case DAMAGE, REPAIR_COST -> 5;
                    case UNBREAKABLE -> 0;
                    case GLINT_OVERRIDE -> 1;
                };
                var field = new PacketReader(r.bytes(r.count(maximum)));
                value = readValue(field, type);
                field.finish(); // the declared scalar value must be fully consumed
            } else value = readValue(r, type);
            changes.put(type, value);
        }
        for (int n = 0; n < removing; n++) changes.put(knownComponent(r.varInt()), null);
        return normalize(item, count, defaults, changes);
    }

    private static Value readValue(PacketReader r, Component key) throws ProtocolException {
        return switch (key) {
            case DAMAGE, REPAIR_COST -> new NumberValue(r.varInt());
            case UNBREAKABLE -> UnitValue.INSTANCE;
            case GLINT_OVERRIDE -> new FlagValue(r.bool());
        };
    }

    private Stack normalize(int item, int count, ItemFacts facts, LinkedHashMap<Component, Value> changes) throws ProtocolException {
        if (item == air) return null;
        if (count > 99) throw new ProtocolException("scalar item count exceeds stock codec range");
        var patch = new ArrayList<Change>();
        for (var e : changes.entrySet()) {
            Component type = e.getKey();
            Value v = e.getValue();
            if (v != null && !valid(type, v)) throw new ProtocolException("scalar component value outside codec bounds: " + type.key());
            if (!Objects.equals(v, facts.defaults().get(type))) patch.add(new Change(type, v));
        }
        return new Stack(item, count, patch);
    }

    private void writeStack(PacketWriter w, Stack input, boolean delimited) throws ProtocolException {
        Stack stack = normalize(input);
        if (stack == null) {
            w.varInt(0);
            return;
        }
        int adding = 0;
        for (Change c : stack.patch()) if (c.value() != null) adding++;
        w.varInt(stack.count()).varInt(stack.item()).varInt(adding).varInt(stack.patch().size() - adding);
        for (Change c : stack.patch()) {
            if (c.value() == null) continue;
            w.varInt(componentId(c.component()));
            if (delimited) {
                var value = new PacketWriter(5);
                writeValue(value, c.value());
                w.varInt(value.size()).raw(value.toByteArray());
            } else writeValue(w, c.value());
        }
        for (Change c : stack.patch()) if (c.value() == null) w.varInt(componentId(c.component()));
    }

    private static void writeValue(PacketWriter w, Value value) {
        switch (value) {
            case NumberValue num -> w.varInt(num.value());
            case FlagValue flag -> w.bool(flag.value());
            case UnitValue ignored -> {}
        }
    }

    private static boolean valid(Component type, Value v) {
        return switch (type) {
            case DAMAGE, REPAIR_COST -> v instanceof NumberValue n && n.value() >= 0;
            case UNBREAKABLE -> v == UnitValue.INSTANCE;
            case GLINT_OVERRIDE -> v instanceof FlagValue;
        };
    }

    private ItemFacts knownItem(int item) throws ProtocolException {
        if (item < 0 || item >= items.length) throw new ProtocolException("unknown item registry ID");
        return items[item];
    }

    private Component knownComponent(int id) throws ProtocolException, UnsupportedStack {
        if (id < 0 || id >= componentsById.length) throw new ProtocolException("unknown item component registry ID");
        var c = componentsById[id];
        if (c == null) throw new UnsupportedStack("item component outside the scalar subset");
        return c;
    }

    private static ScalarItemStacks load() {
        var stream = ScalarItemStacks.class.getResourceAsStream(RESOURCE);
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, RESOURCE), StandardCharsets.UTF_8))) {
            var header = fields(in.readLine(), 5);
            require(header[0].equals("R") && header[1].equals("26.4.1"), "item fixture version");
            int count = Integer.parseInt(header[2]), typeCount = Integer.parseInt(header[3]), air = Integer.parseInt(header[4]);
            require(count == 1686 && typeCount == 123 && air >= 0 && air < count, "pinned registry dimensions");
            var items = new ItemFacts[count];
            var byId = new Component[typeCount];
            var ids = new EnumMap<Component, Integer>(Component.class);
            for (int i = 0; i < Component.values().length; i++) {
                var row = fields(in.readLine(), 3);
                require(row[0].equals("C"), "item component fixture marker");
                int id = Integer.parseInt(row[1]);
                Component key = null;
                for (Component c : Component.values()) if (c.key().equals(row[2])) key = c;
                require(id >= 0 && id < typeCount && byId[id] == null && key != null && !ids.containsKey(key), "unique scalar component ID");
                byId[id] = key;
                ids.put(key, id);
            }
            for (int i = 0; i < count; i++) {
                var row = fields(in.readLine(), 9);
                require(row[0].equals("I") && Integer.parseInt(row[1]) == i, "dense item network IDs");
                var defaults = new EnumMap<Component, Value>(Component.class);
                for (var c : Component.values()) {
                    var v = readDefault(c, row[5 + c.ordinal()]);
                    if (v != null) {
                        require(valid(c, v), "typed item default");
                        defaults.put(c, v);
                    }
                }
                int maxDamage = row[4].equals("-") ? 0 : Integer.parseInt(row[4]);
                items[i] = new ItemFacts(row[2], Integer.parseInt(row[3]), maxDamage, defaults);
            }
            require(items[air].key().equals("minecraft:air") && in.readLine() == null, "item fixture end");
            return new ScalarItemStacks(items, byId, ids, air);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Pinned scalar item defaults did not load", e);
        }
    }

    private static Value readDefault(Component c, String s) {
        if (s.equals("-")) return null;
        return switch (c) {
            case DAMAGE, REPAIR_COST -> new NumberValue(Integer.parseInt(s));
            case UNBREAKABLE -> {
                require(s.equals("unit"), "unit item default");
                yield UnitValue.INSTANCE;
            }
            case GLINT_OVERRIDE -> {
                require(s.equals("true") || s.equals("false"), "boolean item default");
                yield new FlagValue(Boolean.parseBoolean(s));
            }
        };
    }

    private static String[] fields(String line, int width) {
        require(line != null, "complete registry fixture");
        var fields = line.split("\t", -1);
        require(fields.length == width, "registry fixture fields");
        return fields;
    }

    private static void require(boolean valid, String why) {
        if (!valid) throw new IllegalArgumentException(why);
    }
}
