package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;

/** Detached stock equipment metadata. It never applies attributes to a live entity. */
public final class StockItemAttributes {
    public static final int LIMIT = 32;
    private static final List<String> NAMES = StockItemUtility.stockRegistry("R\t18\t40\tattribute", 40);
    private static final String DEFAULTS = "/calcite/wire/stock-item-attributes-26.4.1.tsv";

    private StockItemAttributes() {}

    public enum Operation { ADD_VALUE, ADD_MULTIPLIED_BASE, ADD_MULTIPLIED_TOTAL }
    public enum Slot { ANY, MAINHAND, OFFHAND, HAND, FEET, LEGS, CHEST, HEAD, ARMOR, BODY, SADDLE }
    public enum Display { DEFAULT, HIDDEN, OVERRIDE }
    public enum Swing { NONE, WHACK, STAB }

    public static String saved(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    public static <E extends Enum<E>> E named(E[] values, String name) {
        for (E value : values) if (saved(value).equals(name)) return value;
        return null;
    }
    private static <E extends Enum<E>> E ordinal(E[] values, int index) {
        return index < 0 || index >= values.length ? values[0] : values[index];
    }
    public static int typeId(String name) { return NAMES.indexOf(name); }

    public record Modifier(int attribute, String id, double amount, Operation operation, Slot slot,
                           Display display, StockItemLabel override) {
        public Modifier {
            if (attribute < 0 || attribute >= NAMES.size() || !ScalarItemStacks.stockModelId(id)
                    || !Double.isFinite(amount) || (display == Display.OVERRIDE) != (override != null))
                throw new IllegalArgumentException("invalid stock attribute modifier");
            Objects.requireNonNull(operation);
            Objects.requireNonNull(slot);
            Objects.requireNonNull(display);
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            fields.put("type", new StringTag(NAMES.get(attribute)));
            fields.put("id", new StringTag(id));
            fields.put("amount", new DoubleTag(amount));
            fields.put("operation", new StringTag(StockItemAttributes.saved(operation)));
            if (slot != Slot.ANY) fields.put("slot", new StringTag(StockItemAttributes.saved(slot)));
            if (display != Display.DEFAULT) {
                var shown = new HashMap<String,Tag>();
                shown.put("type", new StringTag(StockItemAttributes.saved(display)));
                if (override != null) shown.put("value", override.saved());
                fields.put("display", new CompoundTag(shown));
            }
            return new CompoundTag(fields);
        }
    }

    public record Modifiers(List<Modifier> entries) implements ScalarItemStacks.Value {
        public static final Modifiers EMPTY = new Modifiers(List.of());
        public Modifiers {
            entries = List.copyOf(entries);
            if (entries.size() > LIMIT) throw new IllegalArgumentException("too many stock modifiers");
        }
        public ListTag saved() {
            return new ListTag(entries.isEmpty() ? 0 : 10, entries.stream().map(x -> (Tag)x.saved()).toList());
        }
        static Modifiers read(PacketReader r) throws ProtocolException {
            int count = r.count(LIMIT);
            var entries = new ArrayList<Modifier>(count);
            for (int i = 0; i < count; i++) {
                int attribute = r.count(NAMES.size() - 1);
                String id = r.string(256);
                double amount = r.f64();
                var operation = ordinal(Operation.values(), r.varInt());
                var slot = ordinal(Slot.values(), r.varInt());
                var display = ordinal(Display.values(), r.varInt());
                var label = display == Display.OVERRIDE ? StockItemLabel.read(r) : null;
                if (!ScalarItemStacks.stockModelId(id) || !Double.isFinite(amount))
                    throw new ProtocolException("invalid stock item attribute modifier");
                entries.add(new Modifier(attribute, id, amount, operation, slot, display, label));
            }
            return new Modifiers(entries);
        }
        void write(PacketWriter w) throws ProtocolException {
            w.varInt(entries.size());
            for (var m : entries) {
                w.varInt(m.attribute()).string(m.id(), 256).f64(m.amount()).varInt(m.operation().ordinal())
                        .varInt(m.slot().ordinal()).varInt(m.display().ordinal());
                if (m.override() != null) m.override().write(w);
            }
        }
    }

    public record Animation(Swing swing, int duration) implements ScalarItemStacks.Value {
        public static final Animation DEFAULT = new Animation(Swing.WHACK, 6);
        public Animation {
            Objects.requireNonNull(swing);
            if (duration < 0) throw new IllegalArgumentException("negative stock animation duration");
        }
        public CompoundTag saved() {
            var fields = new HashMap<String,Tag>();
            if (swing != Swing.WHACK) fields.put("type", new StringTag(StockItemAttributes.saved(swing)));
            if (duration != 6) fields.put("duration", new IntTag(duration));
            return new CompoundTag(fields);
        }
        static Animation read(PacketReader r) throws ProtocolException {
            return new Animation(ordinal(Swing.values(), r.varInt()), r.count(Integer.MAX_VALUE));
        }
        void write(PacketWriter w) { w.varInt(swing.ordinal()).varInt(duration); }
    }

    record Defaults(Map<Integer,Modifiers> attributes, Map<Integer,Animation> animations) {}
    static Defaults loadDefaults(int itemCount) throws IOException {
        var byItem = new HashMap<Integer,List<Modifier>>();
        var animations = new HashMap<Integer,Animation>();
        try (var input = StockItemAttributes.class.getResourceAsStream(DEFAULTS);
             var reader = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.US_ASCII))) {
            if (!("R\t26.4.1\t" + itemCount).equals(reader.readLine())) throw new IOException("invalid stock item attribute header");
            for (String line; (line = reader.readLine()) != null;) {
                var f = line.split("\t", -1);
                int item = Integer.parseInt(f[1]);
                if (item < 0 || item >= itemCount) throw new IOException("invalid stock item attribute index");
                if (f.length == 8 && f[0].equals("A")) {
                    var list = byItem.computeIfAbsent(item, ignored -> new ArrayList<>());
                    list.add(new Modifier(typeId(f[2]), f[3], Double.parseDouble(f[4]), Operation.valueOf(f[5]),
                            Slot.valueOf(f[6]), Display.valueOf(f[7]), null));
                } else if (f.length == 4 && f[0].equals("S")) {
                    if (animations.putIfAbsent(item, new Animation(Swing.valueOf(f[2]), Integer.parseInt(f[3]))) != null)
                        throw new IOException("duplicate stock swing animation");
                } else throw new IOException("invalid stock item attribute row");
            }
        }
        var attributes = new HashMap<Integer,Modifiers>();
        byItem.forEach((id, modifiers) -> attributes.put(id, new Modifiers(modifiers)));
        return new Defaults(Map.copyOf(attributes), Map.copyOf(animations));
    }
}
