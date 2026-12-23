package calcite.world;

import java.util.*;
import java.util.function.LongToIntFunction;

/** Deterministic level promotion/removal/reposition trace; all observer order in digest. */
public final class ChunkLevelGridTraceTest {
    private static final class Store implements ChunkLevelTracker.LevelStore,LongToIntFunction {
        final int top;
        final HashMap<Long,Integer> live=new HashMap<>(), sources=new HashMap<>();
        long digest=0,reads,writes,sourceReads;
        Store(int top){this.top=top;}
        public int level(long pos){reads++;int v=live.getOrDefault(pos,top);digest=digest*31+pos;digest=digest*31+v;return v;}
        public void setLevel(long pos,int level){writes++;digest=digest*37+pos;digest=digest*37+level;
            if(level==top)live.remove(pos);else live.put(pos,level);}
        public int applyAsInt(long pos){sourceReads++;int v=sources.getOrDefault(pos,top);digest=digest*41+pos;digest=digest*41+v;return v;}
    }
    static long run(String mode){
        int count=mode.equals("wide")?65:15;
        var t=new ChunkLevelTracker(count);var s=new Store(count-1);var r=new Random(123456);
        var chosen=new ArrayList<Long>();
        for(int turn=0;turn<80;turn++){
            int bx=mode.equals("far")?12000:mode.equals("mixed")&&turn%4==0?28:0;
            long pos=ChunkLevelTracker.pack(bx+r.nextInt(9)-4,r.nextInt(9)-4);
            if((turn%5)==0&&!chosen.isEmpty()){
                long old=chosen.removeFirst();s.sources.remove(old);t.update(old,s.top,false,s);
            }
            int next=s.top-2-r.nextInt(6);s.sources.put(pos,next);chosen.add(pos);
            t.update(pos,next,true,s);
            int budget=r.nextInt(16)+1;
            s.digest=s.digest*31+t.runUpdates(budget,s,s);s.digest=s.digest*31+t.queueSize();
            if(turn%4==0){s.digest=s.digest*31+t.runUpdates(99999,s,s);s.digest=s.digest*31+t.queueSize();}
        }
        for(long p:chosen){s.sources.remove(p);t.update(p,s.top,false,s);}
        int rem=t.runUpdates(999999,s,s);
        if(t.hasWork())throw new AssertionError("queue did not drain");
        s.digest=s.digest*31+rem;s.digest=s.digest*31+s.live.size();
        s.digest=s.digest*31+s.reads;s.digest=s.digest*31+s.writes;s.digest=s.digest*31+s.sourceReads;
        return s.digest;
    }
    public static void main(String[] args) {
        for(String mode:List.of("near","mixed","far","wide")){
            long expected=switch(mode){
                case "near"->0x9fa8e994b02a9e41L;
                case "mixed"->0xcd358f0ef08078a5L;
                case "far"->0xbbadcb455e8abfc1L;
                default->0xce071b6b275c53a5L;
            };
            if(run(mode)!=expected)throw new AssertionError("level trace "+mode);
        }
    }
}
