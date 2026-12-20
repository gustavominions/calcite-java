package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;

/** The stock host-to-infested block table and its state conversions. */
public final class InfestedBlocks {
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private static final int NONE=-1;
    private static final int[] INFESTED_BY_HOST=new int[REGISTRY.blockTypeCount()];
    private static final int[] HOST_BY_INFESTED=new int[REGISTRY.blockTypeCount()];

    static {
        Arrays.fill(INFESTED_BY_HOST,NONE);
        Arrays.fill(HOST_BY_INFESTED,NONE);
        // includes the rotated pillar subclass of InfestedBlock.
        for(String name:List.of("stone","cobblestone","stone_bricks","mossy_stone_bricks",
                "cracked_stone_bricks","chiseled_stone_bricks","deepslate")) {
            String host="minecraft:"+name, infested="minecraft:infested_"+name;
            int hostType=REGISTRY.blockTypeId(host), infestedType=REGISTRY.blockTypeId(infested);
            if(hostType<0||infestedType<0)throw new IllegalStateException("missing stock infested block pair: "+name);
            INFESTED_BY_HOST[hostType]=REGISTRY.blockStates().decode(new StringTag(infested));
            HOST_BY_INFESTED[infestedType]=REGISTRY.blockStates().decode(new StringTag(host));
        }
    }

    private InfestedBlocks() {}

    public static boolean isHost(int state) {
        return INFESTED_BY_HOST[REGISTRY.blockType(state)]!=NONE;
    }

    public static OptionalInt infestedOf(int state) {
        return convert(state,INFESTED_BY_HOST);
    }

    public static OptionalInt hostOf(int state) {
        return convert(state,HOST_BY_INFESTED);
    }

    private static OptionalInt convert(int state,int[] targets) {
        int base=targets[REGISTRY.blockType(state)];
        if(base==NONE)return OptionalInt.empty();
        return OptionalInt.of(FeatureFacts.copyProperties(base,state));
    }
}
