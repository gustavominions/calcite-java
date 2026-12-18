package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;

public final class CommandSelectorsTest {
    public static void main(String[] args) throws IOException {
        parses("kill @e[name=\"Blue 🐷\",type=!minecraft:pig,type=#minecraft:raiders,limit=2,sort=furthest]");
        parses("execute if entity @e[scores={q=1..9},advancements={minecraft:story/root={a=true}}] run say found");
        parses("say raw@x é @e[limit=1] 🐷");
        reject("kill @e[type=pig,type=cow]","argument.entity.options.inapplicable");
        reject("kill @s[limit=2]","argument.entity.options.inapplicable");
        reject("kill @e[distance=0..-0]","argument.range.swapped");
        reject("ride @e[limit=2] dismount","argument.entity.toomany");
        reject("tell @e[type=zombie] hello","argument.player.entities");
        reject("say hello @e[dist=1]","argument.entity.options.unknown");
    }

    private static void parses(String input) throws IOException {
        var matched=CommandParser.parse(input,4);
        assert matched.output().get("cursor").equals(input.length());
        assert matched.output().get("error")==null && matched.blobs().isEmpty();
    }

    private static void reject(String input,String expected) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.blobs().size()==1;
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag(expected));
    }
}
