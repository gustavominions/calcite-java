package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Map;

public final class CommandNbtPathTest {
    public static void main(String[] args) throws IOException {
        ok("data get entity @s Inventory[{Slot:1b}].id");
        ok("data get entity @s \"foo.bar\".'name'[-1] 2");
        error("data get entity @s A[",21,"command.exception");
        error("data get entity @s A[broken]",21,"parsing.int.expected");
        error("data get entity @s A..B",21,"arguments.nbtpath.node.invalid");
        error("data merge entity @s {M:[I;1,2,]",32,"argument.literal.incorrect");
        error("data merge entity @s {a:\"wrong\\Q\"}",31,"argument.literal.incorrect");
        error("data merge entity @s {key 14}",26,"argument.literal.incorrect");
        error("data merge entity @s {key:9999999999999999999999999i}",52,"snbt.parser.number_parse_failure");
    }

    private static void ok(String input) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("cursor").equals(input.length());
        assert result.output().get("error")==null && result.blobs().isEmpty();
    }

    private static void error(String input,int cursor,String key) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("error").equals(Map.of("cursor",cursor));
        var error=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert error.children().get("translate").equals(new NbtCodec.StringTag(key));
    }
}
