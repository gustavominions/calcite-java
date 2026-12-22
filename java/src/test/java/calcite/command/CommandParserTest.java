package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.List;
import java.util.Map;

public final class CommandParserTest {
    public static void main(String[] args) throws IOException {
        String newCommand="say Experimental café 🐷";
        var say=CommandParser.parse(newCommand,4);
        assert say.output().get("cursor").equals(24);
        assert say.output().get("error")==null && say.blobs().isEmpty();
        assert say.output().get("contexts").equals(List.of(Map.of("command",true,
                "nodes",List.of(List.of("say",0,3),List.of("message",4,24)),
                "arguments",List.of(List.of("message",4,24)))));
        var chain=CommandParser.parse("execute run execute run say isolated",4);
        assert chain.output().get("cursor").equals(36) && chain.blobs().isEmpty();
        var contexts=(List<?>)chain.output().get("contexts");
        assert contexts.size()==3;
        assert ((Map<?,?>)contexts.getLast()).get("command").equals(true);
        // Redirect chains preserve every context and its offsets without copying each suffix.
        var longChain=CommandParser.parse("execute run ".repeat(60)+"say last",4);
        var longContexts=(List<?>)longChain.output().get("contexts");
        assert longChain.blobs().isEmpty() && longContexts.size()==61;
        for(int i=0;i<60;i++) {
            var context=(Map<?,?>)longContexts.get(i);
            int at=i*12;
            assert context.get("nodes").equals(List.of(List.of("execute",at,at+7),List.of("run",at+8,at+11)));
            assert context.get("arguments").equals(List.of());
        }
        assert ((Map<?,?>)longContexts.getLast()).get("nodes").equals(
                List.of(List.of("say",720,723),List.of("message",724,728)));
        String longInput="execute run ".repeat(2000)+"say last";
        var deep=CommandParser.parse(longInput,4);
        assert deep.blobs().isEmpty()&&deep.output().get("cursor").equals(longInput.length());
        assert ((List<?>)deep.output().get("contexts")).size()==2001;
        var denied=CommandParser.parse("execute run ".repeat(2000)+"unknown",4);
        assert denied.blobs().size()==1;



        // Permission, syntax and semantic errors must precede a parser type not yet ported.
        expect("kill @e[qa=unsupported]",0,0,"command.unknown.command");
        expect("summon minecraft:rig_missing ~ ^-4 8 {}",4,28,"argument.resource.not_found");
        expect("summon minecraft:pig ^ ~1 ^0 {}",4,21,"argument.pos.mixed");
        expect("save-all flush bogus",4,15,"command.unknown.argument");
        expect("setidletimeout -1",4,15,"argument.integer.low");
        unsupported("tellraw @s {text:\"qa\",click_event:{action:\"suggest_command\",command:\"/help\"}}","component");
    }

    private static void expect(String text,int level,int cursor,String key) throws IOException {
        var value=CommandParser.parse(text,level);
        assert value.output().get("error").equals(Map.of("cursor",cursor));
        assert value.blobs().size()==1;
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(value.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag(key));
    }

    private static void unsupported(String text,String kind) throws IOException {
        try {
            CommandParser.parse(text,4);
            throw new AssertionError("unported grammar passed as understood");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains(kind);
        }
    }
}
