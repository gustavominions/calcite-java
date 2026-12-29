package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VerifiedVanillaBundle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual native typed stock predicates, compared with the old Java evaluator. */
public final class StockAdvancementItemPlanTest {
    private static final List<String> ITEMS=List.of("oak_log","birch_log","spruce_log","diamond","emerald","coal","iron_ingot","gold_ingot",
            "redstone","stone","dirt","copper_ingot","bread","cooked_beef","honey_bottle","water_bucket","leather_boots","netherite_boots",
            "spyglass","brush","mace","poppy","wheat","oak_planks");
    private static final int[] COUNTS={1,2,16,64};
    private static volatile long consumed;

    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(cfg);var scratch=Files.createTempDirectory("advancement-item-plan");
        try{
            Path blocked=scratch.resolve("blocked");Files.write(blocked,new byte[]{1});
            var bundle=VerifiedVanillaBundle.openForBoot(assets.resolve("server-26.4.1.jar"),blocked);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            long start=System.nanoTime();var catalog=StockAdvancementCatalog.load(bundle,registry);long loaded=System.nanoTime()-start;
            var rows=rows(catalog);
            if(args.length!=0&&args[0].equals("--bench")){
                System.out.printf(Locale.ROOT,"catalog_ms=%.6f%n",loaded/1e6);bench(catalog,rows);return;
            }
            verify(catalog,rows);
        }finally{try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static boolean validInt(Object v){if(v instanceof NumberToken n)try{Integer.parseInt(n.text());return true;}catch(NumberFormatException ignored){}return false;}
    private static boolean supported(Object value){
        if(!(value instanceof Map<?,?> p)||!Set.of("items","count").containsAll(p.keySet()))return false;
        Object names=p.get("items");
        if(names!=null&&!(names instanceof String)&&!(names instanceof List<?> list&&list.stream().allMatch(String.class::isInstance)))return false;
        Object count=p.get("count");
        return count==null||validInt(count)||count instanceof Map<?,?> m&&Set.of("min","max").containsAll(m.keySet())&&m.values().stream().allMatch(StockAdvancementItemPlanTest::validInt);
    }
    private static Map<String,Object> rows(StockAdvancementCatalog catalog){
        var out=new TreeMap<String,Object>();
        for(String trigger:List.of("inventory_changed","consume_item","location")){
            for(var listener:catalog.triggeredBy("minecraft:"+trigger)){
                var cond=listener.criterion().conditions();String key=listener.definition().id()+"|"+listener.criterion().name()+"|";
                if(trigger.equals("inventory_changed")&&cond.get("items") instanceof List<?> entries){
                    for(int i=0;i<entries.size();i++)if(supported(entries.get(i)))out.put(key+"inventory"+i,entries.get(i));
                }else if(trigger.equals("consume_item")&&supported(cond.get("item")))out.put(key+"consume",cond.get("item"));
                else if(trigger.equals("location")){
                    Object p=cond.get("player");if(p instanceof List<?> list&&list.size()==1)p=list.getFirst();
                    if(p instanceof Map<?,?> m&&m.get("predicate") instanceof Map<?,?> entity
                            &&entity.get("minecraft:equipment") instanceof Map<?,?> equip&&supported(equip.get("feet")))
                        out.put(key+"feet",equip.get("feet"));
                }
            }
        }
        return out;
    }
    private static List<Stack> sample(){
        var out=new ArrayList<Stack>();
        for(String item:ITEMS)for(int count:COUNTS)out.add(new Stack(StockItemData.id("minecraft:"+item),count,List.of()));
        return out;
    }
    private static void verify(StockAdvancementCatalog catalog,Map<String,Object> rows)throws Exception{
        String[] nativeRow;
        try(var in=Objects.requireNonNull(StockAdvancementItemPlanTest.class.getResourceAsStream("stock-advancement-item-plan-native.tsv"))){
            nativeRow=new String(in.readAllBytes(),StandardCharsets.UTF_8).strip().split("\t");
        }
        var digest=MessageDigest.getInstance("SHA-256");var stacks=sample();int tests=0;
        for(var row:rows.entrySet()){
            var old=new LinkedHashMap<>((Map<?,?>)row.getValue());
            var bits=new StringBuilder(stacks.size());
            for(var stack:stacks){
                boolean actual=catalog.item(row.getValue(),stack),baseline=catalog.item(old,stack);
                check(actual==baseline,"native predicate differs from original path "+row.getKey());
                bits.append(actual?'1':'0');tests++;
            }
            digest.update((row.getKey()+"\t"+bits+"\n").getBytes(StandardCharsets.UTF_8));
        }
        check(rows.size()==Integer.parseInt(nativeRow[0])&&tests==Integer.parseInt(nativeRow[1])
                &&HexFormat.of().formatHex(digest.digest()).equals(nativeRow[2]),"actual native typed predicate digest");
        // Exact independently evaluated old path on every stock numeric item
        // for each structurally distinct supported actual predicate.
        var distinct=new HashMap<Map<?,?>,Map<?,?>>();
        for(Object p:rows.values())distinct.putIfAbsent((Map<?,?>)p,(Map<?,?>)p);
        var whole=new ArrayList<Stack>();
        int n=ScalarItemStacks.builtin().itemCount();
        for(int id=0;id<n;id++)whole.add(new Stack(id,1,List.of()));
        long checks=0;
        for(var predicate:distinct.values()){
            var old=new LinkedHashMap<>(predicate);
            for(var stack:whole){check(catalog.item(predicate,stack)==catalog.item(old,stack),"full numeric holder set differs");checks++;}
            for(int count:List.of(Integer.MIN_VALUE,-1,2,16,64,Integer.MAX_VALUE)){
                var edge=new Stack(Integer.MAX_VALUE,count,List.of());
                check(catalog.item(predicate,edge)==catalog.item(old,edge),"out of range stack semantics differ");checks++;
            }
        }
        // Invalid raw stock criteria retain their original false gate.
        for(var row:catalog.triggeredBy("minecraft:inventory_changed")){
            if(row.criterion().conditions().get("items") instanceof List<?> entries)
                for(Object p:entries)if(p instanceof Map<?,?> m&&!Set.of("items","count").containsAll(m.keySet())){
                    check(!catalog.item(p,stacks.getFirst()),"unsupported predicate became active");
                }
        }
        var actual=(Map<?,?>)rows.values().iterator().next();
        try{actual.clear();throw new AssertionError("verified predicate source mutable");}
        catch(UnsupportedOperationException expected){}
        var mutable=new LinkedHashMap<String,Object>();mutable.put("items","minecraft:stone");
        var stone=new Stack(StockItemData.id("minecraft:stone"),1,List.of());
        check(catalog.item(mutable,stone),"foreign mutable predicate old fallback");
        mutable.put("items","minecraft:dirt");
        check(!catalog.item(mutable,stone)&&!catalog.item(null,stone),"foreign mutable predicate was cached");
        System.out.printf("actual native stock item predicates: %,d source criteria, %,d exact typed native checks, %,d distinct raw plans and %,d exhaustive old-path checks; source immutable, unsupported and foreign predicates unchanged%n",
                rows.size(),tests,distinct.size(),checks);
    }
    private static long predicateSweep(StockAdvancementCatalog catalog,List<Object> predicates,List<Stack> stacks){
        long hash=17;
        for(Object p:predicates){
            for(var stack:stacks)if(catalog.item(p,stack))hash=hash*31+stack.item()*7L+stack.count();
            hash=hash*37+1;
        }
        return hash;
    }
    private static long inventorySweep(StockAdvancementCatalog catalog,List<Stack> inventory,List<Stack> changed){
        long hash=37;
        for(int i=0;i<384;i++){
            var stack=changed.get(i%changed.size());var event=new StockAdvancementCatalog.InventoryEvent(inventory);
            for(var row:catalog.inventoryCandidates(stack)){
                if(catalog.inventoryMatches(row.criterion().conditions(),event,stack))
                    hash=hash*31+row.definition().id().hashCode()+row.criterion().name().hashCode();
            }
            hash=hash*37+1;
        }
        return hash;
    }
    private static void bench(StockAdvancementCatalog catalog,Map<String,Object> rows){
        var sample=sample();var predicates=List.copyOf(rows.values());
        var inventory=new ArrayList<Stack>();
        for(int i=0;i<41;i++)inventory.add(i%7==0?null:sample.get((i*7)%sample.size()));
        long a=predicateSweep(catalog,predicates,sample),b=inventorySweep(catalog,inventory,sample);
        for(int i=0;i<7;i++){
            consumed=predicateSweep(catalog,predicates,sample);
            consumed^=inventorySweep(catalog,inventory,sample);
        }
        long[] pred=new long[7],events=new long[7];
        for(int i=0;i<pred.length;i++){
            long start=System.nanoTime(),got=predicateSweep(catalog,predicates,sample);pred[i]=System.nanoTime()-start;
            check(got==a,"timed predicate checksum drift");
            start=System.nanoTime();got=inventorySweep(catalog,inventory,sample);events[i]=System.nanoTime()-start;
            check(got==b,"timed inventory event checksum drift");consumed=got;
        }
        Arrays.sort(pred);Arrays.sort(events);
        System.out.printf(Locale.ROOT,"predicate_ms=%.6f checks=%d checksum=%016x inventory_ms=%.6f events=384 checksum=%016x%n",
                pred[3]/1e6,predicates.size()*sample.size(),a,events[3]/1e6,b);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
