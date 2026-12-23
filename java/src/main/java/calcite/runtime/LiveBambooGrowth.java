package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Stock BambooSaplingBlock.randomTick and BambooStalkBlock.growBamboo. */
final class LiveBambooGrowth {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int SAPLING=R.blockStates().decode(new StringTag("minecraft:bamboo_sapling"));
    static final int DEFAULT=R.blockStates().decode(new StringTag("minecraft:bamboo"));
    private static final String[] LEAVES={"none","small","large"};
    private record Body(int age,int leaves,int stage){}
    private static final Body[] BODIES;
    private static final int FIRST;
    private static final int[][][] STATES=new int[2][3][2];
    private static final Set<Integer> SUPPORTS=Set.of("bamboo","bamboo_sapling","coarse_dirt","dirt",
            "grass_block","gravel","moss_block","mud","muddy_mangrove_roots","mycelium","pale_moss_block",
            "podzol","red_sand","rooted_dirt","sand","suspicious_gravel","suspicious_sand")
            .stream().map(n->R.blockTypeId("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    static{
        var bodies=new java.util.HashMap<Integer,Body>();
        for(int age=0;age<2;age++)for(int leaves=0;leaves<3;leaves++)for(int stage=0;stage<2;stage++){
            int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bamboo"),
                    "properties",new CompoundTag(Map.of("age",new StringTag(""+age),
                            "leaves",new StringTag(LEAVES[leaves]),"stage",new StringTag(""+stage))))));
            STATES[age][leaves][stage]=state;bodies.put(state,new Body(age,leaves,stage));
        }
        FIRST=java.util.Collections.min(bodies.keySet());
        BODIES=new Body[java.util.Collections.max(bodies.keySet())-FIRST+1];
        bodies.forEach((id,body)->BODIES[id-FIRST]=body);
    }
    private LiveBambooGrowth(){}
    private static Body body(int state){
        int index=state-FIRST;
        return index>=0&&index<BODIES.length?BODIES[index]:null;
    }
    static boolean stalk(int s){return body(s)!=null;}
    static boolean handles(int state){return state==SAPLING||stalk(state);}
    static int thicker(int state,int above){
        var body=body(state);var next=body(above);
        return body!=null&&next!=null&&body.age==0&&next.age==1?STATES[1][body.leaves][body.stage]:state;
    }
    static boolean supported(int state){return state>=0&&SUPPORTS.contains(R.blockType(state));}
    private static int leaves(Body b,int leaf){return STATES[b.age][leaf][b.stage];}

    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        boolean sky,RandomGenerator random)throws IOException{
        boolean sapling=state==SAPLING;
        var body=body(state);
        if(!sapling&&body==null)return false;
        if(!sapling&&body.stage!=0)return true;
        if(random.nextInt(3)!=0)return true;
        var above=at.offset(0,1,0);
        var room=world.state(above);
        if(room.isEmpty()||!ChunkProperties.vanilla26_4_1().air(room.getAsInt())
                ||Math.max(level.light(above,false),sky?level.light(above,true):0)<9)return true;
        var column=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(column.isEmpty())return true;
        var held=column.orElseThrow();
        if(sapling){
            world.replace(above,STATES[0][1][0],3);
            return true;
        }
        // The cap counts only stalks, not the still-ungrown sapling.
        int below=0;
        while(below<16&&stalk(world.state(at.offset(0,-below-1,0)).orElse(-1)))below++;
        int height=below+1;
        if(height>=16)return true;
        var underPos=at.offset(0,-1,0);var twoPos=at.offset(0,-2,0);
        int under=world.state(underPos).orElse(-1),two=world.state(twoPos).orElse(-1);
        var underBody=body(under);var twoBody=body(two);
        int leaf=underBody!=null&&underBody.leaves!=0?2:1;
        int age=body.age==1||twoBody!=null?1:0;
        // Preflight all ordinary edits before changing any leaf. The actual stage
        // decision follows the lower-leaf writes, as in native bamboo_grows.
        if(!writable(held,above,STATES[age][leaf][0]))return true;
        if(leaf==2&&twoBody!=null){
            int small=leaves(underBody,1),bare=leaves(twoBody,0);
            if(!writable(held,underPos,small)||!writable(held,twoPos,bare))return true;
            world.replace(underPos,small,3);
            // The previous shape update may have thickened the lower stalk; keep
            // the original native two-under snapshot for this explicit write.
            world.replace(twoPos,bare,3);
        }
        int stage=(height<11||!(random.nextFloat()<.25F))&&height!=15?0:1;
        world.replace(above,STATES[age][leaf][stage],3);
        return true;
    }
    private static boolean writable(SavedChunkFeed.LoadedChunk held,BlockPos p,int state){
        return LiveChunkEditor.canReplace(held,new calcite.world.BlockPos(p.x(),p.y(),p.z()),state);
    }
}
