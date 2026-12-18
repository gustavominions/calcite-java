package calcite.game;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

public final class MiningTest {
    // IDs resolved against builtin registry 5 at the pinned upstream revision.
    private static final int STONE = 1, DIRT = 9, BEDROCK = 36, COBWEB = 139, OBSIDIAN = 237, TORCH = 238, DIAMOND_ORE = 247;

    public static void main(String[] args) throws IOException {
        var blocks = Mining.Blocks.builtin();
        equal(1311, blocks.count(), "pinned registry size");
        equal(1.5F, blocks.hardness(STONE), "stone");
        equal(.5F, blocks.hardness(DIRT), "dirt");
        equal(-1F, blocks.hardness(BEDROCK), "bedrock");
        equal(0F, blocks.hardness(TORCH), "torch");
        equal(50F, blocks.hardness(OBSIDIAN), "obsidian");
        equal(true, blocks.needsTool(STONE), "stone tool requirement");
        equal(false, blocks.needsTool(DIRT), "dirt no tool requirement");
        equal(true, blocks.needsTool(DIAMOND_ORE), "diamond ore tool requirement");
        equal(true, blocks.needsTool(COBWEB), "cobweb tool requirement");
        var wood = tool(2, false);
        var diamond = tool(8, true);
        var gold = tool(12, false);
        equal(1F, Mining.speed(null, STONE), "bare hands speed");
        equal(2F, Mining.speed(wood, STONE), "wood speed");
        equal(8F, Mining.speed(diamond, STONE), "diamond speed");
        equal(12F, Mining.speed(gold, STONE), "gold speed");
        equal(true, Mining.correctForDrops(wood, STONE), "wood adequate for stone");
        equal(false, Mining.correctForDrops(wood, DIAMOND_ORE), "wood inadequate");
        equal(true, Mining.correctForDrops(diamond, DIAMOND_ORE), "diamond adequate");
        equal(false, Mining.canDestroy(wood, true), "tool can refuse creative mining");
        equal(true, Mining.canDestroy(wood, false), "restriction only in creative");
        equal(1, Mining.damagePerBlock(wood).orElseThrow(), "durability component");
        equal(true, Mining.damagePerBlock(null).isEmpty(), "no tool or per-block durability");

        var attrs = new Stats();
        equal(.06666667F, blocks.progress(null, DIRT, attrs, false, true, -1, -1, null), "dirt by hand");
        equal(.006666667F, blocks.progress(null, STONE, attrs, false, true, -1, -1, null), "stone by hand");
        equal(.044444446F, blocks.progress(wood, STONE, attrs, false, true, -1, -1, null), "stone with wooden pickaxe");
        equal(.008888889F, blocks.progress(wood, STONE, attrs, false, false, -1, -1, null), "off ground");
        equal(0, attrs.wetChecks, "no underwater attribute access");
        equal(.008888889F, blocks.progress(wood, STONE, attrs, true, true, -1, -1, null), "underwater");
        equal(1, attrs.wetChecks, "creates underwater attribute only in water");
        attrs.efficiency = 26;
        equal(.6222222F, blocks.progress(wood, STONE, attrs, false, true, -1, -1, null), "efficiency V");
        equal(.006666667F, blocks.progress(null, STONE, attrs, false, true, -1, -1, null), "no bonus for hands");
        equal(true, blocks.progress(null, TORCH, attrs, false, true, -1, -1, null) >= 1, "one-tick torch");
        equal(0F, blocks.progress(null, BEDROCK, attrs, false, true, -1, -1, null), "unbreakable bedrock");
        attrs.efficiency = 0;
        equal(2F * (1F + 2F * .2F) / 1.5F / 30F, blocks.progress(wood, STONE, attrs, false, true, 1, -1, null), "haste II");
        equal(2F * .3F / 1.5F / 30F, blocks.progress(wood, STONE, attrs, false, true, -1, 0, null), "fatigue I");

        var feet = new Vec3(.5, -60, .5);
        equal(true, within(new BlockPos(5, -60, 1), feet, 1), "near block");
        equal(false, within(new BlockPos(6, -61, 0), feet, 1), "midrange block");
        equal(false, within(new BlockPos(12, -61, 0), feet, 1), "remote block");
        equal(true, within(new BlockPos(0, -50, 0), feet, 3), "scaled player has vertical reach");
        equal(false, within(new BlockPos(0, -50, 0), feet, 1), "unscaled player lacks vertical reach");
    }

    private static boolean within(BlockPos block, Vec3 feet, float scale) {
        return Mining.blockInReach(block, feet, PlayerPose.STANDING, scale, 4.5, 1);
    }

    private static Mining.Tool tool(float speed, boolean diamond) {
        return new Mining.Tool(List.of(new Mining.Rule(b -> b == STONE || b == DIAMOND_ORE, speed, null),
                new Mining.Rule(b -> b == STONE, null, true),
                new Mining.Rule(b -> b == DIAMOND_ORE, null, diamond)), 1, 1, false);
    }

    private static final class Stats implements Mining.Attributes {
        private int wetChecks;
        private double efficiency;
        @Override public double efficiency() { return efficiency; }
        @Override public double breakSpeed() { return 1; }
        @Override public double submergedSpeed() { return .2; }
        @Override public void ensureSubmergedSpeed() { wetChecks++; }
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
