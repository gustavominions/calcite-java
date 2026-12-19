package calcite.oracle;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class LevelTailDataFixOracleTest {
    public static void main(String[] args) throws Exception {
        // Digests from the pinned original adapter, covering separate version boundaries.
        check("""
                {DataVersion:9999,SpawnX:7s,SpawnY:"no",SpawnZ:-2L,SpawnAngle:2.25d,Time:41.9d,DayTime:"no",
                GameRules:{disableRaids:"TRUE",maxCommandChainLength:"-2",allowFireTicksAwayFromPlayer:"true",newField:"stay"},
                hardcore:0.5d,DifficultyLocked:1b,Difficulty:3b,WanderingTraderSpawnDelay:4b,
                ScheduledEvents:[{Name:"x:y",TriggerTime:9L,Callback:{Type:"function",Name:"x:y"}}],
                WorldGenSettings:{seed:9L,generate_features:1b},Extra:"keep"}
                """, "4294971843", "c200af3e0eaac29f6358d78d95c2984d06d6b919ad0c43611551e92d1df50bb0");
        check("""
                {DataVersion:4770,DragonFight:{IsRespawning:1b,DragonKilled:1b,Dragon:[I;1,2,3,4],ExitPortalLocation:[I;0,10,0]},
                Difficulty:7b,ScheduledEvents:8,DayTime:44L,Player:{Inventory:[]},world_clocks:9b}
                """, null, "86bddd2eb09c2dc8b56cdbc351dc3539567525b7d72ae4a0768660243dbcab49");
        check("{DataVersion:4771,Difficulty:2b,DragonFight:{IsRespawning:1b},ScheduledEvents:8}",
                null, "86ca8c6fbf160cca7ee169047f5214dc7e6750925e18cb6651d56daa4139fa60");
        check("""
                {DataVersion:4423,enabled_features:["minecraft:locator_bar","minecraft:bundle","minecraft:locator_bar"],
                removed_features:["example:old"]}
                """, null, "3f5b71691123cf54df6aea9a8959acd488e7122cf1acc38439f2eeb4690bf382");

        outside("{DataVersion:4291}", "modern level metadata");
        outside("""
                {DataVersion:4500,CustomBossEvents:{boss:{Name:{text:"name",extra:[
                {text:" more",hover_event:{action:"show_item",id:"minecraft:stick",count:1}}]}}}}
                """, "boss label item");
        System.out.println("Level tail: exact clock, registry, flag and saved-data preparation witnesses matched");
    }

    private static void check(String data, String version, String expected) throws Exception {
        var input = new HashMap<String, Object>(Map.of("type", "level", "snbt", data));
        if (version != null) input.put("version", version);
        String value = Json.stringify(SavedDataFixOracle.run(input, List.of()));
        var actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        if (!expected.equals(actual)) throw new AssertionError(value);
    }

    private static void outside(String data, String reason) {
        try {
            SavedDataFixOracle.run(Map.of("type", "level", "snbt", data), List.of());
            throw new AssertionError("accepted " + data);
        } catch (UnsupportedOperationException refused) {
            if (!refused.getMessage().contains(reason)) throw new AssertionError(refused);
        }
    }
}
