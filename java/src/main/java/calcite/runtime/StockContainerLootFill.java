package calcite.runtime;

import calcite.wire.ScalarItemStacks.Stack;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/** Native world.container_loot.fill_slots. Ordered placements retain the source draw order. */
final class StockContainerLootFill {
    record Placement(int slot,Stack stack) {}
    record Result(List<Placement> placed,boolean overflow){
        Result{placed=List.copyOf(placed);}
    }
    private StockContainerLootFill(){}
    static Result fill(List<Stack> generated,boolean[] filled,RandomGenerator rng){
        var slots=new ArrayList<Integer>(filled.length);
        for(int i=0;i<filled.length;i++)if(!filled[i])slots.add(i);
        shuffle(slots,rng);
        var done=new ArrayList<Stack>();
        var split=new ArrayList<Stack>();
        for(var stack:generated){
            if(stack==null||stack.count()<=0)continue;
            (stack.count()>1?split:done).add(stack);
        }
        while(slots.size()>done.size()+split.size()&&!split.isEmpty()){
            var stack=split.remove(split.size()==1?0:rng.nextInt(split.size()));
            int take=stack.count()/2<=1?1:1+rng.nextInt(stack.count()/2);
            aside(new Stack(stack.item(),stack.count()-take,stack.patch()),split,done,rng);
            aside(new Stack(stack.item(),take,stack.patch()),split,done,rng);
        }
        done.addAll(split);
        shuffle(done,rng);
        var placed=new ArrayList<Placement>(Math.min(slots.size(),done.size()));
        for(var stack:done){
            if(slots.isEmpty())return new Result(placed,true);
            placed.add(new Placement(slots.removeLast(),stack));
        }
        return new Result(placed,false);
    }
    private static void aside(Stack stack,List<Stack> split,List<Stack> done,RandomGenerator rng){
        (stack.count()>1&&rng.nextBoolean()?split:done).add(stack);
    }
    private static <T> void shuffle(List<T> items,RandomGenerator rng){
        for(int i=items.size();i>1;i--){
            int j=rng.nextInt(i);T a=items.get(i-1);items.set(i-1,items.get(j));items.set(j,a);
        }
    }
}
