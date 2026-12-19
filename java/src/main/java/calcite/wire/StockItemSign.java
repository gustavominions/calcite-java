package calcite.wire;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.DyeColor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Passive sign-side item metadata. It is never routed to placement or sign editing. */
public record StockItemSign(List<StockItemLabel> messages, List<StockItemLabel> filtered, DyeColor color, boolean glowing)
        implements ScalarItemStacks.Value {
    public static final int LINES = 4;
    private static final List<StockItemLabel> EMPTY = java.util.Collections.nCopies(LINES, new StockItemLabel(new StringTag("")));
    public static final StockItemSign DEFAULT = new StockItemSign(EMPTY, null, DyeColor.BLACK, false);

    public StockItemSign {
        messages = List.copyOf(messages);
        if (messages.size() != LINES) throw new IllegalArgumentException("stock sign requires four messages");
        if (filtered != null) {
            filtered = List.copyOf(filtered);
            if (filtered.size() != LINES) throw new IllegalArgumentException("stock sign requires four filtered messages");
            if (filtered.equals(messages)) filtered = null;
        }
        Objects.requireNonNull(color);
    }

    static StockItemSign read(PacketReader r) throws ProtocolException {
        var messages = readLines(r);
        var filtered = r.bool() ? readLines(r) : null;
        return new StockItemSign(messages, filtered, DyeColor.fromWire(r.varInt()), r.bool());
    }

    private static List<StockItemLabel> readLines(PacketReader r) throws ProtocolException {
        var lines = new ArrayList<StockItemLabel>(LINES);
        for (int i = 0; i < LINES; i++) lines.add(StockItemLabel.read(r));
        return lines;
    }

    void write(PacketWriter w) throws ProtocolException {
        for (var line : messages) line.write(w);
        w.bool(filtered != null);
        if (filtered != null) for (var line : filtered) line.write(w);
        w.varInt(color.ordinal()).bool(glowing);
    }

    public CompoundTag saved() {
        var fields = new HashMap<String,Tag>();
        fields.put("messages", BlockSavedText.list(messages.stream().map(StockItemLabel::saved).toList()));
        if (filtered != null) fields.put("filtered_messages", BlockSavedText.list(filtered.stream().map(StockItemLabel::saved).toList()));
        fields.put("color", new StringTag(color.saved()));
        fields.put("has_glowing_text", new ByteTag((byte)(glowing ? 1 : 0)));
        return new CompoundTag(fields);
    }
}
