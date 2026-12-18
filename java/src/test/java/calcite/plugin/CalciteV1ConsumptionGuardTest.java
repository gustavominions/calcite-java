package calcite.plugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static calcite.plugin.CalciteV1ItemUse.*;
import static calcite.wire.NbtCodec.*;

public final class CalciteV1ConsumptionGuardTest {
    public static void main(String[] args) throws Exception {
        var actual = new ArrayList<String>();
        var plain = apple(null);
        var red = name("red");
        var hex = name("#+FF5555");
        var redName = apple(field("minecraft:custom_name", red));

        show(actual, "absent-empty-patch", plain, apple(new CompoundTag(Map.of())));
        show(actual, "implicit-one", plain, stack("minecraft:apple", new IntTag(1), null));
        show(actual, "count-default-byte", plain, stack("minecraft:apple", new ByteTag((byte)4), null));
        show(actual, "count-changed", plain, stack("minecraft:apple", new IntTag(2), null));
        show(actual, "item-changed", plain, stack("minecraft:carrot", null, null));
        show(actual, "now-empty", plain, null);
        show(actual, "cancelled", plain, plain, true, true);
        show(actual, "not-lent", plain, null, false, false);
        show(actual, "same-color", redName, apple(field("minecraft:custom_name", hex)));
        show(actual, "other-color", redName, apple(field("minecraft:custom_name", name("#FF5554"))));
        show(actual, "raw-color", apple(field("minecraft:custom_data", red)), apple(field("minecraft:custom_data", hex)));
        show(actual, "literal-top-color", apple(red), apple(hex));
        show(actual, "list-color", apple(field("minecraft:lore", new ListTag(10, List.of(red)))),
                apple(field("minecraft:lore", new ListTag(10, List.of(hex)))));
        show(actual, "nested-components", nestedName(red), nestedName(hex));
        show(actual, "signed-zero", apple(field("fixture:float", new FloatTag(-0.0f))),
                apple(field("fixture:float", new FloatTag(0.0f))));
        show(actual, "malformed-patch", plain, apple(new IntTag(1)));

        try (InputStream in = CalciteV1ConsumptionGuardTest.class.getResourceAsStream("/calcite/plugin/item-consumption-guard-native.tsv")) {
            if (in == null) throw new AssertionError("missing pinned native held stack comparisons");
            var expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            if (!actual.equals(expected)) throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }

    private static void show(List<String> rows, String name, CompoundTag before, CompoundTag after) throws IOException {
        show(rows, name, before, after, true, false);
    }

    private static void show(List<String> rows, String name, CompoundTag before, CompoundTag after,
                             boolean lent, boolean cancelled) throws IOException {
        var original = new Consumption(new CalciteV1ItemSnapshot(writeNetwork(before)));
        var held = after == null ? Optional.<CalciteV1ItemSnapshot>empty()
                : Optional.of(new CalciteV1ItemSnapshot(writeNetwork(after)));
        var settled = lent ? Optional.of(new ConsumptionReturn(cancelled, held)) : Optional.<ConsumptionReturn>empty();
        rows.add(name + "\t" + CalciteV1HeldStack.matches(before, after) + "\t" + allowConsumption(original, settled));
    }

    private static CompoundTag apple(Tag patch) { return stack("minecraft:apple", null, patch); }
    private static CompoundTag name(String color) { return field("color", new StringTag(color)); }

    private static CompoundTag nestedName(Tag value) {
        return apple(field("fixture:nested", field("components", field("minecraft:custom_name", value))));
    }

    private static CompoundTag field(String key, Tag value) { return new CompoundTag(Map.of(key, value)); }

    private static CompoundTag stack(String id, Tag count, Tag patch) {
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("id", new StringTag(id));
        if (count != null) fields.put("count", count);
        if (patch != null) fields.put("components", patch);
        return new CompoundTag(fields);
    }
}
