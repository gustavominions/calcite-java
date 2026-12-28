package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import java.util.*;

/** Native hanging_in candidate index for the admitted same-section
 * ordinary painting population. A shared open interior point belongs
 * to a shared unit cell; the exact AABB still decides intersection.
 * Membership and deduplication do not imply source iteration or authority. */
final class StockHeadlessPaintingIndex {
    static final class Entry {
        final Aabb box;
        final List<BlockPos> cells;
        long seen;
        private Entry(Aabb box,List<BlockPos> cells){this.box=box;this.cells=cells;}
    }
    private final Map<BlockPos,LinkedHashSet<Entry>> cells=new HashMap<>();
    private final Set<Entry> held=Collections.newSetFromMap(new IdentityHashMap<>());
    private long generation;
    private int lastTests;
    Entry admit(StockHeadlessPainting.Body body){
        var b=body.popBox();var covered=new ArrayList<BlockPos>(16);
        // Strict native intersection excludes a shared boundary with
        // zero volume. Exclude a max face exactly on a cell boundary.
        int x0=floor(b.minX()),x1=floor(Math.nextDown(b.maxX()));
        int y0=floor(b.minY()),y1=floor(Math.nextDown(b.maxY()));
        int z0=floor(b.minZ()),z1=floor(Math.nextDown(b.maxZ()));
        for(int y=y0;y<=y1;y++)for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)
            covered.add(new BlockPos(x,y,z));
        if(covered.isEmpty()||covered.size()>16)throw new IllegalStateException("unproved stock painting box");
        var own=new Entry(b,List.copyOf(covered));held.add(own);
        for(var cell:own.cells)cells.computeIfAbsent(cell,k->new LinkedHashSet<>()).add(own);
        return own;
    }
    private static int floor(double n){return (int)Math.floor(n);}
    boolean overlaps(Entry own){
        if(!held.contains(own))throw new IllegalStateException("foreign painting query");
        if(generation==Long.MAX_VALUE){for(var entry:held)entry.seen=0;generation=0;}
        long token=++generation;lastTests=0;
        for(var cell:own.cells){
            var bucket=cells.get(cell);
            if(bucket==null||!bucket.contains(own))throw new IllegalStateException("unindexed painting cell");
            for(var other:bucket){
                // Source excludes this ID and tests each other candidate
                // once, even when both boxes cover several shared cells.
                if(other==own||other.seen==token)continue;
                other.seen=token;lastTests++;
                if(own.box.intersects(other.box))return true;
            }
        }
        return false;
    }
    int lastTests(){return lastTests;}
    void retire(Entry own){
        if(!held.remove(own))throw new IllegalStateException("foreign painting retirement");
        for(var cell:own.cells){
            var bucket=cells.get(cell);
            if(bucket==null||!bucket.remove(own))throw new IllegalStateException("unindexed painting retirement");
            if(bucket.isEmpty())cells.remove(cell);
        }
    }
    int size(){return held.size();}
    int occupiedCells(){return cells.size();}
}
