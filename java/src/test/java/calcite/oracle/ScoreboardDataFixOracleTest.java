package calcite.oracle;

import java.util.List;
import java.util.Map;

public final class ScoreboardDataFixOracleTest {
    public static void main(String[] args) {
        check("{DataVersion:1451,data:{Objectives:[{Name:\"a\",CriteriaName:\"stat.swimOneCm\",DisplayName:\"Swim\"},"
                        + "{Name:\"b\",CriteriaName:\"health\"}],DisplaySlots:{slot_0:\"a\",slot_18:\"b\",slot_19:\"remains\"}}}",
                "{DataVersion:1451,data:{DisplaySlots:{list:\"a\",sidebar.team.white:\"b\",slot_19:\"remains\"},"
                        + "Objectives:[{CriteriaName:\"minecraft.custom:minecraft.walk_on_water_one_cm\",DisplayName:{text:\"Swim\"},Name:\"a\",RenderType:\"integer\"},"
                        + "{CriteriaName:\"health\",Name:\"b\",RenderType:\"hearts\"}]}}");
        check("""
                {DataVersion:4289,data:{Objectives:[{Name:"a",CriteriaName:"mined:chain",DisplayName:'{"text":"hello","bold":"TRUE","hoverEvent":{"action":"show_text","contents":{"text":"tip","italic":"false"}}}'}]}}
                """, """
                {DataVersion:4289,data:{Objectives:[{CriteriaName:"minecraft.mined:minecraft.iron_chain",DisplayName:{bold:1b,hover_event:{action:"show_text",value:{italic:0b,text:"tip"}},text:"hello"},Name:"a"}]}}
                """);
        check("""
                {DataVersion:4291,data:{Objectives:[{CriteriaName:"mined:stone",DisplayName:{text:"docs",bold:"true",clickEvent:{action:"open_url",value:"https://example.com"}}}]}}
                """, """
                {DataVersion:4291,data:{Objectives:[{CriteriaName:"minecraft.mined:minecraft.stone",DisplayName:{bold:"true",click_event:{action:"open_url",url:"https://example.com"},text:"docs"}}]}}
                """);
        refuse("{DataVersion:3565,data:{DisplaySlots:{slot_1:\"a\",sidebar:\"b\"}}}");
        refuse("{DataVersion:4289,data:{Teams:[{DisplayName:\"5\"}]}}");
        refuse("{DataVersion:5000,data:{Objectives:[{CriteriaName:\"mined:stone\",DisplayName:{text:\"x\",hover_event:{action:\"show_item\",id:\"stone\"}}}]}}");
        refuse("{DataVersion:5125,data:{Objectives:[{CriteriaName:\"mined:stone\"}]}}");
        refuse("{DataVersion:4289,data:{Objectives:[]}}");
        System.out.println("Scoreboard datafix: slots, versioned criteria, typed labels and explicit exclusions");
    }

    private static void check(String source, String target) {
        var actual = run(source);
        if (!Map.of("snbt", target.strip()).equals(actual)) throw new AssertionError("expected " + target + ", got " + actual);
    }

    private static void refuse(String source) {
        try {
            run(source);
            throw new AssertionError("accepted outside the scoreboard migration slice: " + source);
        } catch (UnsupportedOperationException expected) { }
    }

    private static Map<String, Object> run(String source) {
        return ScoreboardDataFixOracle.run(Map.of("type", "saved_data_scoreboard", "snbt", source), List.of());
    }
}
