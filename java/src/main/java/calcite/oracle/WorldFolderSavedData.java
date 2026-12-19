package calcite.oracle;

// SavedDataType selection from pinned Calcite datafix/saved.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.SavedDataMigration;
import java.util.List;
import java.util.Set;

final class WorldFolderSavedData {
    private static final Set<String> UNCHANGED=Set.of("command_storage","ender_dragon_fight","game_rules",
            "scheduled_events","stopwatches","wandering_trader","weather","world_clocks");

    private WorldFolderSavedData() {}

    static SavedDataMigration.Result upgrade(String id,CompoundTag root) {
        int version=SavedDataMigration.version(root);
        var unchanged=new SavedDataMigration.Result(root,List.of());
        if(version>=MinecraftProtocol.DATA_VERSION||!id.startsWith("minecraft:")) return unchanged;
        String path=id.substring("minecraft:".length());
        if(UNCHANGED.contains(path)) return unchanged;
        String kind=SavedDataMigration.kind("minecraft",path);
        if(kind!=null&&SavedDataMigration.supports(kind)) return SavedDataMigration.upgrade(kind,root,version,MinecraftProtocol.DATA_VERSION);
        if(Set.of("scoreboard").contains(path))
            throw new UnsupportedOperationException("historical saved-data migration "+id);
        return unchanged;
    }
}
