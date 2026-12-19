package calcite.oracle;

import calcite.world.HistoricalTextLabels;
import calcite.wire.NbtCodec.Tag;

final class ScoreboardLabelFix {
    private ScoreboardLabelFix() {}

    static Tag upgrade(Tag tag, int from, boolean oldDisplayName) {
        return HistoricalTextLabels.upgrade(tag, from, oldDisplayName);
    }
}
