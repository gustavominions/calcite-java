package calcite.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public final class FeatureScheduleRankTest {
    public static void main(String[] args) {
        var all=new ArrayList<String>();
        var even=new ArrayList<String>();
        var third=new ArrayList<String>();
        for(int i=0;i<193;i++) {
            var key=i==64?"@inline/0/64":"x"+i;
            all.add(key);
            if(i%2==0)even.add(key);
            if(i%3==0)third.add(key);
        }
        var graph=new LinkedHashMap<String,List<List<String>>>();
        // The same holder may occupy distinct step ranks. Leave a completely empty step.
        graph.put("all",List.of(List.copyOf(all),List.of(),List.copyOf(all)));
        graph.put("even",List.of(List.copyOf(even),List.of(),List.copyOf(even)));
        graph.put("third",List.of(List.copyOf(third),List.of(),List.copyOf(third)));
        graph.put("none",List.of());
        var schedule=new FeatureSchedule(graph);
        var first=schedule.forBiomes(Set.of("even"));
        for(var present:List.of(Set.of("all"),Set.of("even","third"),Set.of("third","none"),
                Set.of("unknown","none"),Set.of("all","unknown"),Set.<String>of())) {
            var expected=new ArrayList<FeatureSchedule.Entry>();
            for(int s=0;s<schedule.order().size();s++) {
                var active=new HashSet<String>();
                for(String biome:present) {
                    var steps=graph.getOrDefault(biome,List.of());
                    if(s<steps.size())active.addAll(steps.get(s));
                }
                var step=schedule.order().get(s);
                for(int i=0;i<step.size();i++)if(active.contains(step.get(i)))
                    expected.add(new FeatureSchedule.Entry(s,i,step.get(i)));
            }
            var actual=schedule.forBiomes(present);
            if(!expected.equals(actual))throw new AssertionError("rank identity "+present);
        }
        if(first.size()!=even.size()*2||!first.equals(schedule.forBiomes(Set.of("even"))))
            throw new AssertionError("a later union mutated a prior result");
        try { first.clear();throw new AssertionError("mutable result");}
        catch(UnsupportedOperationException expected) {}
        var cyclic=new LinkedHashMap<String,List<List<String>>>();
        cyclic.put("ab",List.of(List.of("a","b")));
        cyclic.put("ba",List.of(List.of("b","a")));
        try {new FeatureSchedule(cyclic);throw new AssertionError("cycle accepted");}
        catch(IllegalStateException expected) {}
        if(!new FeatureSchedule(java.util.Map.of()).forBiomes(Set.of("unknown")).isEmpty())
            throw new AssertionError("empty schedule");
        System.out.println("FeatureScheduleRankTest: exact step/index, unions spanning multiple words, unknowns and immutable selections");
    }
}
