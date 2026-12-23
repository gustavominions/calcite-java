package calcite.wire;

import calcite.wire.PlayContainerPackets.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;

/** Ordinary stock predictions retain immutable snapshots and their insertion order. */
public final class StockHashedStackSnapshotTest {
    public static void main(String[] args)throws Exception {
        var items=ScalarItemStacks.builtin();
        var base=items.itemCount();
        var bounds=new Bounds(base,items.componentCount());
        int sword=StockItemData.id("minecraft:diamond_sword");
        var plain=StockItemData.hashVisiblePlay(new Stack(sword,1,List.of()));
        var inputAdded=new LinkedHashMap<Integer,Integer>();
        var inputRemoved=new LinkedHashSet<Integer>();
        var snapshot=new HashedStack(sword,1,inputAdded,inputRemoved);
        var damaged=StockItemData.hashVisiblePlay(new Stack(sword,1,List.of(
                new Change(Component.DAMAGE,new NumberValue(5)),
                new Change(Component.REPAIR_COST,new NumberValue(2)))));
        inputAdded.putAll(damaged.added());
        inputRemoved.add(items.componentId(Component.MAX_DAMAGE));
        inputRemoved.add(items.componentId(Component.MAX_STACK_SIZE));
        assert snapshot.equals(plain) && snapshot.added().isEmpty() && snapshot.removed().isEmpty();
        var patchedSnapshot=new HashedStack(sword,1,inputAdded,inputRemoved);
        var expectedAdded=List.copyOf(inputAdded.keySet());
        var expectedRemoved=List.copyOf(inputRemoved);
        assert expectedAdded.size()==2 && expectedRemoved.size()==2;
        inputAdded.clear();
        inputRemoved.clear();
        assert List.copyOf(patchedSnapshot.added().keySet()).equals(expectedAdded);
        assert List.copyOf(patchedSnapshot.removed()).equals(expectedRemoved);
        assert snapshot.added().get(null)==null && !snapshot.removed().contains(null);
        try { snapshot.added().clear(); throw new AssertionError("empty additions mutable"); }
        catch(UnsupportedOperationException expected){}
        try { snapshot.removed().clear(); throw new AssertionError("empty removals mutable"); }
        catch(UnsupportedOperationException expected){}
        // The same trusted ordinary damaged stack, and plain stack, round-trip
        // through the existing full prediction format with insertion order.
        var predictions=new LinkedHashMap<Short,HashedStack>();
        predictions.put((short)12,damaged); predictions.put((short)13,plain);
        var header=new Header(0,0,(short)12,(byte)0,Input.PICKUP.ordinal());
        byte[] body=PlayContainerPackets.writeClick(header,new Predictions(predictions,HashedStack.EMPTY),bounds);
        var decoded=PlayContainerPackets.readPredictions(PlayContainerPackets.readHeader(body).payload(),bounds);
        assert decoded.slots().equals(predictions);
        assert List.copyOf(decoded.slots().keySet()).equals(List.copyOf(predictions.keySet()));
        assert List.copyOf(decoded.slots().get((short)12).added().keySet()).equals(expectedAdded);
        assert Arrays.equals(body,PlayContainerPackets.writeClick(header,decoded,bounds));
        System.out.println("stock hashed snapshots: empty and populated ownership, order, normal prediction bytes");
    }
}
