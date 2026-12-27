package calcite.runtime;

import java.util.*;

/** Production cohort configuration scheduler's tick-cut FIFO, not a timing sleep. */
public final class ConfigurationAboutTurnCutTest {
    public static void main(String[] args){
        var turns=new PreparedCohortService.ConfigurationTurns();var seen=new ArrayList<Integer>();
        turns.add(()->{seen.add(1);turns.add(()->seen.add(4));});
        turns.add(()->seen.add(2));
        var first=turns.cut(64);turns.add(()->seen.add(3));
        if(first.size()!=2||!seen.isEmpty())throw new AssertionError("cut executes no work");
        first.forEach(Runnable::run);
        if(!seen.equals(List.of(1,2)))throw new AssertionError("arrivals in the cut are deferred");
        turns.cut(64).forEach(Runnable::run);
        if(!seen.equals(List.of(1,2,3,4))||!turns.cut(64).isEmpty())throw new AssertionError("FIFO next tick");
        var many=new ArrayList<Integer>();
        for(int i=0;i<80;i++){int value=i;turns.add(()->many.add(value));}
        turns.cut(64).forEach(Runnable::run);
        if(many.size()!=64||many.getLast()!=63)throw new AssertionError("native existing owner budget");
        turns.cut(64).forEach(Runnable::run);
        if(many.size()!=80||many.getLast()!=79)throw new AssertionError("retained queued work");
        System.out.println("configuration owner FIFO: atomic tick-start cut, no mid-cut arrivals, 64-task existing budget, preserved deferred order");
    }
}
