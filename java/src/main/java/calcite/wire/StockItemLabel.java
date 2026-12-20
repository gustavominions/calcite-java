package calcite.wire;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded, literal-only item display text. No interactive or world-resolved component is admitted. */
public record StockItemLabel(Tag saved) implements ScalarItemStacks.Value {
    public static final int MAX_LORE_LINES = 256;
    private static final int DEPTH = 6, NODES = 64;
    private static final Limits WIRE = new Limits(2 * DEPTH + 2, 384, 24 << 10, 64);
    private static final Set<String> STYLE = Set.of("bold", "italic", "underlined", "strikethrough", "obfuscated");
    private static final List<String> CODEC_FIELDS = List.of("text", "extra", "color", "bold", "italic",
            "underlined", "strikethrough", "obfuscated");

    public StockItemLabel {
        if (!(saved instanceof StringTag || saved instanceof CompoundTag) || !passive(saved, 0, new int[1]))
            throw new IllegalArgumentException("item label outside the passive literal projection");
        saved=codecOrder(saved);
    }

    public record Lore(List<StockItemLabel> lines) implements ScalarItemStacks.Value {
        public Lore {
            lines = List.copyOf(lines);
            if (lines.isEmpty() || lines.size() > MAX_LORE_LINES)
                throw new IllegalArgumentException("item lore outside bounds");
        }
        public ListTag saved() { return BlockSavedText.list(lines.stream().map(StockItemLabel::saved).toList()); }
    }

    public static BlockSavedText.Projection project(Tag input) {
        return passive(input, 0, new int[1]) ? BlockSavedText.read(input) : null;
    }

    static Tag readRaw(PacketReader r) throws IOException {
        return NbtCodec.readNetwork(r, WIRE);
    }

    static StockItemLabel read(PacketReader r) throws ProtocolException {
        final Tag raw;
        try { raw=readRaw(r); }
        catch(IOException invalid) { throw StockItemWireDiagnostic.nbtFailure(invalid); }
        try {
            if (raw instanceof ByteTag || raw instanceof ShortTag || raw instanceof IntTag
                    || raw instanceof LongTag || raw instanceof FloatTag || raw instanceof DoubleTag) {
                var invalid = BlockSavedText.read(raw);
                throw StockItemWireDiagnostic.failure("io.netty.handler.codec.DecoderException: Failed to decode: "
                        + invalid.error() + " " + calcite.world.CommandSnbtPrefix.print(raw));
            }
            var parsed = project(raw);
            if (parsed != null && parsed.error() == null && parsed.tag() != null)
                return new StockItemLabel(parsed.tag());
        } catch (ProtocolException invalid) {
            if (StockItemWireDiagnostic.message(invalid) != null) throw invalid;
        } catch (IllegalArgumentException unsupported) {
            // Refuse shapes that this passive projection cannot represent.
        }
        throw new ProtocolException("item label outside the passive wire projection");
    }

    static int loreCount(PacketReader r) throws ProtocolException {
        int value = r.varInt();
        if (value < 0)
            throw StockItemWireDiagnostic.failure("java.lang.IllegalArgumentException: Illegal Capacity: " + value);
        if (value > MAX_LORE_LINES)
            throw StockItemWireDiagnostic.failure("io.netty.handler.codec.DecoderException: " + value
                    + " elements exceeded max size of: " + MAX_LORE_LINES);
        return value;
    }

    void write(PacketWriter w) throws ProtocolException {
        try { w.raw(NbtCodec.writeNetwork(saved)); }
        catch (IOException unsupported) { throw new ProtocolException("cannot write passive item label"); }
    }

    private static Tag codecOrder(Tag t) {
        if (t instanceof ListTag list) return new ListTag(list.elementType(),list.elements().stream()
                .map(StockItemLabel::codecOrder).toList());
        if (!(t instanceof CompoundTag fields)) return t;
        if (fields.children().containsKey("")) return new CompoundTag(Map.of("",codecOrder(fields.children().get(""))));
        var ordered=new HashMap<String,Tag>(16);
        for (String field:CODEC_FIELDS) if (fields.children().containsKey(field))
            ordered.put(field,codecOrder(fields.children().get(field)));
        return new CompoundTag(ordered);
    }

    private static boolean passive(Tag t, int depth, int[] visited) {
        if (t == null || depth > DEPTH || ++visited[0] > NODES) return false;
        if (t instanceof StringTag s) return ScalarItemStacks.itemLiteralAllowed(s.value());
        if (t instanceof ListTag list) {
            if (list.elements().size() > ScalarItemStacks.ITEM_LITERAL_SIBLINGS + 1) return false;
            for (Tag child : list.elements()) if (!passive(BlockSavedText.unwrap(child), depth + 1, visited)) return false;
            return true;
        }
        if (t instanceof CompoundTag map) {
            for (var field : map.children().entrySet()) {
                String key = field.getKey();
                var value = field.getValue();
                if (key.equals("extra")) {
                    if (!(value instanceof ListTag) || !passive(value, depth + 1, visited)) return false;
                } else if (STYLE.contains(key) || key.equals("text") || key.equals("color")) {
                    if (!(value instanceof StringTag || value.type() >= 1 && value.type() <= 6)
                            || !passive(value, depth + 1, visited)) return false;
                } else return false;
            }
            return true;
        }
        return t.type() >= 1 && t.type() <= 6;
    }
}
