package calcite.command;

import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemLock;
import calcite.wire.StockBookCodec;
import calcite.wire.StockComponentEquality;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments;
import calcite.wire.StockPotionContents;
import calcite.wire.ScalarItemStacks.PotionEffect;
import calcite.wire.ScalarItemStacks.FireworkExplosion;
import calcite.wire.ScalarItemStacks.FireworkShape;
import calcite.wire.ScalarItemStacks.Fireworks;
import calcite.game.MobEffects;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Native item-test grammar and the supported live component predicates. Unsupported tests
 * must be rejected before negation/alternatives can turn their absence into a match.
 */
public final class StockItemTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Set<Component> EXACT=Set.of(Component.CUSTOM_NAME,Component.ITEM_NAME,Component.LORE,
            Component.CUSTOM_DATA,Component.DAMAGE,Component.REPAIR_COST,Component.MAX_DAMAGE,Component.MAX_STACK_SIZE);
    private static final Set<Component> EXACT_TYPED=Set.of(Component.ENCHANTMENTS,Component.STORED_ENCHANTMENTS);
    private static final Set<Component> ANY_NESTED=Set.of(Component.MAX_DAMAGE,Component.MAX_STACK_SIZE,
            Component.REPAIR_COST,Component.CUSTOM_NAME,Component.ITEM_NAME,Component.LORE,Component.UNBREAKABLE);
    private static final Map<String,Component> COMPONENTS=java.util.Arrays.stream(Component.values())
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Component::key,c->c));
    private static final String COUNT="minecraft:count";
    private static final Set<String> PARTIAL=Set.of(COUNT,"minecraft:damage","minecraft:custom_data",
            "minecraft:written_book_content","minecraft:writable_book_content","minecraft:container","minecraft:bundle_contents","minecraft:enchantments",
            "minecraft:stored_enchantments","minecraft:potion_contents","minecraft:firework_explosion","minecraft:fireworks");
    private static final class CompletionTypes {
        static final List<String> VALUE=java.util.stream.Stream.concat(java.util.stream.Stream.of(COUNT),
                StockGiveArguments.savedComponentNames().stream().filter(name->{
                    var type=COMPONENTS.get(name);return type!=null&&!type.wireOnly();
                })).distinct().sorted().toList();
    }
    static List<String> completionTypes(){return CompletionTypes.VALUE;}
    static boolean completionExact(String name){var component=COMPONENTS.get(name);return name.equals(COUNT)||component!=null&&(EXACT.contains(component)||EXACT_TYPED.contains(component));}
    static boolean completionPartial(String name){return PARTIAL.contains(name);}
    /** Use the existing live predicate compiler, not an independent permissive
     * validator. Nested enchantment tags require the real loot owner's lookup. */
    static boolean completionValue(String name,Tag value,boolean partial,Function<String,Set<Integer>> enchantmentTags){
        try{valueTest(name,value,partial,enchantmentTags,k->{throw bad();},0);return true;}
        catch(IllegalArgumentException|UnsupportedOperationException invalid){return false;}
    }

    private static final StockEnchantmentRegistry ENCHANTMENTS=StockEnchantmentRegistry.builtin();
    private StockItemTest(){}
    public static Predicate<Stack> compile(String text,Function<String,Set<Integer>> itemTags){
        return compile(text,itemTags,name->{throw bad();});
    }
    public static Predicate<Stack> compile(String text,Function<String,Set<Integer>> itemTags,
            Function<String,Set<Integer>> enchantmentTags){
        if(text.isEmpty()||text.length()>4096)throw bad();
        try{
            // Same native item/term/alternatives/conditions syntax, with a deliberately
            // narrower executable codec domain: unsupported terms fail before evaluation.
            var reader=new CommandReader(text,0);space(reader);
            Predicate<Stack> item;
            if(take(reader,'*'))item=stack->true;
            else if(take(reader,'#')){
                var ids=Set.copyOf(itemTags.apply(identifier(reader)));
                item=stack->ids.contains(stack.item());
            }else{
                int id=StockItemData.id(identifier(reader));
                item=stack->stack.item()==id;
            }
            var clauses=new ArrayList<Predicate<Stack>>();
            if(take(reader,'[')){
                if(!take(reader,']')){
                    do{
                        var terms=new ArrayList<Predicate<Stack>>();
                        do{terms.add(term(reader,enchantmentTags,itemTags));}while(take(reader,'|'));
                        var alternatives=List.copyOf(terms);
                        clauses.add(stack->{for(var test:alternatives)if(test.test(stack))return true;return false;});
                    }while(take(reader,','));
                    if(!take(reader,']'))throw bad();
                }
            }
            space(reader);
            if(reader.more())throw bad();
            var all=List.copyOf(clauses);
            return stack->{
                if(stack==null||stack.item()==0||stack.count()<=0||!item.test(stack))return false;
                for(var test:all)if(!test.test(stack))return false;
                return true;
            };
        }catch(CommandReader.Syntax|CommandParser.UnsupportedArgument invalid){throw bad();}
    }
    private static Predicate<Stack> term(CommandReader reader,Function<String,Set<Integer>> enchantmentTags,
                                         Function<String,Set<Integer>> itemTags){
        boolean negate=take(reader,'!');
        String name=identifier(reader);
        Predicate<Stack> test;
        if(take(reader,'=')){
            space(reader);test=valueTest(name,reader.snbt(false),false,enchantmentTags,itemTags,0);
        }else if(take(reader,'~')){
            space(reader);test=valueTest(name,reader.snbt(false),true,enchantmentTags,itemTags,0);
        }else if(name.equals(COUNT))test=stack->true;
        else{
            var c=COMPONENTS.get(name);
            if(c==null||c.wireOnly())throw bad();
            test=stack->ITEMS.effective(stack,c)!=null;
        }
        return negate?test.negate():test;
    }
    private static Predicate<Stack> valueTest(String name,Tag value,boolean partial,Function<String,Set<Integer>> enchantmentTags,
                                              Function<String,Set<Integer>> itemTags,int depth){
        if(depth>12)throw bad();
        if(name.equals(COUNT)){validateRange(value);return lock(Map.of("count",value));}
        if(!partial){
            var type=COMPONENTS.get(name);
            if(type!=null&&EXACT_TYPED.contains(type))return exactTyped(type,value);
            validateExact(name,value);return lock(Map.of("components",new CompoundTag(Map.of(name,value))));
        }
        if(name.equals("minecraft:enchantments")||name.equals("minecraft:stored_enchantments"))
            return enchantmentTest(COMPONENTS.get(name),value,enchantmentTags);
        if(name.equals("minecraft:potion_contents"))return potionTest(value);
        if(name.equals("minecraft:firework_explosion"))return explosionTest(value);
        if(name.equals("minecraft:fireworks"))return fireworksTest(value);
        if(name.equals("minecraft:container")||name.equals("minecraft:bundle_contents"))
            return containedStacks(COMPONENTS.get(name),value,enchantmentTags,itemTags,depth+1);
        if(name.equals("minecraft:writable_book_content"))return writableBook(value);
        if(name.equals("minecraft:written_book_content"))return writtenBook(value);
        if(name.equals("minecraft:custom_data"))value=customData(value);
        validatePartial(name,value,0);
        return lock(Map.of("predicates",new CompoundTag(Map.of(name,value))));
    }
    /** EnchantmentPredicate.containedIn. Each row independently needs a matching
     * enchantment; an empty predicate list still needs the component to be present.
     * Resolve holder sets once, not once per inventory slot or enchantment.
     */
    private record EnchantmentRule(long holders,int min,int max){
        boolean matches(int id,int level){
            return id>=0&&id<ENCHANTMENTS.size()&&level>0&&(holders&(1L<<id))!=0
                    &&min<=level&&level<=max;
        }
        boolean matches(ScalarItemStacks.Value value){
            if(value instanceof ScalarItemStacks.EnchantmentValue one)return matches(one.index(),one.level());
            if(value instanceof StockItemEnchantments.Levels many){
                for(var entry:many.entries().entrySet())if(matches(entry.getKey(),entry.getValue()))return true;
            }
            return false;
        }
    }
    private static Predicate<Stack> enchantmentTest(Component component,Tag value,
            Function<String,Set<Integer>> tags){
        if(ENCHANTMENTS.size()>=64)throw bad();
        var rules=new ArrayList<EnchantmentRule>();
        for(var rule:list(value)){
            var fields=compound(rule);
            if(!Set.of("enchantments","levels").containsAll(fields.keySet()))throw bad();
            long mask=fields.containsKey("enchantments")?enchantmentHolders(fields.get("enchantments"),tags)
                    :(1L<<ENCHANTMENTS.size())-1;
            int low=Integer.MIN_VALUE,high=Integer.MAX_VALUE;
            if(fields.containsKey("levels")){
                Tag raw=fields.get("levels");validateRange(raw);
                var exact=number(raw);
                if(exact!=null)low=high=exact;
                else{
                    var bounds=compound(raw);
                    if(bounds.containsKey("min"))low=number(bounds.get("min"));
                    if(bounds.containsKey("max"))high=number(bounds.get("max"));
                }
            }
            rules.add(new EnchantmentRule(mask,low,high));
        }
        var compiled=rules.toArray(EnchantmentRule[]::new);
        return stack->{
            var actual=ITEMS.effective(stack,component);
            if(!(actual instanceof ScalarItemStacks.EnchantmentValue||actual instanceof StockItemEnchantments.Levels))return false;
            for(var rule:compiled)if(!rule.matches(actual))return false;
            return true;
        };
    }
    private static long enchantmentHolders(Tag raw,Function<String,Set<Integer>> tags){
        if(raw instanceof StringTag name&&name.value().startsWith("#")){
            long mask=0;
            for(int id:tags.apply(qualify(name.value().substring(1)))){
                if(id<0||id>=ENCHANTMENTS.size())throw bad();
                mask|=1L<<id;
            }
            return mask;
        }
        long mask=0;
        for(var reference:raw instanceof ListTag?list(raw):List.of(raw)){
            if(!(reference instanceof StringTag name)||name.value().startsWith("#"))throw bad();
            int id=ENCHANTMENTS.index(qualify(name.value()));
            if(id<0)throw bad();
            mask|=1L<<id;
        }
        return mask;
    }
    private record IntRange(int min,int max){
        static final IntRange ANY=new IntRange(Integer.MIN_VALUE,Integer.MAX_VALUE);
        boolean holds(int n){return min<=n&&n<=max;}
    }
    private static IntRange range(Tag raw){
        validateRange(raw);
        var exact=number(raw);
        if(exact!=null)return new IntRange(exact,exact);
        var values=compound(raw);
        return new IntRange(values.containsKey("min")?number(values.get("min")):Integer.MIN_VALUE,
                values.containsKey("max")?number(values.get("max")):Integer.MAX_VALUE);
    }
    private static Boolean flag(Tag raw){
        return switch(raw){
            case ByteTag n->n.value()!=0;case ShortTag n->n.value()!=0;case IntTag n->n.value()!=0;
            case LongTag n->n.value()!=0L;case FloatTag n->n.value()!=0F;case DoubleTag n->n.value()!=0D;
            default->throw bad();
        };
    }
    private record EffectRule(IntRange amplifier,IntRange duration,Boolean ambient,Boolean visible){
        boolean holds(MobEffects.Details details){
            return amplifier.holds(details.amplifier())&&duration.holds(details.duration())
                    &&(ambient==null||ambient==details.ambient())&&(visible==null||visible==details.visible());
        }
    }
    /** The native collection element is one effect instance, not the whole potion. */
    private record EffectTest(Map<MobEffects.Kind,EffectRule> byKind){
        boolean holds(PotionEffect effect){
            var rule=byKind.get(effect.kind());
            return rule!=null&&rule.holds(effect.current());
        }
        boolean contains(List<PotionEffect> effects){
            for(var effect:effects)if(holds(effect))return true;
            return false;
        }
        int count(List<PotionEffect> effects){
            int n=0;
            for(var effect:effects)if(holds(effect))n++;
            return n;
        }
    }
    private static EffectTest effectTest(Tag raw){
        var compiled=new java.util.EnumMap<MobEffects.Kind,EffectRule>(MobEffects.Kind.class);
        for(var entry:compound(raw).entrySet()){
            var kind=MobEffects.find(qualify(entry.getKey())).orElseThrow(StockItemTest::bad);
            var fields=compound(entry.getValue());
            if(!Set.of("amplifier","duration","ambient","visible").containsAll(fields.keySet()))throw bad();
            var rule=new EffectRule(fields.containsKey("amplifier")?range(fields.get("amplifier")):IntRange.ANY,
                    fields.containsKey("duration")?range(fields.get("duration")):IntRange.ANY,
                    fields.containsKey("ambient")?flag(fields.get("ambient")):null,
                    fields.containsKey("visible")?flag(fields.get("visible")):null);
            if(compiled.put(kind,rule)!=null)throw bad();
        }
        return new EffectTest(Map.copyOf(compiled));
    }
    private record EffectCount(EffectTest test,IntRange range){}
    private record EffectCollection(EffectTest[] contains,EffectCount[] counts,IntRange size){
        boolean holds(ScalarItemStacks.PotionValue potion){
            var base=StockPotionContents.baseEffects(potion.potion());
            var custom=potion.effects();
            if(!size.holds(base.size()+custom.size()))return false;
            for(var test:contains)if(!test.contains(base)&&!test.contains(custom))return false;
            for(var count:counts)if(!count.range.holds(count.test.count(base)+count.test.count(custom)))return false;
            return true;
        }
    }
    private static EffectCollection effectCollection(Tag raw){
        var fields=compound(raw);
        if(!Set.of("contains","count","size").containsAll(fields.keySet()))throw bad();
        var contains=new ArrayList<EffectTest>();
        if(fields.containsKey("contains"))for(var entry:list(fields.get("contains")))contains.add(effectTest(entry));
        var counts=new ArrayList<EffectCount>();
        if(fields.containsKey("count"))for(var entry:list(fields.get("count"))){
            var row=compound(entry);
            if(!row.keySet().equals(Set.of("test","count")))throw bad();
            counts.add(new EffectCount(effectTest(row.get("test")),range(row.get("count"))));
        }
        return new EffectCollection(contains.toArray(EffectTest[]::new),counts.toArray(EffectCount[]::new),
                fields.containsKey("size")?range(fields.get("size")):IntRange.ANY);
    }
    /** PotionsPredicate: filter by the base holder and match base effects followed by custom effects. */
    private static Predicate<Stack> potionTest(Tag raw){
        var fields=compound(raw);
        if(!Set.of("potions","effects").containsAll(fields.keySet()))throw bad();
        long holders=0;
        boolean hasHolders=fields.containsKey("potions");
        if(hasHolders){
            Tag value=fields.get("potions");
            for(var ref:value instanceof ListTag?list(value):List.of(value)){
                if(!(ref instanceof StringTag name)||name.value().startsWith("#"))throw bad();
                int id=StockPotionContents.index(qualify(name.value()));
                if(id<0||id>=64)throw bad();
                holders|=1L<<id;
            }
        }
        final long mask=holders;
        var effects=fields.containsKey("effects")?effectCollection(fields.get("effects")):null;
        return stack->{
            if(!(ITEMS.effective(stack,Component.POTION_CONTENTS) instanceof ScalarItemStacks.PotionValue potion))return false;
            if(hasHolders){
                int id=potion.potion()==null?-1:StockPotionContents.index(potion.potion());
                if(id<0||id>=64||(mask&(1L<<id))==0)return false;
            }
            return effects==null||effects.holds(potion);
        };
    }
    /** Native FireworkExplosionPredicate only selects shape and the two flags. Colors are not tests. */
    private record ExplosionRule(FireworkShape shape,Boolean twinkle,Boolean trail){
        boolean holds(FireworkExplosion explosion){
            return (shape==null||shape==explosion.shape())&&(twinkle==null||twinkle==explosion.twinkle())
                    &&(trail==null||trail==explosion.trail());
        }
        boolean contains(List<FireworkExplosion> explosions){
            for(var explosion:explosions)if(holds(explosion))return true;
            return false;
        }
        int count(List<FireworkExplosion> explosions){
            int n=0;
            for(var explosion:explosions)if(holds(explosion))n++;
            return n;
        }
    }
    private static ExplosionRule explosionRule(Tag raw){
        var fields=compound(raw);
        if(!Set.of("shape","has_twinkle","has_trail").containsAll(fields.keySet()))throw bad();
        FireworkShape shape=null;
        if(fields.containsKey("shape")){
            if(!(fields.get("shape") instanceof StringTag text))throw bad();
            shape=FireworkShape.named(text.value());
        }
        return new ExplosionRule(shape,fields.containsKey("has_twinkle")?flag(fields.get("has_twinkle")):null,
                fields.containsKey("has_trail")?flag(fields.get("has_trail")):null);
    }
    private static Predicate<Stack> explosionTest(Tag raw){
        var rule=explosionRule(raw);
        return stack->ITEMS.effective(stack,Component.FIREWORK_EXPLOSION) instanceof FireworkExplosion explosion
                &&rule.holds(explosion);
    }
    private record ExplosionCount(ExplosionRule rule,IntRange range) {}
    private record ExplosionCollection(ExplosionRule[] contains,ExplosionCount[] counts,IntRange size){
        boolean holds(List<FireworkExplosion> explosions){
            if(!size.holds(explosions.size()))return false;
            for(var rule:contains)if(!rule.contains(explosions))return false;
            for(var count:counts)if(!count.range.holds(count.rule.count(explosions)))return false;
            return true;
        }
    }
    private static ExplosionCollection explosionCollection(Tag raw){
        var fields=compound(raw);
        if(!Set.of("contains","count","size").containsAll(fields.keySet()))throw bad();
        var contains=new ArrayList<ExplosionRule>();
        if(fields.containsKey("contains"))for(var entry:list(fields.get("contains")))contains.add(explosionRule(entry));
        var counts=new ArrayList<ExplosionCount>();
        if(fields.containsKey("count"))for(var entry:list(fields.get("count"))){
            var row=compound(entry);
            if(!row.keySet().equals(Set.of("test","count")))throw bad();
            counts.add(new ExplosionCount(explosionRule(row.get("test")),range(row.get("count"))));
        }
        return new ExplosionCollection(contains.toArray(ExplosionRule[]::new),counts.toArray(ExplosionCount[]::new),
                fields.containsKey("size")?range(fields.get("size")):IntRange.ANY);
    }
    private static Predicate<Stack> fireworksTest(Tag raw){
        var fields=compound(raw);
        if(!Set.of("explosions","flight_duration").containsAll(fields.keySet()))throw bad();
        var flight=fields.containsKey("flight_duration")?range(fields.get("flight_duration")):IntRange.ANY;
        var explosions=fields.containsKey("explosions")?explosionCollection(fields.get("explosions")):null;
        // The typed stock saved/wire codec has already read flight as its unsigned byte.
        return stack->ITEMS.effective(stack,Component.FIREWORKS) instanceof Fireworks rocket
                &&flight.holds(rocket.flight())&&(explosions==null||explosions.holds(rocket.explosions()));
    }
    /** A typed exact enchantment value is decoded before it can enter a
     * negation or nested count clause. Both stack encodings use the same
     * saved codec and native component comparison. */
    private static Predicate<Stack> exactTyped(Component component,Tag raw){
        var holder=new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),
                "components",new CompoundTag(Map.of(component.key(),raw))));
        var read=StockItemData.fromSavedPlay(holder);
        if(read.status()!=StockItemData.Read.DecodedStatus.OK||read.partial()||read.stack()==null)throw bad();
        var expected=ITEMS.effective(read.stack(),component);
        if(expected==null)throw bad();
        Tag saved=StockItemData.savedComponent(expected);
        return stack->{
            var actual=ITEMS.effective(stack,component);
            return actual!=null&&(expected.equals(actual)||
                    StockComponentEquality.component(component.key(),StockItemData.savedComponent(actual),saved));
        };
    }
    private record CollectionCount<T>(Predicate<T> test,IntRange bounds){}
    /** CAL-355: a contains test can be fulfilled by the same element as
     * another test; counts measure matching collection entries, not stack counts. */
    private record CollectionRule<T>(List<Predicate<T>> contains,List<CollectionCount<T>> counts,IntRange size){
        boolean holds(java.util.Collection<T> values){
            if(!size.holds(values.size()))return false;
            for(var test:contains){
                boolean found=false;
                for(var value:values)if(test.test(value)){found=true;break;}
                if(!found)return false;
            }
            for(var rule:counts){
                int n=0;for(var value:values)if(rule.test().test(value))n++;
                if(!rule.bounds().holds(n))return false;
            }
            return true;
        }
    }
    private static <T> CollectionRule<T> collectionRule(Tag value,Function<Tag,Predicate<T>> compile){
        var fields=compound(value);
        if(!Set.of("contains","count","size").containsAll(fields.keySet()))throw bad();
        var contains=new ArrayList<Predicate<T>>();
        if(fields.containsKey("contains"))for(var entry:list(fields.get("contains")))contains.add(compile.apply(entry));
        var counts=new ArrayList<CollectionCount<T>>();
        if(fields.containsKey("count"))for(var item:list(fields.get("count"))){
            var entry=compound(item);
            if(!entry.keySet().equals(Set.of("test","count")))throw bad();
            counts.add(new CollectionCount<>(compile.apply(entry.get("test")),range(entry.get("count"))));
        }
        return new CollectionRule<>(List.copyOf(contains),List.copyOf(counts),fields.containsKey("size")?range(fields.get("size")):IntRange.ANY);
    }
    private static Predicate<Stack> containedStacks(Component component,Tag value,
            Function<String,Set<Integer>> enchantmentTags,Function<String,Set<Integer>> itemTags,int depth){
        if(depth>12)throw bad();
        var fields=compound(value);
        if(!Set.of("items").containsAll(fields.keySet()))throw bad();
        CollectionRule<Stack> rule=fields.containsKey("items")?
                collectionRule(fields.get("items"),v->nestedItem(v,enchantmentTags,itemTags,depth)):null;
        return stack->{
            var actual=ITEMS.effective(stack,component);
            java.util.Collection<Stack> contents;
            if(actual instanceof ScalarItemStacks.ContainerValue box)contents=box.occupied().values();
            else if(actual instanceof ScalarItemStacks.BundleValue bundle)contents=bundle.contents();
            else return false;
            return rule==null||rule.holds(contents);
        };
    }
    private static Predicate<Stack> nestedItem(Tag value,Function<String,Set<Integer>> enchantmentTags,
                                                Function<String,Set<Integer>> itemTags,int depth){
        if(depth>12)throw bad();
        var fields=compound(value);
        if(!Set.of("items","count","components","predicates").containsAll(fields.keySet()))throw bad();
        var rules=new ArrayList<Predicate<Stack>>();
        if(fields.containsKey("items")){
            var raw=fields.get("items");
            var ids=new java.util.HashSet<Integer>();
            if(raw instanceof StringTag id&&id.value().startsWith("#")){
                ids.addAll(itemTags.apply(qualify(id.value().substring(1))));
                if(ids.stream().anyMatch(i->i<0||i>=ITEMS.itemCount()))throw bad();
            }else for(var ref:raw instanceof ListTag?list(raw):List.of(raw)){
                if(!(ref instanceof StringTag key)||key.value().startsWith("#"))throw bad();
                ids.add(StockItemData.id(qualify(key.value())));
            }
            var members=Set.copyOf(ids);rules.add(stack->members.contains(stack.item()));
        }
        if(fields.containsKey("count")){var bounds=range(fields.get("count"));rules.add(stack->bounds.holds(stack.count()));}
        if(fields.containsKey("components"))
            compound(fields.get("components")).forEach((key,raw)->rules.add(valueTest(qualify(key),raw,false,enchantmentTags,itemTags,depth)));
        if(fields.containsKey("predicates"))for(var entry:compound(fields.get("predicates")).entrySet()){
            String name=qualify(entry.getKey());var raw=entry.getValue();
            if(PARTIAL.contains(name)){
                if(name.equals(COUNT))throw bad(); // count belongs to the item predicate, not its component map
                rules.add(valueTest(name,raw,true,enchantmentTags,itemTags,depth));
            }else{
                var type=COMPONENTS.get(name);
                // Native AnyValue for a known saved non-predicate component.
                if(type==null||!ANY_NESTED.contains(type)||!compound(raw).isEmpty())throw bad();
                rules.add(stack->ITEMS.effective(stack,type)!=null);
            }
        }
        return stack->{for(var rule:rules)if(!rule.test(stack))return false;return true;};
    }
    private static String plain(Tag raw){if(raw instanceof StringTag text)return text.value();throw bad();}
    private static Tag styled(Tag raw){
        var parsed=BlockSavedText.read(raw);if(parsed.tag()==null||parsed.error()!=null)throw bad();
        return parsed.tag();
    }
    private static Predicate<Tag> page(Tag raw){
        var expected=styled(raw);
        return actual->StockComponentEquality.texts(styled(actual),expected);
    }
    private static Predicate<Stack> writableBook(Tag value){
        var fields=compound(value);
        if(!Set.of("pages").containsAll(fields.keySet()))throw bad();
        CollectionRule<ScalarItemStacks.BookText> pages=fields.containsKey("pages")?
                collectionRule(fields.get("pages"),raw->{String text=plain(raw);return p->text.equals(p.raw());}):null;
        return stack->ITEMS.effective(stack,Component.WRITABLE_BOOK) instanceof ScalarItemStacks.WritableBook book
                &&(pages==null||pages.holds(book.pages()));
    }
    private static Predicate<Stack> writtenBook(Tag value){
        var fields=compound(value);
        if(!Set.of("pages","author","title","generation","resolved").containsAll(fields.keySet()))throw bad();
        String title=fields.containsKey("title")?plain(fields.get("title")):null,author=fields.containsKey("author")?plain(fields.get("author")):null;
        var generation=fields.containsKey("generation")?range(fields.get("generation")):IntRange.ANY;
        Boolean resolved=fields.containsKey("resolved")?flag(fields.get("resolved")):null;
        CollectionRule<Tag> pages=fields.containsKey("pages")?collectionRule(fields.get("pages"),StockItemTest::page):null;
        return stack->{
            var actual=ITEMS.effective(stack,Component.WRITTEN_BOOK);
            if(actual instanceof ScalarItemStacks.WrittenBook book)
                return (title==null||title.equals(book.title().raw()))&&(author==null||author.equals(book.author()))&&
                        generation.holds(book.generation())&&(resolved==null||resolved==book.resolved())&&
                        (pages==null||pages.holds(book.pages().stream().<Tag>map(p->new StringTag(p.raw())).toList()));
            if(actual instanceof StockBookCodec.StyledBook book)
                return (title==null||title.equals(book.title().raw()))&&(author==null||author.equals(book.author()))&&
                        generation.holds(book.generation())&&(resolved==null||resolved==book.resolved())&&
                        (pages==null||pages.holds(book.pages().stream().map(StockBookCodec.Page::raw).toList()));
            return false;
        };
    }
    private static Predicate<Stack> lock(Map<String,Tag> fields){
        var test=StockItemLock.fromFields(fields);
        if(test==null)throw bad();
        return test::matches;
    }
    private static void validateExact(String name,Tag value){
        var c=COMPONENTS.get(name);
        if(c==null||!EXACT.contains(c))throw bad();
        switch(c){
            case CUSTOM_NAME,ITEM_NAME -> validateText(value);
            case LORE -> {for(var line:list(value))validateText(line);}
            case CUSTOM_DATA -> compound(value);
            case DAMAGE,REPAIR_COST -> {var n=number(value);if(n==null||n<0)throw bad();}
            case MAX_DAMAGE -> {var n=number(value);if(n==null||n<1)throw bad();}
            case MAX_STACK_SIZE -> {var n=number(value);if(n==null||n<1||n>99)throw bad();}
            default -> throw bad();
        }
    }
    private static void validateText(Tag value){
        try{
            var text=BlockSavedText.read(value);
            if(text.tag()==null||text.error()!=null)throw bad();
        }catch(UnsupportedOperationException unsupported){throw bad();}
    }
    private static void validatePartial(String name,Tag value,int depth){
        if(depth>12)throw bad();
        if(name.equals("minecraft:custom_data")){customData(value);return;}
        var fields=compound(value);
        switch(name){
            case "minecraft:damage" -> {
                if(!Set.of("damage","durability").containsAll(fields.keySet()))throw bad();
                for(var bound:fields.values())validateRange(bound);
            }
            default -> throw bad();
        }
    }
    private static CompoundTag customData(Tag raw){
        if(raw instanceof StringTag text){
            var value=calcite.world.CommandSnbtPrefix.read(text.value(),0).orElseThrow(StockItemTest::bad);
            if(value.end()!=text.value().length()||value.value()==null)throw bad();
            raw=value.value();
        }
        if(raw instanceof CompoundTag fields)return fields;
        throw bad();
    }
    private static void validateRange(Tag raw){
        if(number(raw)!=null)return;
        var fields=compound(raw);
        if(!Set.of("min","max").containsAll(fields.keySet()))throw bad();
        Integer low=number(fields.get("min")),high=number(fields.get("max"));
        if(fields.containsKey("min")&&low==null||fields.containsKey("max")&&high==null||low!=null&&high!=null&&low>high)throw bad();
    }
    private static Integer number(Tag raw){
        return switch(raw){
            case ByteTag n->(int)n.value();case ShortTag n->(int)n.value();case IntTag n->n.value();
            case LongTag n->(int)n.value();case FloatTag n->(int)n.value();case DoubleTag n->(int)n.value();
            case null,default->null;
        };
    }
    private static Map<String,Tag> compound(Tag raw){if(raw instanceof CompoundTag c)return c.children();throw bad();}
    private static List<Tag> list(Tag raw){
        if(raw instanceof ListTag l)return l.elements().stream().map(BlockSavedText::unwrap).toList();
        throw bad();
    }
    private static String qualify(String name){return name.indexOf(':')<0?"minecraft:"+name:name;}
    private static String identifier(CommandReader r){
        space(r);int start=r.at;String id=r.identifier();
        if(start==r.at)throw bad();return id;
    }
    private static boolean take(CommandReader r,char c){
        space(r);if(r.peek()!=c)return false;r.at++;return true;
    }
    private static void space(CommandReader r){while(r.more()&&Character.isWhitespace(r.peek()))r.at++;}
    private static IllegalArgumentException bad(){return new IllegalArgumentException("unsupported stock item predicate");}
}
