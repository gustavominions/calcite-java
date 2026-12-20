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
        try {
            SavedDataFixOracle.run(Map.of("type", "saved_data_raids"), List.of());
            throw new AssertionError("accepted datafix without SNBT or a blob");
        } catch (IllegalArgumentException expected) { }
        unsupported(Map.of("type", "saved_data_raids", "snbt", "{}", "dimension", "minecraft:overworld"));
        try {
            SavedDataFixOracle.run(Map.of("type", "saved_data_raids", "snbt", "{} {}"), List.of());
            throw new AssertionError("accepted trailing data");
        } catch (IllegalArgumentException expected) { }
        bossEvents();
        System.out.println("Saved datafix oracle: forced tickets, border versions, map index, random sequences, boss labels and scope");
    }

    private static void bossEvents() {
        String old = "{DataVersion:4289,data:{one:{Name:'{\"text\":\"Boss\",\"bold\":\"true\"}',Value:5},two:{Max:8},bad:4},keep:1b}";
        check(boss(old), "{DataVersion:4289,data:{bad:4,one:{Name:{bold:1b,text:\"Boss\"},Value:5},two:{Max:8}},keep:1b}");
        check(boss("{DataVersion:4290,data:{x:{Name:{text:\"Boss\",italic:\"false\"}}}}"),
                "{DataVersion:4290,data:{x:{Name:{italic:0b,text:\"Boss\"}}}}");
        check(boss("{DataVersion:4291,data:{x:{Name:{text:\"Boss\",clickEvent:{action:\"suggest_command\",value:\"/say ok\"}}}}}"),
                "{DataVersion:4291,data:{x:{Name:{click_event:{action:\"suggest_command\",command:\"/say ok\"},text:\"Boss\"}}}}");
        unsupported(boss(old.replace("4289", "4288")));
        unsupported(boss(old.replace("4289", "4292")));
        unsupported(boss("{DataVersion:4289,data:{x:{Value:5}}}"));
        unsupported(boss("{DataVersion:4291,data:{x:{Name:{text:\"Boss\",hoverEvent:{action:\"show_item\",contents:{id:\"minecraft:stone\"}}}}}}"));
    }

    private static Map<String, Object> boss(String snbt) {
        return Map.of("type", "saved_data_custom_boss_events", "snbt", snbt);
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
