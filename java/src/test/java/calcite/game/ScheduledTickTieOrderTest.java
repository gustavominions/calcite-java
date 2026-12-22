package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import java.util.*;

/** CAL-2577 tie-order traces and sparse deletion against the full iterator. */
public final class ScheduledTickTieOrderTest {
    private static void equal(Object got,Object expected){
        if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }

    private static List<Integer> take(ScheduledBlockTicks ticks,long time,Set<ChunkPos> ready){
        return ticks.collect(time,65_536,ready).stream().map(v->v.tick().position().x()).toList();
    }

    private static void ties(){
        var ticks=new ScheduledBlockTicks();
        var ready=new HashSet<ChunkPos>();
        int[][] cases={{0,-3,0},{5,-1},{9,-2,1},{6,0},{1,2}};
        for(int[] row:cases){
            int x=row[0];
            var key=new ChunkPos(x,0);
            ready.add(key);
            var saved=new ArrayList<Saved>();
            for(int i=1;i<row.length;i++)
                saved.add(new Saved(1,new BlockPos(x*16+i-1,64,0),1,row[i]));
            ticks.register(key,saved);
            ticks.unpack(key,0);
        }
        equal(take(ticks,1,ready),List.of(0,144,80,1,96,145,16));

        ticks=new ScheduledBlockTicks();
        ready.clear();
        for(int x=0;x<32;x++){
            var key=new ChunkPos(x,0);
            var pos=new BlockPos(x*16,64,0);
            ready.add(key);
            if(x<28){
                ticks.register(key);
                ticks.schedule(new Tick(1,pos,1,0,x));
            }else{
                ticks.register(key,List.of(new Saved(1,pos,2,0)));
                ticks.unpack(key,0);
            }
        }
        equal(take(ticks,1,ready).size(),28);
        equal(take(ticks,2,ready),List.of(448,496,464,480));
    }

    private static void sparseRemovals(){
        var random=new Random(2577);
        for(int pass=0;pass<400;pass++){
            var plain=new ChunkTickTable();
            var sparse=new ChunkTickTable();
            for(int step=0;step<8;step++){
                int n=10+random.nextInt(90);
                for(int i=0;i<n;i++){
                    long k=random.nextInt(160)-80;
                    plain.put(k,k*31);sparse.put(k,k*31);
                }
                var chosen=new HashSet<Long>();
                for(long k:plain.keySet())if(random.nextInt(3)!=0)chosen.add(k);
                var want=new ArrayList<Long>();
                for(var it=plain.keySet().iterator();it.hasNext();){
                    long k=it.next();
                    if(chosen.contains(k)){want.add(k);it.remove();}
                }
                var got=new ArrayList<Long>();
                sparse.takeKeys(chosen,got::add);
                equal(got,want);
                equal(List.copyOf(sparse.entrySet()),List.copyOf(plain.entrySet()));
            }
        }
    }

    public static void main(String[] args){
        ties();
        sparseRemovals();
    }
}
