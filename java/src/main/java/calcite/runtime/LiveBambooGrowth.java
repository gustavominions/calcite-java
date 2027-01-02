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

    interface Plot{
        int state(int y);
        boolean bright(int y,boolean sapling);
        boolean ready()throws IOException;
        boolean writable(int y,int state);
        /** No writable target can exist at the actual held build ceiling.
         * No permission/editor refusal is interpreted this way. */
        default boolean knownUpperHeightMiss(int y){return false;}
        void write(int y,int state)throws IOException;
    }
    /** Native selected bamboo source turn. All reads of lower stalks
     * follow the existing held-column admission and precede any write. */
    static boolean tickSource(int state,int y,Plot plot,RandomGenerator random)throws IOException {
        boolean sapling=state==SAPLING;
        var body=body(state);
        if(!sapling&&body==null)return false;
        if(!sapling&&body.stage!=0)return true;
        if(random.nextInt(3)!=0)return true;
        int above=y+1,room=plot.state(above);
        if(room<0||!ChunkProperties.vanilla26_4_1().air(room)||!plot.bright(above,sapling))return true;
        if(!plot.ready())return true;
        if(sapling){
            plot.write(above,STATES[0][1][0]);
            return true;
        }
        int below=0;
        while(below<16&&stalk(plot.state(y-below-1)))below++;
        int height=below+1;
        if(height>=16)return true;
        int underY=y-1,twoY=y-2;
        var underBody=body(plot.state(underY));var twoBody=body(plot.state(twoY));
        int leaf=underBody!=null&&underBody.leaves!=0?2:1;
        int age=body.age==1||twoBody!=null?1:0;
        // Retain the existing writer preflight before changing any lower leaf.
        if(!plot.writable(above,STATES[age][leaf][0])&&!plot.knownUpperHeightMiss(above))return true;
        if(leaf==2&&twoBody!=null){
            int small=leaves(underBody,1),bare=leaves(twoBody,0);
            if(!plot.writable(underY,small)||!plot.writable(twoY,bare))return true;
            plot.write(underY,small);
            // Native bamboo_grows retains its original two-under state snapshot.
            plot.write(twoY,bare);
        }
        int stage=(height<11||!(random.nextFloat()<.25F))&&height!=15?0:1;
        plot.write(above,STATES[age][leaf][stage]);
        return true;
    }

    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        boolean sky,RandomGenerator random)throws IOException{
        return tick(state,at,level,world,sky,random,false);
    }
    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        boolean sky,RandomGenerator random,boolean stockReads)throws IOException{
        if(!handles(state))return false;
        var reads=LiveStockColumnReads.begin(stockReads,state,at,level,world,random);
        int lx=at.x()&15,lz=at.z()&15;
        boolean handled=tickSource(state,at.y(),new Plot(){
            private SavedChunkFeed.LoadedChunk held;
            public int state(int y){
                // The initial candidate is checked through the current world,
                // as before. Once admitted, every remaining source read is
                // vertical in this same FULL body and happens before writes.
                if(reads!=null&&!reads.inHeight(y))return 0;
                var p=at.offset(0,y-at.y(),0);
                int value=held==null?world.state(p).orElse(-1):held.world().block(lx,y,lz);
                return reads==null?value:reads.note(p,value);
            }
            public boolean bright(int y,boolean sapling){
                var p=at.offset(0,y-at.y(),0);
                int skyLight=sky?level.light(p,true):0;
                if(sapling&&skyLight>=9)return true; // native sapling threshold
                return Math.max(skyLight,level.light(p,false))>=9; // stalk raw light
            }
            public boolean ready()throws IOException{
                var current=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
                if(current.isEmpty())return false;
                held=current.orElseThrow();return true;
            }
            public boolean writable(int y,int s){return LiveBambooGrowth.writable(held,at.offset(0,y-at.y(),0),s);}
            public boolean knownUpperHeightMiss(int y){
                return reads!=null&&reads.knownUpperHeightMiss(at.offset(0,y-at.y(),0));
            }
            public void write(int y,int s)throws IOException{
                // Entire actual read prefix precedes the first physical
                // setter. Native lower-leaf publications remain before
                // the stage float; never detach/reorder that draw.
                if(reads!=null)reads.finish();
                world.replace(at.offset(0,y-at.y(),0),s,3);
            }
        },random);
        if(reads!=null)reads.finish(); // a read-bearing quiet/height-cap turn
        return handled;
    }
    private static boolean writable(SavedChunkFeed.LoadedChunk held,BlockPos p,int state){
        return LiveChunkEditor.canReplace(held,new calcite.world.BlockPos(p.x(),p.y(),p.z()),state);
    }
}
