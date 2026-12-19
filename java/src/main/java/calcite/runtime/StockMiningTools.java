package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.Mining;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.VanillaWorldRegistries;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stock tool rules resolved against the synchronized block tags. */
public final class StockMiningTools {
    private final Map<Integer,Mining.Tool> tools;
    private StockMiningTools(Map<Integer,Mining.Tool> tools) { this.tools=Map.copyOf(tools); }

    public static StockMiningTools load(PinnedVanillaRegistrySnapshot registry)throws IOException {
        if(!registry.verifiedExport())throw new ProtocolException("mining requires the verified stock registry");
        var blocks=VanillaWorldRegistries.v26_4_1();
        var names=new HashMap<String,Integer>();
        for(int i=0;i<blocks.blockTypeCount();i++)names.put(blocks.blockName(i),i);
        var tags=new HashMap<String,List<Integer>>();
        for(var group:ConfigurationPackets.readTags(registry.tagPacket()))if(group.registry().equals("minecraft:block"))
            for(var tag:group.tags())tags.put(tag.name(),tag.ids());
        var tools=new HashMap<Integer,Mining.Tool>();
        var stream=StockMiningTools.class.getResourceAsStream("/calcite/wire/stock-mining-tools-26.4.1.tsv");
        if(stream==null)throw new IOException("missing stock tool defaults");
        try(var in=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
            for(String line;(line=in.readLine())!=null;) {
                if(line.startsWith("#"))continue;
                String[] row=line.split("\t",2);
                if(row.length!=2||!(JsonReader.parseTree(row[1]) instanceof Map<?,?> tool))throw new IOException("invalid stock tool");
                var rules=new ArrayList<Mining.Rule>();
                Object rawRules=tool.get("rules");
                if(rawRules!=null&&!(rawRules instanceof List<?>))throw new IOException("invalid stock tool rules");
                for(Object raw:rawRules instanceof List<?> list?list:List.of()) {
                    if(!(raw instanceof Map<?,?> rule))throw new IOException("invalid stock tool rule");
                    var members=new BitSet();
                    resolve(rule.get("blocks"),names,tags,members);
                    Float speed=rule.get("speed") instanceof JsonReader.NumberToken n?Float.parseFloat(n.text()):null;
                    Boolean correct=rule.get("correct_for_drops") instanceof Boolean b?b:null;
                    rules.add(new Mining.Rule(members::get,speed,correct));
                }
                float speed=tool.get("default_mining_speed") instanceof JsonReader.NumberToken n?Float.parseFloat(n.text()):1;
                int damage=tool.get("damage_per_block") instanceof JsonReader.NumberToken n?Integer.parseInt(n.text()):1;
                boolean creative=!Boolean.FALSE.equals(tool.get("can_destroy_blocks_in_creative"));
                tools.put(Integer.parseInt(row[0]),new Mining.Tool(rules,speed,damage,creative));
            }
        }
        return new StockMiningTools(tools);
    }
    private static void resolve(Object selector,Map<String,Integer> names,Map<String,List<Integer>> tags,BitSet out)throws IOException {
        if(selector instanceof List<?> list){for(Object one:list)resolve(one,names,tags,out);return;}
        if(!(selector instanceof String s))throw new IOException("unsupported stock tool selector");
        if(s.startsWith("#")){
            var ids=tags.get(s.substring(1));
            if(ids==null)throw new IOException("missing stock block tag "+s);
            for(int id:ids){if(id<0||id>=names.size())throw new IOException("invalid stock block tag member");out.set(id);}
        }else{
            Integer id=names.get(s);
            if(id==null)throw new IOException("unknown stock block "+s);
            out.set(id);
        }
    }
    Mining.Tool tool(Stack stack) { return stack==null?null:tools.get(stack.item()); }
}
