package calcite.runtime;

import calcite.wire.NbtCodec.ByteArrayTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

/** Map data access for the crafting grid and the successful result-take path. */
public final class StockMapScaling implements IntFunction<Integer> {
    /** The owner supplies its world-wide map index and durable map data. */
    public interface Store {
        MapData read(int id);
        /** Allocate a fresh world-wide ID and store the supplied map before returning it. */
        int create(MapData data);
    }

    /** The fields required to make a fresh, empty map at the next scale. */
    public record MapData(String dimension, int centerX, int centerZ, int scale,
                          boolean tracking, boolean unlimited, boolean locked) {
        public MapData {
            Objects.requireNonNull(dimension);
            if (scale < 0 || scale > 4) throw new IllegalArgumentException("invalid map scale");
        }

        /** Read the scaling fields from the saved map's {@code data} compound. */
        public static MapData read(CompoundTag data) {
            var fields = data.children();
            if (!(fields.get("dimension") instanceof StringTag dimension)
                    || !(fields.get("xCenter") instanceof IntTag x)
                    || !(fields.get("zCenter") instanceof IntTag z)) return null;
            int scale = fields.get("scale") instanceof ByteTag value ? value.value() : 0;
            if (scale < 0 || scale > 4) return null;
            return new MapData(dimension.value(), x.value(), z.value(), scale,
                    flag(fields, "trackingPosition", true), flag(fields, "unlimitedTracking", false),
                    flag(fields, "locked", false));
        }

        private static boolean flag(Map<String,Tag> fields, String key, boolean fallback) {
            return fields.get(key) instanceof ByteTag value ? value.value() != 0 : fallback;
        }

        /** The saved data of a fresh map, with its empty color raster. */
        public CompoundTag freshData() {
            var fields = new LinkedHashMap<String,Tag>();
            fields.put("dimension", new StringTag(dimension));
            fields.put("xCenter", new IntTag(centerX));
            fields.put("zCenter", new IntTag(centerZ));
            if (scale != 0) fields.put("scale", new ByteTag((byte)scale));
            fields.put("colors", new ByteArrayTag(new byte[128 * 128]));
            if (!tracking) fields.put("trackingPosition", new ByteTag((byte)0));
            if (unlimited) fields.put("unlimitedTracking", new ByteTag((byte)1));
            if (locked) fields.put("locked", new ByteTag((byte)1));
            return new CompoundTag(fields);
        }

        MapData scaled() {
            int next = Math.min(4, scale + 1), size = 128 << next;
            return new MapData(dimension, center(centerX, size), center(centerZ, size), next,
                    tracking, unlimited, false);
        }

        private static int center(int coordinate, int size) {
            return (int)(Math.floorDiv((long)coordinate + 64, size) * size + size / 2 - 64);
        }
    }

    private final Store store;
    public StockMapScaling(Store store) { this.store = Objects.requireNonNull(store); }

    /** Returns no scale for missing maps. Crafting checks the scale of the saved map. */
    @Override public Integer apply(int id) {
        MapData data = store.read(id);
        return data == null ? null : data.scale();
    }

    /** Call once per successfully taken result, before placing or sending the stack. */
    public Stack process(Stack stack) {
        if (stack == null || !StockItemData.name(stack.item()).equals("minecraft:filled_map")) return stack;
        MapStep step = null;
        Integer id = null;
        var patch = new ArrayList<Change>();
        for (Change change : stack.patch()) {
            if (change.component() == Component.MAP_POST_PROCESSING) {
                if (change.value() instanceof MapStep value) step = value;
            } else {
                patch.add(change);
                if (change.component() == Component.MAP_ID && change.value() instanceof NumberValue value)
                    id = value.value();
            }
        }
        if (step == null) return stack;
        if (step != MapStep.SCALE || id == null) return new Stack(stack.item(), stack.count(), patch);
        MapData source = store.read(id);
        if (source == null) return new Stack(stack.item(), stack.count(), patch);
        int nextId = store.create(source.scaled());
        patch.removeIf(change -> change.component() == Component.MAP_ID);
        patch.add(new Change(Component.MAP_ID, new NumberValue(nextId)));
        return new Stack(stack.item(), stack.count(), patch);
    }
}
