package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class SavedDataFixOracleTest {
    public static void main(String[] args) {
        var border = Map.<String, Object>of("type", "saved_data_world_border",
                "snbt", "{DataVersion:5141,data:{warning_time:7L}}");
        check(border, "{DataVersion:5141,data:{warning_time:7L}}");
        check(Map.of("type", border.get("type"), "snbt", border.get("snbt"), "version", "4294971952"),
                "{DataVersion:5141,data:{warning_time:140}}");
        check(Map.of("type", "saved_data_map_index", "snbt", "{DataVersion:1924,data:{map:5}}"),
                "{data:{DataVersion:1924,data:{map:5}}}");
        check(Map.of("type", "saved_data_forced_chunks", "snbt", "{DataVersion:4189,data:{Forced:[L;4294967298L,-1L]}}"),
                "{DataVersion:4189,data:{tickets:[{chunk_pos:[I;2,1],level:31,ticks_left:0L,type:\"minecraft:forced\"},"
                        + "{chunk_pos:[I;-1,-1],level:31,ticks_left:0L,type:\"minecraft:forced\"}]}}");
        check(Map.of("type", "saved_data_random_sequences", "snbt", "{data:{seed:9L}}"),
                "{data:{sequences:{seed:9L}}}");
        for (String type : List.of("player", "chunk", "stats", "saved_data_scoreboard", "saved_data_weather"))
            unsupported(Map.of("type", type, "snbt", "{}"));
        unsupported(Map.of("type", "saved_data_raids"));
        unsupported(Map.of("type", "saved_data_raids", "snbt", "{}", "dimension", "minecraft:overworld"));
        try {
            SavedDataFixOracle.run(Map.of("type", "saved_data_raids", "snbt", "{} {}"), List.of());
            throw new AssertionError("accepted trailing data");
        } catch (IllegalArgumentException expected) { }
        System.out.println("Saved datafix oracle: forced tickets, border versions, map index, random sequences and scope");
    }

    private static void check(Map<String, Object> input, String snbt) {
        var actual = SavedDataFixOracle.run(input, List.of());
        if (!Map.of("snbt", snbt).equals(actual)) throw new AssertionError("expected " + snbt + ", got " + actual);
    }

    private static void unsupported(Map<String, Object> input) {
        try {
            SavedDataFixOracle.run(input, List.of());
            throw new AssertionError("accepted unverified datafix type or mode: " + input);
        } catch (UnsupportedOperationException expected) { }
    }
}
