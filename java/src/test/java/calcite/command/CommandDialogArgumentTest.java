package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;
import java.util.Set;
import java.util.function.Function;

public final class CommandDialogArgumentTest {
    private static final Function<String,Set<String>> AUTH=
            key -> key.equals("minecraft:dialog") ? Set.of("minecraft:server_links") : null;
    public static void main(String[] args) throws IOException {
        valid("server_links");
        valid("{type:notice,title:\"QA text\",body:{type:plain_message,contents:{text:\"plain\"}}}");
        valid("{type:notice,title:\"item\",body:[{type:item,item:{id:apple,count:4},show_tooltip:false}]}");
        valid("{type:notice,title:\"no pause\",pause:false,after_action:none}");
        valid("{type:notice,title:\"label\",action:{label:\"OK\",width:25}}");
        fail("qa:missing","argument.resource_or_id.no_such_element","qa:missing");
        fail("{type:notice,title:q,pause:true,after_action:none}","argument.resource_or_id.failed_to_parse",
                "Dialogs that pause the game must use after_action values that unpause it after user action!");
        fail("{type:notice}","argument.resource_or_id.failed_to_parse","No key title");
        try {
            CommandParser.parse("dialog show @s {type:notice,title:q,action:{label:\"No\",action:{type:run_command,command:\"say 0\"}}}",4,AUTH);
            throw new AssertionError("guessed dialog event validation");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("active dialog button codec");
        }
        try {
            CommandParser.parse("dialog show @s server_links",4);
            throw new AssertionError("used unverified dialog IDs");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("verified registry data required");
        }
    }
    private static void valid(String text) throws IOException {
        String line="dialog show @s "+text;
        var result=CommandParser.parse(line,4,AUTH);
        assert result.output().get("error")==null && result.blobs().isEmpty() : result.output();
        assert result.output().get("cursor").equals(line.length());
    }
    private static void fail(String text,String code,String explanation) throws IOException {
        var result=CommandParser.parse("dialog show @s "+text,4,AUTH);
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(result.blobs().getFirst());
        assert message.children().get("translate").equals(new NbtCodec.StringTag(code)) : message;
        assert ((NbtCodec.StringTag)((NbtCodec.ListTag)message.children().get("with")).elements().getFirst())
                .value().contains(explanation) : message;
    }
}
