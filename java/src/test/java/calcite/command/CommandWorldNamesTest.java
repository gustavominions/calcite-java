package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;

public final class CommandWorldNamesTest {
    private static Set<String> named(String registry) {
        return registry.equals("minecraft:worldgen/feature") ? Set.of("minecraft:crimson_fungus_planted") : null;
    }

    public static void main(String[] args) throws IOException {
        String feature="place feature minecraft:crimson_fungus_planted 4 -60 8";
        try {
            CommandParser.parse(feature,4);
            throw new AssertionError("unverified world registry was guessed");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("verified bundle");
        }
        var result=CommandParser.parse(feature,4,CommandWorldNamesTest::named);
        assert result.output().get("error")==null && result.blobs().isEmpty();
        var alt=CommandParser.parse("place feature minecraft:fer:ns 4 -60 8",4,CommandWorldNamesTest::named);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(alt.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag("argument.resource_or_id.failed_to_parse"));
        var with=(NbtCodec.ListTag)message.children().get("with");
        assert with.elements().getFirst().equals(new NbtCodec.StringTag("Not a map: \"minecraft\""));
        assert CommandParser.parse("particle minecraft:flame 1 2 3",4).output().get("error")==null;
        assert CommandParser.parse("team modify QA color dark_purple",4).output().get("error")==null;
    }
}
