package calcite.oracle;

// SavedDataType version boundaries from pinned MIT Calcite datafix/saved.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import java.util.Map;
import java.util.Set;

final class WorldFolderSavedData {
    private static final Set<String> UNCHANGED=Set.of("command_storage","ender_dragon_fight","game_rules",
            "scheduled_events","stopwatches","wandering_trader","weather","world_clocks");
    private static final Map<String,Integer> LAST_FIX=Map.of("raids",4309,"chunk_tickets",4309,
            "random_sequences",3565,"world_border",4657);

    private WorldFolderSavedData() {}
    static CompoundTag upgrade(String id,CompoundTag root) {
        int version=WorldFolderOracle.rawInt(root.children().get("DataVersion"),1343);
        if(version>=MinecraftProtocol.DATA_VERSION) return root;
        String path=id.substring(id.indexOf(':')+1);
        if(path.equals("command_storage") || !id.startsWith("minecraft:") || UNCHANGED.contains(path)) return root;
        if(path.equals("maps/last_id")) return version<1925?new CompoundTag(Map.of("data",root)):root;
        Integer last=LAST_FIX.get(path);
        if(last!=null) {
            if(version>=last || !root.children().containsKey("data")) return root;
            throw new UnsupportedOperationException("historical saved-data migration "+id);
        }
        if(path.startsWith("maps/") || Set.of("scoreboard","custom_boss_events","world_gen_settings").contains(path))
            throw new UnsupportedOperationException("historical saved-data migration "+id);
        return root;
    }
}
