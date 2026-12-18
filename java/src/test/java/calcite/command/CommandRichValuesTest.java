package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;
import java.util.function.Function;

public final class CommandRichValuesTest {
    private static final Function<String,Set<String>> NAMES=name -> name.equals("minecraft:enchantment")
            ? Set.of("minecraft:unbreaking") : null;

    public static void main(String[] args) throws IOException {
        valid("give @s potion[potion_contents=\"minecraft:long_swiftness\"]");
        valid("give @s potion[potion_contents={potion:\"minecraft:healing\",custom_color:90,custom_name:\"QA\"}]");
        valid("give @s bundle[bundle_contents=[{id:\"stone\",count:2},{id:\"dirt\",count:3}]]");
        valid("tellraw @s {score:{name:'*',objective:'qa'}}");
        valid("tellraw @s {selector:'@e[limit=1,type=pig]',separator:'·'}");
        valid("tellraw @s {nbt:'Item.id',entity:'@s',interpret:false}");
        malformed("give @s shears[enchantments={unbreaking:0}]","minecraft:enchantments",
                "Value 0 outside of range [1:255] missed input: {unbreaking:0}");
        malformed("give @s shears[enchantments={qa_new:7}]","minecraft:enchantments",
                "Failed to get element minecraft:qa_new from registry minecraft:enchantment missed input: {qa_new:7}");
        malformed("give @s potion[potion_contents={potion:\"minecraft:qa^new\"}]","minecraft:potion_contents",
                "Not a valid resource location: minecraft:qa^new Non [a-z0-9/._-] character in path of location: minecraft:qa^new");
        try {
            CommandParser.parse("tellraw @s {type:selector,selector:'@e[bad=1]'}",4,NAMES);
            throw new AssertionError("guessed selector component diagnostic");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("selector diagnostic");
        }
    }

    private static void valid(String input) throws IOException {
        var result=CommandParser.parse(input,4,NAMES);
        assert result.output().get("error")==null && result.blobs().isEmpty();
        assert result.output().get("cursor").equals(input.length());
    }

    private static void malformed(String source,String type,String diagnostic) throws IOException {
        var result=CommandParser.parse(source,4,NAMES);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        var with=(NbtCodec.ListTag)message.children().get("with");
        assert message.children().get("translate").equals(new NbtCodec.StringTag("arguments.item.component.malformed"));
        assert with.elements().equals(java.util.List.of(new NbtCodec.StringTag(type),new NbtCodec.StringTag(diagnostic)));
    }
}
