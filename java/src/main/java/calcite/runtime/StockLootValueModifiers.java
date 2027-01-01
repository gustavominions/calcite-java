package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.game.MobEffects;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockPotionContents;
import calcite.world.StockItemData;
import java.util.*;
import java.util.random.RandomGenerator;

/** Detached stock loot component arithmetic. It does not roll a table,
 * admit a stack, open a container or change any live item/codec authority.
 * The selected stock item and authored modifier shape are fixed at compilation. */
final class StockLootValueModifiers {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Set<String> POTION_ITEMS=Set.of("minecraft:potion","minecraft:splash_potion",
            "minecraft:lingering_potion","minecraft:tipped_arrow","minecraft:arrow");
    private static final Set<MobEffects.Kind> STEW_EFFECTS=EnumSet.of(MobEffects.Kind.NIGHT_VISION,
            MobEffects.Kind.JUMP_BOOST,MobEffects.Kind.WEAKNESS,MobEffects.Kind.BLINDNESS,
            MobEffects.Kind.POISON,MobEffects.Kind.SATURATION);
    @FunctionalInterface private interface NumberValuePlan {
        int draw(RandomGenerator random);
    }
    private record Uniform(int min,int max) implements NumberValuePlan {
        @Override public int draw(RandomGenerator random){return min>=max?min:min+random.nextInt(max-min+1);}
    }
    private record Effect(MobEffects.Kind kind,NumberValuePlan duration){}
    private interface Transform {
        Value value(Stack before,RandomGenerator random);
    }
    static final class Plan {
        private final int item;
        private final Component component;
        private final Transform transform;
        private Plan(int item,Component component,Transform transform){
            this.item=item;this.component=component;this.transform=transform;
        }
        Stack apply(Stack before,RandomGenerator random){
            Objects.requireNonNull(random);
            if(before==null)return null;
            if(before.item()!=item||before.count()<1||before.count()>99)
                throw bad("wrong stock item/count");
            var seen=EnumSet.noneOf(Component.class);
            for(var change:before.patch())if(!seen.add(change.component())||change.component().wireOnly())
                throw bad("noncanonical detached input patch");
            if(!seen.contains(component)&&before.patch().size()>=ScalarItemStacks.DETACHED_PATCH_BUDGET)
                throw bad("detached component room");
            // Native Stack.set removes an existing removal and elides a
            // result equal to the stock component default. A replacement
            // keeps its positive patch position; a removed key is appended.
            Value value=transform.value(before,random);
            boolean elide=Objects.equals(ITEMS.item(item).defaults().get(component),value);
            var patch=new ArrayList<Change>(before.patch().size()+1);
            boolean replaced=false;
            for(var change:before.patch()){
                if(change.component()!=component)patch.add(change);
                else if(change.value()!=null&&!elide){patch.add(new Change(component,value));replaced=true;}
            }
            if(!elide&&!replaced)patch.add(new Change(component,value));
            return new Stack(item,before.count(),patch);
        }
    }
    static Plan compile(String item,Map<?,?> modifier){
        Objects.requireNonNull(item);Objects.requireNonNull(modifier);
        String type=text(modifier.get("type"));
        return switch(type){
            case "minecraft:set_potion" -> {
                keys(modifier,"type","id");String potion=text(modifier.get("id"));
                if(!POTION_ITEMS.contains(item)||StockPotionContents.index(potion)<0)throw bad("unverified stock potion");
                yield new Plan(StockItemData.id(item),Component.POTION_CONTENTS,(before,random)->{
                    var previous=ITEMS.effective(before,Component.POTION_CONTENTS);
                    var base=previous instanceof PotionValue p?p:PotionValue.EMPTY;
                    return new PotionValue(potion,base.customColor(),base.effects(),base.customName());
                });
            }
            case "minecraft:set_stew_effect" -> {
                keys(modifier,"type","effects");
                if(!item.equals("minecraft:suspicious_stew")||!(modifier.get("effects") instanceof List<?> rows)
                        ||rows.isEmpty()||rows.size()>STEW_EFFECTS.size())throw bad("unverified stock stew");
                var effects=new ArrayList<Effect>(rows.size());
                var seen=EnumSet.noneOf(MobEffects.Kind.class);
                for(var raw:rows){
                    if(!(raw instanceof Map<?,?> row))throw bad("stew effect");
                    keys(row,"type","duration");
                    String name=text(row.get("type"));
                    var kind=MobEffects.find(name).orElseThrow(()->bad("unknown stock stew effect"));
                    if(!name.equals("minecraft:"+kind.path())||!STEW_EFFECTS.contains(kind)||!seen.add(kind))
                        throw bad("unsupported stock stew effect");
                    effects.add(new Effect(kind,provider(row.get("duration"),0,20)));
                }
                var choices=List.copyOf(effects);
                yield new Plan(StockItemData.id(item),Component.SUSPICIOUS_STEW_EFFECTS,(before,random)->{
                    var previous=ITEMS.effective(before,Component.SUSPICIOUS_STEW_EFFECTS);
                    var had=previous instanceof StewEffects stew?stew.effects():List.<StewEffect>of();
                    if(had.size()>=ScalarItemStacks.POTION_EFFECTS)throw bad("stew component room");
                    var selected=choices.get(random.nextInt(choices.size()));
                    int duration=selected.duration().draw(random);
                    if(!selected.kind().instantaneous())duration*=20;
                    var added=new ArrayList<StewEffect>(had.size()+1);
                    added.addAll(had);added.add(new StewEffect(selected.kind(),duration));
                    return new StewEffects(added);
                });
            }
            case "minecraft:set_ominous_bottle_amplifier" -> {
                keys(modifier,"type","amplifier");
                if(!item.equals("minecraft:ominous_bottle"))throw bad("unverified stock ominous bottle");
                var amount=provider(modifier.get("amplifier"),-32,32);
                yield new Plan(StockItemData.id(item),Component.OMINOUS_BOTTLE_AMPLIFIER,
                        (before,random)->new NumberValue(Math.clamp(amount.draw(random),0,4)));
            }
            default -> throw bad("unsupported detached modifier");
        };
    }
    /** Only the stock literal and finite inclusive uniform forms used by
     * these authored modifiers. No contextual/world/dispatcher providers. */
    private static NumberValuePlan provider(Object raw,int floor,int ceiling){
        if(raw instanceof NumberToken n){
            int v=integer(n,floor,ceiling);return ignored->v;
        }
        if(!(raw instanceof Map<?,?> map))throw bad("stock number provider");
        keys(map,"type","min","max");
        if(!"minecraft:uniform".equals(map.get("type")))throw bad("contextual number provider");
        if(!(map.get("min") instanceof NumberToken a)||!(map.get("max") instanceof NumberToken b))
            throw bad("nonliteral provider range");
        return new Uniform(integer(a,floor,ceiling),integer(b,floor,ceiling));
    }
    private static int integer(NumberToken token,int floor,int ceiling){
        int value;
        try{value=Integer.parseInt(token.text());}catch(NumberFormatException e){throw bad("noninteger stock value");}
        if(value<floor||value>ceiling)throw bad("stock number bounds");
        return value;
    }
    private static void keys(Map<?,?> map,String... keys){
        if(!map.keySet().equals(Set.of(keys)))throw bad("unsupported modifier fields");
    }
    private static String text(Object raw){
        if(!(raw instanceof String s))throw bad("stock modifier name");
        return s;
    }
    private static IllegalArgumentException bad(String why){return new IllegalArgumentException(why);}
    private StockLootValueModifiers(){}
}
