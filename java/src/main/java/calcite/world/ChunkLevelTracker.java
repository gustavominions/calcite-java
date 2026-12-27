package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.function.LongToIntFunction;

/**
 * Ordered fixed-point propagation for chunk loading, simulation and player distance graphs.
 * Port of upstream world/levels.calx. Each bucket is FIFO and each node examines neighbors
 * x first, then z; both orders are visible to callers observing changes to holders.
 * Each instance has one owner thread, as each upstream tracker does.
 */
public final class ChunkLevelTracker {
    public static final long SOURCE_CHUNK = 8053347149716602L;
    private static final int SETTLED = 255;

    public interface LevelStore {
        int level(long chunk);
        void setLevel(long chunk, int level);
    }

    private final int count;
    private final ArrayList<LinkedHashSet<Long>> queues;
    private final HashMap<Long, Integer> computed = new HashMap<>();
    private int first;
    private boolean spilled;
    private Grid grid;
    private int gridX0, gridZ0;

    /** Native bounded intrusive FIFO; allocated only when a local chunk is queued. */
    private static final class Grid {
        static final int RADIUS=33, WIDTH=2*RADIUS+1;
        static final char NIL=WIDTH*WIDTH;
        final byte[] values=new byte[NIL], priorities=new byte[NIL];
        final char[] prev=new char[NIL], next=new char[NIL], head, tail;
        long mask;
        int size;
        Grid(int levels) {
            head=new char[levels];tail=new char[levels];
            Arrays.fill(values,(byte)SETTLED);Arrays.fill(priorities,(byte)SETTLED);
            Arrays.fill(prev,NIL);Arrays.fill(next,NIL);Arrays.fill(head,NIL);Arrays.fill(tail,NIL);
        }
        void push(int slot,int level) {
            char last=tail[level];priorities[slot]=(byte)level;prev[slot]=last;next[slot]=NIL;
            if(last==NIL){head[level]=(char)slot;mask|=1L<<level;}else next[last]=(char)slot;
            tail[level]=(char)slot;
        }
        void unlink(int slot,int level) {
            char p=prev[slot],n=next[slot];
            if(p==NIL)head[level]=n;else next[p]=n;
            if(n==NIL)tail[level]=p;else prev[n]=p;
            priorities[slot]=(byte)SETTLED;prev[slot]=NIL;next[slot]=NIL;
            if(head[level]==NIL)mask&=~(1L<<level);
        }
        int pop() {
            int level=Long.numberOfTrailingZeros(mask),slot=head[level];
            unlink(slot,level);return slot;
        }
    }
    private int gridSlot(long chunk) {
        // Native wrapping_sub: even a window near the limits of i32 has unique slots.
        int x=(int)chunk-gridX0,z=(int)(chunk>>32)-gridZ0;
        return (x|z)>=0&&x<Grid.WIDTH&&z<Grid.WIDTH?z*Grid.WIDTH+x:-1;
    }
    private long gridNode(int slot){return pack(gridX0+slot%Grid.WIDTH,gridZ0+slot/Grid.WIDTH);}
    private void spillGrid(){
        if(spilled)return;
        spilled=true;
        if(grid==null||grid.size==0)return;
        while(grid.mask!=0){
            int level=Long.numberOfTrailingZeros(grid.mask),slot=grid.head[level];
            long node=gridNode(slot);
            int value=Byte.toUnsignedInt(grid.values[slot]);
            grid.unlink(slot,level);grid.values[slot]=(byte)SETTLED;grid.size--;
            add(node,level);computed.put(node,value);
        }
    }

    public ChunkLevelTracker(int levels) {
        if (levels < 2 || levels > 253) throw new IllegalArgumentException("level count must be 2 through 253");
        count = levels;
        first = levels;
        spilled = levels > 64;
        queues = new ArrayList<>(levels);
        for (int i = 0; i < levels; i++) queues.add(new LinkedHashSet<>());
    }

    public boolean hasWork() { return spilled ? first < count : grid != null && grid.mask != 0; }
    public int queueSize() { return spilled ? computed.size() : grid == null ? 0 : grid.size; }

    /** Set the source edge; no levels settle, and sources are not queried until runUpdates. */
    public void update(long chunk, int level, boolean onlyDecreased, LevelStore levels) {
        if (chunk == SOURCE_CHUNK) return;
        int at = levels.level(chunk), stored = stored(chunk);
        if (onlyDecreased && stored == SETTLED && clamp(level) >= clamp(at)) return;
        // Anchor only between waves, never while coordinates still identify queued nodes.
        if (!spilled && (grid == null || grid.size == 0)) {
            gridX0 = (int)chunk - Grid.RADIUS;
            gridZ0 = (int)(chunk >> 32) - Grid.RADIUS;
        }
        int found = onlyDecreased ? 0 : clamp(fromNeighbors(chunk, SOURCE_CHUNK, clamp(level), levels));
        checkEdge(chunk, level, at, stored, onlyDecreased, found);
    }

    /** Process at most budget queued nodes and return the unused part of that budget. */
    public int runUpdates(int budget, LevelStore levels, LongToIntFunction sources) {
        if(!spilled) {
            budget=runGrid(budget,levels,sources);
            if(!spilled)return budget;
        }
        budget=runFallback(budget,levels,sources);
        if(first>=count&&computed.isEmpty()&&count<=64)spilled=false;
        return budget;
    }

    private int runGrid(int budget,LevelStore levels,LongToIntFunction sources){
        while(grid!=null&&grid.mask!=0&&budget>0){
            budget--;
            int slot=grid.pop();long node=gridNode(slot);
            int oldLevel=clamp(levels.level(node)),newLevel=Byte.toUnsignedInt(grid.values[slot]);
            grid.values[slot]=(byte)SETTLED;grid.size--;
            if(newLevel<oldLevel){
                levels.setLevel(node,newLevel);
                checkNeighbors(node,newLevel,true,levels,sources);
            }else if(newLevel>oldLevel){
                int top=count-1;
                levels.setLevel(node,top);
                if(newLevel!=top){
                    grid.push(slot,priority(top,newLevel));grid.values[slot]=(byte)newLevel;grid.size++;
                }
                checkNeighbors(node,oldLevel,false,levels,sources);
            }
            if(spilled)break;
        }
        return budget;
    }

    private int runFallback(int budget,LevelStore levels,LongToIntFunction sources){
        while(first<count&&budget>0){
            budget--;
            long node=pop();
            int oldLevel=clamp(levels.level(node));
            Integer next=computed.remove(node);
            int newLevel=next==null?SETTLED:next;
            if(newLevel<oldLevel){
                levels.setLevel(node,newLevel);
                checkNeighbors(node,newLevel,true,levels,sources);
            }else if(newLevel>oldLevel){
                int top=count-1;
                levels.setLevel(node,top);
                if(newLevel!=top){add(node,priority(top,newLevel));computed.put(node,newLevel);}
                checkNeighbors(node,oldLevel,false,levels,sources);
            }
        }
        return budget;
    }

    private int clamp(int level) {
        return Math.max(0, Math.min(level, count - 1));
    }

    private int stored(long chunk) {
        if(spilled)return computed.getOrDefault(chunk,SETTLED);
        if(grid==null||grid.size==0)return SETTLED;
        int slot=gridSlot(chunk);
        return slot<0?SETTLED:Byte.toUnsignedInt(grid.values[slot]);
    }

    private int priority(int level, int intended) {
        return Math.min(Math.min(level, intended), count - 1);
    }

    private void add(long node, int level) {
        queues.get(level).add(node);
        if (first > level) first = level;
    }

    private long pop() {
        var queue = queues.get(first);
        long node = queue.removeFirst();
        if (queue.isEmpty()) findFirst(count);
        return node;
    }

    private void remove(long node, int level, int upper) {
        var queue = queues.get(level);
        queue.remove(node);
        if (first == level && queue.isEmpty()) findFirst(upper);
    }

    private void findFirst(int upper) {
        int old = first;
        first = upper;
        for (int i = old + 1; i < upper; i++) {
            if (!queues.get(i).isEmpty()) {
                first = i;
                return;
            }
        }
    }

    private void checkEdge(long node, int fromLevel, int toLevel, int stored, boolean onlyDecreased, int found) {
        int at = clamp(toLevel);
        boolean settled = stored == SETTLED;
        int old = settled ? at : stored;
        int next = onlyDecreased ? Math.min(old, clamp(fromLevel)) : found;
        int oldPriority = priority(at, old);
        if(!spilled&&checkGrid(node,at,settled,next,oldPriority))return;
        if (at != next) {
            int nextPriority = priority(at, next);
            if (oldPriority != nextPriority && !settled) remove(node, oldPriority, nextPriority);
            add(node, nextPriority);
            computed.put(node, next);
        } else if (!settled) {
            remove(node, oldPriority, count);
            computed.remove(node);
        }
    }

    private boolean checkGrid(long node,int at,boolean settled,int next,int oldPriority){
        int slot=gridSlot(node);
        if(at!=next){
            if(slot>=0){
                if(grid==null)grid=new Grid(count);
                int nextPriority=priority(at,next);
                if(settled){
                    grid.push(slot,nextPriority);grid.size++;grid.values[slot]=(byte)next;return true;
                }
                if(Byte.toUnsignedInt(grid.priorities[slot])==oldPriority){
                    if(oldPriority!=nextPriority){grid.unlink(slot,oldPriority);grid.push(slot,nextPriority);}
                    grid.values[slot]=(byte)next;return true;
                }
            }
            spillGrid();
        }else if(!settled){
            if(slot>=0&&Byte.toUnsignedInt(grid.priorities[slot])==oldPriority){
                grid.unlink(slot,oldPriority);grid.values[slot]=(byte)SETTLED;grid.size--;return true;
            }
            spillGrid();
        }else return true;
        return false;
    }


    private void checkNeighbors(long from, int level, boolean onlyDecreased, LevelStore levels, LongToIntFunction sources) {
        if (onlyDecreased && level >= count - 2) return;
        int x = (int) from, z = (int)(from >> 32);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long to = pack(x + dx, z + dz);
                if (to != from) checkNeighbor(from, to, level, onlyDecreased, levels, sources);
            }
        }
    }

    private void checkNeighbor(long from, long to, int level, boolean onlyDecreased,
                               LevelStore levels, LongToIntFunction sources) {
        int stored = stored(to), fromLevel = clamp(level + 1);
        if (onlyDecreased) {
            if (to != SOURCE_CHUNK) checkEdge(to, fromLevel, levels.level(to), stored, true, 0);
            return;
        }
        boolean settled = stored == SETTLED;
        int old = settled ? clamp(levels.level(to)) : stored;
        if (fromLevel != old || to == SOURCE_CHUNK) return;
        int toLevel = settled ? old : levels.level(to);
        int top = count - 1;
        int found = fromNeighbors(to, from, top, levels);
        if (found > 0) found = Math.min(found, sources.applyAsInt(to));
        checkEdge(to, top, toLevel, stored, false, clamp(found));
    }

    private static int fromNeighbors(long node, long parent, int known, LevelStore levels) {
        int lowest = known;
        int x = (int)node, z = (int)(node >> 32);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long candidate = pack(x + dx, z + dz);
                if (candidate != node && candidate != SOURCE_CHUNK && candidate != parent) {
                    lowest = Math.min(lowest, levels.level(candidate) + 1);
                    if (lowest <= 0) return lowest;
                }
            }
        }
        return lowest;
    }

    static long pack(int x, int z) {
        return Integer.toUnsignedLong(x) | ((long) z << 32);
    }
}
