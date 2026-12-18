package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Map;

public final class CommandPredicateParticleTest {
    public static void main(String[] args) throws IOException {
        valid("clear @s *[count~{min:2,max:4},!damage|custom_data]");
        valid("clear @s #rig_new:nope[!count]");
        valid("clear @s stick[damage=0]");
        valid("particle minecraft:dust{color:[0.125,0.25,0.75],scale:3.0}");
        valid("particle minecraft:vibration{destination:{type:\"minecraft:block\",pos:[I;2,3,4]},arrival_in_ticks:7}");
        valid("particle minecraft:effect{power:0.5f}");
        valid("particle minecraft:block{block_state:{id:\"minecraft:stone\",properties:{foo:\"bar\"}}}");
        var range=CommandParser.parse("clear @s *[count~{min:8,max:2}]",4);
        assert message(range).children().get("translate").equals(text("arguments.item.predicate.malformed"));
        diagnostic("particle minecraft:dust","No key scale in MapLike[{}]; No key color in MapLike[{}]");
        diagnostic("particle minecraft:vibration{destination:{type:\"minecraft:entity\",source_entity:[I;1,2,3,4]},arrival_in_ticks:7}",
                "Entity position sources are not allowed");
        unsupported("clear @s *[container~{items:{contains:[{components:{custom_data:{x:1}}}]}}]","nested item predicate component matchers");
        valid("particle minecraft:item{item:{id:\"minecraft:stick\",count:2}}");
        unsupported("particle minecraft:item{item:{id:\"minecraft:stick\",components:{max_stack_size:2}}}",
                "nested stack template components");
    }

    private static void diagnostic(String source,String detail) throws IOException {
        var output=CommandParser.parse(source,4);
        assert output.output().get("error").equals(Map.of("cursor",-1));
        var message=message(output);
        assert message.children().get("translate").equals(text("particle.invalidOptions"));
        assert ((NbtCodec.ListTag)message.children().get("with")).elements().getFirst().equals(text(detail));
    }
    private static NbtCodec.CompoundTag message(CommandParser.Result result) throws IOException {
        assert result.blobs().size()==1;
        return (NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
    }
    private static NbtCodec.StringTag text(String string) { return new NbtCodec.StringTag(string); }
    private static void valid(String input) throws IOException {
        var result=CommandParser.parse(input,4);
        assert result.output().get("error")==null && result.blobs().isEmpty();
        assert result.output().get("cursor").equals(input.length());
    }
    private static void unsupported(String input,String kind) throws IOException {
        try {
            CommandParser.parse(input,4);
            throw new AssertionError("guessed an unported option validator");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains(kind);
        }
    }
}
