package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Pumpkin and melon stems after selection for a random tick. */
public final class VanillaStemTick {
    private static final VanillaWorldRegistries BLOCKS = VanillaWorldRegistries.v26_4_1();
    private static final int PUMPKIN = id("pumpkin_stem"), MELON = id("melon_stem");
    private static final int AIR = id("air"), CAVE_AIR = id("cave_air"), VOID_AIR = id("void_air");
    private static final int[] DX = {0, 1, 0, -1}, DZ = {-1, 0, 1, 0};
    private static final String[] FACING = {"north", "east", "south", "west"};
    private static final Set<String> SOIL = Set.of("minecraft:farmland", "minecraft:dirt", "minecraft:grass_block",
            "minecraft:podzol", "minecraft:coarse_dirt", "minecraft:mycelium", "minecraft:rooted_dirt",
            "minecraft:moss_block", "minecraft:pale_moss_block", "minecraft:mud", "minecraft:muddy_mangrove_roots");
    private static final int[] MOISTURE = moisture();

    private VanillaStemTick() {}
    private static int id(String name) { return BLOCKS.blockStates().decode(new StringTag("minecraft:" + name)); }
    private static int property(String name, String key, String value) {
        return BLOCKS.blockStates().decode(new CompoundTag(Map.of("id", new StringTag("minecraft:" + name),
                "properties", new CompoundTag(Map.of(key, new StringTag(value))))));
    }
    private static int[] moisture() {
        int[] states = new int[8];
        for (int i = 0; i < states.length; i++) states[i] = property("farmland", "moisture", Integer.toString(i));
        return states;
    }
    private static BlockPos at(BlockPos p, int x, int y, int z) {
        return new BlockPos(p.x() + x, p.y() + y, p.z() + z);
    }
    private static boolean air(int state) {
        return state == AIR || state == CAVE_AIR || state == VOID_AIR;
    }
    private static boolean same(int state, int type) { return BLOCKS.blockType(state) == type; }

    public static List<VanillaColumnTick.Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                                                    IntSupplier brightness, RandomGenerator random) {
        int type = BLOCKS.blockType(state);
        boolean melon = type == BLOCKS.blockType(MELON);
        if (!melon && type != BLOCKS.blockType(PUMPKIN) || brightness.getAsInt() < 9) return List.of();
        float speed = growthSpeed(type, pos, blocks);
        if (random.nextInt((int)(25 / speed) + 1) != 0) return List.of();
        String text = BLOCKS.commandText(state);
        int age = Integer.parseInt(text.substring(text.indexOf("age=") + 4, text.length() - 1));
        String stem = melon ? "melon_stem" : "pumpkin_stem";
        if (age < 7) return List.of(new VanillaColumnTick.Edit(pos, property(stem, "age", Integer.toString(age + 1)), 2));
        int d = random.nextInt(4);
        var target = at(pos, DX[d], 0, DZ[d]);
        if (!air(blocks.applyAsInt(target))) return List.of();
        String soil = BLOCKS.blockName(BLOCKS.blockType(blocks.applyAsInt(at(target, 0, -1, 0))));
        if (!SOIL.contains(soil)) return List.of();
        return List.of(new VanillaColumnTick.Edit(target, id(melon ? "melon" : "pumpkin"), 3),
                new VanillaColumnTick.Edit(pos, property(melon ? "attached_melon_stem" : "attached_pumpkin_stem",
                        "facing", FACING[d]), 3));
    }

    static float growthSpeed(int type, BlockPos pos, ToIntFunction<BlockPos> blocks) {
        float speed = 1;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            int soil = blocks.applyAsInt(at(pos, x, -1, z));
            float add = 0;
            for (int i = 0; i < MOISTURE.length; i++) if (soil == MOISTURE[i]) { add = i > 0 ? 3 : 1; break; }
            speed += x == 0 && z == 0 ? add : add / 4;
        }
        boolean x = same(blocks.applyAsInt(at(pos, -1, 0, 0)), type) || same(blocks.applyAsInt(at(pos, 1, 0, 0)), type);
        boolean z = same(blocks.applyAsInt(at(pos, 0, 0, -1)), type) || same(blocks.applyAsInt(at(pos, 0, 0, 1)), type);
        boolean corner = false;
        for (int dx : new int[]{-1, 1}) for (int dz : new int[]{-1, 1})
            corner |= same(blocks.applyAsInt(at(pos, dx, 0, dz)), type);
        return x && z || corner ? speed / 2 : speed;
    }
}
