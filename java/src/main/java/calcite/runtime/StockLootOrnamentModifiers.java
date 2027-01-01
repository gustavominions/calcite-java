package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.wire.StockItemOrnaments;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.*;
import java.util.random.RandomGenerator;

/** Existing authored stock ornament modifiers, detached value projection.
 * Neither a table roller, item grant, live menu owner nor a registry extension. */
final class StockLootOrnamentModifiers {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final StockEnchantmentRegistry ENCHANTMENTS=StockEnchantmentRegistry.builtin();
    private static final String INSTRUMENT="minecraft:instrument", REGULAR="minecraft:regular_goat_horns";
    private static final Set<String> REGULAR_NAMES=Set.of("minecraft:ponder_goat_horn","minecraft:sing_goat_horn",
            "minecraft:seek_goat_horn","minecraft:feel_goat_horn");
    private static final Set<String> ENCHANT_ITEMS=Set.of("minecraft:book","minecraft:chainmail_helmet",
            "minecraft:chainmail_chestplate","minecraft:iron_helmet","minecraft:iron_chestplate",
            "minecraft:diamond_helmet","minecraft:diamond_chestplate","minecraft:iron_sword","minecraft:bow");
    private static final Set<String> AUTHORED_ENCHANTS=Set.of("minecraft:wind_burst","minecraft:protection",
            "minecraft:fire_protection","minecraft:projectile_protection","minecraft:sharpness",
            "minecraft:knockback","minecraft:power","minecraft:punch");
    @FunctionalInterface private interface Transform {Stack apply(Stack before,RandomGenerator random);}
    static final class Plan {
        private final int item;
        private final Transform transform;
        private Plan(int item,Transform transform){this.item=item;this.transform=transform;}
        Stack apply(Stack before,RandomGenerator random){
            Objects.requireNonNull(random);if(before==null)return null;
            if(before.item()!=item||before.count()!=1)throw bad("wrong authored stock item/count");
            var seen=EnumSet.noneOf(Component.class);
            for(var change:before.patch())if(!seen.add(change.component())||change.component().wireOnly())
                throw bad("noncanonical detached input patch");
            return transform.apply(before,random);
        }
    }
    static Plan compile(String item,Map<?,?> modifier,PinnedVanillaRegistrySnapshot verified)throws IOException{
        Objects.requireNonNull(item);Objects.requireNonNull(modifier);
        if(verified==null||!verified.pristineVerifiedExport())throw bad("unverified synchronized registry");
        if("minecraft:set_instrument".equals(modifier.get("type"))){
            if(!item.equals("minecraft:goat_horn")||!modifier.equals(Map.of("type","minecraft:set_instrument","options","#"+REGULAR)))
                throw bad("not the authored regular horn modifier");
            var choices=hornChoices(verified);
            return new Plan(StockItemData.id(item),(before,random)->{
                room(before,Component.INSTRUMENT);
                return replace(before,Component.INSTRUMENT,choices.get(random.nextInt(choices.size())));
            });
        }
        if("minecraft:set_enchantments".equals(modifier.get("type"))){
            if(!ENCHANT_ITEMS.contains(item)||!modifier.keySet().equals(Set.of("type","enchantments"))
                    ||!(modifier.get("enchantments") instanceof Map<?,?> rows)||rows.isEmpty()||rows.size()>3)
                throw bad("not an authored literal enchantment modifier");
            var levels=new LinkedHashMap<Integer,Integer>();
            for(var row:rows.entrySet()){
                if(!(row.getKey() instanceof String name)||!AUTHORED_ENCHANTS.contains(name)
                        ||!(row.getValue() instanceof NumberToken amount))throw bad("unsupported enchantment provider");
                int id=ENCHANTMENTS.index(name);
                if(id<0||verified.networkId("minecraft:enchantment",name).orElse(-1)!=id)throw bad("unverified enchantment identity");
                int value;
                try{value=Integer.parseInt(amount.text());}catch(NumberFormatException bad){throw bad("noninteger enchantment");}
                levels.put(id,Math.clamp(value,0,255));
            }
            var set=Collections.unmodifiableMap(levels);
            return new Plan(StockItemData.id(item),(before,random)->{
                // Native transmuteCopy: a book becomes an enchanted book.
                // This is an immutable result value, not a grant or clone.
                var stack=item.equals("minecraft:book")?transmute(before,StockItemData.id("minecraft:enchanted_book")):before;
                var type=item.equals("minecraft:book")?Component.STORED_ENCHANTMENTS:Component.ENCHANTMENTS;
                var previous=ITEMS.effective(stack,type);
                if(previous==null)return stack; // explicit removal remains
                var result=new LinkedHashMap<Integer,Integer>();
                if(previous instanceof StockItemEnchantments.Levels many)result.putAll(many.entries());
                else if(previous instanceof EnchantmentValue one){
                    if(!one.empty())result.put(one.index(),one.level());
                }else throw bad("unsupported enchantment component");
                // Native updateEnchantments does not refilter conflicts;
                // these actual authored protection combinations are retained.
                for(var e:set.entrySet())if(e.getValue()==0)result.remove(e.getKey());else result.put(e.getKey(),e.getValue());
                room(stack,type);
                return replace(stack,type,ScalarItemStacks.enchantments(new StockItemEnchantments.Levels(result)));
            });
        }
        throw bad("unsupported detached ornament modifier");
    }
    private static List<StockItemOrnaments.Named> hornChoices(PinnedVanillaRegistrySnapshot verified)throws IOException{
        var names=verified.entryNamesById(INSTRUMENT);
        var documents=verified.stockInstrumentData();
        var choices=new ArrayList<StockItemOrnaments.Named>();
        boolean found=false;
        for(var group:ConfigurationPackets.readTags(verified.tagPacket()))if(group.registry().equals(INSTRUMENT)){
            for(var tag:group.tags())if(tag.name().equals(REGULAR)){
                if(found)throw bad("duplicate regular horn tag");found=true;
                for(int id:tag.ids()){
                    if(id<0||id>=names.size())throw bad("unknown horn tag holder");
                    String name=names.get(id);
                    var member=StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,name);
                    if(member==null||!documents.containsKey(name)||!REGULAR_NAMES.contains(name)||choices.contains(member))
                        throw bad("unverified regular horn");
                    choices.add(member);
                }
            }
        }
        if(choices.size()!=REGULAR_NAMES.size())throw bad("missing regular horn holder order");
        // Deliberately retain tag order, not registry ID/alphabetical order.
        return List.copyOf(choices);
    }
    private static void room(Stack stack,Component component){
        if(stack.patch().size()>=ScalarItemStacks.DETACHED_PATCH_BUDGET
                &&stack.patch().stream().noneMatch(c->c.component()==component))throw bad("detached component room");
    }
    private static Stack transmute(Stack before,int target){
        var defaults=ITEMS.item(target).defaults();
        var patch=new ArrayList<Change>(before.patch().size());
        for(var change:before.patch())if(!Objects.equals(defaults.get(change.component()),change.value()))patch.add(change);
        return new Stack(target,before.count(),patch);
    }
    private static Stack replace(Stack before,Component component,Value value){
        boolean elide=Objects.equals(ITEMS.item(before.item()).defaults().get(component),value);
        var patch=new ArrayList<Change>(before.patch().size()+1);
        boolean replaced=false;
        for(var change:before.patch()){
            if(change.component()!=component)patch.add(change);
            else if(change.value()!=null&&!elide){patch.add(new Change(component,value));replaced=true;}
        }
        if(!elide&&!replaced)patch.add(new Change(component,value));
        return new Stack(before.item(),before.count(),patch);
    }
    private static IllegalArgumentException bad(String reason){return new IllegalArgumentException(reason);}
    private StockLootOrnamentModifiers(){}
}
