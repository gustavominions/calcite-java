package calcite.runtime;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** The actual three stock named predicates, frozen once from the held
 * verified vanilla resource registry. No selected predicate or provider
 * execution is acquired by this projection. */
final class StockLootPredicatePlans {
    static final String FAST="block/fast_cooking",SHEAR="tool/can_shear",SILK="tool/can_silk_touch";
    private static final String REGISTRY_SHA="73ecc6e4a41baf704c5626622de7d4377fc75addc8a4e2c47f6eff06bbd083d1";
    @FunctionalInterface interface Plan{boolean test(int state,Stack tool);}
    private final Map<String,Plan> plans;
    private final Map<String,CompoundTag> nativeEntries;
    private final byte[] nativeRegistry;
    private StockLootPredicatePlans(Map<String,Plan> plans,Map<String,CompoundTag> entries,byte[] nativeRegistry){
        this.plans=Map.copyOf(plans);
        this.nativeEntries=Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        this.nativeRegistry=nativeRegistry;
    }
    Map<String,Plan> plans(){return plans;}
    Map<String,CompoundTag> nativeEntries(){return nativeEntries;}
    byte[] nativeRegistry(){return nativeRegistry.clone();}

    static StockLootPredicatePlans load(Map<String,Object> authored)throws IOException{
        require(authored.keySet().equals(Set.of(FAST,SHEAR,SILK)),"stock predicate registry identities");
        var entries=new TreeMap<String,CompoundTag>();
        entries.put(FAST,StockContextProviders.fastCookingPredicate(authored.get(FAST)));
        var shear=tool(authored.get(SHEAR),"items");
        require("minecraft:shears".equals(shear.get("items")),"stock shears holder");
        entries.put(SHEAR,compound("predicate",compound("items",new StringTag("minecraft:shears")),
                "type",new StringTag("minecraft:match_tool")));
        var silk=tool(authored.get(SILK),"predicates");
        var predicates=map(silk.get("predicates"),"minecraft:enchantments");
        require(predicates.get("minecraft:enchantments") instanceof List<?> list&&list.size()==1,"stock silk predicate list");
        var condition=map(((List<?>)predicates.get("minecraft:enchantments")).getFirst(),"enchantments","levels");
        require("minecraft:silk_touch".equals(condition.get("enchantments")),"stock silk holder");
        Object minimum=map(condition.get("levels"),"min").get("min");
        require(minimum instanceof JsonReader.NumberToken n&&n.text().equals("1"),"stock silk level");
        var one=compound("enchantments",new StringTag("minecraft:silk_touch"),"levels",compound("min",new IntTag(1)));
        entries.put(SILK,compound("predicate",compound("predicates",compound("minecraft:enchantments",new ListTag(10,List.of(one)))),
                "type",new StringTag("minecraft:match_tool")));
        byte[] registry=encode(entries);
        require(REGISTRY_SHA.equals(sha(registry)),"native stock predicate registry "+registry.length+"/"+sha(registry));

        // The authenticated exact holder names compile once, to reusable
        // immutable plans. The previous inline/custom paths are untouched.
        int shears=StockItemData.id("minecraft:shears");
        require(shears>0,"stock shears ID");
        var blocks=VanillaWorldRegistries.v26_4_1();
        var states=new BitSet();
        for(String name:List.of("minecraft:smoker","minecraft:blast_furnace")){
            int type=blocks.blockTypeId(name);
            require(type>=0,"stock fast cooking block ID");
            states.set(first(blocks,type),first(blocks,type+1));
        }
        return new StockLootPredicatePlans(Map.of(
                FAST,(state,stack)->state>=0&&states.get(state),
                SHEAR,(state,stack)->stack!=null&&stack.item()==shears,
                SILK,(state,stack)->stack!=null&&StockEnchantments.level(stack,"minecraft:silk_touch")>=1
        ),entries,registry);
    }

    private static int first(VanillaWorldRegistries registry,int block){
        int low=0,high=registry.blockStates().size();
        while(low<high){
            int middle=(low+high)>>>1;
            if(registry.blockType(middle)<block)low=middle+1;else high=middle;
        }
        return low;
    }
    private static Map<?,?> tool(Object input,String field)throws IOException{
        var root=map(input,"type","predicate");
        require("minecraft:match_tool".equals(root.get("type")),"stock match_tool");
        return map(root.get("predicate"),field);
    }
    private static Map<?,?> map(Object input,String... keys)throws IOException{
        if(!(input instanceof Map<?,?> row)||!row.keySet().equals(Set.of(keys)))
            throw new IOException("unexpected verified stock predicate fields");
        return row;
    }
    private static CompoundTag compound(Object... fields){
        var out=new HashMap<String,Tag>();
        for(int i=0;i<fields.length;i+=2)out.put((String)fields[i],(Tag)fields[i+1]);
        return new CompoundTag(out);
    }
    private static byte[] encode(Map<String,CompoundTag> rows)throws IOException{
        var w=new PacketWriter();
        w.string("minecraft",16).string("predicate",64).bool(false).varInt(rows.size());
        for(String id:rows.keySet())w.string("minecraft",16).string(id,256).varInt(0);
        w.varInt(0).varInt(rows.size());
        for(var value:rows.values())w.byteArray(NbtCodec.writeNetwork(value),1<<20);
        return w.varInt(0).toByteArray();
    }
    private static String sha(byte[] data){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void require(boolean valid,String why)throws IOException{if(!valid)throw new IOException(why);}
}
