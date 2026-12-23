package calcite.wire;

import calcite.wire.NbtCodec.*;
import calcite.world.StockItemData;
import calcite.data.JsonReader.NumberToken;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Detached item predicate. Its saved compound is also its network representation. */
public final class StockItemLock implements ScalarItemStacks.Value {
    private static final Limits WIRE=new Limits(24,2048,64<<10,512);
    private final CompoundTag predicate;
    // The lock/loot predicate is immutable. Resolve its component IDs and text codec once,
    // then compare the stack's effective values directly on the common match path.
    private final Map<ScalarItemStacks.Component,Tag> exact;

    public StockItemLock(String name) {
        if(name!=null && !ScalarItemStacks.itemLiteralAllowed(name))
            throw new IllegalArgumentException("stock lock name outside bounds");
        predicate=name==null?new CompoundTag(Map.of()):new CompoundTag(Map.of("components",
                new CompoundTag(Map.of("minecraft:custom_name",new StringTag(name)))));
        exact=compileExact(predicate);
    }
    private StockItemLock(CompoundTag predicate,boolean checked) { this.predicate=predicate;exact=compileExact(predicate); }
    public CompoundTag saved() { return predicate; }
    public String name() {
        if(predicate.children().get("components") instanceof CompoundTag components
                && components.children().size()==1
                && components.children().get("minecraft:custom_name") instanceof StringTag text)
            return text.value();
        return null;
    }

    /** Evaluate supported exact, written-page and container predicates. Other partial forms fail closed. */
    public boolean matches(ScalarItemStacks.Stack held) {
        return matches(held,0);
    }
    private boolean matches(ScalarItemStacks.Stack held,int depth){
        if(depth>16)return false;
        var f=predicate.children();
        if(f.containsKey("predicates") && !(f.get("predicates") instanceof CompoundTag))return false;
        if(f.isEmpty())return true;
        if(held==null)return !f.containsKey("items") && !f.containsKey("components") && !f.containsKey("count")
                && !f.containsKey("predicates");
        if(f.containsKey("items")) {
            String id=ScalarItemStacks.builtin().item(held.item()).key();
            Tag items=f.get("items");
            boolean found=items instanceof StringTag s && s.value().equals(id);
            if(items instanceof ListTag l) found=l.elements().stream().anyMatch(t->t instanceof StringTag s && s.value().equals(id));
            if(!found)return false;
        }
        Tag count=f.get("count");
        if(count!=null && !inRange(held.count(),count))return false;
        if(exact==null||!exact(held))return false;
        if(f.get("predicates") instanceof CompoundTag predicates)for(var entry:predicates.children().entrySet()){
            if(!partial(entry.getKey(),entry.getValue(),held,depth))return false;
        }
        return true;
    }
    private static ScalarItemStacks.Component component(String key){
        for(var c:ScalarItemStacks.Component.values())
            if(c.key().equals(key)||c.key().substring("minecraft:".length()).equals(key))return c;
        return null;
    }
    private static Map<ScalarItemStacks.Component,Tag> compileExact(CompoundTag predicate){
        if(!(predicate.children().get("components") instanceof CompoundTag components))return Map.of();
        var plan=new java.util.EnumMap<ScalarItemStacks.Component,Tag>(ScalarItemStacks.Component.class);
        for(var e:components.children().entrySet()){
            var component=component(e.getKey());
            if(component==null)return null;
            Tag value=e.getValue();
            if(component==ScalarItemStacks.Component.CUSTOM_NAME||component==ScalarItemStacks.Component.ITEM_NAME){
                value=text(value);if(value==null)return null;
            }else if(component==ScalarItemStacks.Component.LORE){
                if(!(value instanceof ListTag list))return null;
                var lines=new ArrayList<Tag>();
                for(var line:list.elements()){
                    Tag parsed=text(calcite.command.BlockSavedText.unwrap(line));if(parsed==null)return null;
                    lines.add(parsed);
                }
                value=calcite.command.BlockSavedText.list(lines);
            }
            plan.put(component,value);
        }
        return java.util.Collections.unmodifiableMap(plan);
    }
    private boolean exact(ScalarItemStacks.Stack held){
        for(var entry:exact.entrySet()){
            var component=entry.getKey();
            var value=ScalarItemStacks.builtin().effective(held,component);
            if(value==null)return false;
            Tag actual=StockItemData.savedComponent(value),expected=entry.getValue();
            if(value instanceof ScalarItemStacks.NumberValue){
                Integer number=integer(expected);if(number!=null)expected=new IntTag(number);
            }
            if(StockComponentEquality.component(component.key(),actual,expected))continue;
            // Values admitted before this matcher existed may still carry the plain text wrapper.
            if(component==ScalarItemStacks.Component.CUSTOM_NAME||component==ScalarItemStacks.Component.ITEM_NAME){
                Tag normalized=text(actual);
                if(normalized==null||!StockComponentEquality.texts(normalized,expected))return false;
                continue;
            }
            if(component==ScalarItemStacks.Component.LORE){
                if(!(actual instanceof ListTag a)||!(expected instanceof ListTag b)||a.elements().size()!=b.elements().size())return false;
                for(int i=0;i<a.elements().size();i++)if(!sameText(calcite.command.BlockSavedText.unwrap(a.elements().get(i)),
                        calcite.command.BlockSavedText.unwrap(b.elements().get(i))))return false;
                continue;
            }
            return false;
        }
        return true;
    }
    private static Tag text(Tag value){
        try{
            var parsed=calcite.command.BlockSavedText.read(value);
            return parsed.error()==null?parsed.tag():null;
        }catch(IllegalArgumentException|UnsupportedOperationException malformed){return null;}
    }
    private static boolean sameText(Tag a,Tag b){
        Tag x=text(a),y=text(b);
        return x!=null&&y!=null&&StockComponentEquality.texts(x,y);
    }
    private static final CompoundTag EMPTY_DATA=new CompoundTag(Map.of());
    private static boolean partial(String name,Tag value,ScalarItemStacks.Stack held,int depth){
        if(name.equals("minecraft:custom_data")){
            if(value instanceof StringTag text){
                var parsed=calcite.world.CommandSnbtPrefix.read(text.value(),0);
                if(parsed.isEmpty()||parsed.orElseThrow().end()!=text.value().length())return false;
                value=parsed.orElseThrow().value();
            }
            if(!(value instanceof CompoundTag expected))return false;
            var data=ScalarItemStacks.builtin().effective(held,ScalarItemStacks.Component.CUSTOM_DATA);
            var actual=data instanceof StockItemMetadata metadata?metadata.saved():EMPTY_DATA;
            return compareNbt(expected,actual,0);
        }
        if(!(value instanceof CompoundTag fields))return false;
        var f=fields.children();
        if(name.equals("minecraft:damage")){
            if(!Set.of("damage","durability").containsAll(f.keySet()))return false;
            var items=ScalarItemStacks.builtin();
            if(!(items.effective(held,ScalarItemStacks.Component.DAMAGE) instanceof ScalarItemStacks.NumberValue damage))return false;
            int max=items.effective(held,ScalarItemStacks.Component.MAX_DAMAGE) instanceof ScalarItemStacks.NumberValue n?n.value():0;
            return (!f.containsKey("damage")||inRange(damage.value(),f.get("damage")))&&
                    (!f.containsKey("durability")||inRange(max-damage.value(),f.get("durability")));
        }
        if(name.equals("minecraft:written_book_content")){
            if(!Set.of("pages").containsAll(f.keySet()))return false;
            var book=ScalarItemStacks.builtin().effective(held,ScalarItemStacks.Component.WRITTEN_BOOK);
            if(book==null)return false;
            var pages=new ArrayList<Tag>();
            if(book instanceof ScalarItemStacks.WrittenBook plain)
                plain.pages().forEach(p->pages.add(new StringTag(p.raw())));
            else if(book instanceof StockBookCodec.StyledBook styled)styled.pages().forEach(p->pages.add(p.raw()));
            else return false;
            return !f.containsKey("pages")||collection(f.get("pages"),pages,StockItemLock::sameText);
        }
        if(name.equals("minecraft:container")){
            if(!Set.of("items").containsAll(f.keySet()))return false;
            var component=ScalarItemStacks.builtin().effective(held,ScalarItemStacks.Component.CONTAINER);
            if(!(component instanceof ScalarItemStacks.ContainerValue container))return false;
            return !f.containsKey("items")||collection(f.get("items"),List.copyOf(container.occupied().values()),(p,v)->{
                if(!(p instanceof CompoundTag item)||!Set.of("items","count","components","predicates").containsAll(item.children().keySet()))return false;
                var test=fromFields(item.children());return test!=null&&test.matches(v,depth+1);
            });
        }
        return false;
    }
    /** Native NbtUtils.compareNbt subset semantics: raw types, compounds by wanted keys,
     * lists unordered but with the same empty-list and minimum-length rules.
     */
    private static boolean compareNbt(Tag expected,Tag actual,int depth){
        if(depth>16||actual==null||expected.type()!=actual.type())return false;
        if(expected instanceof CompoundTag want){
            var have=((CompoundTag)actual).children();
            if(have.size()<want.children().size())return false;
            for(var entry:want.children().entrySet())
                if(!compareNbt(entry.getValue(),have.get(entry.getKey()),depth+1))return false;
            return true;
        }
        if(expected instanceof ListTag want){
            var have=((ListTag)actual).elements();
            if(want.elements().isEmpty())return have.isEmpty();
            if(have.size()<want.elements().size())return false;
            for(var raw:want.elements()){
                var wanted=calcite.command.BlockSavedText.unwrap(raw);
                boolean found=false;
                for(var other:have)if(compareNbt(wanted,calcite.command.BlockSavedText.unwrap(other),depth+1)){found=true;break;}
                if(!found)return false;
            }
            return true;
        }
        return expected.equals(actual);
    }
    private static <T> boolean collection(Tag raw,List<T> actual,java.util.function.BiPredicate<Tag,T> matches){
        // Count with a nested predicate needs a fully validated typed test before a zero
        // result can be trusted. Until those codecs exist, only contains and size are admitted.
        if(!(raw instanceof CompoundTag fields)||!Set.of("contains","size").containsAll(fields.children().keySet()))return false;
        var f=fields.children();
        if(f.containsKey("contains")){
            if(!(f.get("contains") instanceof ListTag wanted))return false;
            for(Tag rawItem:wanted.elements()){
                Tag each=calcite.command.BlockSavedText.unwrap(rawItem);
                if(actual.stream().noneMatch(v->matches.test(each,v)))return false;
            }
        }
        return !f.containsKey("size")||inRange(actual.size(),f.get("size"));
    }
    private static Integer integer(Tag tag) {
        return switch(tag) {
            case ByteTag n -> (int)n.value();
            case ShortTag n -> (int)n.value();
            case IntTag n -> n.value();
            case LongTag n -> (int)n.value();
            case FloatTag n -> (int)n.value();
            case DoubleTag n -> (int)n.value();
            case null, default -> null;
        };
    }
    private static boolean inRange(int value,Tag range) {
        Integer exact=integer(range);
        if(exact!=null)return value==exact;
        if(!(range instanceof CompoundTag fields))return false;
        var map=fields.children();
        if(!Set.of("min","max").containsAll(map.keySet()))return false;
        Integer min=integer(map.get("min")),max=integer(map.get("max"));
        if(map.containsKey("min")&&min==null || map.containsKey("max")&&max==null)return false;
        return (min==null || value>=min) && (max==null || value<=max);
    }
    public static StockItemLock fromFields(Map<?,?> fields) {
        try {
            Tag tag=tag(fields);
            if(!(tag instanceof CompoundTag c))return null;
            var f=c.children();
            var out=new java.util.HashMap<String,Tag>();
            for(String key:List.of("items","count","components","predicates"))
                if(f.containsKey(key))out.put(key,f.get(key));
            if(f.containsKey("components") && !(f.get("components") instanceof CompoundTag)
                    || f.containsKey("predicates") && !(f.get("predicates") instanceof CompoundTag)
                    || f.containsKey("items") && !(f.get("items") instanceof StringTag || f.get("items") instanceof ListTag)
                    || f.containsKey("count") && !(integer(f.get("count"))!=null || f.get("count") instanceof CompoundTag))return null;
            if(out.containsKey("items"))out.put("items",itemReferences(out.get("items")));
            if(out.containsKey("count")) {
                Tag count=out.get("count");
                Integer exact=integer(count);
                if(exact!=null)out.put("count",new IntTag(exact));
                else if(count instanceof CompoundTag bounds) {
                    var range=new LinkedHashMap<String,Tag>();
                    for(String key:List.of("min","max"))if(bounds.children().containsKey(key)) {
                        Integer n=integer(bounds.children().get(key));
                        if(n==null)throw new IllegalArgumentException();
                        range.put(key,new IntTag(n));
                    }
                    Integer min=integer(range.get("min")),max=integer(range.get("max"));
                    if(min!=null&&max!=null) {
                        if(min>max)throw new IllegalArgumentException();
                        if(min.equals(max))out.put("count",new IntTag(min));
                        else out.put("count",new CompoundTag(range));
                    } else out.put("count",new CompoundTag(range));
                }
            }
            for(String key:List.of("components","predicates"))if(out.get(key) instanceof CompoundTag map) {
                var normalized=new java.util.HashMap<String,Tag>();
                for(var entry:map.children().entrySet())normalized.put(identifier(entry.getKey()),entry.getValue());
                out.put(key,new CompoundTag(normalized));
            }
            for(String key:List.of("components","predicates","count"))
                if(out.get(key) instanceof CompoundTag empty && empty.children().isEmpty())out.remove(key);
            return new StockItemLock(new CompoundTag(out),true);
        } catch(IllegalArgumentException invalid){return null;}
    }
    private static String identifier(String value) {
        var parsed=ScalarItemStacks.PresentationId.parse(value);
        if(parsed==null)throw new IllegalArgumentException();
        return parsed.id();
    }
    private static Tag itemReferences(Tag raw) {
        if(raw instanceof StringTag text) {
            String value=text.value();
            return new StringTag(value.startsWith("#")?"#"+identifier(value.substring(1)):identifier(value));
        }
        if(raw instanceof ListTag list) {
            var names=new ArrayList<Tag>();
            for(Tag entry:list.elements()) {
                if(!(entry instanceof StringTag text) || text.value().startsWith("#"))throw new IllegalArgumentException();
                names.add(new StringTag(identifier(text.value())));
            }
            return names.size()==1?names.getFirst():new ListTag(names.isEmpty()?0:8,names);
        }
        throw new IllegalArgumentException();
    }
    private static Tag tag(Object raw) {
        if(raw instanceof Tag t)return t;
        if(raw instanceof String s)return new StringTag(s);
        if(raw instanceof NumberToken n) {
            try{return new IntTag(Integer.parseInt(n.text()));}
            catch(NumberFormatException e){return new DoubleTag(Double.parseDouble(n.text()));}
        }
        if(raw instanceof Number n)return new IntTag(n.intValue());
        if(raw instanceof Boolean b)return new ByteTag((byte)(b?1:0));
        if(raw instanceof Map<?,?> m) {
            var fields=new LinkedHashMap<String,Tag>();
            for(var e:m.entrySet()) {
                if(!(e.getKey() instanceof String key))throw new IllegalArgumentException();
                fields.put(key,tag(e.getValue()));
            }
            return new CompoundTag(fields);
        }
        if(raw instanceof java.util.List<?> list) {
            var values=new ArrayList<Tag>();
            for(Object v:list)values.add(tag(v));
            int type=values.isEmpty()?0:values.getFirst().type();
            if(values.stream().anyMatch(v->v.type()!=type))throw new IllegalArgumentException();
            return new ListTag(type,values);
        }
        throw new IllegalArgumentException();
    }
    static StockItemLock read(PacketReader reader) throws ProtocolException {
        try {
            Tag value=NbtCodec.readNetwork(reader,WIRE);
            var lock=value instanceof CompoundTag c?fromFields(c.children()):null;
            if(lock!=null)return lock;
        } catch(IOException|IllegalArgumentException invalid) {
            throw new ProtocolException("stock lock predicate outside bounds");
        }
        throw new ProtocolException("stock lock predicate outside bounds");
    }
    void write(PacketWriter writer) throws ProtocolException {
        try {writer.raw(NbtCodec.writeNetwork(saved()));}
        catch(IOException invalid){throw new ProtocolException("cannot encode stock lock predicate");}
    }
    @Override public boolean equals(Object other){return other instanceof StockItemLock lock && StockComponentEquality.raw(predicate,lock.predicate);}
    @Override public int hashCode(){return predicate.children().keySet().hashCode();}
}
