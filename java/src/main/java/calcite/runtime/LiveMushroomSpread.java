package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.*;
import java.io.IOException;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Stock MushroomBlock random growth: five candidates on a random walk, one write. */
final class LiveMushroomSpread {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int BROWN=R.blockStates().decode(new StringTag("minecraft:brown_mushroom")),
            RED=R.blockStates().decode(new StringTag("minecraft:red_mushroom"));
    private static final Set<Integer> LIGHT_OVERRIDES=Set.of(
            R.blockTypeId("minecraft:mycelium"),R.blockTypeId("minecraft:podzol"),
            R.blockTypeId("minecraft:crimson_nylium"),R.blockTypeId("minecraft:warped_nylium"));
    private LiveMushroomSpread(){}
    static boolean mushroom(int s){return s==BROWN||s==RED;}

    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld facts,boolean sky,RandomGenerator random)throws IOException {
        if(!mushroom(state))return false;
        if(random.nextInt(25)!=0)return true;
        var held=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
        if(held.isEmpty())return true;
        var body=held.orElseThrow().world();
        var reads=new Reads(at,body,level);
        int found=0;
        // Only the exact selected mushroom species counts toward the native cap.
        for(int dx=-4;dx<=4;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-4;dz<=4;dz++){
            int s=reads.state(at.x()+dx,at.y()+dy,at.z()+dz);
            if(s<0||s==state&&++found>4)return true;
        }
        for(int i=0;i<5;i++){
            var candidate=at.offset(random.nextInt(3)-1,random.nextInt(2)-random.nextInt(2),random.nextInt(3)-1);
            int valid=canGrow(candidate,level,reads,facts,sky);
            if(valid<0)return true;
            if(valid==0)continue;
            if(i==4)world.replace(candidate,state,2);
            else at=candidate;
        }
        return true;
    }
    /** Only the columns actually consulted during one read-only walk. At most
     * four bodies can be reached by its five unit steps. No cross-tick cache. */
    private static final class Reads {
        private final TicketedStockLevel level;
        private final int minY,maxY,minX,minZ,width,depth;
        private final WorldChunk[] columns;
        private int loaded;
        Reads(BlockPos at,WorldChunk center,TicketedStockLevel level){
            this.level=level;minY=center.minY();maxY=center.maxYExclusive();
            minX=(at.x()-5)>>4;minZ=(at.z()-5)>>4;
            width=((at.x()+5)>>4)-minX+1;depth=((at.z()+5)>>4)-minZ+1;
            columns=new WorldChunk[width*depth];
            int index=index(at.x()>>4,at.z()>>4);columns[index]=center;loaded=1<<index;
        }
        private int index(int cx,int cz){return (cz-minZ)*width+cx-minX;}
        int state(int x,int y,int z)throws IOException {
            if(y<minY||y>=maxY)return 0;
            int cx=x>>4,cz=z>>4;
            if(cx<minX||cx>=minX+width||cz<minZ||cz>=minZ+depth)return -1;
            int index=index(cx,cz),bit=1<<index;
            if((loaded&bit)==0){
                var held=level.editable(new ChunkPos(cx,cz));
                if(held.isPresent()){
                    var body=held.get().world();
                    if(body.minY()==minY&&body.maxYExclusive()==maxY)columns[index]=body;
                }
                loaded|=bit;
            }
            var body=columns[index];
            return body==null?-1:body.block(x&15,y,z&15);
        }
    }
    private static int canGrow(BlockPos p,TicketedStockLevel level,Reads reads,
                               LiveFluidWorld facts,boolean sky)throws IOException{
        if(p.y()<reads.minY||p.y()>=reads.maxY)return 0;
        int s=reads.state(p.x(),p.y(),p.z());
        if(s<0)return -1;
        if(!ChunkProperties.vanilla26_4_1().air(s))return 0;
        var below=p.offset(0,-1,0);
        int support=reads.state(below.x(),below.y(),below.z());
        if(support<0)return -1;
        if(LIGHT_OVERRIDES.contains(R.blockType(support)))return 1;
        if(Math.max(level.light(p,false),sky?level.light(p,true):0)>=13)return 0;
        return facts.mushroomSupport(below,support);
    }
}
