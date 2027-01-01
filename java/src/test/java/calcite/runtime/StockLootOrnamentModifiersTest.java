package calcite.runtime;

import calcite.data.JsonReader;
import calcite.data.JsonReader.NumberToken;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VerifiedVanillaBundle;
import calcite.world.WorldgenRandom;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Official authored loot modifier rows, real native modify_stack_or_throw,
 * and the verified registry order. No live item or menu operation. */
public final class StockLootOrnamentModifiersTest {
    private static final Set<String> TYPES=Set.of("minecraft:set_instrument","minecraft:set_enchantments");
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final StockEnchantmentRegistry ENCHANTMENTS=StockEnchantmentRegistry.builtin();
    private record Occurrence(String table,String item,Map<?,?> modifier){}
    private static void eq(Object have,Object want,String why){if(!Objects.equals(have,want))throw new AssertionError(why+": "+have+" != "+want);}
    private static List<String> lines(String name)throws Exception{
        try(var in=Objects.requireNonNull(StockLootOrnamentModifiersTest.class.getResourceAsStream(name))){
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
                documents.put("minecraft:"+name.substring(prefix.length(),name.length()-5),JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8)));
            }
        }
        var out=new ArrayList<Occurrence>();documents.forEach((name,value)->walk(name,value,null,out));return List.copyOf(out);
    }
    private static int integer(Object token){return Integer.parseInt(((NumberToken)token).text());}
    private static Stack input(Map<?,?> given){
        var patch=new ArrayList<Change>();
        if(given.get("components") instanceof Map<?,?> parts)for(var e:parts.entrySet()){
            String key=(String)e.getKey();
            Component component;
            boolean removed=key.startsWith("!");if(removed)key=key.substring(1);
            switch(key){
                case "minecraft:repair_cost" -> component=Component.REPAIR_COST;
                case "minecraft:instrument" -> component=Component.INSTRUMENT;
                case "minecraft:stored_enchantments" -> component=Component.STORED_ENCHANTMENTS;
                case "minecraft:enchantments" -> component=Component.ENCHANTMENTS;
                default -> throw new AssertionError("unexpected test-only component");
            }
            Value value;
            if(removed)value=null;
            else if(component==Component.REPAIR_COST)value=new NumberValue(integer(e.getValue()));
            else if(component==Component.INSTRUMENT)value=Objects.requireNonNull(StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,(String)e.getValue()));
            else{
                var map=new LinkedHashMap<Integer,Integer>();
                for(var level:((Map<?,?>)e.getValue()).entrySet())map.put(ENCHANTMENTS.index((String)level.getKey()),integer(level.getValue()));
                value=ScalarItemStacks.enchantments(new StockItemEnchantments.Levels(map));
            }
            patch.add(new Change(component,value));
        }
        return new Stack(StockItemData.id((String)given.get("id")),integer(given.get("count")),patch);
    }
    // Direct detached source value projection. Do not invoke the live codec.
    private static CompoundTag data(Stack stack){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag(ITEMS.item(stack.item()).key()));
        fields.put("count",new IntTag(stack.count()));var patch=new LinkedHashMap<String,Tag>();
        for(var change:stack.patch())if(change.value()==null)patch.put("!"+change.component().key(),new CompoundTag(Map.of()));
        else patch.put(change.component().key(),StockItemData.savedComponent(change.value()));
        if(!patch.isEmpty())fields.put("components",new CompoundTag(patch));
        return new CompoundTag(fields);
    }
    @FunctionalInterface private interface Attempt{void run()throws Exception;}
    private static void refuse(Attempt f,WorldgenRandom.Legacy random)throws Exception{
        long before=random.rawSeed();
        try{f.run();throw new AssertionError("expected detached refusal");}catch(IllegalArgumentException wanted){}
        eq(random.rawSeed(),before,"no refusal draw");
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var verified=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var source=authored(assets.resolve("server-26.4.1.jar"));eq(source.size(),12,"all stock authored occurrences");
        var count=new HashMap<String,Integer>();for(var row:source)count.merge((String)row.modifier.get("type"),1,Integer::sum);
        eq(count,Map.of("minecraft:set_instrument",1,"minecraft:set_enchantments",11),"actual modifier distribution");
        var plans=new ArrayList<StockLootOrnamentModifiers.Plan>();
        for(var row:source)plans.add(StockLootOrnamentModifiers.compile(row.item,row.modifier,verified));
        var inputs=lines("stock-loot-ornaments-input.tsv");var outputs=lines("stock-loot-ornaments-source.tsv");
        eq(inputs.size(),225,"native cases");eq(outputs.size(),inputs.size(),"native rows");
        var ids=new BitSet();var labels=new HashSet<String>();var horns=new LinkedHashSet<String>();
        int elided=0,books=0,removals=0,multi=0;long bytes=0;
        for(int i=0;i<inputs.size();i++){
            var f=inputs.get(i).split("\t");var nativeRow=outputs.get(i).split("\t");String label=f[0];
            eq(labels.add(label),true,"unique source label");eq(nativeRow[0],label,"source ordering");
            int ordinal=Integer.parseInt(label.substring(0,2));ids.set(ordinal);var row=source.get(ordinal);
            eq(row.table,f[1],label+" table");eq(row.item,f[2],label+" item");eq(row.modifier,JsonReader.parseTree(f[4]),label+" authored modifier");
            var before=input((Map<?,?>)JsonReader.parseTree(f[5]));var unchanged=data(before);
            var random=new WorldgenRandom.Legacy(Long.parseLong(f[3]));var got=plans.get(ordinal).apply(before,random);
            eq(data(before),unchanged,label+" immutable input");
            var raw=HexFormat.of().parseHex(nativeRow[2]);bytes+=raw.length;
            eq(data(got),NbtCodec.readNetwork(raw),label+" full native NBT");
            eq(random.rawSeed(),Long.parseLong(nativeRow[1]),label+" exact raw source RNG");
            if(row.item.equals("minecraft:goat_horn")){
                var choice=(StockItemOrnaments.Named)ITEMS.effective(got,Component.INSTRUMENT);horns.add(choice.name());
                if(got.patch().stream().noneMatch(c->c.component()==Component.INSTRUMENT))elided++;
            }
            if(row.item.equals("minecraft:book")){eq(ITEMS.item(got.item()).key(),"minecraft:enchanted_book",label+" native transmute");books++;}
            if(got.patch().stream().anyMatch(c->c.component().enchantments()&&c.value()==null))removals++;
            if(got.patch().stream().anyMatch(c->c.value() instanceof StockItemEnchantments.Levels e&&e.entries().size()>1))multi++;
        }
        eq(ids.cardinality(),12,"all authored rows represented");
        eq(horns,Set.of("minecraft:ponder_goat_horn","minecraft:sing_goat_horn","minecraft:seek_goat_horn","minecraft:feel_goat_horn"),"all actual ordered tag members");
        eq(books,3,"actual detached book transmutations");
        if(elided==0||removals==0||multi==0)throw new AssertionError("missing stock default/removal/multienchantment control");
        var rng=new WorldgenRandom.Legacy(123);
        var horn=StockLootOrnamentModifiers.compile("minecraft:goat_horn",Map.of("type","minecraft:set_instrument",
                "options","#minecraft:regular_goat_horns"),verified);
        refuse(()->horn.apply(new Stack(StockItemData.id("minecraft:stick"),1,List.of()),rng),rng);
        refuse(()->StockLootOrnamentModifiers.compile("minecraft:goat_horn",Map.of("type","minecraft:set_instrument",
                "options","#minecraft:screaming_goat_horns"),verified),rng);
        refuse(()->StockLootOrnamentModifiers.compile("minecraft:goat_horn",Map.of("type","minecraft:set_instrument",
                "options","#minecraft:regular_goat_horns"),null),rng);
        refuse(()->StockLootOrnamentModifiers.compile("minecraft:book",Map.of("type","minecraft:set_enchantments",
                "enchantments",Map.of("minecraft:wind_burst",Map.of("type","minecraft:score","target","this"))),verified),rng);
        long before=rng.rawSeed();eq(horn.apply(null,rng),null,"empty input");eq(rng.rawSeed(),before,"no empty draw");
        System.out.println("12 authored stock ornament modifiers, "+inputs.size()+" exact native NBT/RNG cases, "+bytes+
                " native bytes, "+elided+" default horn elisions, "+books+" book transmutations, "+removals+" retained enchantment removals, "+multi+" multienchantment results");
    }
}
