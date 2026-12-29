package calcite.world;

import java.util.Arrays;

/** Native stock Facts.shape_full_block: outline fullness differs from collision fullness. */
final class StockOutlineFacts {
    private StockOutlineFacts() {}
    // world/block_facts.calx:outline_differs(), Minecraft 26.4.1 stock state IDs.
    private static final int[] FLIPPED={
            2362,6874,8596,9081,10536,10662,10664,10790,10792,
            15587,15588,15589,15590,15591,15592,15593,15594,15595,15596,15597,15598,
            17615,17616,17622,19274,25130,26002,32595,33202,33204,33207,33208,33209,
            33210,33211,33212,33213,33214,35889,37752,37839
    };

    static boolean full(FeatureFacts facts,int state) {
        return facts.collisionFull(state) != (Arrays.binarySearch(FLIPPED,state)>=0);
    }
}
