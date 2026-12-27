package calcite.world;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Source #1739: verify the fast storage owner as well as observable native FIFO order.
 * A fixed grid + always-correct hash fallback passes the legacy output-only witness. */
public final class ChunkTrackerMovableWindowTest {
    private static final Field SPILLED = field("spilled");
    private static final Field GRID = field("grid");
    private static Field field(String name) {
        try {
            Field f = ChunkLevelTracker.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static final class Store implements ChunkLevelTracker.LevelStore {
        final ArrayList<Long> writes = new ArrayList<>();
        final HashMap<Long,Integer> live = new HashMap<>();
        final int top;
        Store(int top) { this.top=top; }
        public int level(long pos) { return live.getOrDefault(pos,top); }
        public void setLevel(long pos,int n) { writes.add(pos); if(n==top)live.remove(pos); else live.put(pos,n); }
    }
    private static void check(boolean b,String message) { if(!b)throw new AssertionError(message); }
    private static long pos(int x,int z) { return ChunkLevelTracker.pack(x,z); }

    public static void main(String[] args)throws Exception {
        var tracker=new ChunkLevelTracker(64);
        var levels=new Store(63);
        tracker.update(pos(999,999),63,true,levels);
        check(GRID.get(tracker)==null&&!SPILLED.getBoolean(tracker),"no-op cannot allocate storage");
        // Priority 62 touches no neighbours. Every marker is distinct and at equal priority.
        // Repeatedly drain the queue completely, then reuse its backing store around a new source.
        Object storage=null;
        for(int[] center:new int[][] {{12000,-88654},{-102560,70008},{Integer.MIN_VALUE+1,Integer.MAX_VALUE-1}}) {
            int x=center[0],z=center[1];
            var inside=List.of(pos(x,z),pos(x-33,z-33),pos(x+33,z+33),pos(x-33,z+33),pos(x+33,z-33));
            levels.writes.clear();
            for(long k:inside)tracker.update(k,62,true,levels);
            check(!SPILLED.getBoolean(tracker)&&tracker.queueSize()==5,"67x67 corners must stay dense");
            if(storage==null)storage=GRID.get(tracker);
            check(storage!=null&&storage==GRID.get(tracker),"drained wave reused backing store");
            check(tracker.runUpdates(2,levels,n->63)==0&&tracker.queueSize()==3,"budget and first two");
            long past=pos(x+34,z);
            tracker.update(past,62,true,levels);
            check(SPILLED.getBoolean(tracker)&&tracker.queueSize()==4,"do not recenter mid-wave");
            check(tracker.runUpdates(8,levels,n->63)==4&&!tracker.hasWork(),"spill fully drained");
            var expected=new ArrayList<>(inside);expected.add(past);
            check(levels.writes.equals(expected)&&!SPILLED.getBoolean(tracker),"ordered spill and dense reentry");
        }
        var wide=new ChunkLevelTracker(65);var w=new Store(64);
        wide.update(pos(5000,5000),63,true,w);wide.runUpdates(1,w,n->64);
        check(SPILLED.getBoolean(wide)&&GRID.get(wide)==null,"65 levels always use general queue");
        System.out.println("three relocated windows, wrapped corners, ordered partial spills and 65-level fallback passed");
    }
}
