package calcite.oracle;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyLevelMetadataPacking;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class LegacyLevelFileFixOracleTest {
    private static final String LEVEL = """
            {Data:{DataVersion:4189,LevelName:"test",SpawnX:10,SpawnY:64,SpawnZ:-20,SpawnAngle:93.25f,
            BorderCenterX:16.0d,BorderCenterZ:-24.0d,Time:1000L,DayTime:25000L,
            enabled_features:["minecraft:vanilla","minecraft:locator_bar"],removed_features:["minecraft:already_gone"],
            CustomBossEvents:{"demo:boss":{Name:'{"text":"Boss","bold":"true"}',Players:[]}},
            GameRules:{allowFireTicksAwayFromPlayer:"true",randomTickSpeed:"-5",keepInventory:"TRUE",
            disableRaids:"true",commandBlocksEnabled:"false",enableCommandBlocks:"true",
            commandModificationBlockLimit:"0",snowAccumulationHeight:"999",
            minecartMaxSpeed:"wat",unknown:"unchanged",gameLoopFunction:"discarded"},
            WorldGenSettings:[1,2]}}
            """;

    public static void main(String[] args) {
        var original = (CompoundTag)CommandSnbtPrefix.read(LEVEL, 0).orElseThrow().value();
        var packed = LegacyLevelMetadataPacking.pack(original);
        equal(new IntTag(4770), ((CompoundTag)packed.children().get("Data")).children().get("DataVersion"));
        equal(new IntTag(4189), ((CompoundTag)original.children().get("Data")).children().get("DataVersion"));

        var result = run("level.dat_old", LEVEL);
        var lines = (List<?>)result.get("lines");
        equal(List.of("WARN Failed to load world data from world/level.dat",
                "INFO Attempting to use fallback world/level.dat_old", "INFO Starting upgrade for world \"world\"",
                "ERROR Not a map: [1,2]"), lines.subList(0, 4));
        var tree = ((List<?>)result.get("tree")).stream().map(row -> (Map<?, ?>)row)
                .collect(Collectors.toMap(row -> row.get("path"), row -> row));
        equal(false, tree.containsKey("world/level.dat_old"));
        equal("{DataVersion:4772,data:{\"minecraft:command_blocks_work\":0b,\"minecraft:fire_spread_radius_around_player\":-1,"
                + "\"minecraft:keep_inventory\":1b,\"minecraft:max_block_modifications\":1,\"minecraft:max_minecart_speed\":\"wat\","
                + "\"minecraft:max_snow_accumulation_height\":8,\"minecraft:raids\":0b,\"minecraft:random_tick_speed\":0,unknown:\"unchanged\"}}",
                tree.get("world/data/minecraft/game_rules.dat").get("snbt"));
        equal("{DataVersion:4772,data:{\"demo:boss\":{Name:{bold:1b,text:\"Boss\"},Players:[]}}}",
                tree.get("world/data/minecraft/custom_boss_events.dat").get("snbt"));
        equal("{DataVersion:4772,data:{\"minecraft:overworld\":{paused:0b,total_ticks:25000L}}}",
                tree.get("world/data/minecraft/world_clocks.dat").get("snbt"));
        var level = (String)result.get("level");
        equal(true, level.contains("enabled_features:[\"minecraft:vanilla\"]"));
        equal(true, level.contains("removed_features:[\"minecraft:already_gone\",\"minecraft:locator_bar\"]"));
        equal(true, level.contains("spawn:{dimension:\"minecraft:overworld\",pitch:0.0f,pos:[I;10,64,-20],yaw:93.25f}"));

        String older = """
                {Data:{DataVersion:2730,LevelName:"old",enabled_features:["minecraft:vanilla","minecraft:bundle",
                "minecraft:locator_bar","minecraft:update_1_21","minecraft:winter_drop","minecraft:update_1_20"],
                DimensionData:{"1":{DragonFight:{DragonKilled:1b,ExitPortalLocation:{X:8,Y:64,Z:-8}}}}}}
                """;
        var migrated = run("level.dat", older);
        var migratedLevel = (String)migrated.get("level");
        equal(true, migratedLevel.contains("enabled_features:[\"minecraft:vanilla\"]"));
        equal(true, migratedLevel.contains("removed_features:[\"minecraft:update_1_20\",\"minecraft:update_1_21\","
                + "\"minecraft:bundle\",\"minecraft:winter_drop\",\"minecraft:locator_bar\"]"));
        var migratedTree = ((List<?>)migrated.get("tree")).stream().map(row -> (Map<?, ?>)row)
                .collect(Collectors.toMap(row -> row.get("path"), row -> row));
        String dragon = "world/dimensions/minecraft/the_end/data/minecraft/ender_dragon_fight.dat";
        equal("{DataVersion:4772,data:{dragon_killed:1b,exit_portal_location:[I;8,64,-8]}}", migratedTree.get(dragon).get("snbt"));
        var afterDragonFix = run("level.dat", older.replace("2730", "3459"));
        equal(false, ((List<?>)afterDragonFix.get("tree")).stream().map(row -> (Map<?, ?>)row)
                .anyMatch(row -> dragon.equals(row.get("path"))));

        for (String text : List.of(LEVEL.replace("4189", "2729"), LEVEL.replace("4189", "4770"),
                "{Data:{DataVersion:4189,Player:{},Time:1L}}",
                "{Data:{DataVersion:4189,WorldGenSettings:{dimensions:{\"demo:custom\":{generator:{type:\"demo:custom\"}}}}}}"))
            try {
                run("level.dat", text);
                throw new AssertionError("accepted outside the legacy metadata scope");
            } catch (UnsupportedOperationException expected) { }
        System.out.println("Legacy level metadata: boundary, fallback, diagnostics, gamerules, clock, spawn, flags, boss labels and End fight");
    }

    private static Map<String, Object> run(String path, String content) {
        return PostLayoutFileFixOracle.run(Map.of("files", List.of(Map.of("path", path, "snbt", content))),
                List.of(), false, false, true);
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
