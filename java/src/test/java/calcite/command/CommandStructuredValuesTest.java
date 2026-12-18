package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;

public final class CommandStructuredValuesTest {
    public static void main(String[] args) throws IOException {
        success("tellraw @s {text:'Check ♥',color:'#ff00ff',bold:true}");
        success("tellraw @s {translate:'chat.type.text',with:['A','☃'],extra:['!']}");
        success("give @s stick[custom_name='{literal display only}']");
        success("give @s pig_spawn_egg[entity_data={id:\"minecraft:pig\",CustomName:\"qa\"}]");
        success("scoreboard objectives add qa minecraft.mined:minecraft.oak_log");
        success("scoreboard objectives add qa minecraft.custom:minecraft.jump");
        var rejected=CommandParser.parse("scoreboard objectives add qa minecraft.mined:minecraft.Missing",4);
        var diagnostic=(NbtCodec.CompoundTag)NbtCodec.readNetwork(rejected.blobs().getFirst());
        assert diagnostic.children().get("translate").equals(new NbtCodec.StringTag("command.exception"));
        String enchant="give @s shears[enchantments={\"minecraft:unbreaking\":3}]";
        try {
            CommandParser.parse(enchant,4);
            throw new AssertionError("missing enchantment registry silently guessed");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("enchantment registry");
        }
        var accepted=CommandParser.parse(enchant,4,name -> name.equals("minecraft:enchantment") ?
                Set.of("minecraft:unbreaking") : null);
        assert accepted.output().get("error")==null && accepted.output().get("cursor").equals(enchant.length());
    }

    private static void success(String input) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("error")==null && result.blobs().isEmpty();
        assert result.output().get("cursor").equals(input.length());
    }
}
