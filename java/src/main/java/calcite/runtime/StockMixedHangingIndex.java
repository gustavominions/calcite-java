package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import java.util.*;

/** The native hanging_in nearby-section query of already-admitted
 * ordinary hangings, with a covered-cell broadphase and exact asymmetric
 * center-section and strict AABB checks. No candidate admission or
 * physical row order can be inferred from this index. */
final class StockMixedHangingIndex {
    static final class Entry {
        final Aabb box;
        final int sx,sy,sz,direction;
        final boolean painting;
        final List<BlockPos> cells;
        long visited;
        private Entry(Aabb box,Vec3 middle,int direction,boolean painting,List<BlockPos> cells){
            this.box=box;this.sx=section(middle.x());this.sy=section(middle.y());this.sz=section(middle.z());
            this.direction=direction;this.painting=painting;this.cells=cells;
        }
    }
    private final Map<BlockPos,Set<Entry>> buckets=new HashMap<>();
    private final Set<Entry> held=Collections.newSetFromMap(new IdentityHashMap<>());
    private long token;
    private int lastTests;
    private static int floor(double n){return (int)Math.floor(n);}
    private static int section(double n){return floor(n)>>4;}
    Entry admit(StockHeadlessFrame.Body body){return admit(body.popBox(),body.position(),body.direction(),false);}
    Entry admit(StockHeadlessPainting.Body body){return admit(body.popBox(),body.position(),body.direction(),true);}
    private Entry admit(Aabb box,Vec3 middle,int direction,boolean painting){
        var cells=new ArrayList<BlockPos>(16);
        for(int x=floor(box.minX());x<=floor(Math.nextDown(box.maxX()));x++)
            for(int y=floor(box.minY());y<=floor(Math.nextDown(box.maxY()));y++)
                for(int z=floor(box.minZ());z<=floor(Math.nextDown(box.maxZ()));z++)cells.add(new BlockPos(x,y,z));
        if(cells.isEmpty()||cells.size()>16)throw new IllegalStateException("unproved stock hanging box");
        var own=new Entry(box,middle,direction,painting,List.copyOf(cells));
        held.add(own);
        for(var cell:own.cells)buckets.computeIfAbsent(cell,k->new LinkedHashSet<>()).add(own);
        return own;
    }
    boolean overlaps(Entry own){
        if(!held.contains(own))throw new IllegalStateException("foreign hanging query");
        return overlapsFrom(own);
    }
    /** Native hanging_in can visit an exact known neighboring column
     * whose center-section membership is entirely independent of the
     * querying body's source. Only the resident owner may choose it. */
    boolean overlapsFrom(Entry own){
        boolean local=held.contains(own);
        if(token==Long.MAX_VALUE){for(var e:held)e.visited=0;token=0;}
        long now=++token;lastTests=0;
        var b=own.box;
        int x0=section(b.minX()-2.0),x1=section(b.maxX()+2.0),z0=section(b.minZ()-2.0),z1=section(b.maxZ()+2.0);
        int y0=section(b.minY()-4.0),y1=section(b.maxY());
        for(var cell:own.cells){
            var bucket=buckets.get(cell);
            if(local&&(bucket==null||!bucket.contains(own)))throw new IllegalStateException("unindexed hanging");
            if(bucket==null)continue;
            for(var other:bucket){
                if(other==own||other.visited==now)continue;
                other.visited=now;
                if(other.sx<x0||other.sx>x1||other.sy<y0||other.sy>y1||other.sz<z0||other.sz>z1)continue;
                // A frame rejects the same direction across both entity
                // kinds. A painting also rejects every other painting.
                if(!(own.painting&&other.painting)&&own.direction!=other.direction)continue;
                lastTests++;
                if(b.intersects(other.box))return true;
            }
        }
        return false;
    }
    void retire(Entry own){
        if(!held.remove(own))throw new IllegalStateException("foreign hanging retirement");
        for(var cell:own.cells){
            var bucket=buckets.get(cell);
            if(bucket==null||!bucket.remove(own))throw new IllegalStateException("unindexed hanging retirement");
            if(bucket.isEmpty())buckets.remove(cell);
        }
    }
    int size(){return held.size();}
    int lastTests(){return lastTests;}
}
