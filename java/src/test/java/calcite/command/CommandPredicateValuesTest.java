package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;
import java.util.function.Function;

public final class CommandPredicateValuesTest {
    private static final Function<String,Set<String>> AUTH=name -> switch (name) {
        case "minecraft:enchantment" -> Set.of("minecraft:efficiency");
        case "minecraft:trim_material" -> Set.of("minecraft:gold");
        default -> null;
    };

    public static void main(String[] args) throws IOException {
        valid("clear @s *[damage~{damage:{min:4}}] 0");
        valid("execute if items entity @s weapon.mainhand *[potion_contents~{effects:{contains:[{\"minecraft:speed\":{duration:{min:3000}}}]}}]");
        valid("execute if items entity @s weapon.mainhand *[trim~{material:\"minecraft:gold\"}]");
        valid("clear @s *[container~{items:{contains:[{items:\"#rig_new:things\"}],size:{max:2}}}]");
        valid("clear @s *[attribute_modifiers~{modifiers:{contains:[{attribute:\"minecraft:attack_damage\",amount:{min:2.25}}]}}]");
        valid("clear @s *[written_book_content~{pages:{contains:[{text:\"qa\"}]}}]");
        valid("clear @s *[villager/variant~\"minecraft:taiga\"]");
        rejected("clear @s *[damage~{durability:{min:\"bad\"},damage:{max:\"x\"}}]");
        rejected("clear @s *[enchantments~[{enchantments:[\"minecraft:efficiency\",\"rig_new:foo\"],levels:{min:2}}]]");
        rejected("clear @s *[custom_data~false]");
    }

    private static void valid(String command) throws IOException {
        var parsed=CommandParser.parse(command,4,AUTH);
        assert parsed.output().get("cursor").equals(command.length());
        assert parsed.output().get("error")==null && parsed.blobs().isEmpty();
    }

    private static void rejected(String command) throws IOException {
        var parsed=CommandParser.parse(command,4,AUTH);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(parsed.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag("arguments.item.predicate.malformed"));
    }
}
