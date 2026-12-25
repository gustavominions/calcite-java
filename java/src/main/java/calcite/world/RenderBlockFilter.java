package calcite.world;

// Port of Calcite render/filter.calx, CAL-2498 (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Immutable stock-name and pinned stock-tag selection for every render palette. */
public final class RenderBlockFilter {
    private record Named(List<String> blocks,List<String> tags){}
    private final Set<String> only,without;
    private RenderBlockFilter(Set<String> only,Set<String> without){this.only=only==null?null:Set.copyOf(only);this.without=Set.copyOf(without);}
    /** Null denotes the unchanged, unfiltered renderer. Local export is needed only for tags. */
    public static RenderBlockFilter parse(String only,String without,Path featureFacts)throws IOException{
        if(only==null&&without==null)return null;
        var a=only==null?null:named(only);var b=without==null?null:named(without);
        boolean tags=(a!=null&&!a.tags.isEmpty())||(b!=null&&!b.tags.isEmpty());
        FeatureFacts facts=null;
        if(tags){
            if(featureFacts==null)throw new IllegalArgumentException("block tags require --assets DIR with verified features.gz");
            facts=FeatureFacts.open(featureFacts);
        }
        return new RenderBlockFilter(a==null?null:names(a,facts),b==null?Set.of():names(b,facts));
    }
    private static Named named(String raw){
        var blocks=new ArrayList<String>();var tags=new ArrayList<String>();
        for(String piece:raw.split(",",-1)){
            String word=piece.trim();boolean tag=word.startsWith("#");
            String name=tag?word.substring(1):word;
            if(name.isEmpty())throw new IllegalArgumentException("empty block or tag name");
            String id=ClimateRouter.qualified(name);
            (tag?tags:blocks).add(id);
        }
        return new Named(List.copyOf(blocks),List.copyOf(tags));
    }
    private static Set<String> names(Named n,FeatureFacts facts){
        var out=new LinkedHashSet<String>();
        var registry=VanillaWorldRegistries.v26_4_1();
        for(String id:n.blocks){
            if(id.startsWith("minecraft:")&&registry.blockTypeId(id)<0)throw new IllegalArgumentException("there's no block "+id);
            out.add(id);
        }
        for(String id:n.tags){
            if(!facts.hasTag("block",id))throw new IllegalArgumentException("there's no block tag #"+id);
            out.addAll(facts.resolve("block","#"+id));
        }
        return out;
    }
    public boolean shows(String name){return !without.contains(name)&&(only==null||only.contains(name));}
    public boolean picks(String name){return only!=null&&shows(name);}
    public boolean leavesOut(String name){return without.contains(name);}
}
