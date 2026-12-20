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
        itemPatches();
        System.out.println("detached hover: canonical passive metadata, precise diagnostics and unchanged live gate");
    }

    private static void itemPatches()throws Exception{
        var tracker=TextLiteralOracle.run(Map.of("snbt","""
                {text:"label",hover_event:{action:"show_item",id:"stone",components:{enchantment_glint_override:1b,
                tooltip_display:{hide_tooltip:0b,split_lines:0b}}}}
                """),List.of());
        check(tracker.output().equals(Map.of("plain","label","json",
                "{\"hover_event\":{\"action\":\"show_item\",\"components\":{\"minecraft:enchantment_glint_override\":true,"
                        +"\"minecraft:tooltip_display\":{\"split_lines\":false}},\"id\":\"minecraft:stone\"},\"text\":\"label\"}")),
                "passive flags remain booleans and explicit default tooltip fields elide");

        String bundle="""
                {text:"bag",hover_event:{action:"show_item",id:"bundle",components:{bundle_contents:[
                {id:"stone",count:1,components:{enchantment_glint_override:1b,custom_name:"label"}}]}}}
                """;
        var payload=TextLiteralOracle.run(Map.of("snbt",bundle),List.of());
        check(payload.output().equals(Map.of("plain","bag","json",
                "{\"hover_event\":{\"action\":\"show_item\",\"components\":{\"minecraft:bundle_contents\":["
                        +"{\"components\":{\"minecraft:custom_name\":\"label\",\"minecraft:enchantment_glint_override\":true},"
                        +"\"id\":\"minecraft:stone\"}]},\"id\":\"minecraft:bundle\"},\"text\":\"bag\"}")),
                "passive nested item patch and default count");
        outside(()->BlockSavedText.read(CommandSnbtPrefix.read(bundle,0).orElseThrow().value()));
        outside(()->TextLiteralOracle.run(Map.of("snbt",
                bundle.replace("custom_name:\"label\"","profile:{name:\"label\"}")),List.of()));
        outside(()->TextLiteralOracle.run(Map.of("snbt",
                bundle.replace("custom_name:\"label\"","custom_data:{value:\"label\"}")),List.of()));
        outside(()->TextLiteralOracle.run(Map.of("snbt",bundle.replace("custom_name:\"label\"",
                "custom_name:{text:\"label\",click_event:{action:\"run_command\",command:\"noop\"}}")),List.of()));
    }

    @FunctionalInterface private interface Read {void run()throws Exception;}
    private static void outside(Read read)throws Exception{
        try{read.run();}
        catch(UnsupportedOperationException unsupported){return;}
        throw new AssertionError("unexpected component acceptance");
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
