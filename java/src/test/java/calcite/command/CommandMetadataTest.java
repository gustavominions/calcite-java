package calcite.command;

import calcite.wire.NbtCodec;
import java.io.IOException;

public final class CommandMetadataTest {
    public static void main(String[] args) throws IOException {
        success("give @s stick[compostable={layers:\"rig_new:layers\"}]");
        success("give @s stick[equippable={slot:\"head\",allowed_entities:\"#rig_new:any\"}]");
        success("give @s compass[lodestone_tracker={target:{dimension:\"minecraft:the_nether\",pos:[I;1,64,-2]},tracked:false}]");
        success("give @s stick[can_break={blocks:\"#rig_new:sample\",state:{axis:\"y\"},nbt:{qa:1b}}]");
        success("give @s written_book[written_book_content={title:\"QA\",author:\"Tester\",pages:[{text:\"hello\",extra:[{selector:\"@p\"},{score:{name:\"*\",objective:\"qa\"}}]}]}]");
        success("give @s goat_horn[instrument={sound_event:{sound_id:\"minecraft:block.note_block.bell\"},use_duration:1.0f,range:24.0f,description:\"QA\"}]");
        success("give @s bone_meal[use_remainder={id:\"minecraft:bowl\"}]");
        error("give @s stick[compostable={layers:\"rig_new:lay^rs\"}]",
                "Failed to parse either. First: Not a number; Second: Not a valid resource location: rig_new:lay^rs Non [a-z0-9/._-] character in path of location: rig_new:lay^rs");
        error("give @s stick[equippable={slot:\"qa\"}]","Unknown element name: qa");
        error("give @s goat_horn[instrument={sound_event:\"minecraft:rig^bad\",use_duration:1.0f,range:24.0f,description:\"QA\"}]",
                "Not a map: \"minecraft:rig^bad\"");
        try {
            CommandParser.parse("give @s bone_meal[use_remainder={id:\"minecraft:bowl\",components:{max_stack_size:5}}]",4);
            throw new AssertionError("guessed nested stack component validation");
        } catch (CommandParser.UnsupportedArgument expected) {
            assert expected.getMessage().contains("nested stack template components");
        }
    }

    private static void success(String command) throws IOException {
        var parsed=CommandParser.parse(command,4);
        assert parsed.output().get("error")==null && parsed.blobs().isEmpty();
        assert parsed.output().get("cursor").equals(command.length());
    }

    private static void error(String command,String expected) throws IOException {
        var parsed=CommandParser.parse(command,4);
        assert parsed.blobs().size()==1;
        var message=(NbtCodec.CompoundTag)NbtCodec.readNetwork(parsed.blobs().getFirst());
        var with=(NbtCodec.ListTag)message.children().get("with");
        assert with.elements().getLast().equals(new NbtCodec.StringTag(expected));
    }
}
