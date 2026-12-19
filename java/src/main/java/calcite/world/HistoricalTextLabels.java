package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.Map;

/** Text fields in saved labels, sharing the typed item and event migrations. */
public final class HistoricalTextLabels {
    private HistoricalTextLabels() {}

    public static Tag upgrade(Tag tag, int from, boolean oldDisplayName) {
        return upgrade(tag, from, Integer.MAX_VALUE, oldDisplayName);
    }

    public static Tag upgrade(Tag tag, int from, int to, boolean oldDisplayName) {
        if (oldDisplayName && tag instanceof StringTag raw) return new CompoundTag(Map.of("text", raw));
        return HistoricalItemText.text(tag, from, to);
    }
}
