package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class StructureDispenserTemplateTest {
    public static void main(String[] args) {
        var template=template();
        var saved=BlockEntitySaveOracle.loadTemplateFields("minecraft:dispenser",template);
        saved.putIfAbsent("components",new CompoundTag(Map.of()));
        saved.put("id",new StringTag("minecraft:dispenser"));
        for(var axis:List.of("x","y","z")) saved.put(axis,new IntTag(0));
        var compact=new CompoundTag(saved);
        var stack=item(compact.children());
        check(List.copyOf(compact.children().keySet()).equals(List.of("components","x","y","Items","z","id")));
        check(List.copyOf(stack.children().keySet()).equals(List.of("count","Slot","id")));
        check(stack.children().equals(Map.of("Slot",new ByteTag((byte)4),"count",new IntTag(1),
                "id",new StringTag("minecraft:water_bucket"))));
        check(item(template).children().keySet().stream().toList().equals(List.of("Slot","id")));

        var dropper=template();
        check(BlockEntitySaveOracle.loadTemplateFields("minecraft:dropper",dropper)==dropper);
        check(List.copyOf(item(dropper).children().keySet()).equals(List.of("Slot","count","id")));
    }

    private static HashMap<String,Tag> template() {
        var fields=new HashMap<String,Tag>(64);
        var original=new java.util.LinkedHashMap<String,Tag>();
        original.put("Slot",new ByteTag((byte)4));
        original.put("id",new StringTag("minecraft:water_bucket"));
        fields.put("Items",new ListTag(10,List.of(new CompoundTag(original))));
        return fields;
    }
    private static CompoundTag item(Map<String,Tag> fields) {
        return (CompoundTag)((ListTag)fields.get("Items")).elements().getFirst();
    }
    private static void check(boolean expected) {
        if(!expected) throw new AssertionError("template dispenser NBT order");
    }
}
