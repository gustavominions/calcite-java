package calcite.wire;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Value;

public final class StockItemDefaultsTest {
    public static void main(String[] args){
        var items=ScalarItemStacks.builtin();
        var pool=new StockItemDefaults.Pool();
        int checks=0;
        for(int item=0;item<items.itemCount();item++){
            var prior=items.item(item).defaults();
            var table=new EnumMap<Component,Value>(Component.class);
            table.putAll(prior);
            var packed=pool.bind(table);
            if(!packed.equals(prior)||!prior.equals(packed)||packed.hashCode()!=prior.hashCode())
                throw new AssertionError("prototype changed for "+items.item(item).key());
            var stack=new Stack(item,1,List.of());
            for(var type:Component.values()){
                if(!Objects.equals(packed.get(type),items.effective(stack,type))
                        ||packed.containsKey(type)!=prior.containsKey(type))throw new AssertionError(type+" "+item);
                checks++;
            }
        }
        var before=new EnumMap<Component,Value>(Component.class);
        before.put(Component.ITEM_NAME,new ScalarItemStacks.NumberValue(1));
        before.put(Component.ITEM_MODEL,new ScalarItemStacks.NumberValue(2));
        before.put(Component.DAMAGE,new ScalarItemStacks.NumberValue(3));
        var one=pool.bind(new EnumMap<>(before));
        before.put(Component.ITEM_NAME,new ScalarItemStacks.NumberValue(9));
        var two=pool.bind(new EnumMap<>(before));
        if(one.get(Component.ITEM_NAME).equals(two.get(Component.ITEM_NAME))
                ||!one.get(Component.DAMAGE).equals(two.get(Component.DAMAGE)))throw new AssertionError("item identity leaked");
        try{two.entrySet().clear();throw new AssertionError("mutable defaults");}
        catch(UnsupportedOperationException expected){}
        System.out.println("stock defaults: "+checks+" component lookups and "+items.itemCount()+" map views exact");
    }
}
