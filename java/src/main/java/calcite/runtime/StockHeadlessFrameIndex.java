package calcite.runtime;

import calcite.game.BlockPos;
import java.util.HashMap;
import java.util.Map;

/** Native hanging_in for the admitted ordinary non-map frame population.
 * Each exact frame box is wholly in its anchor cell. For equal facing,
 * two pop/body boxes intersect iff their anchors agree. Different
 * facings do not block a frame's native survival. No row or iteration
 * authority is derived from this count index. */
final class StockHeadlessFrameIndex {
    record Key(BlockPos anchor,int direction){}
    private final Map<Key,Integer> counts=new HashMap<>();
    private int size;
    Key admit(StockHeadlessFrame.Body frame){
        var key=new Key(frame.anchor(),frame.direction());
        counts.merge(key,1,Math::addExact);size=Math.addExact(size,1);return key;
    }
    boolean overlaps(Key key){
        Integer count=counts.get(key);
        if(count==null||count<=0)throw new IllegalStateException("missing admitted frame key");
        return count>1; // native except: this exact admitted frame itself
    }
    void retire(Key key){
        Integer before=counts.get(key);
        if(before==null||before<=0||size<=0)throw new IllegalStateException("foreign frame retirement");
        if(before==1)counts.remove(key);
        else counts.put(key,before-1);
        size--;
    }
    int size(){return size;}
    int distinct(){return counts.size();}
}
