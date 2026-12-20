package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.Map;

/** Detached lock predicate with an optional exact literal custom name. */
public record StockItemLock(String name) implements ScalarItemStacks.Value {
    public StockItemLock {
        if (name != null && !ScalarItemStacks.itemLiteralAllowed(name))
            throw new IllegalArgumentException("stock lock name outside bounds");
    }

    public CompoundTag saved() {
        return name == null ? new CompoundTag(Map.of()) : new CompoundTag(Map.of("components",
                new CompoundTag(Map.of("minecraft:custom_name",new StringTag(name)))));
    }

    /** Whether a held stack satisfies this literal lock. An empty predicate permits access. */
    public boolean matches(ScalarItemStacks.Stack held) {
        if (name == null) return true;
        if (held == null) return false;
        var component = ScalarItemStacks.Component.CUSTOM_NAME;
        ScalarItemStacks.Value value = ScalarItemStacks.builtin().item(held.item()).defaults().get(component);
        for (var change : held.patch()) if (change.component() == component) value = change.value();
        if (value instanceof ScalarItemStacks.ItemLiteral literal)
            return literal.siblings().isEmpty() && name.equals(literal.text());
        if (value instanceof StockItemLabel label) {
            Tag text = label.saved();
            if (text instanceof CompoundTag c && c.children().size() == 1) text = c.children().get("text");
            return text instanceof StringTag s && name.equals(s.value());
        }
        return false;
    }

    public static StockItemLock fromFields(Map<?,?> fields) {
        if (!java.util.Set.of("count","components","predicates").containsAll(fields.keySet())) return null;
        Object count = fields.get("count");
        if (count != null && !(count instanceof CompoundTag c && c.children().isEmpty())
                && !(count instanceof Map<?,?> m && m.isEmpty())) return null;
        Object predicates = fields.get("predicates");
        if (predicates != null && !(predicates instanceof CompoundTag c && c.children().isEmpty())
                && !(predicates instanceof Map<?,?> m && m.isEmpty())) return null;
        Object components = fields.get("components");
        if (components == null) return new StockItemLock(null);
        Map<?,?> values = components instanceof CompoundTag c ? c.children() : components instanceof Map<?,?> m ? m : null;
        if (values == null) return null;
        if (values.isEmpty()) return new StockItemLock(null);
        if (values.size() != 1) return null;
        Object value = values.containsKey("minecraft:custom_name") ? values.get("minecraft:custom_name") : values.get("custom_name");
        String name = value instanceof StringTag s ? s.value() : value instanceof String s ? s : null;
        if (name == null) return null;
        try { return new StockItemLock(name); } catch (IllegalArgumentException outside) { return null; }
    }

    static StockItemLock read(PacketReader reader) throws ProtocolException {
        try {
            Tag value = NbtCodec.readNetwork(reader,new Limits(8,128,8192,64));
            var lock = value instanceof CompoundTag c ? fromFields(c.children()) : null;
            if (lock != null) return lock;
        } catch (IOException | IllegalArgumentException outside) {
            throw new ProtocolException("stock lock predicate outside bounds");
        }
        throw new ProtocolException("stock lock predicate outside bounds");
    }

    void write(PacketWriter writer) throws ProtocolException {
        try { writer.raw(NbtCodec.writeNetwork(saved())); }
        catch (IOException invalid) { throw new ProtocolException("cannot encode stock lock predicate"); }
    }
}
