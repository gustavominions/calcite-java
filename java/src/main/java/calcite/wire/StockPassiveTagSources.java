package calcite.wire;

import calcite.pack.PackResourceStacks.Id;
import calcite.pack.ServerDataPacks;
import calcite.registry.RegistryTags;
import java.io.IOException;
import java.util.*;

/** The four stock parent relationships witnessed in the pinned vanilla pack.
 * Values and IDs still come from the authenticated registry packet. Restore
 * only this dependency graph; never infer relationships from matching values.
 */
final class StockPassiveTagSources {
    private StockPassiveTagSources(){}
    private static final String INSTRUMENT="minecraft:instrument", TIMELINE="minecraft:timeline";
    private record Parent(String name,List<String> children,boolean directTail){}
    private static final Map<String,List<Parent>> PARENTS=Map.of(
            INSTRUMENT,List.of(new Parent("goat_horns",List.of("regular_goat_horns","screaming_goat_horns"),false)),
            TIMELINE,List.of(new Parent("in_end",List.of("universal"),false),
                    new Parent("in_nether",List.of("universal"),false),
                    new Parent("in_overworld",List.of("universal"),true)));

    static Map<String,List<RegistryTags.Fragment>> capture(List<ConfigurationPackets.RegistryTags> groups,
                                                          Map<String,Map<String,Integer>> indexes)throws IOException{
        var result=new LinkedHashMap<String,List<RegistryTags.Fragment>>();
        for(var group:groups){
            var parents=PARENTS.get(group.registry());
            if(parents==null)continue;
            var index=indexes.get(group.registry());
            if(index==null)throw new ProtocolException("missing passive tag owner: "+group.registry());
            var names=new Id[index.size()];
            index.forEach((name,id)->names[id]=key(name));
            var stock=new LinkedHashMap<String,List<Integer>>();
            for(var tag:group.tags())stock.put(tag.name(),tag.ids());
            var fragments=new LinkedHashMap<String,RegistryTags.Fragment>();
            for(var row:stock.entrySet())fragments.put(row.getKey(),fragment(row.getKey(),
                    row.getValue().stream().map(i->new RegistryTags.Entry(names[i],false,true)).toList()));
            for(var parent:parents){
                String name="minecraft:"+parent.name();
                var expected=stock.get(name);
                var prefix=new LinkedHashSet<Integer>();
                var entries=new ArrayList<RegistryTags.Entry>();
                for(var child:parent.children()){
                    String childName="minecraft:"+child;
                    var values=stock.get(childName);
                    if(values==null)throw new ProtocolException("missing pinned passive child tag "+childName);
                    prefix.addAll(values);entries.add(new RegistryTags.Entry(key(childName),true,true));
                }
                if(expected==null||expected.size()<prefix.size()||!expected.subList(0,prefix.size()).equals(List.copyOf(prefix))
                        ||!parent.directTail()&&expected.size()!=prefix.size())
                    throw new ProtocolException("pinned passive parent tag differs: "+name);
                if(parent.directTail())for(int i=prefix.size();i<expected.size();i++)
                    entries.add(new RegistryTags.Entry(names[expected.get(i)],false,true));
                fragments.put(name,fragment(name,entries));
            }
            // Authenticate the reconstructed declaration graph against ALL groups'
            // original ordered members, not just the edges that were reconstructed.
            var graph=List.copyOf(fragments.values());
            var binding=RegistryTags.merge(graph).bind(List.of(names),true);
            var rebound=new HashMap<String,List<Integer>>();
            for(var row:binding.tags())rebound.put(text(row.name()),row.values());
            if(!binding.errors().isEmpty()||!binding.unbound().isEmpty()||!rebound.equals(stock))
                throw new ProtocolException("pinned passive tag graph differs: "+group.registry());
            result.put(group.registry(),graph);
        }
        if(!result.keySet().equals(PARENTS.keySet()))throw new ProtocolException("missing pinned passive tag groups");
        return Map.copyOf(result);
    }

    /** These are the retained stock holder edges from ordinary dimension
     * definitions and the pillager-outpost loot entry in the pinned pack.
     * Only validate a stock owner that was not itself replaced or filtered.
     */
    static void verifyStockHolders(String registry,RegistryTags.Binding binding,ServerDataPacks packs)throws IOException{
        var present=new HashSet<String>();
        for(var row:binding.tags())present.add(text(row.name()));
        if(registry.equals(INSTRUMENT)){
            if(stockResource(packs,"loot_table/chests/pillager_outpost.json")
                    &&!present.contains("minecraft:regular_goat_horns"))
                throw refusal(binding,"Missing tag: 'minecraft:regular_goat_horns' in 'minecraft:instrument'");
        }else if(registry.equals(TIMELINE)){
            var missing=new TreeSet<String>();
            if(!present.contains("minecraft:in_overworld")&&(stockResource(packs,"dimension_type/overworld.json")
                    ||stockResource(packs,"dimension_type/overworld_caves.json")))missing.add("minecraft:in_overworld");
            if(!present.contains("minecraft:in_end")&&stockResource(packs,"dimension_type/the_end.json"))missing.add("minecraft:in_end");
            if(!present.contains("minecraft:in_nether")&&stockResource(packs,"dimension_type/the_nether.json"))missing.add("minecraft:in_nether");
            if(!missing.isEmpty())throw refusal(binding,"java.lang.IllegalStateException: Unbound tags in registry ResourceKey[minecraft:root / minecraft:timeline]: "+missing);
        }
    }
    private static ProtocolException refusal(RegistryTags.Binding binding,String reason){
        return new ProtocolException(binding.errors().isEmpty()?reason:String.join("\n",binding.errors())+"\n"+reason);
    }
    private static boolean stockResource(ServerDataPacks packs,String path){
        return packs.includesStock("minecraft",path)&&packs.resource("minecraft",path).isEmpty();
    }

    private static RegistryTags.Fragment fragment(String id,List<RegistryTags.Entry> entries){
        return new RegistryTags.Fragment(key(id),new RegistryTags.Declaration(entries,false),"vanilla");
    }
    static Id key(String id){int colon=id.indexOf(':');return new Id(id.substring(0,colon),id.substring(colon+1));}
    static String text(Id id){return id.namespace()+":"+id.path();}
}
