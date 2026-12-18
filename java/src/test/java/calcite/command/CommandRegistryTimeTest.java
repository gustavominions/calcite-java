package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;

public final class CommandRegistryTimeTest {
    public static void main(String[] args) throws IOException {
        var positive=CommandParser.parse("time set 4.5s",4);
        assert positive.output().get("error")==null;
        assert positive.blobs().isEmpty();
        var rejected=CommandParser.parse("weather clear 0t",4);
        var translated=(NbtCodec.CompoundTag)NbtCodec.readNetwork(rejected.blobs().getFirst());
        assert translated.children().get("translate").equals(new NbtCodec.StringTag("argument.time.tick_count_too_low"));
        var raw=(NbtCodec.ListTag)translated.children().get("with");
        assert raw.elements().size()==2 && raw.elementType()==10;
        assert ((NbtCodec.CompoundTag)raw.elements().getFirst()).children().get("").equals(new NbtCodec.IntTag(1));
        assert ((NbtCodec.CompoundTag)raw.elements().getLast()).children().get("").equals(new NbtCodec.LongTag(0));

        String test="damage @s 2 minecraft:generic";
        try {
            CommandParser.parse(test,4);
            throw new AssertionError("missing synchronized registry silently guessed");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("damage_type");
        }
        var declared=CommandParser.parse(test,4,
                name -> name.equals("minecraft:damage_type") ? Set.of("minecraft:generic") : null);
        assert declared.output().get("error")==null;
        assert declared.output().get("cursor").equals(test.length());
    }
}
