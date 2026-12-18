package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;

public final class CommandSnbtSlotsTest {
    public static void main(String[] args) throws IOException {
        success("summon minecraft:pig 1 2 3 {HandItems:[{id:\"minecraft:stick\",count:2}],CustomName:\"qa\"}");
        success("setblock 1 2 3 chest{CustomName:\"qa\"} replace");
        success("kill @e[nbt=!{Glowing:1b}]");
        error("data merge entity @s not_a_compound","argument.nbt.expected.compound",21);
        error("item replace entity @s hotbar.2 with","command.unknown.command",36);
        error("item replace entity @s hotbar.nonsense with","command.exception",23);
        error("item replace entity @s {type:\"minecraft:slot_range\",slots:\"hotbar.1\"} with","command.exception",23);
        error("execute if predicate rig_new:p run say hi","command.exception",21);
    }

    private static void success(String input) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("cursor").equals(input.length());
        assert result.output().get("error")==null && result.blobs().isEmpty();
    }

    private static void error(String input,String expected,int stopped) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("cursor").equals(stopped);
        assert result.blobs().size()==1;
        var error=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert error.children().get("translate").equals(new NbtCodec.StringTag(expected));
    }
}
