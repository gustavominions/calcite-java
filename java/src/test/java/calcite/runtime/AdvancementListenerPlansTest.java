package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.PlayerInventory;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.HistoricalPlayerProgress;
import calcite.world.StockItemData;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AdvancementListenerPlansTest {
    private static StockAdvancementCatalog.Definition def(String id,String trigger, Map<?,?> conditions,int xp){
        return new StockAdvancementCatalog.Definition("minecraft:"+id,
                List.of(new StockAdvancementCatalog.Criterion("has_item","minecraft:"+trigger,conditions)),
                List.of(List.of("has_item")),xp,List.of("minecraft:"+id));
    }
    private static HistoricalPlayerProgress.Loaded saved(Object data){
        return new HistoricalPlayerProgress.Loaded(data,MinecraftProtocol.DATA_VERSION,HistoricalPlayerProgress.Fallback.NONE);
    }
    private static PlayerAdvancementLedger reopen(StockAdvancementCatalog catalog,PlayerAdvancementLedger old)throws Exception {
        return new PlayerAdvancementLedger(catalog,saved(JsonReader.parseDocument(new String(old.snapshot(),StandardCharsets.UTF_8))));
    }
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args)throws Exception {
        changedSlotPlans();
        var a=def("one","inventory_changed",Map.of("items",List.of(Map.of("items","minecraft:emerald"))),3);
        var b=def("two","inventory_changed",Map.of("slots",Map.of("full",new JsonReader.NumberToken("1"))),7);
        var c=def("placed","placed_block",Map.of("location",Map.of("type","minecraft:match_block","blocks","minecraft:stone",
                "state",Map.of("variant","plain"))),1);
        var defs=new LinkedHashMap<String,StockAdvancementCatalog.Definition>();
        for(var row:List.of(a,b,c))defs.put(row.id(),row);
        var catalog=new StockAdvancementCatalog(defs,Map.of());
        var loaded=new PlayerAdvancementLedger(catalog,saved(Map.of("one",Map.of("criteria",Map.of(
                "has_item","2026-01-01 00:00:00 +0000"),"done",true))));
        var fresh=new PlayerAdvancementLedger(catalog,null);
        var inv=new PlayerInventory<Stack>();
        var max=new Change(Component.MAX_STACK_SIZE,new NumberValue(2));
        inv.setMenuSlot(36,new Stack(StockItemData.id("minecraft:emerald"),2,List.of(max)));
        check(loaded.inventory(inv,1).stream().map(PlayerAdvancementLedger.Reward::experience).toList().equals(List.of(7)),"saved player's own listeners");
        check(fresh.inventory(inv,1).stream().map(PlayerAdvancementLedger.Reward::experience).toList().equals(List.of(3,7)),"new player retains original order and all criteria");
        check(fresh.inventory(inv,2).isEmpty(),"no repeat");
        check(loaded.placed("minecraft:stone[variant=other]",2).isEmpty(),"state predicate");
        check(loaded.placed("minecraft:stone[variant=plain]",3).size()==1,"location criteria");
        check(loaded.placed("minecraft:stone[variant=plain]",4).isEmpty(),"no duplicate placement");
        var next=reopen(catalog,loaded);
        check(next.inventory(inv,5).isEmpty()&&next.placed("minecraft:stone[variant=plain]",5).isEmpty()&&next.snapshot()==null,"restart does not repeat rewards or writes");
        var third=new PlayerAdvancementLedger(catalog,null);
        check(third.placed("minecraft:stone[variant=plain]",6).size()==1,"no shared player state");
        System.out.println("Advancement listeners: original reward order, isolated saved claims, component stack limits, placed blocks and restart");

        String jar=System.getenv("CALCITE_TEST_SERVER_JAR"),registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(jar==null||registry==null){
            System.out.println("stock advancement integration skipped: local jar and registry export required");
            System.out.println("ok");
            return;
        }
        var stock=StockAdvancementCatalog.load(Path.of(jar),PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        var stockA=new PlayerAdvancementLedger(stock,null);var stockB=new PlayerAdvancementLedger(stock,null);
        var rewards=stockA.inventory(inv,77);
        check(rewards.stream().flatMap(r->r.recipes().stream()).anyMatch(r->r.equals("minecraft:emerald_block")),"stock emerald block recipe");
        var stockSaved=reopen(stock,stockA);
        check(stockSaved.inventory(inv,78).isEmpty()&&stockSaved.snapshot()==null,"stock restart");
        check(stockB.inventory(inv,77).equals(rewards)&&Arrays.equals(stockA.snapshot(),stockB.snapshot()),"stock players get identical ordered rewards and saved bytes");
        System.out.println("Verified stock 26.4.1: ordered emerald recipe rewards and identical saved bytes for two players, no repeated grant after restart");
    }

    private static void changedSlotPlans()throws Exception {
        var apple=new Stack(StockItemData.id("minecraft:apple"),1,List.of());
        var stick=new Stack(StockItemData.id("minecraft:stick"),1,List.of());
        var saddle=new Stack(StockItemData.id("minecraft:saddle"),1,List.of());
        var one=def("apple","inventory_changed",Map.of("items",List.of(Map.of("items",List.of("#fruit","melon_slice"))),
                "slots",Map.of("occupied",new JsonReader.NumberToken("2"))),1);
        var multi=def("apple_and_saddle","inventory_changed",Map.of("items",List.of(Map.of("items","apple"),
                Map.of("items","minecraft:saddle"))),2);
        var empty=def("free_slots","inventory_changed",Map.of("slots",Map.of("empty",new JsonReader.NumberToken("40"))),3);
        var defs=new LinkedHashMap<String,StockAdvancementCatalog.Definition>();
        for(var row:List.of(one,multi,empty))defs.put(row.id(),row);
        var catalog=new StockAdvancementCatalog(defs,Map.of("#minecraft:fruit",java.util.Set.of("minecraft:apple")));
        var applePlan=catalog.inventoryCandidates(apple);var stickPlan=catalog.inventoryCandidates(stick);
        check(applePlan==catalog.inventoryCandidates(new Stack(apple.item(),3,List.of())),"plan not shared by item ID");
        check(applePlan.size()==3&&stickPlan.size()==2&&catalog.inventoryCandidates(null).equals(stickPlan),"single filter or blank slot");
        var ledger=new PlayerAdvancementLedger(catalog,null);
        var inv=new PlayerInventory<Stack>();
        inv.setMenuSlot(9,apple);
        check(ledger.inventory(inv,1).isEmpty(),"only one occupied slot");
        inv.setMenuSlot(10,stick);
        check(ledger.inventory(inv,2).isEmpty(),"unchanged apple must not grant its single-item predicate");
        inv.setMenuSlot(9,new Stack(apple.item(),2,List.of()));
        check(xp(ledger.inventory(inv,3)).equals(List.of(1)),"changed stack matched named item tag inside list");
        inv.setWorn(PlayerInventory.Equipment.SADDLE,saddle);
        inv.setMenuSlot(10,new Stack(stick.item(),2,List.of()));
        check(xp(ledger.inventory(inv,4)).equals(List.of(2,3)),"all-stack predicates include saddle and stock 43-slot counts");
        check(reopen(catalog,ledger).inventory(inv,5).isEmpty(),"no repeated rewards on reload");

        var ordered=new LinkedHashMap<String,StockAdvancementCatalog.Definition>();
        var stickRow=def("stick","inventory_changed",Map.of("items",List.of(Map.of("items","stick"))),3);
        var appleRow=def("fruit","inventory_changed",Map.of("items",List.of(Map.of("items","apple"))),4);
        ordered.put(stickRow.id(),stickRow);ordered.put(appleRow.id(),appleRow);
        var fresh=new PlayerAdvancementLedger(new StockAdvancementCatalog(ordered,Map.of()),null);
        check(xp(fresh.inventory(inv,6)).equals(List.of(4,3)),"changed slots trigger in menu order, not global catalog order");
    }
    private static List<Integer> xp(List<PlayerAdvancementLedger.Reward> rewards){
        return rewards.stream().map(PlayerAdvancementLedger.Reward::experience).toList();
    }
}
