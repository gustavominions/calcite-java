package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class EmbeddedPlayerRespawnTest {
    public static void main(String[] args) {
        var old = run(4189, "DataVersion:4313,SpawnX:3,SpawnY:70,SpawnZ:-9,SpawnAngle:-45.25f,"
                + "SpawnDimension:\"minecraft:the_nether\",SpawnForced:1b");
        require(player(old).equals("{DataVersion:4772,respawn:{dimension:\"minecraft:the_nether\",forced:1b,"
                + "pitch:0.0f,pos:[I;3,70,-9],yaw:-45.25f}}"));
        require(((String)old.get("level")).contains("singleplayer_uuid:[I;0,0,0,0]"));
        require(!((String)old.get("level")).contains("Player:"));

        var unversioned = player(run(4771, "SpawnX:0,SpawnY:64,SpawnZ:0"));
        require(unversioned.equals("{DataVersion:4772,equipment:{},respawn:{dimension:\"minecraft:overworld\","
                + "pitch:0.0f,pos:[I;0,64,0],yaw:0.0f}}"));
        require(player(run(4771, "DataVersion:4314,respawn:{pos:[I;4,75,9],angle:180.0f,forced:0b}"))
                .equals("{DataVersion:4772,respawn:{dimension:\"minecraft:overworld\",forced:0b,pitch:0.0f,pos:[I;4,75,9],yaw:180.0f}}"));
        require(player(run(4771, "DataVersion:4548,respawn:{pos:[I;4,75,9],dimension:\"minecraft:the_end\",yaw:10.5f,pitch:-4.0f}"))
                .equals("{DataVersion:4772,respawn:{dimension:\"minecraft:the_end\",pitch:-4.0f,pos:[I;4,75,9],yaw:10.5f}}"));

        refuse("SpawnX:3,SpawnY:70");
        refuse("SpawnX:3,SpawnY:70,SpawnZ:-9,SpawnDimension:\"demo:custom\"");
        refuse("SpawnX:3,SpawnY:70,SpawnZ:-9,SpawnAngle:45.0d");
        refuse("DataVersion:4314,SpawnX:3,SpawnY:70,SpawnZ:-9");
        refuse("DataVersion:4314,respawn:{pos:[I;4,75],angle:90.0f}");
        refuse("DataVersion:4548,respawn:{pos:[I;4,75,9],angle:90.0f}");
        refuse("DataVersion:4200,SpawnX:3,SpawnY:70,SpawnZ:-9,respawn:{pos:[I;4,75,9]}");
        refuse("SpawnX:3,SpawnY:70,SpawnZ:-9,Inventory:[{id:\"minecraft:stone\",count:1}]");
        System.out.println("Embedded respawn: old inline point, 4314 and 4548 boundary, stock dimensions and scoped refusal");
    }

    private static String player(Map<String, Object> result) {
        for (Object item : (List<?>)result.get("tree")) {
            if (item instanceof Map<?, ?> row && "world/players/data/00000000-0000-0000-0000-000000000000.dat".equals(row.get("path")))
                return (String)row.get("snbt");
        }
        throw new AssertionError("missing virtual player data");
    }

    private static Map<String, Object> run(int version, String fields) {
        var files = List.of(Map.of("path", "level.dat", "snbt", "{Data:{DataVersion:" + version
                + ",LevelName:\"respawn\",Player:{" + fields + "}}}"));
        return PostLayoutFileFixOracle.run(Map.of("files", files), List.of(), false, true, true);
    }

    private static void refuse(String fields) {
        try {
            run(4771, fields);
            throw new AssertionError("accepted outside the embedded respawn scope");
        } catch (UnsupportedOperationException expected) { }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("unexpected embedded player respawn");
    }
}
