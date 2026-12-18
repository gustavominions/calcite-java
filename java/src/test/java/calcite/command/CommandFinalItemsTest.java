package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;
import java.util.function.Function;

public final class CommandFinalItemsTest {
    private static final Function<String,Set<String>> AUTH=key -> switch (key) {
        case "minecraft:trim_material" -> Set.of("minecraft:diamond");
        case "minecraft:trim_pattern" -> Set.of("minecraft:spire");
        case "minecraft:instrument" -> Set.of("minecraft:yearn_goat_horn");
        default -> null;
    };

    public static void main(String[] args) throws IOException {
        valid("give @s spruce_sign[block_entity_data={id:sign,front_text:{messages:[\"a\",\"b\",\"c\",\"d\"]}}]");
        valid("give @s leather_helmet[dyed_color=44875]");
        valid("give @s diamond_helmet[trim={material:diamond,pattern:spire}]");
        valid("give @s stick[tool={rules:[{blocks:\"#qa:tools\",speed:1.25f}],damage_per_block:0}]");
        valid("give @s stick[can_place_on=[{nbt:\"{CustomName:'Different'}\"}]]");
        valid("give @s potion[potion_contents={custom_effects:[{id:\"minecraft:luck\",duration:444,hidden_effect:{duration:9}}]}]");
        valid("give @s spyglass[use_cooldown={seconds:5f,cooldown_group:\"qa:held\"}]");
        valid("give @s bell[consumable={on_consume_effects:[{type:play_sound,sound:\"minecraft:block.note_block.bell\"}]}]");
        valid("give @s player_head[profile={name:\"Other\",texture:\"qa:skin\"}]");
        valid("give @s bundle[bundle_contents=[{id:bundle,components:{bundle_contents:[{id:brick,components:{max_stack_size:8}}]}}]]");
        valid("give @s goat_horn[instrument=yearn_goat_horn]");
        rejected("clear @s stick[damage=no]","arguments.item.component.malformed","Not a number");
        rejected("give @s stick[block_entity_data={id:\"qa:missing\"}]","arguments.item.component.malformed","minecraft:block_entity_type");
        rejected("clear @s *[custom_data~\"{foo:\"]","arguments.item.predicate.malformed","Expected a valid unquoted string at position 5");
        rejected("particle item{item:{id:stick,components:{repairable:{items:\"#Bad:bad\"}}}}",
                "particle.invalidOptions","missed input: {repairable:{items:\"#Bad:bad\"}}");
    }
    private static void valid(String source) throws IOException {
        var reply=CommandParser.parse(source,4,AUTH);
        assert reply.output().get("error")==null && reply.blobs().isEmpty() : reply.output();
        assert reply.output().get("cursor").equals(source.length()) : reply.output();
    }
    private static void rejected(String source,String code,String detail) throws IOException {
        var result=CommandParser.parse(source,4,AUTH);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag(code)) : message;
        var arguments=(NbtCodec.ListTag)message.children().get("with");
        assert ((NbtCodec.StringTag)arguments.elements().getLast()).value().contains(detail) : message;
    }
}
