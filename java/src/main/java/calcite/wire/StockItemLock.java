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

    public StockItemLock(String name) {
        if(name!=null && !ScalarItemStacks.itemLiteralAllowed(name))
            throw new IllegalArgumentException("stock lock name outside bounds");
        predicate=name==null?new CompoundTag(Map.of()):new CompoundTag(Map.of("components",
                new CompoundTag(Map.of("minecraft:custom_name",new StringTag(name)))));
    }
    private StockItemLock(CompoundTag predicate,boolean checked) { this.predicate=predicate; }
    public CompoundTag saved() { return predicate; }
    public String name() {
        if(predicate.children().get("components") instanceof CompoundTag components
                && components.children().size()==1
                && components.children().get("minecraft:custom_name") instanceof StringTag text)
            return text.value();
        return null;
    }

    /** Evaluate supported exact predicates. Unknown partial predicates fail closed. */
    public boolean matches(ScalarItemStacks.Stack held) {
        var f=predicate.children();
        if(f.get("predicates") instanceof CompoundTag partial && !partial.children().isEmpty())return false;
        if(f.containsKey("predicates") && !(f.get("predicates") instanceof CompoundTag))return false;
        if(f.isEmpty())return true;
        if(held==null)return !f.containsKey("items") && !f.containsKey("components") && !f.containsKey("count");
        if(f.containsKey("items")) {
            String id=ScalarItemStacks.builtin().item(held.item()).key();
            Tag items=f.get("items");
            boolean found=items instanceof StringTag s && s.value().equals(id);
            if(items instanceof ListTag l) found=l.elements().stream().anyMatch(t->t instanceof StringTag s && s.value().equals(id));
            if(!found)return false;
        }
        Tag count=f.get("count");
        if(count!=null && !inRange(held.count(),count))return false;
        if(f.get("components") instanceof CompoundTag components) {
            for(var entry:components.children().entrySet()) {
                ScalarItemStacks.Component component=null;
                for(var c:ScalarItemStacks.Component.values()) if(c.key().equals(entry.getKey())
                        || c.key().substring("minecraft:".length()).equals(entry.getKey())) {component=c;break;}
                if(component==null)return false;
                var value=ScalarItemStacks.builtin().item(held.item()).defaults().get(component);
                for(var change:held.patch()) if(change.component()==component)value=change.value();
                if(value==null)return false;
                Tag actual=StockItemData.savedComponent(value);
                Tag expected=entry.getValue();
                if(component==ScalarItemStacks.Component.CUSTOM_NAME) {
                    actual=plainText(actual);
                    expected=plainText(expected);
                } else if(value instanceof ScalarItemStacks.NumberValue) {
                    Integer number=integer(expected);
                    if(number!=null)expected=new IntTag(number);
                }
                if(!same(actual,expected))return false;
            }
        }
        return true;
    }
    private static Tag plainText(Tag value) {
        if(value instanceof CompoundTag c && c.children().size()==1 && c.children().get("text") instanceof StringTag s)
            return s;
        return value;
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
        Integer min=integer(map.get("min")),max=integer(map.get("max"));
        if(map.containsKey("min")&&min==null || map.containsKey("max")&&max==null)return false;
        return (min==null || value>=min) && (max==null || value<=max);
    }
    private static boolean same(Tag a,Tag b) {
        if(a instanceof IntArrayTag x && b instanceof IntArrayTag y)return java.util.Arrays.equals(x.value(),y.value());
        if(a instanceof ByteArrayTag x && b instanceof ByteArrayTag y)return java.util.Arrays.equals(x.value(),y.value());
        if(a instanceof LongArrayTag x && b instanceof LongArrayTag y)return java.util.Arrays.equals(x.value(),y.value());
        if(a instanceof CompoundTag x && b instanceof CompoundTag y) {
            if(!x.children().keySet().equals(y.children().keySet()))return false;
            return x.children().keySet().stream().allMatch(k->same(x.children().get(k),y.children().get(k)));
        }
        if(a instanceof ListTag x && b instanceof ListTag y) {
            if(x.elements().size()!=y.elements().size())return false;
            for(int i=0;i<x.elements().size();i++)if(!same(x.elements().get(i),y.elements().get(i)))return false;
            return true;
        }
        return java.util.Objects.equals(a,b);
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
    @Override public boolean equals(Object other){return other instanceof StockItemLock lock && same(predicate,lock.predicate);}
    @Override public int hashCode(){return predicate.children().keySet().hashCode();}
}
