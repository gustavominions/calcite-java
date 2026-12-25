package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * One generation's declared block-state schema, after the pinned stock prefix.
 * Implements the native mixed-radix codec and CAL-2676 property equality/transforms.
 * This is an immutable model of admitted declarations, not a plugin admission or ABI gate.
 */
public final class GeneratedStateCodec implements ChunkSectionNbt.Registry {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int STOCK_STATES=STOCK.blockStates().size();
    private static final int STOCK_TYPES=STOCK.blockTypeCount();
    private static final int MAX_BLOCK_STATES=65536;

    /** State offsets are in name-sorted property order, last changing fastest; values retain declaration order. */
    public record Schema(String name, Map<String,List<String>> properties, Map<String,String> defaults,
                         List<Integer> turned, List<Integer> leftRight, List<Integer> frontBack) {
        public Schema {
            Objects.requireNonNull(name);
            var copy=new TreeMap<String,List<String>>();
            for(var p:properties.entrySet()) copy.put(p.getKey(),List.copyOf(p.getValue()));
            properties=Collections.unmodifiableMap(copy);
            defaults=Map.copyOf(defaults);
            turned=turned==null?null:List.copyOf(turned);
            leftRight=leftRight==null?null:List.copyOf(leftRight);
            frontBack=frontBack==null?null:List.copyOf(frontBack);
        }
        public Schema(String name,Map<String,List<String>> properties,Map<String,String> defaults) {
            this(name,properties,defaults,null,null,null);
        }

        /** Extract only the schema/default/transform fields from a native block definition compound. */
        public static Schema fromDefinition(String name,CompoundTag definition) {
            var fields=definition.children();
            var properties=new HashMap<String,List<String>>();
            if(fields.containsKey("properties")) {
                if(!(fields.get("properties") instanceof CompoundTag compound))
                    throw new IllegalArgumentException("properties isn't a compound");
                for(var p:compound.children().entrySet()) {
                    if(!(p.getValue() instanceof ListTag list))
                        throw new IllegalArgumentException("the property "+p.getKey()+" isn't a list of values");
                    properties.put(p.getKey(),list.elements().stream().map(GeneratedStateCodec::valueText).toList());
                }
            }
            var defaults=new HashMap<String,String>();
            if(fields.containsKey("default")) {
                if(!(fields.get("default") instanceof CompoundTag compound))
                    throw new IllegalArgumentException("default isn't a compound");
                compound.children().forEach((key,value)->defaults.put(key,valueText(value)));
            }
            return new Schema(name,properties,defaults,numbers(fields,"turned"),
                    numbers(fields,"left_right"),numbers(fields,"front_back"));
        }
    }

    private final VanillaWorldRegistries.Block[] added;
    private final int[][] turned,leftRight,frontBack;
    private final int[] firsts;
    private final Map<String,Integer> customTypes;
    private final int total;

    private GeneratedStateCodec(List<Schema> schemas) {
        var blocks=List.copyOf(schemas);
        added=new VanillaWorldRegistries.Block[blocks.size()];
        firsts=new int[blocks.size()];
        turned=new int[blocks.size()][];
        leftRight=new int[blocks.size()][];
        frontBack=new int[blocks.size()][];
        var types=new HashMap<String,Integer>();
        int next=STOCK_STATES;
        for(int b=0;b<blocks.size();b++) {
            var schema=blocks.get(b);
            String name=schema.name();
            if(!name.matches("[a-z0-9_.-]+:[a-z0-9/._-]+")||STOCK.definedBlock(name)!=null||
                    types.putIfAbsent(name,Math.addExact(STOCK_TYPES,b))!=null)
                throw new IllegalArgumentException("invalid or duplicate custom block "+name);
            var props=new VanillaWorldRegistries.Property[schema.properties().size()];
            int count=1,at=0,offset=0;
            for(String key:schema.defaults().keySet())
                if(!schema.properties().containsKey(key)) throw new IllegalArgumentException("there's no property "+key);
            for(var p:schema.properties().entrySet()) {
                String key=p.getKey();
                var choices=p.getValue();
                commandWord(key);
                if(choices.isEmpty())throw new IllegalArgumentException("the property "+key+" has no values");
                if(choices.size()>MAX_BLOCK_STATES/count)throw new IllegalArgumentException("more than 65536 states");
                count*=choices.size();
                var seen=new HashSet<String>();
                for(String choice:choices) {
                    commandWord(choice);
                    if(!seen.add(choice))throw new IllegalArgumentException("the property "+key+" has "+choice+" twice");
                }
                String[] values=choices.toArray(String[]::new);
                props[at++]=new VanillaWorldRegistries.Property(key,values,numericStart(values));
                // A declared default is an exact name, not Integer.parseInt; omitted choices start at zero.
                int index=schema.defaults().containsKey(key)?choices.indexOf(schema.defaults().get(key)):0;
                if(index<0)throw new IllegalArgumentException(schema.defaults().get(key)+" isn't a value of "+key);
                offset=offset*values.length+index;
            }
            firsts[b]=next;
            added[b]=new VanillaWorldRegistries.Block(name,next,offset,props);
            turned[b]=transforms(schema.turned(),"turned",count);
            leftRight[b]=transforms(schema.leftRight(),"left_right",count);
            frontBack[b]=transforms(schema.frontBack(),"front_back",count);
            next=Math.addExact(next,count);
        }
        total=next;
        customTypes=Map.copyOf(types);
    }

    private static final class StockHolder { static final GeneratedStateCodec INSTANCE=new GeneratedStateCodec(List.of()); }
    public static GeneratedStateCodec stock(){return StockHolder.INSTANCE;}
    public static GeneratedStateCodec withBlocks(List<Schema> schemas){
        return schemas.isEmpty()?stock():new GeneratedStateCodec(schemas);
    }

    private static String valueText(Tag value) {
        if(value instanceof StringTag s)return s.value();
        if(value instanceof IntTag i)return Integer.toString(i.value());
        if(value instanceof ByteTag b)return b.value()!=0?"true":"false";
        throw new IllegalArgumentException("a property's value isn't a string");
    }

    private static List<Integer> numbers(Map<String,Tag> fields,String key) {
        if(!fields.containsKey(key))return null;
        Tag tag=fields.get(key);
        if(tag instanceof IntArrayTag ints)return Arrays.stream(ints.value()).boxed().toList();
        if(!(tag instanceof ListTag list))throw new IllegalArgumentException(key+" isn't a list of numbers");
        var result=new ArrayList<Integer>(list.elements().size());
        for(Tag t:list.elements()) {
            if(t instanceof ByteTag v)result.add((int)v.value());
            else if(t instanceof ShortTag v)result.add((int)v.value());
            else if(t instanceof IntTag v)result.add(v.value());
            else if(t instanceof LongTag v)result.add((int)v.value());
            else if(t instanceof FloatTag v)result.add((int)v.value());
            else if(t instanceof DoubleTag v)result.add((int)v.value());
            else throw new IllegalArgumentException("one of "+key+" isn't a number");
        }
        return result;
    }

    private static void commandWord(String text) {
        if(!text.matches("[a-zA-Z0-9_.+\\-]+"))
            throw new IllegalArgumentException("invalid property word "+text);
    }

    private static Integer numericStart(String[] values) {
        try {
            int first=Integer.parseInt(values[0]);
            for(int i=0;i<values.length;i++)
                if(!values[i].equals(Long.toString((long)first+i)))return null;
            if((long)first+values.length-1>Integer.MAX_VALUE)
                throw new IllegalArgumentException("property values count up past "+Integer.MAX_VALUE);
            return first;
        } catch(NumberFormatException notNumeric){return null;}
    }

    private static int[] transforms(List<Integer> offsets,String key,int count) {
        if(offsets==null)return null;
        if(offsets.size()!=count)throw new IllegalArgumentException(key+" has "+offsets.size()+" numbers, not one for each of the "+count+" states");
        int[] table=new int[count];
        for(int i=0;i<count;i++) {
            int to=offsets.get(i);
            if(to<0||to>=count)throw new IllegalArgumentException(key+" has "+to+", which isn't from 0 to "+(count-1));
            table[i]=to;
        }
        return table;
    }

    @Override public int size(){return total;}
    public int blockTypeCount(){return STOCK_TYPES+added.length;}

    public int blockType(int state) {
        Objects.checkIndex(state,total);
        if(state<STOCK_STATES)return STOCK.blockType(state);
        int index=Arrays.binarySearch(firsts,state);
        return STOCK_TYPES+(index>=0?index:-2-index);
    }

    public int blockType(String name) {
        String key=ClimateRouter.qualified(name);
        int stock=STOCK.blockTypeId(key);
        return stock>=0?stock:customTypes.getOrDefault(key,-1);
    }

    private VanillaWorldRegistries.Block block(int type) {
        Objects.checkIndex(type,blockTypeCount());
        return type<STOCK_TYPES?STOCK.definitionAt(type):added[type-STOCK_TYPES];
    }
    public String blockName(int type){return block(type).name();}
    public int firstState(int type){return block(type).first();}
    public int stateCount(int type){return (type+1==blockTypeCount()?total:firstState(type+1))-firstState(type);}
    public int defaultState(int type){var b=block(type);return b.first()+b.defaultOffset();}

    @Override public Tag encode(int state) {
        if(state<STOCK_STATES)return STOCK.blockStates().encode(state);
        var b=block(blockType(state));
        if(state==b.first()+b.defaultOffset())return new StringTag(b.name());
        return encodeFull(state);
    }

    public CompoundTag encodeFull(int state) {
        var b=block(blockType(state));
        var tags=new HashMap<String,Tag>();
        tags.put("id",new StringTag(b.name()));
        if(b.props().length!=0) {
            int[] indices=b.indices(state-b.first());
            var properties=new HashMap<String,Tag>();
            // Same last-to-first insertion and Java HashMap bucket order as the stock disk codec.
            for(int i=b.props().length-1;i>=0;i--) {
                var p=b.props()[i];
                properties.put(p.name(),new StringTag(p.options()[indices[i]]));
            }
            tags.put("properties",new CompoundTag(properties));
        }
        return new CompoundTag(tags);
    }

    @Override public int decode(Tag tag) {
        Tag id=tag,properties=null;
        if(tag instanceof CompoundTag compound) {
            id=compound.children().get("id");
            properties=compound.children().get("properties");
        }
        if(!(id instanceof StringTag name))throw new IllegalArgumentException("block state's id must be a string");
        int type=blockType(name.value());
        if(type<0)throw new IllegalArgumentException("unknown block "+name.value());
        if(type<STOCK_TYPES)return STOCK.blockStates().decode(tag);
        int state=defaultState(type);
        if(properties instanceof CompoundTag values) {
            var b=block(type);
            for(var p:b.props()) {
                if(values.children().get(p.name()) instanceof StringTag requested) {
                    int choice=withProperty(state,p.name(),requested.value());
                    if(choice>=0)state=choice;
                }
            }
        }
        return state;
    }

    public String commandText(int state) {
        var b=block(blockType(state));
        if(b.props().length==0)return b.name();
        var text=new StringBuilder(b.name()).append('[');
        int[] values=b.indices(state-b.first());
        for(int i=0;i<values.length;i++) {
            if(i!=0)text.append(',');
            var p=b.props()[i];text.append(p.name()).append('=').append(p.options()[values[i]]);
        }
        return text.append(']').toString();
    }

    public String propertyValue(int state,String name) {
        var b=block(blockType(state));
        int offset=state-b.first();
        for(int i=b.props().length-1;i>=0;i--) {
            var p=b.props()[i];
            if(p.name().equals(name))return p.options()[offset%p.options().length];
            offset/=p.options().length;
        }
        return null;
    }

    /** -1 where the block has no such property or value. */
    public int withProperty(int state,String name,String value) {
        var b=block(blockType(state));
        int stride=1,offset=state-b.first();
        for(int i=b.props().length-1;i>=0;i--) {
            var p=b.props()[i];
            if(p.name().equals(name)) {
                int to=p.index(value);
                return to<0?-1:state+(to-offset%p.options().length)*stride;
            }
            stride*=p.options().length;
            offset/=p.options().length;
        }
        return -1;
    }

    /** Vanilla's property IDs are represented by the shared Property objects.
     * For a custom property only, compare exact name and value set (not value order). */
    static boolean sameProperty(VanillaWorldRegistries.Property a,boolean customA,
                                VanillaWorldRegistries.Property b,boolean customB) {
        if(a==b)return true;
        if((!customA&&!customB)||!a.name().equals(b.name())||a.options().length!=b.options().length)return false;
        var values=new HashSet<>(Arrays.asList(b.options()));
        for(String value:a.options())if(!values.contains(value))return false;
        return true;
    }

    public int copyProperties(int target,int source) {
        var from=block(blockType(source));var to=block(blockType(target));
        int[] values=from.indices(source-from.first());
        int[] indices=to.indices(target-to.first());
        for(int i=0;i<from.props().length;i++) {
            var p=from.props()[i];
            for(int j=0;j<to.props().length;j++) {
                var q=to.props()[j];
                if(!q.name().equals(p.name()))continue;
                if(p==q)indices[j]=values[i];
                else if(sameProperty(q,to.first()>=STOCK_STATES,p,from.first()>=STOCK_STATES)) {
                    // index_of is canonical name lookup, not the integer-value parser.
                    String wanted=p.options()[values[i]];
                    for(int k=0;k<q.options().length;k++)if(q.options()[k].equals(wanted)){indices[j]=k;break;}
                }
                break;
            }
        }
        int offset=0;
        for(int i=0;i<indices.length;i++)offset=offset*to.props()[i].options().length+indices[i];
        return to.first()+offset;
    }

    public int rotate(int state,int turns) {
        if(turns<0||turns>3)throw new IllegalArgumentException("invalid block rotation");
        int type=blockType(state);
        if(type<STOCK_TYPES)return StockBlockTransforms.rotate(state,turns);
        int b=type-STOCK_TYPES;
        if(turned[b]==null)return state;
        int offset=state-firsts[b];
        for(int t=0;t<turns;t++)offset=turned[b][offset];
        return firsts[b]+offset;
    }

    public int mirror(int state,int mirror) {
        if(mirror<0||mirror>2)throw new IllegalArgumentException("invalid block mirror");
        int type=blockType(state);
        if(type<STOCK_TYPES)return StockBlockTransforms.mirror(state,mirror);
        int b=type-STOCK_TYPES;
        int[] table=mirror==1?leftRight[b]:mirror==2?frontBack[b]:null;
        return table==null?state:firsts[b]+table[state-firsts[b]];
    }
}
