package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.List;
import java.util.Arrays;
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

    private static final int[] LOWER=states("lower"),UPPER=states("upper");
    private static final byte[] AGE=ages();

    private VanillaPitcherTick() {}
    private static int[] states(String half){
        int[] result=new int[5];for(int i=0;i<5;i++)result[i]=state(i,half);return result;
    }
    private static byte[] ages(){
        var result=new byte[BLOCKS.blockStates().size()];Arrays.fill(result,(byte)-1);
        for(int i=0;i<LOWER.length;i++)result[LOWER[i]]=(byte)i;return result;
    }
    private static int state(int age, String half) {
        var properties = new CompoundTag(Map.of("age", new StringTag(Integer.toString(age)), "half", new StringTag(half)));
        return BLOCKS.blockStates().decode(new CompoundTag(Map.of("id", new StringTag("minecraft:pitcher_crop"),
                "properties", properties)));
    }

    public static List<VanillaColumnTick.Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
            IntSupplier brightness, BooleanSupplier aboveInHeight, RandomGenerator random) {
        if(state<0||state>=AGE.length||AGE[state]<0)return List.of();
        int age=AGE[state];
        float speed=VanillaCropGrowth.speed(TYPE,pos,blocks);
        if(random.nextInt(VanillaCropGrowth.bound(speed))!=0||age>=4||brightness.getAsInt()<8
                ||!aboveInHeight.getAsBoolean())return List.of();
        var above = new BlockPos(pos.x(), pos.y() + 1, pos.z());
        if (age + 1 >= 3) {
            int there = blocks.applyAsInt(above);
            if (there != AIR && there != CAVE_AIR && there != VOID_AIR && (there<0||there>=AGE.length||FeatureFacts.blockId(there)!=TYPE))
                return List.of();
        }
        var lower = new VanillaColumnTick.Edit(pos, LOWER[age+1], 2);
        return age + 1 < 3 ? List.of(lower) : List.of(lower, new VanillaColumnTick.Edit(above, UPPER[age+1], 3));
    }
}
