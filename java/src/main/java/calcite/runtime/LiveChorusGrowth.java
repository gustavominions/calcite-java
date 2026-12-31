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
    private static int joined(BlockPos at,Plot plot)throws IOException {
        int mask=0;
        // Native chorus_joined reads down/up, then N/E/S/W.
        if(joins(plot.state(Direction.DOWN.move(at)),Direction.DOWN))mask|=1<<Direction.DOWN.ordinal();
        if(joins(plot.state(Direction.UP.move(at)),Direction.UP))mask|=1<<Direction.UP.ordinal();
        for(var d:SIDES)if(joins(plot.state(d.move(at)),d))mask|=1<<d.ordinal();
        return PLANTS[mask];
    }
    private static boolean room(BlockPos at,Direction ignore,Plot plot)throws IOException {
        for(var d:SIDES)if(d!=ignore&&!air(plot.state(d.move(at))))return false;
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

    /** Existing physical holder/writer checks surround the native source turn. */
    interface Plot {
        int state(BlockPos pos)throws IOException;
        boolean inHeight(int y);
        boolean ready();
        boolean writable(BlockPos pos,int state)throws IOException;
        boolean write(BlockPos pos,int state)throws IOException;
        void event(BlockPos pos,int id);
    }
    static boolean tickSource(int state,BlockPos at,Plot plot,RandomGenerator random)throws IOException {
        if(!flower(state))return false;
        var above=at.offset(0,1,0);
        // Native inspects the cell above before world height and flower age.
        if(!air(plot.state(above))||!plot.inHeight(above.y()))return true;
        int age=age(state);
        if(age>=5||!plot.ready())return true;
        boolean up=false,pillar=false;
        int below=plot.state(at.offset(0,-1,0));
        if(below==END_STONE)up=true;
        else if(plant(below)){
            int height=1;
            for(int i=0;i<4;i++){
                int test=plot.state(at.offset(0,-height-1,0));
                if(!plant(test)){pillar=test==END_STONE;break;}
                height++;
            }
            up=height<2||height<=random.nextInt(pillar?5:4);
        }else if(air(below))up=true;
        if(up&&room(above,null,plot)&&air(plot.state(at.offset(0,2,0)))){
            int tip=FLOWERS[age];
            if(!plot.writable(above,tip))return true;
            int stem=joined(at,plot);
            if(!plot.writable(at,stem))return true;
            if(plot.write(at,stem)&&plot.write(above,tip))plot.event(above,1033);
            return true;
        }
        if(age<4){
            int tries=random.nextInt(4)+(pillar?1:0);
            boolean branched=false;
            // Preserve the existing preflight on the source flower. Every
            // chorus plant projection has the same non-BE replacement gate;
            // do not read a speculative connection snapshot before branches.
            if(!plot.writable(at,PLANTS[0]))return true;
            for(int i=0;i<tries;i++){
                var d=SIDES[random.nextInt(4)];var p=d.move(at);
                if(air(plot.state(p))&&air(plot.state(p.offset(0,-1,0)))&&room(p,d.opposite(),plot)
                        &&plot.write(p,FLOWERS[age+1])){
                    plot.event(p,1033);
                    branched=true;
                }
            }
            if(branched){plot.write(at,joined(at,plot));return true;}
        }
        if(plot.write(at,FLOWERS[5]))plot.event(at,1034);
        return true;
    }

    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld effects,RandomGenerator random)throws IOException {
        if(!flower(state))return false;
        var held=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(held.isEmpty())return true;
        var column=held.orElseThrow().world();
        int min=column.minY(),max=column.maxYExclusive();
        return tickSource(state,at,new Plot(){
            public int state(BlockPos p){return p.y()<min||p.y()>=max?0:world.state(p).orElse(-1);}
            public boolean inHeight(int y){return y>=min&&y<max;}
            public boolean ready(){
                // Retain the complete live held footprint before any growth draws.
                for(int cx=(at.x()-2)>>4;cx<=((at.x()+2)>>4);cx++)
                    for(int cz=(at.z()-2)>>4;cz<=((at.z()+2)>>4);cz++)
                        if(!world.loadedColumn(cx,cz))return false;
                return true;
            }
            public boolean writable(BlockPos p,int s)throws IOException{return canReplace(level,p,s);}
            public boolean write(BlockPos p,int s)throws IOException{return world.replace(p,s,2).isPresent();}
            public void event(BlockPos p,int id){effects.event(p,id,0);}
        },random);
    }
    private static boolean canReplace(TicketedStockLevel level,BlockPos p,int state)throws IOException{
        var chunk=level.editable(new ChunkPos(p.x()>>4,p.z()>>4));
        return chunk.isPresent()&&LiveChunkEditor.canReplace(chunk.get(),new calcite.world.BlockPos(p.x(),p.y(),p.z()),state);
    }
}
