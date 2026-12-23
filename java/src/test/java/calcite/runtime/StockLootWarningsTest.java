package calcite.runtime;

import calcite.data.JsonReader;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Random;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.Level;

/** CAL-2784: actual named-table compiler and RNG, with the production warning sink. */
public final class StockLootWarningsTest {
    private static final String SHARP="""
            {"type":"minecraft:enchant_randomly","options":"minecraft:sharpness"}
            """;
    private static final String HALF="""
            {"type":"minecraft:set_damage","damage":0.5}
            """;
    private static final String SMELT="""
            {"type":"minecraft:furnace_smelt"}
            """;
    private static final String ENCHANT_WARN="Couldn't find a compatible enchantment for ";
    private static final String DAMAGE_WARN="Couldn't set damage of loot item ";
    private static final String SMELT_WARN="Couldn't smelt ";
    private static final String SMELT_REASON=" because there is no smelting recipe";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final class Draws extends Random {
        final List<Integer> bounds=new ArrayList<>();
        int floats,choice;
        Draws(){super(11);}
        @Override public int nextInt(int bound){bounds.add(bound);return Math.min(choice,bound-1);}
        @Override public float nextFloat(){floats++;return .25f;}
        void reset(){bounds.clear();floats=0;choice=0;}
    }
    private static final class Warnings extends Handler {
        final ArrayList<String> rows=new ArrayList<>();
        @Override public void publish(LogRecord r){
            if(r.getMessage().startsWith("Couldn't")){
                assert r.getLevel()==Level.WARNING : r.getLevel();
                rows.add(r.getMessage());
            }
        }
        @Override public void flush(){}
        @Override public void close(){}
    }
    private static Object table(String name,int count,int rolls,String... functions){
        var mods=new ArrayList<String>();mods.add("{\"type\":\"minecraft:set_count\",\"count\":"+count+"}");
        mods.addAll(List.of(functions));
        return JsonReader.parseTree("""
                {"type":"minecraft:generic","pools":[{"rolls":%d,"entries":[{"type":"minecraft:item","name":"minecraft:%s",
                "modifier":[%s]}]}]}
                """.formatted(rolls,name,String.join(",",mods)));
    }
    private static StockBlockLoot fixtures(StockBlockLoot stock,Map<String,Object> docs)throws Exception{
        // Keep the real authenticated item facts, but supply native test tables instead of editing the jar.
        var field=StockBlockLoot.class.getDeclaredField("itemFunctions");field.setAccessible(true);
        var ctor=StockBlockLoot.class.getDeclaredConstructor(Map.class,Map.class,Map.class,Map.class,Map.class,StockLootItemFacts.class);
        ctor.setAccessible(true);
        return ctor.newInstance(docs,Map.of(),Map.of(),Map.of(),Map.of(),field.get(stock));
    }
    private static Stack roll(StockBlockLoot loot,String key,Draws draws,Warnings warnings,String... expected){
        var result=rollMany(loot,key,draws,warnings,expected);
        assert result.size()==1 : result;
        return result.getFirst();
    }
    private static List<Stack> rollMany(StockBlockLoot loot,String key,Draws draws,Warnings warnings,String... expected){
        warnings.rows.clear();
        var result=loot.namedDrops("minecraft:"+key,null,draws);
        assert warnings.rows.equals(List.of(expected)) : key+" "+warnings.rows;
        return result;
    }
    private static void stack(Stack s,String name,int count){
        assert StockItemData.name(s.item()).equals("minecraft:"+name)&&s.count()==count : s;
    }
    private static int damage(Stack s){return ((NumberValue)ITEMS.effective(s,Component.DAMAGE)).value();}
    private static int max(Stack s){return ((NumberValue)ITEMS.effective(s,Component.MAX_DAMAGE)).value();}

    public static void main(String[] args)throws Exception{
        var stock=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var docs=new LinkedHashMap<String,Object>();
        docs.put("sharp_bad",table("stick",3,1,SHARP));
        docs.put("sharp_good",table("diamond_sword",1,1,SHARP));
        docs.put("damage_bad",table("stick",3,1,HALF));
        docs.put("damage_good",table("diamond_sword",1,1,HALF));
        docs.put("smelt_bad",table("stick",3,1,SMELT));
        docs.put("smelt_good",table("beef",3,1,SMELT));
        docs.put("bone_twice",table("bone",1,2,SHARP));
        docs.put("book",table("book",3,1,SHARP));
        docs.put("forced",table("stick",3,1,"""
                {"type":"minecraft:enchant_randomly","options":"minecraft:sharpness","only_compatible":false}
                """));
        docs.put("ordered",table("diamond_sword",1,1,"""
                {"type":"minecraft:enchant_randomly","options":["minecraft:sharpness","minecraft:mending"]}
                """));
        docs.put("upgrade",table("diamond_sword",1,1,SHARP,SHARP));
        docs.put("uniform",table("diamond_sword",1,1,"""
                {"type":"minecraft:set_damage","damage":{"type":"minecraft:uniform","min":0.5,"max":1.0}}
                """));
        docs.put("constant",table("diamond_sword",1,1,"""
                {"type":"minecraft:set_damage","damage":{"type":"minecraft:constant","value":0.5}}
                """));
        docs.put("degenerate",table("diamond_sword",1,1,"""
                {"type":"minecraft:set_damage","damage":{"type":"minecraft:uniform","min":0.5,"max":0.5}}
                """));
        docs.put("add",table("diamond_sword",1,1,HALF,"""
                {"type":"minecraft:set_damage","damage":0.125,"add":true}
                """));
        docs.put("clamp",table("diamond_sword",1,1,"""
                {"type":"minecraft:set_damage","damage":-0.25}
                """));
        docs.put("one",table("beef",3,1,"""
                {"type":"minecraft:furnace_smelt","use_input_count":false}
                """));
        docs.put("cap",table("beef",70,1,SMELT));
        docs.put("empty",table("stick",0,1,SMELT));
        docs.put("logs",table("oak_log",2,1,SMELT));
        docs.put("gated",table("stick",3,1,"""
                {"type":"minecraft:enchant_randomly","options":"minecraft:sharpness",
                 "condition":{"condition":"minecraft:random_chance","chance":0}}
                """));
        var loot=fixtures(stock,docs);var draws=new Draws();var warnings=new Warnings();
        var logger=Logger.getLogger(StockBlockLoot.class.getName());
        logger.addHandler(warnings);var prior=logger.getUseParentHandlers();logger.setUseParentHandlers(false);
        try{
            // The six native modifier vectors and one two-roll table from test.loot_warnings.
            stack(roll(loot,"sharp_bad",draws,warnings,ENCHANT_WARN+"3 minecraft:stick"),"stick",3);
            assert draws.bounds.isEmpty();
            var s=roll(loot,"sharp_good",draws,warnings);
            stack(s,"diamond_sword",1);
            assert StockEnchantments.level(s,"minecraft:sharpness")==1;
            assert draws.bounds.equals(List.of(1,5)) : draws.bounds;
            draws.reset();
            stack(roll(loot,"damage_bad",draws,warnings,DAMAGE_WARN+"3 minecraft:stick"),"stick",3);
            s=roll(loot,"damage_good",draws,warnings);stack(s,"diamond_sword",1);
            assert damage(s)==(int)Math.floor(0.5f*max(s));
            stack(roll(loot,"smelt_bad",draws,warnings,SMELT_WARN+"3 minecraft:stick"+SMELT_REASON),"stick",3);
            stack(roll(loot,"smelt_good",draws,warnings),"cooked_beef",3);
            var both=rollMany(loot,"bone_twice",draws,warnings,ENCHANT_WARN+"1 minecraft:bone",ENCHANT_WARN+"1 minecraft:bone");
            assert both.size()==2;for(var bone:both)stack(bone,"bone",1);
            assert draws.bounds.isEmpty()&&draws.floats==0;

            // Native order, book replacement, compatibility override, and exact float math.
            var book=roll(loot,"book",draws,warnings);stack(book,"enchanted_book",1);
            var stored=ITEMS.effective(book,Component.STORED_ENCHANTMENTS);
            assert stored.equals(new EnchantmentValue(StockEnchantmentRegistry.builtin().index("minecraft:sharpness"),1));
            draws.reset();
            stack(roll(loot,"forced",draws,warnings),"stick",3);
            assert draws.bounds.equals(List.of(1,5));
            draws.reset();draws.choice=1;
            s=roll(loot,"ordered",draws,warnings);assert StockEnchantments.level(s,"minecraft:mending")==1;
            assert draws.bounds.equals(List.of(2));
            draws.reset();draws.choice=4;
            s=roll(loot,"upgrade",draws,warnings);assert StockEnchantments.level(s,"minecraft:sharpness")==5;
            assert draws.bounds.equals(List.of(1,5,1,5));

            draws.reset();s=roll(loot,"uniform",draws,warnings);
            assert damage(s)==(int)Math.floor((1.0f-(.25f*(1.0f-.5f)+.5f))*max(s));
            assert draws.floats==1;
            draws.reset();s=roll(loot,"constant",draws,warnings);assert damage(s)==(int)Math.floor(.5f*max(s));
            s=roll(loot,"degenerate",draws,warnings);assert damage(s)==(int)Math.floor(.5f*max(s));
            assert draws.floats==0;
            s=roll(loot,"add",draws,warnings);
            int first=(int)Math.floor(.5f*max(s));
            assert damage(s)==(int)Math.floor((1.0f-(.125f+(1.0f-(float)first/max(s))))*max(s));
            s=roll(loot,"clamp",draws,warnings);assert damage(s)==max(s);

            stack(roll(loot,"one",draws,warnings),"cooked_beef",1);
            stack(roll(loot,"cap",draws,warnings),"cooked_beef",64);
            assert rollMany(loot,"empty",draws,warnings).isEmpty();
            stack(roll(loot,"logs",draws,warnings),"charcoal",2);
            stack(roll(loot,"gated",draws,warnings),"stick",3);
            assert draws.bounds.isEmpty()&&draws.floats==1;
        }finally{logger.removeHandler(warnings);logger.setUseParentHandlers(prior);}
        System.out.println("7 native loot warning vectors + 14 stock item function vectors; actual compiler, output, warning order and RNG draws");
    }
}
