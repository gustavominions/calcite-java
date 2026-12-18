package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;

public final class CommandComponentCodecsTest {
    public static void main(String[] args) throws IOException {
        valid("tellraw @s {text:\"alpha\",selector:\"@q\",metadata:\"ignored\"}");
        valid("tellraw @s {nbt:\"SelectedItem.id\",storage:\"qa:component\",translated:true}");
        valid("tellraw @s {sprite:\"block/dirt\",fallback:{keybind:\"key.jump\"}}");
        valid("tellraw @s {text:\"hover\",hover_event:{action:show_text,value:{text:\"qa\"}}}");
        valid("tellraw @s {text:\"short color\",color:\"#0F\"}");
        valid("scoreboard objectives modify qa numberformat styled {color:blue,italic:2s,font:\"minecraft:default\"}");
        valid("waypoint modify @s color hex 6a1Df0");
        rejected("tellraw @s {score:{name:\"@s\",target:qa}}","argument.component.invalid","No matching codec found");
        rejected("tellraw @s {selector:\"@q\"}","argument.component.invalid","No matching codec found");
        rejected("tellraw @s {type:text,keybind:\"key.jump\"}","argument.component.invalid","No key text in MapLike");
        rejected("give @s stick[item_name={text:a,color:\"#FFFFFFFF\"}]","arguments.item.component.malformed","Invalid color value: #FFFFFFFF");
        rejected("scoreboard objectives modify qa numberformat styled {color:\"#G00\"}","argument.style.invalid","Invalid color value: #G00");
        rejected("waypoint modify @s color hex G2B","command.exception","Error at index 0 in: \"G\"");
        rejected("waypoint modify @s color hex AA","argument.hexcolor.invalid","AA");
        try {
            CommandParser.parse("tellraw @s {text:\"inert\",click_event:{action:run_command,command:\"say not_executed\"}}",4);
            throw new AssertionError("guessed an unported component event");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("component click event");
        }
    }
    private static void valid(String source) throws IOException {
        var result=CommandParser.parse(source,4);
        assert result.output().get("error")==null && result.blobs().isEmpty() : result.output();
        assert result.output().get("cursor").equals(source.length()) : result.output();
    }
    private static void rejected(String source,String translate,String why) throws IOException {
        var result=CommandParser.parse(source,4);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag(translate)) : message;
        var arguments=(NbtCodec.ListTag)message.children().get("with");
        assert ((NbtCodec.StringTag)arguments.elements().getLast()).value().contains(why) : message;
    }
}
