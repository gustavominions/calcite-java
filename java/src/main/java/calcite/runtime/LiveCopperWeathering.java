package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.random.RandomGenerator;

/** Stock WeatheringCopper stages and ChangeOverTimeBlock.changeOverTime (CAL-326). */
final class LiveCopperWeathering {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String[] FAMILIES={"copper_block","cut_copper","chiseled_copper","cut_copper_stairs",
            "cut_copper_slab","copper_bars","copper_chain","copper_lantern","copper_trapdoor","copper_grate",
            "copper_bulb","lightning_rod",
            // These still weather as neighbors, but require multi-block or block-entity mutation owners.
            "copper_door","copper_chest","copper_golem_statue"};
    private static final String[] PREFIX={"","exposed_","weathered_","oxidized_"};
    private static final int SINGLE_BLOCK_FAMILIES=12;
    private static final byte[] AGE=new byte[R.blockStates().size()];
    private static final int[] NEXT=new int[AGE.length];
    static {
        Arrays.fill(AGE,(byte)-1);Arrays.fill(NEXT,-1);
        var family=new int[R.blockTypeCount()];
        Arrays.fill(family,-1);
        var ages=new byte[family.length];
        for(int f=0;f<FAMILIES.length;f++)for(int stage=0;stage<4;stage++){
            int block=R.blockTypeId(name(f,stage));
            if(block<0||family[block]>=0)throw new IllegalStateException("stock copper family "+name(f,stage));
            family[block]=f;ages[block]=(byte)stage;
        }
        for(int s=0;s<AGE.length;s++){
            int block=R.blockType(s),f=family[block],stage=ages[block];
            if(f<0)continue;
            AGE[s]=(byte)stage;
            if(f>=SINGLE_BLOCK_FAMILIES||stage==3)continue;
            // All stock stages have the same schema and default properties.
            // Resolve once from the pinned registry and verify the property projection.
            var id=new StringTag(name(f,stage+1));
            var encoded=R.blockStates().encode(s);
            int next=R.blockStates().decode(encoded instanceof CompoundTag n
                    ?new CompoundTag(Map.of("id",id,"properties",n.children().get("properties"))):id);
            String beforeText=R.commandText(s),afterText=R.commandText(next);
            if(!afterText.equals(name(f,stage+1)+beforeText.substring(name(f,stage).length())))
                throw new IllegalStateException("copper property projection: "+beforeText+" -> "+afterText);
            NEXT[s]=next;
        }
    }
    private LiveCopperWeathering(){}
    private static String name(int family,int stage){
        String base=FAMILIES[family];
        return "minecraft:"+PREFIX[stage]+(stage>0&&family==0?"copper":base);
    }
    static int age(int state){return state>=0&&state<AGE.length?AGE[state]:-1;}
    static int next(int state){return state>=0&&state<NEXT.length?NEXT[state]:-1;}

    static boolean tick(int state,BlockPos pos,TicketedStockLevel level,LivePlayWorld world,
                        RandomGenerator random)throws IOException {
        int mine=age(state);
        if(mine<0)return false;
        int next=next(state);
        if(next<0)return true; // Terminal or deferred block owner; never invent a partial change.
        if(random.nextFloat()>=0.05688889f)return true;
        var center=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(center.isEmpty())return true;
        var column=center.orElseThrow().world();
        int min=column.minY(),max=column.maxYExclusive(),older=0,same=0;
        // Native dx/dy/dz order, 128 neighbors within the Manhattan radius.
        for(int dx=-4;dx<=4;dx++)for(int dy=-4;dy<=4;dy++)for(int dz=-4;dz<=4;dz++){
            int distance=Math.abs(dx)+Math.abs(dy)+Math.abs(dz);
            if(distance==0||distance>4)continue;
            int x=pos.x()+dx,y=pos.y()+dy,z=pos.z()+dz;
            // Native Level.state returns void air here, but a missing FULL column
            // aborts the weathering attempt rather than silently counting it as air.
            if(y<min||y>=max||x< -30_000_000||x>=30_000_000||z< -30_000_000||z>=30_000_000)continue;
            var there=world.state(new BlockPos(x,y,z));
            if(there.isEmpty())return true;
            int found=age(there.getAsInt());
            if(found<0)continue;
            if(found<mine)return true;
            if(found>mine)older++;else same++;
        }
        float chance=(float)(older+1)/(float)(older+same+1);
        float modifier=mine==0?0.75f:1.0f;
        if(random.nextFloat()<chance*chance*modifier)world.replace(pos,next,3);
        return true;
    }
}
