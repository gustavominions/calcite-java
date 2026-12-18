package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;
import java.util.function.Function;

public final class CommandItemVariantsTest {
    private static final Function<String,Set<String>> VERIFIED_NAMES=key -> switch (key) {
        case "minecraft:banner_pattern" -> Set.of("minecraft:circle");
        case "minecraft:cat_variant" -> Set.of("minecraft:calico");
        default -> null;
    };
    public static void main(String[] args) throws IOException {
        valid("give @s pufferfish[tropical_fish/pattern=betty,tropical_fish/base_color=cyan]");
        valid("give @s villager_spawn_egg[villager/variant=taiga]");
        valid("give @s cat_spawn_egg[cat/variant=calico]");
        valid("give @s decorated_pot[pot_decorations={back:{id:brick,count:3}}]");
        valid("give @s stick[use_remainder={id:bowl,components:{custom_data:{note:11}}}]");
        valid("particle minecraft:item{item:{id:feather,count:17}}");
        error("give @s stick[base_color=qa_not_a_dye]","Unknown element name: qa_not_a_dye");
        error("give @s blue_banner[banner_patterns=[{pattern:\"qa:missing\",color:cyan}]]",
                "Failed to get element qa:missing from registry minecraft:banner_pattern");
        error("give @s blue_banner[banner_patterns=[{pattern:\"qa:!invalid\",color:cyan}]]",
                "Not a map: \"qa:!invalid\"");
        error("give @s stick[use_remainder={id:bucket,count:0}]","Value must be within range [1;99]: 0");
        try {
            CommandParser.parse("give @s cat_spawn_egg[cat/variant=calico]",4);
            throw new AssertionError("inferred unverified registry names");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().endsWith("minecraft:cat_variant");
        }
    }
    private static void valid(String input) throws IOException {
        var result=CommandParser.parse(input,4,VERIFIED_NAMES);
        assert result.output().get("error")==null && result.blobs().isEmpty() : result.output();
        assert result.output().get("cursor").equals(input.length()) : result.output();
    }
    private static void error(String input,String text) throws IOException {
        var result=CommandParser.parse(input,4,VERIFIED_NAMES);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag("arguments.item.component.malformed"));
        var with=(NbtCodec.ListTag)message.children().get("with");
        assert with.elements().get(1).equals(new NbtCodec.StringTag(text)) : message;
    }
}
