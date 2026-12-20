package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Pitcher crop growth, including the upper half at age three. */
public final class VanillaPitcherTick {
    private static final VanillaWorldRegistries BLOCKS = VanillaWorldRegistries.v26_4_1();
    private static final int TYPE = BLOCKS.blockType(BLOCKS.blockStates().decode(new StringTag("minecraft:pitcher_crop")));
    private static final int AIR = BLOCKS.blockStates().decode(new StringTag("minecraft:air"));
    private static final int CAVE_AIR = BLOCKS.blockStates().decode(new StringTag("minecraft:cave_air"));
    private static final int VOID_AIR = BLOCKS.blockStates().decode(new StringTag("minecraft:void_air"));

    private VanillaPitcherTick() {}
    private static int state(int age, String half) {
        var properties = new CompoundTag(Map.of("age", new StringTag(Integer.toString(age)), "half", new StringTag(half)));
        return BLOCKS.blockStates().decode(new CompoundTag(Map.of("id", new StringTag("minecraft:pitcher_crop"),
                "properties", properties)));
    }

    public static List<VanillaColumnTick.Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
            IntSupplier brightness, BooleanSupplier aboveInHeight, RandomGenerator random) {
        if (BLOCKS.blockType(state) != TYPE) return List.of();
        String text = BLOCKS.commandText(state);
        if (!text.contains("half=lower")) return List.of();
        int ageStart = text.indexOf("age=") + 4;
        int ageEnd = text.indexOf(',', ageStart);
        if (ageEnd < 0) ageEnd = text.length() - 1;
        int age = Integer.parseInt(text.substring(ageStart, ageEnd));
        float speed = VanillaStemTick.growthSpeed(TYPE, pos, blocks);
        if (random.nextInt((int)(25 / speed) + 1) != 0 || age >= 4 || brightness.getAsInt() < 8
                || !aboveInHeight.getAsBoolean()) return List.of();
        var above = new BlockPos(pos.x(), pos.y() + 1, pos.z());
        if (age + 1 >= 3) {
            int there = blocks.applyAsInt(above);
            if (there != AIR && there != CAVE_AIR && there != VOID_AIR && BLOCKS.blockType(there) != TYPE)
                return List.of();
        }
        var lower = new VanillaColumnTick.Edit(pos, state(age + 1, "lower"), 2);
        return age + 1 < 3 ? List.of(lower) : List.of(lower, new VanillaColumnTick.Edit(above, state(age + 1, "upper"), 3));
    }
}
