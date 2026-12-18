package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.SplitLevelMetadataFileFix;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class SplitLevelMetadataFileFixTest {
    private static final String LEVEL = "{Data:{DataVersion:4770,LevelName:\"test\",Time:5L,Difficulty:3s,"
            + "hardcore:0.5d,DifficultyLocked:1b,singleplayer_uuid:[I;1,2,3,4],rainTime:4s,raining:0.25d,"
            + "WanderingTraderSpawnChance:30,WanderingTraderId:[I;3,4,5,6],"
            + "DragonFight:{DragonKilled:1b,IsRespawning:1b},"
            + "ScheduledEvents:[7,{Name:\"first\",TriggerTime:9L,Callback:{Type:\"function\",Name:\"demo:x\"}}],"
            + "WorldGenSettings:{dimensions:{},generate_features:0b,seed:5L},"
            + "world_border:{center_x:19s,center_z:-25d},game_rules:{\"minecraft:spectators_generate_chunks\":0b},"
            + "world_clocks:{\"minecraft:overworld\":{total_ticks:88L}},CustomBossEvents:{}}}";

    public static void main(String[] args) throws Exception {
        var input = (CompoundTag)CommandSnbtPrefix.read(LEVEL, 0).orElseThrow().value();
        var plan = SplitLevelMetadataFileFix.plan(input, 123L);
        equal(new LongTag(123L), plan.level().children().get("LastPlayed"));
        equal(11, plan.savedData().size());
        equal(new IntTag(4770), ((CompoundTag)input.children().get("Data")).children().get("DataVersion"));
        for (var file : plan.savedData().values()) {
            var bytes = NbtCodec.writeNamed(new NbtCodec.Named("", file));
            equal(file, NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag());
        }

        var withBackup = Map.<String, Object>of("files", List.of(file("level.dat", LEVEL),
                file("level.dat_old", "{Data:{DataVersion:4771,LevelName:\"discarded\"}}")));
        var result = PostLayoutFileFixOracle.run(withBackup, List.of(), true, true, false);
        var tree = ((List<?>)result.get("tree")).stream().map(row -> (Map<?, ?>)row)
                .collect(Collectors.toMap(row -> row.get("path"), row -> row));
        equal(false, tree.containsKey("world/level.dat_old"));
        equal("☃", tree.get("world/session.lock").get("text"));
        equal(9, ((List<?>)result.get("lines")).size());
        equal("{DataVersion:5141,LastPlayed:0L,LevelName:\"test\",Time:5L,"
                + "Version:{Id:5141,Name:\"26.4.1\",Series:\"main\",Snapshot:0b},"
                + "difficulty_settings:{difficulty:\"hard\",hardcore:1b,locked:1b},singleplayer_uuid:[I;1,2,3,4]}",
                result.get("level"));
        equal("{DataVersion:4899,data:{\"minecraft:spectators_generate_chunks\":1b}}",
                tree.get("world/data/minecraft/game_rules.dat").get("snbt"));
        equal("{DataVersion:4772,data:{events:[7,{callback:{id:\"demo:x\",type:\"function\"},id:\"first\",trigger_time:9L}]}}",
                tree.get("world/data/minecraft/scheduled_events.dat").get("snbt"));
        equal("{DataVersion:4772,data:{center_x:2.375d,center_z:-3.125d}}",
                tree.get("world/dimensions/minecraft/the_nether/data/minecraft/world_border.dat").get("snbt"));
        equal("{DataVersion:4772,data:{dragon_killed:1b,respawn_stage:\"start\",respawn_time:0}}",
                tree.get("world/dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat").get("snbt"));
        equal("{DataVersion:4772,data:{dimensions:{},generate_structures:0b,seed:5L}}",
                tree.get("world/data/minecraft/world_gen_settings.dat").get("snbt"));

        var alreadyPrepared = Map.<String, Object>of("files", List.of(
                file("level.dat", "{Data:{DataVersion:4771,world_gen_settings:[1,2]}}")));
        var moved = PostLayoutFileFixOracle.run(alreadyPrepared, List.of(), false, true, false);
        var saved = Map.of("path", "world/data/minecraft/world_gen_settings.dat",
                "snbt", "{DataVersion:4772,data:[1,2]}");
        equal(true, ((List<?>)moved.get("tree")).contains(saved));
        refuse(alreadyPrepared, true, false);
        for (String level : List.of(LEVEL.replace("4770", "4769"), LEVEL.replace("4770", "4772"),
                "{Data:{DataVersion:4771,Player:{},world_gen_settings:5}}", "{Data:{DataVersion:4771}}"))
            refuse(Map.of("files", List.of(file("level.dat", level))), false, true);
        refuse(Map.of("files", List.of(file("level.dat", LEVEL), file("data/minecraft/game_rules.dat", "{}"))), false, true);
        refuse(Map.of("files", List.of(file("level.dat", LEVEL)), "dirs", List.of("DIM-1")), false, true);
        System.out.println("Split level metadata: extracted files, mixed events, rule version, border scaling and shape limits");
    }

    private static Map<String, String> file(String path, String snbt) {
        return Map.of("path", path, "snbt", snbt);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }

    private static void refuse(Map<String, Object> input, boolean postLayout, boolean splitLevel) {
        try {
            PostLayoutFileFixOracle.run(input, List.of(), postLayout, splitLevel, false);
            throw new AssertionError("accepted outside the metadata split scope");
        } catch (UnsupportedOperationException expected) { }
    }
}
