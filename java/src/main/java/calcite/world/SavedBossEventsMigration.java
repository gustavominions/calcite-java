package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.LinkedHashMap;

/** Migrates the typed names in saved custom boss events. */
public final class SavedBossEventsMigration {
    private SavedBossEventsMigration() {}

    public static CompoundTag upgrade(CompoundTag root, int from, int to) {
        if (from >= Math.min(to, 5125) || !(root.children().get("data") instanceof CompoundTag events)) return root;
        var fields = new LinkedHashMap<>(root.children());
        fields.put("data", upgradeEvents(events, from, to));
        return new CompoundTag(fields);
    }

    static CompoundTag upgradeEvents(CompoundTag events, int from, int to) {
        var updated = new LinkedHashMap<String, Tag>();
        events.children().forEach((key, event) -> {
            if (event instanceof CompoundTag boss && boss.children().containsKey("Name")) {
                var fields = new LinkedHashMap<>(boss.children());
                fields.put("Name", HistoricalTextLabels.upgrade(fields.get("Name"), from, to, false));
                updated.put(key, new CompoundTag(fields));
            } else updated.put(key, event);
        });
        return new CompoundTag(updated);
    }
}
