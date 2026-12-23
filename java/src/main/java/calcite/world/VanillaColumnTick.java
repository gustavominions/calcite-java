package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Sugar cane and cactus random ticks. Edits are returned in publication order. */
public final class VanillaColumnTick {
    public record Edit(BlockPos pos, int state, int flags) {}
    private static final Holder HOLDER = new Holder();
    private static final class Holder {
        final ChunkSectionNbt.Registry registry = VanillaWorldRegistries.v26_4_1().blockStates();
        final int air = id("air"), caveAir = id("cave_air"), voidAir = id("void_air"), flower = id("cactus_flower");
        final int[] cane = ages("sugar_cane"), cactus = ages("cactus");
        int id(String name) { return registry.decode(new StringTag("minecraft:" + name)); }
        int[] ages(String name) {
            int[] result = new int[16];
            for (int i = 0; i < result.length; i++) {
                var properties = new CompoundTag(Map.of("age", new StringTag(Integer.toString(i))));
                result[i] = registry.decode(new CompoundTag(Map.of(
                        "id", new StringTag("minecraft:" + name), "properties", properties)));
            }
            return result;
        }
    }

    private VanillaColumnTick() {}

    private static BlockPos at(BlockPos p, int x, int y, int z) {
        return new BlockPos(p.x() + x, p.y() + y, p.z() + z);
    }

    private static int age(int state, int[] stages) {
        for (int i = 0; i < stages.length; i++) if (stages[i] == state) return i;
        return -1;
    }

    /** solidOrLava tests the horizontal neighbors for cactus survival. */
    public static List<Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                                  IntPredicate solidOrLava, RandomGenerator random) {
        var registry=VanillaWorldRegistries.v26_4_1();
        int water=registry.blockTypeId("minecraft:water"),lava=registry.blockTypeId("minecraft:lava");
        return tick(state,pos,blocks,solidOrLava,
                id->registry.blockType(id)==water||registry.blockType(id)==lava,random);
    }
    public static List<Edit> tick(int state,BlockPos pos,ToIntFunction<BlockPos> blocks,
                                  IntPredicate solidOrLava,IntPredicate liquidBlock,RandomGenerator random) {
        int age = age(state, HOLDER.cane);
        boolean cactus = age < 0;
        int[] stages = cactus ? HOLDER.cactus : HOLDER.cane;
        if (cactus) age = age(state, stages);
        if (age < 0) return List.of();
        int aboveState = blocks.applyAsInt(at(pos, 0, 1, 0));
        if (aboveState != HOLDER.air && aboveState != HOLDER.caveAir && aboveState != HOLDER.voidAir) return List.of();
        int height = 1;
        int type = stages[0];
        var registry = VanillaWorldRegistries.v26_4_1();
        int blockType = registry.blockType(type);
        while (registry.blockType(blocks.applyAsInt(at(pos, 0, -height, 0))) == blockType) {
            height++;
            if (cactus && height == 3 && age == 15) return List.of();
            if (!cactus && height >= 3) return List.of();
        }
        var edits = new ArrayList<Edit>(2);
        BlockPos above = at(pos, 0, 1, 0);
        if (cactus && age == 8) {
            boolean canGrow = true;
            for (BlockPos side : List.of(at(above, 1, 0, 0), at(above, -1, 0, 0),
                    at(above, 0, 0, 1), at(above, 0, 0, -1)))
                if (solidOrLava.test(blocks.applyAsInt(side))) { canGrow = false; break; }
            // canSurvive of the would-be cactus at the flower's position also
            // excludes liquid one more block above it, before the chance draw.
            if (canGrow && !liquidBlock.test(blocks.applyAsInt(at(above,0,1,0)))
                    && random.nextDouble() <= (height >= 3 ? 0.25 : 0.1))
                edits.add(new Edit(above, HOLDER.flower, 3));
        } else if (age == 15 && height < 3) {
            edits.add(new Edit(above, stages[0], 3));
            edits.add(new Edit(pos, stages[0], 0));
        }
        if (age < 15) edits.add(new Edit(pos, stages[age + 1], 0));
        return List.copyOf(edits);
    }
}
