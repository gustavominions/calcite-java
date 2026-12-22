package calcite.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class FeatureScheduleMaskTest {
    public static void main(String[] args) {
        var groups=new LinkedHashMap<String,List<List<String>>>();
        for(int b=0;b<6;b++) {
            var steps=new ArrayList<List<String>>();
            for(int s=0;s<3;s++) {
                var keys=new ArrayList<String>();
                if(s<b%3+1)for(int i=0;i<(s==0?550:70);i++)
                    if((i+b+s)%6!=0&&((i>>>4)+b)%5!=0)keys.add("feature_"+i);
                steps.add(keys);
            }
            groups.put("biome_"+b,steps);
        }
        groups.put("empty",List.of());
        var schedule=new FeatureSchedule(groups);
        if(schedule.order().getFirst().size()!=550)throw new AssertionError("large step is not covered");
        int unions=0,checks=0;
        for(int mask=0;mask<64;mask++) {
            var local=new HashSet<String>(Set.of("empty","missing"));
            for(int i=0;i<6;i++)if((mask&(1<<i))!=0)local.add("biome_"+i);
            var ordered=new ArrayList<FeatureSchedule.Entry>();
            for(int s=0;s<schedule.order().size();s++) {
                var all=new HashSet<String>();
                for(var biome:local) {
                    var list=groups.getOrDefault(biome,List.of());
                    if(s<list.size())all.addAll(list.get(s));
                }
                var step=schedule.order().get(s);
                for(int i=0;i<step.size();i++)if(all.contains(step.get(i)))ordered.add(new FeatureSchedule.Entry(s,i,step.get(i)));
            }
            if(!ordered.equals(schedule.forBiomes(local)))throw new AssertionError("wrong index in biome union "+mask);
            unions++;
        }
        for(var b:groups.keySet()) {
            var names=new HashSet<String>();for(var row:groups.get(b))names.addAll(row);
            for(int i=0;i<=550;i++) {
                String key="feature_"+i;
                if(schedule.enabled(b,key)!=names.contains(key))throw new AssertionError("wrong membership "+b+" "+key);
                checks++;
            }
        }
        if(schedule.enabled("absent","feature_42"))throw new AssertionError("unknown biome present");
        System.out.printf("%d biome unions, %d holder membership checks%n",unions,checks+1);
    }
}
