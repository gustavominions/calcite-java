package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Budding amethyst growth, including the facing and waterlogged properties. */
public final class VanillaBuddingTick {
    private record Direction(String name, int x, int y, int z) {}
    private static final Direction[] DIRECTIONS = {
            new Direction("down", 0, -1, 0), new Direction("up", 0, 1, 0),
            new Direction("north", 0, 0, -1), new Direction("south", 0, 0, 1),
            new Direction("west", -1, 0, 0), new Direction("east", 1, 0, 0)
    };
    private static final VanillaWorldRegistries BLOCKS = VanillaWorldRegistries.v26_4_1();
    private static final int BUDDING = id("budding_amethyst"), WATER = id("water"),
            AIR = id("air"), CAVE_AIR = id("cave_air"), VOID_AIR = id("void_air"),
            SMALL = id("small_amethyst_bud"), MEDIUM = id("medium_amethyst_bud"),
            LARGE = id("large_amethyst_bud"), CLUSTER = id("amethyst_cluster");

    private VanillaBuddingTick() {}
    private static int id(String name) { return BLOCKS.blockStates().decode(new StringTag("minecraft:" + name)); }

    /** sourceWater tests whether the state contains a source of water. */
    public static List<VanillaColumnTick.Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                                                    IntPredicate sourceWater, RandomGenerator random) {
        if (state != BUDDING || random.nextInt(5) != 0) return List.of();
        Direction d = DIRECTIONS[random.nextInt(6)];
        var target = new BlockPos(pos.x() + d.x, pos.y() + d.y, pos.z() + d.z);
        int there = blocks.applyAsInt(target);
        int type = BLOCKS.blockType(there);
        int next;
        if (there == AIR || there == CAVE_AIR || there == VOID_AIR || type == BLOCKS.blockType(WATER) && sourceWater.test(there)) {
            next = SMALL;
        } else {
            String text = BLOCKS.commandText(there);
            if (!text.contains("facing=" + d.name + "," ) && !text.contains("facing=" + d.name + "]")) return List.of();
            if (type == BLOCKS.blockType(SMALL)) next = MEDIUM;
            else if (type == BLOCKS.blockType(MEDIUM)) next = LARGE;
            else if (type == BLOCKS.blockType(LARGE)) next = CLUSTER;
            else return List.of();
        }
        // Only a water source block or an existing waterlogged bud supplies water here.
        boolean wet = type == BLOCKS.blockType(WATER) ? sourceWater.test(there)
                : BLOCKS.commandText(there).contains("waterlogged=true");
        var props = new CompoundTag(Map.of("facing", new StringTag(d.name), "waterlogged", new StringTag(Boolean.toString(wet))));
        String name = next == SMALL ? "small_amethyst_bud" : next == MEDIUM ? "medium_amethyst_bud"
                : next == LARGE ? "large_amethyst_bud" : "amethyst_cluster";
        int grown = BLOCKS.blockStates().decode(new CompoundTag(Map.of(
                "id", new StringTag("minecraft:" + name), "properties", props)));
        return List.of(new VanillaColumnTick.Edit(target, grown, 3));
    }
}
