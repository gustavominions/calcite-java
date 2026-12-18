package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Map;

public final class CommandBlockArgsTest {
    public static void main(String[] args) throws IOException {
        succeeds("setblock 1 2 3 minecraft:oak_stairs[facing=east,half=top]");
        succeeds("execute if block 1 2 3 #rig_new:logs[direction=west] run say test");
        succeeds("function #rig_new:unregistered");
        rejects("setblock 1 2 3 minecraft:oak_stairs[facing=north,facing=east]","argument.block.property.duplicate");
        rejects("setblock 1 2 3 minecraft:oak_stairs[facing=middle]{example:1}","argument.block.property.invalid");
        rejects("setblock 1 2 3 #minecraft:logs","argument.block.tag.disallowed");
        rejects("execute if block 1 2 3 #rig_new:logs[direction=west","argument.block.property.unclosed");
        rejects("execute positioned over bad_height run say t","argument.enum.invalid");
        rejects("execute anchored jaw run say t","argument.anchor.invalid");
        assert rejects("scoreboard players operation QA objective ? QB objective",
                "arguments.operation.invalid").equals(Map.of("cursor",-1));
        succeeds("setblock 1 2 3 chest{CustomName:\"qa\"}");
    }

    private static void succeeds(String input) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("cursor").equals(input.length());
        assert result.output().get("error")==null && result.blobs().isEmpty();
    }

    private static Object rejects(String input,String expected) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.blobs().size()==1;
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag(expected));
        return result.output().get("error");
    }
}
