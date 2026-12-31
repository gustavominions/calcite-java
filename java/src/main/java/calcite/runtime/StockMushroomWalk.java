package calcite.runtime;

import calcite.wire.NbtCodec.StringTag;
import calcite.world.ChunkProperties;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.random.RandomGenerator;

/** Source-ordered ordinary MushroomBlock.randomTick within a held stock plot. */
final class StockMushroomWalk {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int BROWN=R.blockStates().decode(new StringTag("minecraft:brown_mushroom")),
            RED=R.blockStates().decode(new StringTag("minecraft:red_mushroom"));
    private static final int MYCELIUM=R.blockTypeId("minecraft:mycelium"),PODZOL=R.blockTypeId("minecraft:podzol"),
            CRIMSON=R.blockTypeId("minecraft:crimson_nylium"),WARPED=R.blockTypeId("minecraft:warped_nylium");
    private StockMushroomWalk(){}
    static boolean handles(int state){return state==BROWN||state==RED;}
    static boolean lightOverride(int state){
        int type=R.blockType(state);
        return type==MYCELIUM||type==PODZOL||type==CRIMSON||type==WARPED;
    }
    interface Plot {
        /** Called after the initial chance draw. False means no held source. */
        boolean begin()throws IOException;
        boolean inHeight(int y);
        /** Unknown ownership is not air. */
        int spawnState(int x,int y,int z)throws IOException;
        int state(int x,int y,int z)throws IOException;
        int rawBrightness(int x,int y,int z);
        int centerSupport(int x,int y,int z,int state);
        void grow(int x,int y,int z,int state)throws IOException;
    }
    static boolean tick(int state,int x,int y,int z,Plot plot,RandomGenerator random)throws IOException{
        if(!handles(state))return false;
        if(random.nextInt(25)!=0||!plot.begin())return true;
        int found=0;
        // Unlike VineBlock's density gate, MushroomBlock reads the whole plot
        // before comparing the count. Never read an absent holder as air.
        for(int ax=x-4;ax<=x+4;ax++)for(int ay=y-1;ay<=y+1;ay++)for(int az=z-4;az<=z+4;az++){
            int here=plot.spawnState(ax,ay,az);
            if(here<0)return true;
            if(here==state)found++;
        }
        if(found>4)return true;
        for(int step=0;step<5;step++){
            int tx=x+random.nextInt(3)-1;
            int ty=y+random.nextInt(2);
            ty-=random.nextInt(2);
            int tz=z+random.nextInt(3)-1;
            int valid=canGrow(plot,tx,ty,tz);
            if(valid<0)return true;
            if(valid==0)continue;
            if(step==4)plot.grow(tx,ty,tz,state);
            else{x=tx;y=ty;z=tz;}
        }
        return true;
    }
    private static int canGrow(Plot plot,int x,int y,int z)throws IOException{
        if(!plot.inHeight(y))return 0; // existing physical bounds fence
        int state=plot.spawnState(x,y,z);
        if(state<0)return -1;
        if(!ChunkProperties.vanilla26_4_1().air(state))return 0;
        int support=plot.state(x,y-1,z);
        if(support<0)return -1;
        if(lightOverride(support))return 1;
        if(plot.rawBrightness(x,y,z)>=13)return 0;
        // sturdy_there does its own current-state read after brightness.
        support=plot.state(x,y-1,z);
        return support<0?-1:plot.centerSupport(x,y-1,z,support);
    }
}
