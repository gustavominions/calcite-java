package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Map;

public final class CommandItemArgsTest {
    public static void main(String[] args) throws IOException {
        success("give @s minecraft:shears[damage=2,!unbreakable] 1");
        success("give @s stick[enchantment_glint_override=true]");
        success("give @s shears[custom_data={Count:13b}]");
        success("attribute @s minecraft:max_health get");
        error("give @s rig_new:missing","argument.item.id.invalid");
        error("clear @s rig_new:missing","argument.item.id.invalid");
        error("give @s shears[creative_slot_lock={}]","arguments.item.component.unknown");
        error("recipe give @s minecraft:bread","argument.resource.not_found");
        var repeated=CommandParser.parse("give @s shears[damage=0,damage=oops]",4);
        assert repeated.output().get("error").equals(Map.of("cursor",-1));
        assert message(repeated).children().get("translate").equals(text("arguments.item.component.repeated"));
        malformed("give @s shears[damage=-9]","minecraft:damage","Value must be non-negative: -9");
        malformed("give @s shears[max_stack_size=100]","minecraft:max_stack_size","Value must be within range [1;99]: 100");
        malformed("give @s shears[max_damage=0]","minecraft:max_damage","Value must be positive: 0");
        try {
            CommandParser.parse("give @s shears[enchantments={\"minecraft:unbreaking\":3}]",4);
            throw new AssertionError("unported component validator was guessed");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("minecraft:enchantments");
        }
    }

    private static NbtCodec.CompoundTag message(CommandParser.Result result) throws IOException {
        assert result.blobs().size()==1;
        return (NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
    }
    private static NbtCodec.StringTag text(String s) { return new NbtCodec.StringTag(s); }
    private static void success(String input) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("error")==null && result.blobs().isEmpty();
        assert result.output().get("cursor").equals(input.length());
    }
    private static void error(String input,String key) throws IOException {
        assert message(CommandParser.parse(input,4)).children().get("translate").equals(text(key));
    }
    private static void malformed(String input,String component,String detail) throws IOException {
        var result=message(CommandParser.parse(input,4));
        assert result.children().get("translate").equals(text("arguments.item.component.malformed"));
        var with=(NbtCodec.ListTag)result.children().get("with");
        assert with.elements().getFirst().equals(text(component));
        assert with.elements().getLast().equals(text(detail));
    }
}
