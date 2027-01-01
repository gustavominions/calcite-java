package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.MobEffects;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VerifiedVanillaBundle;
import calcite.world.WorldgenRandom;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Actual official authored stock rows, native modify_stack_or_throw,
 * immutable detached component arithmetic only. */
public final class StockLootValueModifiersTest {
    private static final Set<String> TYPES=Set.of("minecraft:set_potion","minecraft:set_stew_effect","minecraft:set_ominous_bottle_amplifier");
    private record Occurrence(String table,String item,Map<?,?> modifier){}
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static void eq(Object have,Object want,String why){if(!Objects.equals(have,want))throw new AssertionError(why+": "+have+" != "+want);}
    private static List<String> lines(String name)throws Exception{
        try(var in=Objects.requireNonNull(StockLootValueModifiersTest.class.getResourceAsStream(name))){
            return new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
    }
    private static void walk(String table,Object node,String item,List<Occurrence> out){
        if(node instanceof Map<?,?> row){
            Object type=row.get("type");
            if("minecraft:item".equals(type))item=(String)row.get("name");
            else if(item==null&&row.get("entries") instanceof List<?> entries&&entries.size()==1
                    &&entries.getFirst() instanceof Map<?,?> e&&"minecraft:item".equals(e.get("type")))item=(String)e.get("name");
            if(type instanceof String s&&TYPES.contains(s))out.add(new Occurrence(table,Objects.requireNonNull(item),row));
            for(var v:row.values())walk(table,v,item,out);
        }else if(node instanceof List<?> values)for(var v:values)walk(table,v,item,out);
    }
    private static List<Occurrence> authored(Path jar)throws Exception{
        var documents=new TreeMap<String,Object>();
        try(var entries=VerifiedVanillaBundle.open(jar).serverEntries()){
            for(var e=entries.getNextEntry();e!=null;e=entries.getNextEntry()){
                String name=e.getName(),prefix="data/minecraft/loot_table/";
                if(!name.startsWith(prefix)||!name.endsWith(".json"))continue;
                byte[] bytes=entries.readNBytes(1<<20);
                if(bytes.length==(1<<20))throw new AssertionError("large stock table");
                documents.put("minecraft:"+name.substring(prefix.length(),name.length()-5),
                        JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8)));
            }
        }
        var out=new ArrayList<Occurrence>();
        documents.forEach((name,value)->walk(name,value,null,out));
        return List.copyOf(out);
    }
    // Native Stack.tag's detached data projection. Do not route this test
    // through a live codec or weaken its intentionally narrower acceptance.
    private static CompoundTag data(Stack stack){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag(ITEMS.item(stack.item()).key()));fields.put("count",new IntTag(stack.count()));
        var patch=new LinkedHashMap<String,Tag>();
        for(var change:stack.patch()){
            if(change.component().wireOnly())throw new AssertionError("wire-only data");
            if(change.value()==null)patch.put("!"+change.component().key(),new CompoundTag(Map.of()));
            else patch.put(change.component().key(),StockItemData.savedComponent(change.value()));
        }
        if(!patch.isEmpty())fields.put("components",new CompoundTag(patch));
        return new CompoundTag(fields);
    }
    private static int integer(Object token){return Integer.parseInt(((JsonReader.NumberToken)token).text());}
    /** Build the intentionally detached, component-bearing native fixture
     * value without invoking or widening a live item decoder. */
    private static Stack fixtureInput(Map<?,?> saved){
        int item=StockItemData.id((String)saved.get("id")),count=integer(saved.get("count"));
        var patch=new ArrayList<Change>();
        if(saved.get("components") instanceof Map<?,?> parts)for(var e:parts.entrySet()){
            switch((String)e.getKey()){
                case "minecraft:repair_cost" -> patch.add(new Change(Component.REPAIR_COST,new NumberValue(integer(e.getValue()))));
                case "minecraft:ominous_bottle_amplifier" -> patch.add(new Change(Component.OMINOUS_BOTTLE_AMPLIFIER,new NumberValue(integer(e.getValue()))));
                case "minecraft:suspicious_stew_effects" -> {
                    var effects=new ArrayList<StewEffect>();
                    for(var raw:(List<?>)e.getValue()){
                        var effect=(Map<?,?>)raw;var kind=MobEffects.find((String)effect.get("id")).orElseThrow();
                        effects.add(new StewEffect(kind,effect.containsKey("duration")?integer(effect.get("duration")):160));
                    }
                    patch.add(new Change(Component.SUSPICIOUS_STEW_EFFECTS,new StewEffects(effects)));
                }
                case "minecraft:potion_contents" -> {
                    var p=(Map<?,?>)e.getValue();
                    var effects=new ArrayList<PotionEffect>();
                    for(var raw:(List<?>)p.get("custom_effects")){
                        var effect=(Map<?,?>)raw;
                        effects.add(new PotionEffect(MobEffects.find((String)effect.get("id")).orElseThrow(),
                                new MobEffects.Details(integer(effect.get("duration")),0)));
                    }
                    patch.add(new Change(Component.POTION_CONTENTS,new PotionValue((String)p.get("potion"),
                            integer(p.get("custom_color")),effects,(String)p.get("custom_name"))));
                }
                default -> throw new AssertionError("unexpected test-only component "+e.getKey());
            }
        }
        return new Stack(item,count,patch);
    }
    private static void throwsWithoutDraw(Runnable fn,WorldgenRandom.Legacy random){
        long before=random.rawSeed();
        try{fn.run();throw new AssertionError("expected detached refusal");}catch(IllegalArgumentException wanted){}
        eq(random.rawSeed(),before,"no random draw on refusal");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var source=authored(assets.resolve("server-26.4.1.jar"));eq(source.size(),58,"all actual authored rows");
        var count=new HashMap<String,Integer>();for(var row:source)count.merge((String)row.modifier.get("type"),1,Integer::sum);
        eq(count,Map.of("minecraft:set_potion",52,"minecraft:set_stew_effect",3,"minecraft:set_ominous_bottle_amplifier",3),"stock table distribution");
        var plans=source.stream().map(row->StockLootValueModifiers.compile(row.item,row.modifier)).toList();
        var input=lines("stock-loot-value-modifiers-input.tsv");var output=lines("stock-loot-value-modifiers-source.tsv");
        eq(input.size(),392,"native cases");eq(output.size(),input.size(),"native row count");
        var ids=new BitSet();var labels=new HashSet<String>();
        int zero=0,saturation=0,noninstant=0;var effects=new HashSet<MobEffects.Kind>();
        long bytes=0;
        for(int i=0;i<input.size();i++){
            String[] fields=input.get(i).split("\t"),nativeRow=output.get(i).split("\t");
            String label=fields[0];eq(labels.add(label),true,"unique source case");eq(nativeRow[0],label,"reference ordering");
            int ordinal=Integer.parseInt(label.substring(0,2));ids.set(ordinal);
            var definition=source.get(ordinal);eq(fields[1],definition.table,label+" table");
            eq(fields[2],definition.item,label+" authored item");eq(JsonReader.parseTree(fields[4]),definition.modifier,label+" authored modifier");
            var saved=(Map<?,?>)JsonReader.parseTree(fields[5]);
            Stack before=fixtureInput(saved);var untouched=data(before);
            var random=new WorldgenRandom.Legacy(Long.parseLong(fields[3]));
            Stack got=plans.get(ordinal).apply(before,random);
            eq(data(before),untouched,label+" immutable input");
            var nativeBytes=HexFormat.of().parseHex(nativeRow[2]);bytes+=nativeBytes.length;
            eq(data(got),NbtCodec.readNetwork(nativeBytes),label+" full native item NBT");
            eq(random.rawSeed(),Long.parseLong(nativeRow[1]),label+" exact native RNG stream");
            var own=ITEMS.effective(got,Component.SUSPICIOUS_STEW_EFFECTS);
            if(own instanceof StewEffects stew&&!stew.effects().isEmpty()){
                var last=stew.effects().getLast();effects.add(last.kind());
                if(last.kind().instantaneous())saturation++;else noninstant++;
            }
            if(definition.item.equals("minecraft:ominous_bottle")&&got.patch().stream().noneMatch(c->c.component()==Component.OMINOUS_BOTTLE_AMPLIFIER))zero++;
        }
        eq(ids.cardinality(),58,"all actual authored occurrences covered");eq(effects.size(),6,"all six native stew effects");
        if(saturation==0||noninstant==0||zero==0)throw new AssertionError("missing instantaneous/default controls");
        var potion=StockLootValueModifiers.compile("minecraft:potion",Map.of("type","minecraft:set_potion","id","minecraft:healing"));
        var rng=new WorldgenRandom.Legacy(1);
        throwsWithoutDraw(()->potion.apply(new Stack(StockItemData.id("minecraft:stick"),1,List.of()),rng),rng);
        throwsWithoutDraw(()->StockLootValueModifiers.compile("minecraft:potion",Map.of("type","minecraft:set_potion","id","minecraft:unknown")),rng);
        throwsWithoutDraw(()->StockLootValueModifiers.compile("minecraft:potion",Map.of("type","minecraft:set_potion","id","minecraft:water","condition",List.of())),rng);
        throwsWithoutDraw(()->StockLootValueModifiers.compile("minecraft:ominous_bottle",Map.of("type","minecraft:set_ominous_bottle_amplifier",
                "amplifier",Map.of("type","minecraft:score","target","this"))),rng);
        long seed=rng.rawSeed();eq(potion.apply(null,rng),null,"empty detached input");eq(rng.rawSeed(),seed,"no empty draw");
        System.out.println("58 actual stock loot component modifiers, "+input.size()+" exact native NBT/RNG cases, "+bytes+
                " native bytes, "+saturation+" instantaneous and "+noninstant+" ordinary stew outcomes, "+zero+" default-elided amplifiers");
    }
}
