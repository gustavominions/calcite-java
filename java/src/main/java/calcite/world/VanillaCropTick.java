package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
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
        final int type;
        final int[] stages;

        Family(String name, int lastAge, boolean skipThird) {
            this.name = name;
            this.lastAge = lastAge;
            this.skipThird = skipThird;
            type=VanillaWorldRegistries.v26_4_1().blockTypeId("minecraft:"+name);
            stages = new int[lastAge + 1];
        }
    }

    private record Age(Family family, int value) {}
    private static final Age[] CROPS = cropStates();

    private VanillaCropTick() {}

    static int nextState(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                         IntSupplier brightness, WorldgenRandom.Legacy random) {
        return nextState(state, pos, blocks, brightness, random::nextInt);
    }

    static int nextState(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                         IntSupplier brightness, IntUnaryOperator random) {
        var age = state>=0&&state<CROPS.length?CROPS[state]:null;
        if (age == null || age.value == age.family.lastAge) return state;
        if (age.family.skipThird && random.applyAsInt(3) == 0) return state;
        if (brightness.getAsInt() < 9) return state;
        float speed = VanillaCropGrowth.speed(age.family.type,pos,blocks);
        return random.applyAsInt(VanillaCropGrowth.bound(speed)) == 0 ? age.family.stages[age.value + 1] : state;
    }

    private static Age[] cropStates() {
        var registry = VanillaWorldRegistries.v26_4_1().blockStates();
        var ages = new Age[registry.size()];
        for (var crop : Family.values()) for (int age = 0; age <= crop.lastAge; age++) {
            if (crop == Family.TORCHFLOWER && age == crop.lastAge) {
                crop.stages[age] = registry.decode(new StringTag("minecraft:torchflower"));
            } else {
                int state = registry.decode(property(crop.name, "age", age));
                crop.stages[age] = state;
                ages[state] = new Age(crop, age);
            }
        }
        return ages;
    }

    private static CompoundTag property(String block, String property, int value) {
        return new CompoundTag(Map.of("id", new StringTag("minecraft:" + block),
                "properties", new CompoundTag(Map.of(property, new StringTag(Integer.toString(value))))));
    }
}
