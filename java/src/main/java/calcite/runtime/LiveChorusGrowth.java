package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Native ChorusFlowerBlock random growth, through the live stock block owner. */
final class LiveChorusGrowth {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int PLANT=REG.blockTypeId("minecraft:chorus_plant"),
            FLOWER=REG.blockTypeId("minecraft:chorus_flower"),
            END_STONE=REG.blockStates().decode(new StringTag("minecraft:end_stone"));
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final int[] FLOWERS=new int[6],PLANTS=new int[64];
    static {
        for(int i=0;i<FLOWERS.length;i++)FLOWERS[i]=state("chorus_flower",Map.of("age",new StringTag(""+i)));
        for(int i=0;i<PLANTS.length;i++){
            var properties=new HashMap<String,Tag>();
            for(var d:Direction.values())properties.put(d.name().toLowerCase(java.util.Locale.ROOT),
                    new StringTag(Boolean.toString((i&(1<<d.ordinal()))!=0)));
            PLANTS[i]=state("chorus_plant",properties);
        }
    }
    private LiveChorusGrowth(){}
    private static int state(String name,Map<String,Tag> properties){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                "properties",new CompoundTag(properties))));
    }
    static boolean flower(int s){return s>=0&&REG.blockType(s)==FLOWER;}
    static boolean plant(int s){return s>=0&&REG.blockType(s)==PLANT;}
    private static boolean air(int s){return s>=0&&ChunkProperties.vanilla26_4_1().air(s);}
    // Both pinned stock supports_chorus tags contain end stone.
    static boolean joins(int s,Direction d){return plant(s)||flower(s)||d==Direction.DOWN&&s==END_STONE;}
    private static int age(int s){for(int i=0;i<FLOWERS.length;i++)if(FLOWERS[i]==s)return i;return 5;}
    private static int joined(BlockPos at,ToIntFunction<BlockPos> blocks) {
        int mask=0;
        for(var d:Direction.values())if(joins(blocks.applyAsInt(d.move(at)),d))mask|=1<<d.ordinal();
        return PLANTS[mask];
    }
    private static boolean room(BlockPos at,Direction ignore,ToIntFunction<BlockPos> blocks) {
        for(var d:SIDES)if(d!=ignore&&!air(blocks.applyAsInt(d.move(at))))return false;
        return true;
    }
    /** -1 is an unavailable column, not an invented air or support state. */
    static int survives(int state,BlockPos at,ToIntFunction<BlockPos> blocks) {
        int down=blocks.applyAsInt(at.offset(0,-1,0));
        if(down<0)return -1;
        if(flower(state)){
            if(plant(down)||down==END_STONE)return 1;
            if(!air(down))return 0;
            boolean one=false;
            for(var d:SIDES){
                int side=blocks.applyAsInt(d.move(at));
                if(side<0)return -1;
                if(plant(side)){if(one)return 0;one=true;}
                else if(!air(side))return 0;
            }
            return one?1:0;
        }
        int above=blocks.applyAsInt(at.offset(0,1,0));
        if(above<0)return -1;
        boolean both=!air(above)&&!air(down);
        for(var d:SIDES){
            var p=d.move(at);int s=blocks.applyAsInt(p);
            if(s<0)return -1;
            if(plant(s)){
                if(both)return 0;
                int under=blocks.applyAsInt(p.offset(0,-1,0));
                if(under<0)return -1;
                if(plant(under)||under==END_STONE)return 1;
            }
        }
        return plant(down)||down==END_STONE?1:0;
    }

    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld effects,RandomGenerator random)throws IOException {
        if(!flower(state))return false;
        var body=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(body.isEmpty())return true;
        var column=body.orElseThrow().world();
        int min=column.minY(),max=column.maxYExclusive(),age=age(state);
        var above=at.offset(0,1,0);
        if(age>=5||above.y()>=max)return true;
        ToIntFunction<BlockPos> blocks=p->p.y()<min||p.y()>=max?0:world.state(p).orElse(-1);
        if(!air(blocks.applyAsInt(above)))return true;
        // All reads a branch can consult must belong to available columns. Never
        // interpret an unloaded cell as air or otherwise consume the growth draws.
        for(int cx=(at.x()-2)>>4;cx<=((at.x()+2)>>4);cx++)
            for(int cz=(at.z()-2)>>4;cz<=((at.z()+2)>>4);cz++)
                if(!world.loadedColumn(cx,cz))return true;
        boolean up=false,pillar=false;
        int below=blocks.applyAsInt(at.offset(0,-1,0));
        if(below==END_STONE||air(below))up=true;
        else if(plant(below)){
            int height=1;
            for(int i=0;i<4;i++){
                int test=blocks.applyAsInt(at.offset(0,-height-1,0));
                if(!plant(test)){pillar=test==END_STONE;break;}
                height++;
            }
            up=height<2||height<=random.nextInt(pillar?5:4);
        }
        if(up&&room(above,null,blocks)&&air(blocks.applyAsInt(at.offset(0,2,0)))){
            int stem=joined(at,blocks),tip=FLOWERS[age];
            if(!canReplace(level,at,stem)||!canReplace(level,above,tip))return true;
            if(world.replace(at,stem,2).isPresent()&&world.replace(above,tip,2).isPresent())
                effects.event(above,1033,0);
            return true;
        }
        if(age<4){
            int tries=random.nextInt(4)+(pillar?1:0);
            boolean branched=false;
            // Root must be writable before any successful side growth.
            if(!canReplace(level,at,joined(at,blocks)))return true;
            for(int i=0;i<tries;i++){
                var d=SIDES[random.nextInt(4)];var p=d.move(at);
                if(air(blocks.applyAsInt(p))&&air(blocks.applyAsInt(p.offset(0,-1,0)))&&room(p,d.opposite(),blocks)
                        &&world.replace(p,FLOWERS[age+1],2).isPresent()){
                    effects.event(p,1033,0);
                    branched=true;
                }
            }
            if(branched){world.replace(at,joined(at,blocks),2);return true;}
        }
        if(world.replace(at,FLOWERS[5],2).isPresent())effects.event(at,1034,0);
        return true;
    }
    private static boolean canReplace(TicketedStockLevel level,BlockPos p,int state)throws IOException{
        var chunk=level.editable(new ChunkPos(p.x()>>4,p.z()>>4));
        return chunk.isPresent()&&LiveChunkEditor.canReplace(chunk.get(),new calcite.world.BlockPos(p.x(),p.y(),p.z()),state);
    }
}
