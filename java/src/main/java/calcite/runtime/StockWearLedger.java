package calcite.runtime;

import calcite.wire.ScalarItemStacks.Stack;
import java.util.*;

/** Native record_wear / flush_wear. Called only after the actual stock
 * mutation, independently from predictions, menu swaps and command edits. */
final class StockWearLedger {
    private record Pending(Stack item,Stack after,int max,int left,int delta){}
    private final LinkedHashMap<Integer,Pending> pending=new LinkedHashMap<>();

    void record(int slot,Stack before,Stack after,int max,int damage,int delta){
        if(max<=0)return;
        int beforeLeft=Math.clamp(max-(damage+delta),0,max);
        int left=Math.clamp(max-damage,0,max);
        int step=after==null&&left==beforeLeft?delta:left-beforeLeft;
        if(step==0)return;
        var old=pending.get(slot);
        if(old!=null){
            if(old.after()!=null&&same(old.after(),before))
                pending.put(slot,new Pending(old.item(),after,max,left,old.delta()+step));
            else if(step<0||old.delta()>=0)
                pending.put(slot,new Pending(before,after,max,left,step));
            return;
        }
        pending.put(slot,new Pending(before,after,max,left,step));
    }
    List<PreparedCohortService.StockWear> take(boolean listening){
        if(pending.isEmpty())return List.of();
        try{
            if(!listening)return List.of();
            var changes=new ArrayList<PreparedCohortService.StockWear>();
            for(var e:pending.entrySet()){
                var wear=e.getValue();if(wear.delta()<0)
                    changes.add(new PreparedCohortService.StockWear(e.getKey(),wear.item(),wear.max(),wear.left()));
            }
            return List.copyOf(changes);
        }finally{pending.clear();}
    }
    private static boolean same(Stack a,Stack b){
        return Objects.equals(a,b)||b!=null&&a.item()==b.item()&&a.count()==b.count()
                &&a.patch().size()==b.patch().size()&&a.patch().containsAll(b.patch());
    }
}
