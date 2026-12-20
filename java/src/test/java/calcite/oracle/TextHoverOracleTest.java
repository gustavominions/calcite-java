package calcite.oracle;

import calcite.command.BlockSavedText;
import calcite.world.CommandSnbtPrefix;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class TextHoverOracleTest {
    public static void main(String[] args)throws Exception{
        var pig=TextLiteralOracle.run(Map.of("json","""
                {"text":"a","hover_event":{"action":"show_entity","id":"pig","uuid":[1,2,3,4]}}
                """),List.of());
        check(pig.output().equals(Map.of("plain","a","json",
                "{\"hover_event\":{\"action\":\"show_entity\",\"id\":\"minecraft:pig\",\"uuid\":[1,2,3,4]},\"text\":\"a\"}")),"normalized name and canonical JSON");
        check(HexFormat.of().formatHex(pig.blobs().getFirst()).equals(
                "0a080004746578740001610a000b686f7665725f6576656e74080006616374696f6e000b73686f775f656e746974790800026964000d6d696e6563726166743a7069670b00047575696400000004000000010000000200000003000000040000"),"reference network NBT");
        var malformed=TextLiteralOracle.run(Map.of("json","""
                {"text":"a","hover_event":{"action":"show_entity","id":"pig","uuid":"nope"}}
                """),List.of());
        check(malformed.output().equals(Map.of("error",
                "Failed to parse either. First: Not a json array: \"nope\"; Second: Invalid UUID nope: Invalid UUID string: nope"))
                &&malformed.blobs().isEmpty(),"bad UUID is a diagnostic, not metadata");
        var passive=CommandSnbtPrefix.read("{text:\"a\",hover_event:{action:\"show_entity\",id:\"pig\",uuid:[I;1,2,3,4]}}",0)
                .orElseThrow().value();
        outside(()->BlockSavedText.read(passive));
        outside(()->TextLiteralOracle.run(Map.of("json","""
                {"text":"a","hover_event":{"action":"show_text","value":{"text":"tip","click_event":{"action":"run_command","command":"noop"}}}}
                """),List.of()));
        System.out.println("detached hover: canonical entity metadata, precise diagnostics and unchanged live gate");
    }

    @FunctionalInterface private interface Read {void run()throws Exception;}
    private static void outside(Read read)throws Exception{
        try{read.run();}
        catch(UnsupportedOperationException unsupported){return;}
        throw new AssertionError("unexpected component acceptance");
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
