package calcite.world;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Native #1739 levels.calx player_steps: every settled level, unused budget
 * and pending-queue count, including a mid-wave spill and i32 limit corners. */
public final class ChunkTrackerBudgetOrderTest {
    private record Write(long chunk,int level) {}
    private static final class Levels implements ChunkLevelTracker.LevelStore {
        final Map<Long,Integer> live=new HashMap<>();
        final List<Write> writes=new ArrayList<>();
        final int unset,keepBelow;
        Levels(int unset,int keepBelow){this.unset=unset;this.keepBelow=keepBelow;}
        @Override public int level(long chunk){return live.getOrDefault(chunk,unset);}
        @Override public void setLevel(long chunk,int level){
            writes.add(new Write(chunk,level));
            if(level>=unset||level>=keepBelow)live.remove(chunk);else live.put(chunk,level);
        }
    }

    public static void main(String[] args)throws Exception{
        var normal=steps(false);
        if(!normal.equals(steps(true)))throw new AssertionError("queue spill reordered native levels");
        var corner=ChunkLevelTracker.pack(Integer.MIN_VALUE+1,Integer.MAX_VALUE-1);
        var levels=new Levels(2,Integer.MAX_VALUE);
        var tracker=new ChunkLevelTracker(3);
        tracker.update(corner,0,true,levels);
        tracker.runUpdates(9,levels,n->n==corner?0:2);
        eq(levels.live.size(),9);eq(levels.level(ChunkLevelTracker.pack(Integer.MIN_VALUE,Integer.MAX_VALUE)),1);
        eq(tracker.queueSize(),0);
        var message=new StringBuilder();
        for(var w:normal)message.append(w.chunk()).append(',').append(w.level()).append('\n');
        message.append("corner,").append(levels.live.size()).append(',')
                .append(levels.level(ChunkLevelTracker.pack(Integer.MIN_VALUE,Integer.MAX_VALUE))).append(',')
                .append(tracker.queueSize()).append("\nok\n");
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(message.toString().getBytes(StandardCharsets.UTF_8)));
        eq(normal.size(),35878);
        eq(sha,"7b30bc573a673365ac0a94a1930775512e25f8f3a3f998d82abb823ee8c395bc");
        if(args.length==1&&args[0].equals("--trace"))System.out.print(message);
        else System.out.println(normal.size()+" writes and queue/budget markers sha256 "+sha);
    }

    private static List<Write> steps(boolean forceSpill){
        long remote=ChunkLevelTracker.pack(17000,31000);
        long[] path={ChunkLevelTracker.pack(0,0),ChunkLevelTracker.pack(1,-1),ChunkLevelTracker.pack(0,0),
                ChunkLevelTracker.pack(-1200,804),ChunkLevelTracker.pack(-1201,805)};
        var levels=new Levels(34,33);
        var sources=new HashMap<Long,Integer>();
        var tracker=new ChunkLevelTracker(34);
        for(int i=0;i<=path.length;i++){
            if(forceSpill)tracker.update(remote,0,true,levels);
            if(i>0){sources.remove(path[i-1]);tracker.update(path[i-1],Integer.MAX_VALUE,false,levels);}
            if(i<path.length){sources.put(path[i],0);tracker.update(path[i],0,true,levels);}
            if(forceSpill)tracker.update(remote,Integer.MAX_VALUE,false,levels);
            for(int budget:new int[]{0,1,31,3900,Integer.MAX_VALUE}){
                int left=tracker.runUpdates(budget,levels,k->sources.getOrDefault(k,Integer.MAX_VALUE));
                levels.writes.add(new Write(ChunkLevelTracker.SOURCE_CHUNK,left));
                levels.writes.add(new Write(ChunkLevelTracker.SOURCE_CHUNK,tracker.queueSize()));
                if(i==2&&budget==31){
                    tracker.update(remote,0,true,levels);
                    tracker.update(remote,Integer.MAX_VALUE,false,levels);
                }
            }
            eq(tracker.hasWork(),false);
            if(i<path.length){eq(levels.live.size(),4225);eq(levels.level(path[i]),0);}
            else eq(levels.live.size(),0);
        }
        return levels.writes;
    }
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
}
