package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;
import java.util.function.Function;

public final class CommandFeatureCodecTest {
    private static final Function<String,Set<String>> VERIFIED=
            id -> id.equals("minecraft:worldgen/feature") ? Set.of("minecraft:forest_rock") : null;

    public static void main(String[] args) throws IOException {
        valid("forest_rock");
        valid("{type:no_op}");
        valid("{type:simple_block,to_place:{id:oak_log,properties:{axis:x}}} ~-1 ~ ~2");
        valid("{type:simple_block,to_place:{state:cobblestone,type:simple},schedule_tick:1b}");
        valid("{type:template,templates:[{data:{id:\"qa:missing_template\",rotations:[none,\"180\"]},weight:2}]}");
        valid("{type:template,templates:[]}");
        error("{}","No key type in MapLike[{}]");
        error("{type:\"qa:no_such_feature\"}",
                "Unknown registry key in ResourceKey[minecraft:root / minecraft:worldgen/feature_type]: qa:no_such_feature");
        error("{type:simple_block,to_place:{type:simple}}",
                "No key state in MapLike[{type:\"simple\"}]; No key id in MapLike[{type:\"simple\"}]");
        error("{type:template,templates:[{data:{id:\"qa:test\"},weight:-1}]}", "Value must be non-negative: -1");
        error("{type:template,templates:[{data:{id:\"qa:a\"},weight:2147483647},{data:{id:\"qa:b\"},weight:1}]}",
                "Sum of weights must be <= 2147483647");
        // Pinned native uses concise XOR and a JSON diagnostic. Mojang includes alternatives and
        // differently renders an NbtOps scalar at these out-of-corpus boundaries.
        error("{type:simple_block,to_place:{type:simple,id:stone,state:stone}}",
                "Both alternatives read successfully, can not pick the correct one");
        error("{type:0b}","Not a string: Number(0)");
        unsupported("{type:ore}",VERIFIED);
        unsupported("{type:template,templates:[],processors:[]}",VERIFIED);
        unsupported("{type:no_op}",id -> null);
    }

    private static void valid(String feature) throws IOException {
        String input="place feature "+feature;
        var result=CommandParser.parse(input,4,VERIFIED);
        assert result.output().get("error")==null && result.blobs().isEmpty() : result.output();
        assert result.output().get("cursor").equals(input.length()) : result.output();
    }
    private static void error(String feature,String detail) throws IOException {
        var result=CommandParser.parse("place feature "+feature,4,VERIFIED);
        var tag=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert tag.children().get("translate").equals(new NbtCodec.StringTag("argument.resource_or_id.failed_to_parse"));
        assert ((NbtCodec.ListTag)tag.children().get("with")).elements().getFirst().equals(new NbtCodec.StringTag(detail)) : tag;
    }
    private static void unsupported(String feature,Function<String,Set<String>> names) throws IOException {
        try {
            CommandParser.parse("place feature "+feature,4,names);
            throw new AssertionError("accepted an unported feature or missing verification");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("feature") || expected.getMessage().contains("processors");
        }
    }
}
