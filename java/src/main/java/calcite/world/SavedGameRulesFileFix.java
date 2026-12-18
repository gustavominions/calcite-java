package calcite.world;

// Detached slice of pinned Calcite storage/filefix.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** The post-layout 4899 spectator rule fix. Does not read, write, or stage a world. */
public final class SavedGameRulesFileFix {
    public static final String PATH = "data/minecraft/game_rules.dat";
    private static final int FIRST_LAYOUT = 4772;
    private static final int VERSION = 4899;
    private static final String RULE = "minecraft:spectators_generate_chunks";

    private SavedGameRulesFileFix() {}

    public record Plan(Optional<CompoundTag> replacement,List<String> info) {
        public Plan { Objects.requireNonNull(replacement);info=List.copyOf(info); }
    }

    /**
     * Plans a replacement using level.dat's decoded Data compound from the 4772 or later
     * layout. Earlier layouts need the preceding file fixes first and are not accepted here.
     * An empty replacement leaves existing files alone.
     */
    public static Plan plan(CompoundTag levelData,Optional<CompoundTag> gameRules) {
        Objects.requireNonNull(levelData);Objects.requireNonNull(gameRules);
        int from=ChunkSidecarNbt.version(levelData,-1);
        if(from<FIRST_LAYOUT)throw new IllegalArgumentException("spectator file fix requires the 4772 world layout");
        var level=levelData.children();
        if(from>=VERSION||!level.containsKey("singleplayer_uuid")
                ||!(level.get("difficulty_settings") instanceof CompoundTag difficulty))
            return new Plan(Optional.empty(),List.of());
        var hardcore=ChunkSidecarNbt.number(difficulty.children().get("hardcore"));
        if(hardcore==null||hardcore.doubleValue()==0.0d)return new Plan(Optional.empty(),List.of());
        if(gameRules.isEmpty())return new Plan(Optional.empty(),List.of("Missing file: /"+PATH));

        var saved=gameRules.orElseThrow().children();
        var rules=saved.getOrDefault("data",new CompoundTag(Map.of()));
        if(rules instanceof CompoundTag compound&&compound.children().containsKey(RULE)){
            var values=new HashMap<>(compound.children());
            values.put(RULE,new ByteTag((byte)1));
            rules=new CompoundTag(values);
        }
        return new Plan(Optional.of(new CompoundTag(Map.of("DataVersion",new IntTag(VERSION),"data",rules))),List.of());
    }
}
