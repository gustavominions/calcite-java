package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/** Pinned CropBlock random ticks after a caller has chosen the block. */
final class VanillaCropTick {
    private enum Family {
        WHEAT("wheat", 7, false), CARROT("carrots", 7, false), POTATO("potatoes", 7, false),
        BEETROOT("beetroots", 3, true), TORCHFLOWER("torchflower_crop", 2, true);
        final String name;
        final int lastAge;
        final boolean skipThird;
        final int[] stages;

        Family(String name, int lastAge, boolean skipThird) {
            this.name = name;
            this.lastAge = lastAge;
            this.skipThird = skipThird;
            stages = new int[lastAge + 1];
        }
    }

    private record Age(Family family, int value) {}
    private static final Map<Integer, Age> CROPS = cropStates();
    // the stock grows_crops tag only contains farmland.
    private static final Map<Integer, Integer> SOIL = farmlandStates();

    private VanillaCropTick() {}

    static int nextState(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                         IntSupplier brightness, WorldgenRandom.Legacy random) {
        return nextState(state, pos, blocks, brightness, random::nextInt);
    }

    static int nextState(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                         IntSupplier brightness, IntUnaryOperator random) {
        var age = CROPS.get(state);
        if (age == null || age.value == age.family.lastAge) return state;
        if (age.family.skipThird && random.applyAsInt(3) == 0) return state;
        if (brightness.getAsInt() < 9) return state;
        float speed = speed(age.family, pos, blocks);
        return random.applyAsInt((int)(25.0f / speed) + 1) == 0 ? age.family.stages[age.value + 1] : state;
    }

    private static float speed(Family crop, BlockPos pos, ToIntFunction<BlockPos> blocks) {
        float speed = 1.0f;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            Integer moisture = SOIL.get(blocks.applyAsInt(at(pos, x, -1, z)));
            float add = moisture == null ? 0.0f : moisture > 0 ? 3.0f : 1.0f;
            speed += x == 0 && z == 0 ? add : add / 4.0f;
        }
        boolean alongX = same(crop, blocks, at(pos, -1, 0, 0)) || same(crop, blocks, at(pos, 1, 0, 0));
        boolean alongZ = same(crop, blocks, at(pos, 0, 0, -1)) || same(crop, blocks, at(pos, 0, 0, 1));
        if (alongX && alongZ) return speed / 2.0f;
        boolean corner = same(crop, blocks, at(pos, -1, 0, -1)) || same(crop, blocks, at(pos, 1, 0, -1))
                || same(crop, blocks, at(pos, 1, 0, 1)) || same(crop, blocks, at(pos, -1, 0, 1));
        return corner ? speed / 2.0f : speed;
    }

    private static boolean same(Family crop, ToIntFunction<BlockPos> blocks, BlockPos pos) {
        var stage = CROPS.get(blocks.applyAsInt(pos));
        return stage != null && stage.family == crop;
    }

    private static BlockPos at(BlockPos pos, int x, int y, int z) {
        return new BlockPos(pos.x() + x, pos.y() + y, pos.z() + z);
    }

    private static Map<Integer, Age> cropStates() {
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var ages = new HashMap<Integer, Age>();
        for (var crop : Family.values()) for (int age = 0; age <= crop.lastAge; age++) {
            if (crop == Family.TORCHFLOWER && age == crop.lastAge) {
                crop.stages[age] = registry.decode(new StringTag("minecraft:torchflower"));
            } else {
                int state = registry.decode(property(crop.name, "age", age));
                crop.stages[age] = state;
                ages.put(state, new Age(crop, age));
            }
        }
        return Map.copyOf(ages);
    }

    private static Map<Integer, Integer> farmlandStates() {
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var soil = new HashMap<Integer, Integer>();
        for (int moisture = 0; moisture <= 7; moisture++)
            soil.put(registry.decode(property("farmland", "moisture", moisture)), moisture);
        return Map.copyOf(soil);
    }

    private static CompoundTag property(String block, String property, int value) {
        return new CompoundTag(Map.of("id", new StringTag("minecraft:" + block),
                "properties", new CompoundTag(Map.of(property, new StringTag(Integer.toString(value))))));
    }
}
