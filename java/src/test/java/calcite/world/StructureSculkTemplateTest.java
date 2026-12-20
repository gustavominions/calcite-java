package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class StructureSculkTemplateTest {
    public static void main(String[] args) {
        for(String type:List.of("sculk_sensor","calibrated_sculk_sensor","sculk_shrieker")) {
            boolean shrieker=type.equals("sculk_shrieker");
            String key=shrieker?"warning_level":"last_vibration_frequency";
            var template=new HashMap<String,Tag>();
            template.put(key,new ByteTag((byte)3));
            template.put("listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(20))),
                    "event_delay",new IntTag(2))));
            template.put("untagged",new StringTag("ignored"));
            var fields=BlockEntitySaveOracle.loadTemplateFields("minecraft:"+type,template);
            var expected=Map.of(key,new IntTag(3),"listener",new CompoundTag(Map.of(
                    "selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(2))));
            if(!fields.equals(expected)) throw new AssertionError(type+": "+fields);
            var empty=BlockEntitySaveOracle.loadTemplateFields("minecraft:"+type,new HashMap<>());
            if(!empty.get(key).equals(new IntTag(0))) throw new AssertionError("missing default for "+type);
        }
    }
}
