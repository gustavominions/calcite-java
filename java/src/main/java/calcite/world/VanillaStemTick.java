package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Pumpkin and melon stems after selection for a random tick. */
public final class VanillaStemTick {
    private static final VanillaWorldRegistries BLOCKS = VanillaWorldRegistries.v26_4_1();
    private static final int MELON = BLOCKS.blockTypeId("minecraft:melon_stem");
    private static final int AIR = id("air"), CAVE_AIR = id("cave_air"), VOID_AIR = id("void_air");
    private static final int[] DX = {0, 1, 0, -1}, DZ = {-1, 0, 1, 0};
    private static final String[] FACING = {"north", "east", "south", "west"};
    private static final Set<String> SOIL = Set.of("minecraft:farmland", "minecraft:dirt", "minecraft:grass_block",
            "minecraft:podzol", "minecraft:coarse_dirt", "minecraft:mycelium", "minecraft:rooted_dirt",
            "minecraft:moss_block", "minecraft:pale_moss_block", "minecraft:mud", "minecraft:muddy_mangrove_roots");
    private static final BitSet SUPPORT=support();
    private static final int[][] STAGES={stages("pumpkin_stem"),stages("melon_stem")};
    private static final int[][] ATTACHED={attached("attached_pumpkin_stem"),attached("attached_melon_stem")};
    private static final int[] FRUIT={id("pumpkin"),id("melon")};
    private static final byte[] AGES=ages();

    private VanillaStemTick() {}
    private static int id(String name) { return BLOCKS.blockStates().decode(new StringTag("minecraft:" + name)); }
    private static int property(String name, String key, String value) {
        return BLOCKS.blockStates().decode(new CompoundTag(Map.of("id", new StringTag("minecraft:" + name),
                "properties", new CompoundTag(Map.of(key, new StringTag(value))))));
    }
    private static BitSet support(){
        var result=new BitSet(BLOCKS.blockTypeCount());
        for(String soil:SOIL)result.set(BLOCKS.blockTypeId(soil));
        return result;
    }
    private static int[] stages(String name){
        int[] stages=new int[8];
        for(int i=0;i<stages.length;i++)stages[i]=property(name,"age",Integer.toString(i));
        return stages;
    }
    private static int[] attached(String name){
        int[] result=new int[4];
        for(int i=0;i<4;i++)result[i]=property(name,"facing",FACING[i]);
        return result;
    }
    private static byte[] ages(){
        var result=new byte[BLOCKS.blockStates().size()];Arrays.fill(result,(byte)-1);
        for(var family:STAGES)for(int i=0;i<family.length;i++)result[family[i]]=(byte)i;
        return result;
    }
    private static BlockPos at(BlockPos p, int x, int y, int z) {
        return new BlockPos(p.x() + x, p.y() + y, p.z() + z);
    }
    private static boolean air(int state) {
        return state == AIR || state == CAVE_AIR || state == VOID_AIR;
    }

    public static List<VanillaColumnTick.Edit> tick(int state, BlockPos pos, ToIntFunction<BlockPos> blocks,
                                                    IntSupplier brightness, RandomGenerator random) {
        if(state<0||state>=AGES.length||AGES[state]<0||brightness.getAsInt()<9)return List.of();
        int type=FeatureFacts.blockId(state),family=type==MELON?1:0;
        float speed=VanillaCropGrowth.speed(type,pos,blocks);
        if(random.nextInt(VanillaCropGrowth.bound(speed))!=0)return List.of();
        int age=AGES[state];
        if(age<7)return List.of(new VanillaColumnTick.Edit(pos,STAGES[family][age+1],2));
        int d=random.nextInt(4);
        var target=at(pos,DX[d],0,DZ[d]);
        if(!air(blocks.applyAsInt(target)))return List.of();
        int soil=blocks.applyAsInt(at(target,0,-1,0));
        if(soil<0||soil>=AGES.length||!SUPPORT.get(FeatureFacts.blockId(soil)))return List.of();
        return List.of(new VanillaColumnTick.Edit(target,FRUIT[family],3),
                new VanillaColumnTick.Edit(pos,ATTACHED[family][d],3));
    }
}
