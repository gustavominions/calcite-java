package calcite.game;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class DroppedItemTest {
    private static final UUID OWNER = new UUID(1, 2);
    private static final UUID OTHER = new UUID(2, 3);

    public static void main(String[] args) throws IOException {
        reference();
        savesBetweenTicks();
        pickupAndEmptyStack();
    }

    private static void reference() throws IOException {
        // generated from the pinned Calx by build-dropped-item-timers-fixture.py
        try (var stream = DroppedItemTest.class.getResourceAsStream("/calcite/game/dropped-item-calcite.tsv")) {
            if (stream == null) throw new IOException("missing dropped item reference");
            var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            int rows = 0;
            for (String line; (line = reader.readLine()) != null; rows++) {
                var row = line.split("\t");
                switch (row[0]) {
                    case "time" -> timings(row);
                    case "pair" -> merging(row);
                    case "ordered" -> ordered(row);
                    case "save" -> serializeFields(row);
                    default -> throw new AssertionError("unexpected fixture: " + line);
                }
            }
            equal(16, rows, "Calx fixture completeness");
            System.out.println("Dropped items: " + rows + " exact cases from the pinned Calcite.");
        }
    }

    private static void timings(String[] row) {
        var item = item(1, number(row, 1), number(row, 2), null);
        var before = new Vec3(Double.parseDouble(row[4]), 2, 0);
        var after = new Vec3(Double.parseDouble(row[5]), 2, 0);
        int tick = 0, matches = 0;
        for (; tick < number(row, 3) && item.beginTick(); tick++) {
            item.beforeMove();
            if (item.mergeDue(before, after, 64)) matches++;
            int oldAge = item.age();
            item.finishTick(() -> {
                equal(oldAge == -32768 ? oldAge : oldAge + 1, item.age(), "age before second fluid update");
                equal(false, item.removed(), "despawn after second fluid update");
            });
        }
        equal(number(row, 6), tick, "elapsed ticks");
        equal(number(row, 7), matches, "merge cadence");
        equal(number(row, 8), item.age(), "item age");
        equal(number(row, 9), item.pickupDelay(), "pickup delay");
        equal(flag(row, 10), item.removed(), "despawn");
    }

    private static void merging(String[] row) {
        var a = item(number(row, 1), number(row, 5), number(row, 6), null);
        var b = item(number(row, 2), 200, 2, flag(row, 4) ? null : OWNER);
        a.clearStackChanged();
        b.clearStackChanged();
        equal(DroppedItem.Merge.values()[number(row, 7)], a.mergeWith(b, sizes(number(row, 3))), "merge order");
        checkAfterMerge(row, 8, a);
        checkAfterMerge(row, 13, b);
    }

    private static void checkAfterMerge(String[] row, int i, DroppedItem item) {
        equal(number(row, i), item.count(), "count after merge");
        equal(number(row, i + 1), item.age(), "age after merge");
        equal(number(row, i + 2), item.pickupDelay(), "pickup delay after merge");
        equal(flag(row, i + 3), item.removed(), "merge source removed");
        equal(flag(row, i + 4), item.stackChanged(), "dirty when receiving");
    }

    private static void ordered(String[] row) {
        var a = item(3, 100 - 39, 49, null);
        var b = item(5, 200 - 39, 41, null);
        for (int i = 0; i < 39; i++) {
            for (var item : List.of(a, b)) {
                item.beginTick();
                item.beforeMove();
                item.finishTick(() -> {});
            }
        }
        a.beginTick();
        a.beforeMove();
        var at = new Vec3(.5, 1, .5);
        equal(true, a.mergeDue(at, at, 64), "stationary item scans neighbors on its 40th tick");
        equal(DroppedItem.Merge.values()[number(row, 1)], a.mergeWith(b, sizes(64)), "scheduled merge");
        equal(flag(row, 2), a.removed(), "merged-away item has no age step");
        b.beginTick();
        b.beforeMove();
        b.finishTick(() -> {});
        equal(number(row, 3), b.count(), "survivor count");
        equal(number(row, 4), b.age(), "survivor gets its own age step");
        equal(number(row, 5), b.pickupDelay(), "survivor gets its own pickup step");
    }

    private static void serializeFields(String[] row) throws IOException {
        var stack = stack("minecraft:stone", 9);
        var input = new CompoundTag(Map.of(
                "Health", new LongTag(65543),
                "Age", new DoubleTag(5998.75),
                "PickupDelay", new FloatTag(9999999),
                "Thrower", new IntArrayTag(new int[]{1, -2, 3, -4, 5}),
                "Owner", new ByteArrayTag(new byte[]{1, -2, 3, -4})));
        var item = DroppedItem.read(input, stack);
        var copy = binarySave(item);
        var data = copy.children();
        equal(List.of("id", "Health", "Age", "PickupDelay", "Thrower", "Owner", "Item"),
                List.copyOf(data.keySet()), "item fields appended to the body");
        equal(new ShortTag((short) number(row, 1)), data.get("Health"), "replace integer health with short");
        equal(new ShortTag((short) number(row, 2)), data.get("Age"), "round age toward floor");
        equal(new ShortTag((short) number(row, 3)), data.get("PickupDelay"), "float overflows saturate");
        equal(row[4], snbtInts((IntArrayTag) data.get("Thrower")), "partial UUID");
        equal(row[5], snbtInts((IntArrayTag) data.get("Owner")), "byte array UUID");
        equal(stack, data.get("Item"), "decoded stack preserved at save");
    }

    private static void savesBetweenTicks() throws IOException {
        var item = item(1, 5998, 2, OWNER);
        equal(true, item.beginTick(), "first tick");
        item.beforeMove();
        item.finishTick(() -> {});
        equal(false, item.removed(), "still present at 5999");
        var saved = binarySave(item);
        item = DroppedItem.read(saved, (CompoundTag) saved.children().get("Item"));
        equal(5999, item.age(), "age survives save and reload");
        equal(1, item.pickupDelay(), "remaining delay survives save and reload");
        equal(OWNER, item.owner(), "ownership survives save and reload");
        equal(true, item.beginTick(), "reloaded item ticks");
        item.beforeMove();
        equal(true, item.canPlayerPickUp(OWNER), "pickup delay reaches zero before the age step");
        var reloaded = item;
        item.finishTick(() -> equal(6000, reloaded.age(), "age before expiry"));
        equal(true, item.removed(), "despawn on next tick after reload");
    }

    private static void pickupAndEmptyStack() throws IOException {
        var item = item(1, 0, 0, OWNER);
        equal(true, item.canPlayerPickUp(OWNER), "matching owner may pick up");
        equal(false, item.canPlayerPickUp(OTHER), "other player may not pick up");
        equal(false, item.canPlayerPickUp(null), "no player UUID does not match an owner");
        equal(false, item(1, 0, -1, null).canPlayerPickUp(OWNER), "nonzero negative delay is ineligible");
        item.discard();
        equal(false, item.canPlayerPickUp(OWNER), "discarded item is unavailable");
        var empty = DroppedItem.read(new CompoundTag(Map.of("Health", new StringTag("unused"))), null);
        equal(5, empty.health(), "health defaults for a nonnumeric field");
        equal(true, empty.stackChanged(), "read sets the item data");
        equal(false, empty.beginTick(), "empty item discards before moving");
        equal(false, binarySave(empty).children().containsKey("Item"), "empty stack not persisted");
        equal(DroppedItem.Merge.NONE, item(1, 0, 0, null).mergeWith(
                new DroppedItem(stack("minecraft:dirt", 1), 5, 0, 0, null, null), sizes(64)),
                "unmatched stack");
    }

    private static DroppedItem item(int count, int age, int delay, UUID owner) {
        return new DroppedItem(stack("minecraft:stone", count), 5, age, delay, owner, null);
    }

    private static CompoundTag stack(String id, int count) {
        return new CompoundTag(Map.of("id", new StringTag(id), "count", new IntTag(count)));
    }

    private static CompoundTag binarySave(DroppedItem item) throws IOException {
        var out = new LinkedHashMap<String, Tag>();
        out.put("id", new StringTag("minecraft:item"));
        item.saveFields(out);
        byte[] bytes = NbtCodec.writeNamed(new Named("", new CompoundTag(out)));
        return (CompoundTag) NbtCodec.readNamed(bytes, NbtCodec.DEFAULT_LIMITS).tag();
    }

    private static DroppedItem.Stacks sizes(int limit) {
        return new DroppedItem.Stacks() {
            @Override public int maximum(CompoundTag stack) { return limit; }
            @Override public boolean sameItemAndComponents(CompoundTag a, CompoundTag b) {
                return a.children().get("id").equals(b.children().get("id"));
            }
        };
    }

    private static String snbtInts(IntArrayTag tag) {
        return "[I;" + Arrays.toString(tag.value()).replace(" ", "").substring(1);
    }

    private static int number(String[] row, int i) { return Integer.parseInt(row[i]); }
    private static boolean flag(String[] row, int i) { return Boolean.parseBoolean(row[i]); }
    private static void equal(Object expected, Object actual, String label) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
