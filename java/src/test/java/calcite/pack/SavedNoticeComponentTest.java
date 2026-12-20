package calcite.pack;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class SavedNoticeComponentTest {
    public static void main(String[] args) {
        var refs = new ArrayList<SavedDimensions.Reference>();
        var bindings =
                new SavedDimensions.Bindings("w:surface"::equals, Set.of("minecraft:stone"), refs);
        var input =
                JsonReader.parseDocument(
                        """
{"id":"stick","components":{
  "damage_type":"w:thorn","damage_resistant":{"types":"#w:thorns"},
  "dyed_color":[-0.001,1.0,0.5],"tool":{"rules":[{"blocks":"#w:surface"}]},
  "use_remainder":"bowl","profile":{"properties":[{"name":"a","value":"b","signature":"c"}]},
  "death_protection":{"death_effects":[{"type":"apply_effects","effects":[
    {"id":"speed","hidden_effect":{"duration":5},"show_particles":false}]}]},
  "suspicious_stew_effects":[{"id":"speed","duration":"bad"}],
  "blocks_attacks":{"damage_reductions":[{"base":0,"factor":1}],
    "item_damage":{"threshold":1,"base":0,"factor":1}}
}}
""");
        var stack = (CompoundTag) SavedNoticeItems.stack(input, bindings, 0);
        var patch = (CompoundTag) stack.children().get("components");
        if (!refs.equals(
                List.of(
                        new SavedDimensions.Reference("damage_type", "w:thorn", false),
                        new SavedDimensions.Reference("damage_type", "w:thorns", true))))
            throw new AssertionError(refs);
        if (!patch.children().get("minecraft:dyed_color").equals(new IntTag(0xffffff7f)))
            throw new AssertionError("float RGB must have opaque alpha and floored channels");
        if (!value(patch, "use_remainder")
                .children()
                .get("id")
                .equals(new StringTag("minecraft:bowl")))
            throw new AssertionError("bare remainder was not encoded as a template");
        var properties = (ListTag) value(patch, "profile").children().get("properties");
        if (!((CompoundTag) properties.elements().getFirst())
                .children()
                .get("signature")
                .equals(new StringTag("c"))) throw new AssertionError("signature was not retained");
        var effects = (ListTag) value(patch, "death_protection").children().get("death_effects");
        var applied =
                (ListTag) ((CompoundTag) effects.elements().getFirst()).children().get("effects");
        var speed = (CompoundTag) applied.elements().getFirst();
        if (!speed.children().containsKey("hidden_effect")
                || !speed.children().get("show_icon").equals(new ByteTag((byte) 0)))
            throw new AssertionError(
                    "consume effects retain hidden effects and inherit particle visibility");
        var stew = (ListTag) patch.children().get("minecraft:suspicious_stew_effects");
        if (((CompoundTag) stew.elements().getFirst()).children().containsKey("duration"))
            throw new AssertionError("lenient duration default must not be serialized");
        if (!value(patch, "blocks_attacks").children().isEmpty())
            throw new AssertionError("defaults must be elided");
        try {
            SavedNoticeItems.stack(
                    JsonReader.parseDocument(
                            """
                            {"id":"stick","components":{"tool":{"rules":[{"blocks":"#w:missing"}]}}}
                            """),
                    bindings,
                    0);
            throw new AssertionError("missing block tag accepted");
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().contains("Missing tag")) throw expected;
        }
    }

    private static CompoundTag value(CompoundTag patch, String key) {
        return (CompoundTag) patch.children().get("minecraft:" + key);
    }
}
