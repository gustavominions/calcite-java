package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Sugar cane and cactus random ticks. Edits are returned in publication order. */
public final class VanillaColumnTick {
    public record Edit(BlockPos pos, int state, int flags) {}
    private static final Holder HOLDER = new Holder();
    private static final int[][] SIDES={{0,-1},{1,0},{0,1},{-1,0}};
    private static final class Holder {
        final ChunkSectionNbt.Registry registry = VanillaWorldRegistries.v26_4_1().blockStates();
        final int air = id("air"), caveAir = id("cave_air"), voidAir = id("void_air"), flower = id("cactus_flower");
        final int[] cane = ages("sugar_cane"), cactus = ages("cactus");
        final VanillaWorldRegistries blocks=VanillaWorldRegistries.v26_4_1();
        final int cactusType=blocks.blockTypeId("minecraft:cactus"),caneType=blocks.blockTypeId("minecraft:sugar_cane");
        final int sand=blocks.blockTypeId("minecraft:sand"),redSand=blocks.blockTypeId("minecraft:red_sand"),
                suspiciousSand=blocks.blockTypeId("minecraft:suspicious_sand");
        final byte[] age=ageIndex();
        private byte[] ageIndex(){
            var index=new byte[registry.size()];Arrays.fill(index,(byte)-1);
            for(int i=0;i<16;i++){index[cane[i]]=(byte)i;index[cactus[i]]=(byte)i;}
            return index;
        }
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

    private static int age(int state) {
        return state>=0&&state<HOLDER.age.length?HOLDER.age[state]:-1;
    }
    private static int type(int state) {
        return state>=0&&state<HOLDER.age.length?FeatureFacts.blockId(state):-1;
    }
    private static boolean air(int state) {
        return state==HOLDER.air||state==HOLDER.caveAir||state==HOLDER.voidAir;
    }
    /** An exact flags260 age increment/reset, never an ordinary placement
     * or a change to any other stock state. */
    public static boolean hiddenAgeTransition(int before,int after){
        int age=age(before);if(age<0)return false;
        int[] stages=type(before)==HOLDER.cactusType?HOLDER.cactus:HOLDER.cane;
        return after==stages[(age+1)&15];
    }
    /** Native reference support for a cactus, including the read below it
     * after N/E/S/W checks and the liquid exclusion above. */
    public static boolean cactusSurvives(BlockPos pos,ToIntFunction<BlockPos> blocks,
            IntPredicate solidOrLava,IntPredicate liquidBlock){
        for(var d:SIDES)if(solidOrLava.test(blocks.applyAsInt(at(pos,d[0],0,d[1]))))return false;
        int below=type(blocks.applyAsInt(at(pos,0,-1,0)));
        return (below==HOLDER.cactusType||below==HOLDER.sand||below==HOLDER.redSand||below==HOLDER.suspiciousSand)
                &&!liquidBlock.test(blocks.applyAsInt(at(pos,0,1,0)));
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
        int age=age(state);
        if(age<0||!air(blocks.applyAsInt(at(pos,0,1,0))))return List.of();
        int blockType=type(state);boolean cactus=blockType==HOLDER.cactusType;
        int[] stages=cactus?HOLDER.cactus:HOLDER.cane;
        int height=1;
        while(type(blocks.applyAsInt(at(pos,0,-height,0)))==blockType){
            height++;
            if(cactus&&height==3&&age==15)return List.of();
        }
        if(!cactus&&height>=3)return List.of();
        var edits=new ArrayList<Edit>(2);var above=at(pos,0,1,0);
        if(cactus&&age==8&&cactusSurvives(above,blocks,solidOrLava,liquidBlock)){
            if(random.nextDouble()<=(height>=3?0.25:0.1))edits.add(new Edit(above,HOLDER.flower,3));
        }else if(age==15&&height<3){
            edits.add(new Edit(above,stages[0],3));
            edits.add(new Edit(pos,stages[0],260));
        }
        if(age<15)edits.add(new Edit(pos,stages[age+1],260));
        return List.copyOf(edits);
    }
}
