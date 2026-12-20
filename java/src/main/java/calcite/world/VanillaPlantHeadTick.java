package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Random growth of kelp and the three vine heads. */
public final class VanillaPlantHeadTick {
    private record Family(String head, String body, boolean up, boolean kelp, boolean cave) {}
    private static final Family[] FAMILIES = {
            new Family("kelp", "kelp_plant", true, true, false),
            new Family("twisting_vines", "twisting_vines_plant", true, false, false),
            new Family("weeping_vines", "weeping_vines_plant", false, false, false),
            new Family("cave_vines", "cave_vines_plant", false, false, true)
    };
    private static final ChunkSectionNbt.Registry REGISTRY = VanillaWorldRegistries.v26_4_1().blockStates();
    private static final int WATER = id("water"), AIR = id("air"), CAVE_AIR = id("cave_air"), VOID_AIR = id("void_air");
    private static final Map<Integer, Family> BY_TYPE = families();

    private static Map<Integer, Family> families() {
        var types = new java.util.HashMap<Integer, Family>();
        for (var family : FAMILIES) types.put(VanillaWorldRegistries.v26_4_1().blockType(id(family.head)), family);
        return Map.copyOf(types);
    }

    private VanillaPlantHeadTick() {}
    private static int id(String name) { return REGISTRY.decode(new StringTag("minecraft:" + name)); }
    private static int head(Family family, int age, boolean berries) {
        var properties = family.cave
                ? Map.of("age", new StringTag(Integer.toString(age)), "berries", new StringTag(Boolean.toString(berries)))
                : Map.of("age", new StringTag(Integer.toString(age)));
        return REGISTRY.decode(new CompoundTag(Map.of("id", new StringTag("minecraft:" + family.head),
                "properties", new CompoundTag(new java.util.HashMap<>(properties)))));
    }

    /** A head grows into its neighbor, then becomes a body. */
    public static List<VanillaColumnTick.Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                                                     RandomGenerator random) {
        Family family = BY_TYPE.get(VanillaWorldRegistries.v26_4_1().blockType(state));
        if (family == null) return List.of();
        String text = VanillaWorldRegistries.v26_4_1().commandText(state);
        int bracket = text.indexOf('[');
        if (bracket < 0) return List.of();
        int age = -1;
        for (String property : text.substring(bracket + 1, text.length() - 1).split(",")) {
            if (property.startsWith("age=")) age = Integer.parseInt(property.substring(4));
        }
        if (age < 0 || age >= 25 || random.nextDouble() >= (family.kelp ? 0.14 : 0.1)) return List.of();
        var target = new BlockPos(pos.x(), pos.y() + (family.up ? 1 : -1), pos.z());
        int into = blocks.applyAsInt(target);
        if (family.kelp ? VanillaWorldRegistries.v26_4_1().blockType(into) != VanillaWorldRegistries.v26_4_1().blockType(WATER)
                : into != AIR && into != CAVE_AIR && into != VOID_AIR) return List.of();
        boolean berries = family.cave && random.nextFloat() < 0.11f;
        int body = id(family.body);
        if (family.cave) {
            var properties = new CompoundTag(Map.of("berries", new StringTag(Boolean.toString(text.contains("berries=true")))));
            body = REGISTRY.decode(new CompoundTag(Map.of("id", new StringTag("minecraft:" + family.body),
                    "properties", properties)));
        }
        return List.of(new VanillaColumnTick.Edit(target, head(family, age + 1, berries), 3),
                new VanillaColumnTick.Edit(pos, body, 3));
    }
}
