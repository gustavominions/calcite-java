package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.*;
import java.io.IOException;
import java.util.random.RandomGenerator;

/** Stock MushroomBlock random growth: five candidates on a random walk, one write. */
final class LiveMushroomSpread {
    private LiveMushroomSpread(){}
    static boolean mushroom(int s){return StockMushroomWalk.handles(s);}

    static boolean tick(int state,BlockPos at,TicketedStockLevel level,LivePlayWorld world,
                        LiveFluidWorld facts,boolean sky,RandomGenerator random)throws IOException {
        if(!mushroom(state))return false;
        return StockMushroomWalk.tick(state,at.x(),at.y(),at.z(),new StockMushroomWalk.Plot(){
            private Reads reads;
            public boolean begin()throws IOException{
                var held=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
                if(held.isEmpty())return false;
                reads=new Reads(at,held.orElseThrow().world(),level);
                return true;
            }
            public boolean inHeight(int y){return y>=reads.minY&&y<reads.maxY;}
            public int spawnState(int x,int y,int z)throws IOException{return reads.state(x,y,z);}
            public int state(int x,int y,int z)throws IOException{return reads.state(x,y,z);}
            public int rawBrightness(int x,int y,int z){
                var p=new BlockPos(x,y,z);
                return Math.max(level.light(p,false),sky?level.light(p,true):0);
            }
            public int centerSupport(int x,int y,int z,int s){return facts.mushroomSupport(new BlockPos(x,y,z),s);}
            public void grow(int x,int y,int z,int s)throws IOException{world.replace(new BlockPos(x,y,z),s,2);}
        },random);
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
}
