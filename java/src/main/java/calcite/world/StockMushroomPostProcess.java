package calcite.world;

/** The dry brown/red mushroom shape result on known static stock supports. */
final class StockMushroomPostProcess {
    static final int FLAGS = 276;
    private static final int RED = SurfaceAssets.state("minecraft:red_mushroom");
    private static final int BROWN = SurfaceAssets.state("minecraft:brown_mushroom");
    private static final int AIR = SurfaceAssets.state("minecraft:air");

    private StockMushroomPostProcess() {}

    static boolean isMushroom(int state) { return state == BROWN || state == RED; }

    static int after(FeatureFacts facts, int state, int below) {
        if (!isMushroom(state)) return -1;
        // Every neighbor direction asks the same dry support question at the block below.
        return switch (FeatureFacts.block(below)) {
            case "minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:red_mushroom",
                 "minecraft:brown_mushroom", "minecraft:grass_block", "minecraft:dirt", "minecraft:stone", "minecraft:deepslate", "minecraft:podzol", "minecraft:mycelium" ->
                    facts.sturdyCenter(below, 1) ? state : AIR;
            default -> -1;
        };
    }
}
