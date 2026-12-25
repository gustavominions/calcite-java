package calcite.plugin;

import calcite.runtime.StatisticRegistry;
import calcite.world.CommandSnbtPrefix;
import calcite.world.GeneratedStateCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static calcite.runtime.StatisticRegistry.Builtin.*;

/**
 * Detached typed declaration facts for CAL-2676. Keeps item and entity IDs in their
 * stock-prefixed, declaration order and binds supported item fields to a declared
 * block-state codec. Does not enable typed host registry admission, callback dispatch,
 * custom stack serialization or custom entity simulation in the running server.
 */
public final class TypedItemEntityRegistry {
    private static final StatisticRegistry STOCK=StatisticRegistry.VANILLA_26_4_1;
    private static final int STOCK_ITEMS=1686;
    private static final int STOCK_ENTITIES=163;
    public static final int USE_TICK=1, FINISH=2, RELEASE=4, STACKED_ON=8, STACKED_ON_ME=16, DISPENSE=32;
    public static final int ENTITY_TICK=1, ENTITY_PHYSICS=2, ENTITY_COLLIDE=4, ENTITY_INTERACT=8, ENTITY_HURT=16;
    private static final List<String> ITEM_CALLBACKS=List.of("use_tick","finish","release","stacked_on","stacked_on_me","dispense");
    private static final List<String> ENTITY_CALLBACKS=List.of("tick","physics","collide","interact","hurt");
    private static final String CUSTOM_DATA="minecraft:custom_data";

    public record Named(String name,CompoundTag definition) {
        public Named {Objects.requireNonNull(name);Objects.requireNonNull(definition);}
    }
    public record Item(int maxStack, CompoundTag defaults, String block, String base, boolean creative,
                       Integer useDuration,String craftingRemainder,boolean swings,boolean breaksBlocks,int callbacks) {
        public boolean callback(int flag){return (callbacks&flag)!=0;}
    }
    public record Held(double x,double y,double z){}
    public record Template(int id,String name,float width,float height,float eyeHeight,List<Integer> serializers) {
        public Template {serializers=List.copyOf(serializers);}
    }
    public record Entity(Template template,String display,float width,float height,float eyeHeight,String category,
                         int trackingRange,int updateInterval,boolean fireImmune,boolean summonable,
                         boolean syncVelocity,boolean noGravity,boolean noPhysics,Held held,boolean saved,
                         boolean soloRider,boolean attached,boolean pickable,boolean ignoreRiderMoves,String pickItem,int callbacks) {
        public boolean callback(int flag){return (callbacks&flag)!=0;}
    }

    private final GeneratedStateCodec states;
    private final List<Item> items;
    private final List<String> customItemNames,customEntityNames;
    private final List<Entity> entities;
    private final Map<String,Integer> itemIds,entityIds;
    private final Map<String,String> blockItems;
    private final boolean bare;

    /** Bind already admitted definitions; map of explicit block item overrides follows native block definitions. */
    public TypedItemEntityRegistry(List<Named> itemDefinitions,List<Named> entityDefinitions,
                                   GeneratedStateCodec states,Map<String,String> blockItemOverrides,boolean moddedClients) {
        this.states=Objects.requireNonNull(states);
        var itemNames=new LinkedHashMap<String,Integer>();
        var entityNames=new LinkedHashMap<String,Integer>();
        var definitions=new ArrayList<Item>();
        var mobs=new ArrayList<Entity>();
        var placements=new LinkedHashMap<String,String>();
        boolean unshown=false;
        for(var row:List.copyOf(itemDefinitions)) {
            String name=canonicalName(row.name());
            if(STOCK.builtinId(ITEM,name)>=0||itemNames.putIfAbsent(name,Math.addExact(STOCK_ITEMS,definitions.size()))!=null)
                throw new IllegalArgumentException("duplicate item "+name);
            Item item=readItem(row.definition());
            definitions.add(item);
            unshown|=item.base()==null;
            if(item.block()!=null)placements.putIfAbsent(item.block(),name);
        }
        for(var override:blockItemOverrides.entrySet())placements.put(canonicalName(override.getKey()),canonicalName(override.getValue()));
        for(var row:List.copyOf(entityDefinitions)) {
            String name=canonicalName(row.name());
            if(STOCK.builtinId(ENTITY_TYPE,name)>=0||entityNames.putIfAbsent(name,Math.addExact(STOCK_ENTITIES,mobs.size()))!=null)
                throw new IllegalArgumentException("duplicate entity type "+name);
            mobs.add(readEntity(row.definition(),moddedClients));
        }
        items=List.copyOf(definitions);customItemNames=List.copyOf(itemNames.keySet());entities=List.copyOf(mobs);
        customEntityNames=List.copyOf(entityNames.keySet());
        itemIds=Map.copyOf(itemNames);entityIds=Map.copyOf(entityNames);
        blockItems=Map.copyOf(placements);bare=unshown;
    }

    public int itemCount(){return STOCK_ITEMS+items.size();}
    public int entityCount(){return STOCK_ENTITIES+entities.size();}
    /** Durable identity of a world item; custom IDs are local to this declaration order. */
    public String itemName(int id){
        Objects.checkIndex(id,itemCount());
        return id<STOCK_ITEMS?STOCK.builtinName(ITEM,id).orElseThrow():customItemNames.get(id-STOCK_ITEMS);
    }
    public int itemId(String name){
        String canonical=identifier(name);int id=STOCK.builtinId(ITEM,canonical);
        return id>=0?id:itemIds.getOrDefault(canonical,-1);
    }
    /** Durable entity type name; a declared type ID is only local to this registry. */
    public String entityName(int id){
        Objects.checkIndex(id,entityCount());
        return id<STOCK_ENTITIES?STOCK.builtinName(ENTITY_TYPE,id).orElseThrow():customEntityNames.get(id-STOCK_ENTITIES);
    }
    public boolean declaredEntity(int id){
        Objects.checkIndex(id,entityCount());return id>=STOCK_ENTITIES;
    }
    public int entityId(String name){
        String canonical=identifier(name);int id=STOCK.builtinId(ENTITY_TYPE,canonical);
        return id>=0?id:entityIds.getOrDefault(canonical,-1);
    }
    public Item customItem(int id){return items.get(Objects.checkIndex(id-STOCK_ITEMS,items.size()));}
    public Entity customEntity(int id){return entities.get(Objects.checkIndex(id-STOCK_ENTITIES,entities.size()));}
    public boolean hasBareItems(){return bare;}
    /** A stock base must exist and cannot be air; -1 is the explicitly unshown custom case. */
    public int displayedItem(int id){String base=customItem(id).base();return base==null?-1:STOCK.builtinId(ITEM,base);}
    /** Native custom_remainder resolves only item IDs known to this generation. */
    public int craftingRemainder(int id){String left=customItem(id).craftingRemainder();return left==null?-1:itemId(left);}
    public boolean customDispensed(int id){return customItem(id).callback(DISPENSE);}
    public String customBlockItem(String block){return blockItems.get(identifier(block));}
    public int placedDefaultState(int id){
        String block=customItem(id).block();
        int type=block==null?-1:states.blockType(block);
        return type<0?-1:states.defaultState(type);
    }
    public int pickedItem(int entity){String item=customEntity(entity).pickItem();return item==null?-1:itemId(item);}

    public static Item readItem(CompoundTag definition) {
        var fields=definition.children();
        int maxStack=integer(fields,"max_stack",64);
        if(maxStack<1||maxStack>99)throw new IllegalArgumentException("max_stack "+maxStack+" isn't from 1 to 99");
        var components=new HashMap<String,Tag>();
        if(fields.containsKey("components")) {
            if(!(fields.get("components") instanceof CompoundTag given))throw new IllegalArgumentException("components isn't a compound");
            for(var e:given.children().entrySet()) {
                String name=e.getKey();
                try{name=identifier(name);}catch(IllegalArgumentException invalid) { /* native retains the unknown component key */ }
                Tag value=e.getValue();
                if(name.equals(CUSTOM_DATA)&&value instanceof StringTag text) {
                    String snbt=text.value();
                    var read=CommandSnbtPrefix.read(snbt,0).orElseThrow(()->new IllegalArgumentException("custom_data isn't SNBT for a compound"));
                    if(!(read.value() instanceof CompoundTag)||!snbt.substring(read.end()).isBlank())
                        throw new IllegalArgumentException("custom_data isn't SNBT for a compound");
                    value=read.value();
                }
                if(components.putIfAbsent(name,value)!=null)throw new IllegalArgumentException("component "+name+" is given twice");
            }
        }
        if(components.get(CUSTOM_DATA) instanceof CompoundTag tag&&tag.children().containsKey("calcite:item"))
            throw new IllegalArgumentException("custom_data can't have the key calcite:item");
        String base=optionalId(fields,"base");
        if(base!=null&&(base.equals("minecraft:air")||STOCK.builtinId(ITEM,base)<0))
            throw new IllegalArgumentException("base "+base+" isn't a vanilla item other than air");
        Integer duration=fields.containsKey("use_duration")?integer(fields,"use_duration",1):null;
        if(duration!=null&&duration<1)throw new IllegalArgumentException("use_duration isn't at least 1");
        // Native extend_items: these keys are initialized on every custom item. The declared max wins.
        components.put("minecraft:max_stack_size",new IntTag(maxStack));
        components.putIfAbsent("minecraft:enchantments",new CompoundTag(Map.of()));
        components.putIfAbsent("minecraft:repair_cost",new IntTag(0));
        components.putIfAbsent("minecraft:dispense_behavior",new StringTag("minecraft:default"));
        if(maxStack==1&&components.containsKey("minecraft:max_damage"))components.putIfAbsent("minecraft:damage",new IntTag(0));
        return new Item(maxStack,new CompoundTag(components),optionalId(fields,"block"),base,
                bool(fields,"creative",true),duration,optionalId(fields,"crafting_remainder"),
                bool(fields,"swings",true),bool(fields,"breaks_blocks",true),flags(fields,ITEM_CALLBACKS));
    }

    public static Entity readEntity(CompoundTag definition,boolean moddedClients) {
        var fields=definition.children();
        float width=floating(fields,"width",0.6f),height=floating(fields,"height",1.8f);
        float eyes=floating(fields,"eye_height",height*0.85f);
        if(!(width>=0f&&height>=0f&&Float.isFinite(width)&&Float.isFinite(height)))
            throw new IllegalArgumentException("an entity's width and height are 0 or more and finite");
        int tracking=integer(fields,"tracking_range",5),interval=integer(fields,"update_interval",3);
        if(tracking<0||interval<1)throw new IllegalArgumentException("tracking_range is at least 0 and update_interval at least 1");
        if(fields.containsKey("data")) {
            if(!(fields.get("data") instanceof ListTag data))throw new IllegalArgumentException("data isn't a list");
            // Custom synced slot codecs need a separate typed binding and wire owner.
            if(!data.elements().isEmpty())throw new UnsupportedOperationException("custom entity data codecs are not bound");
        }
        String templateName=optionalId(fields,"template");
        Template template=null;
        if(templateName!=null) {
            int id=STOCK.builtinId(ENTITY_TYPE,templateName);
            if(id<0)throw new IllegalArgumentException(templateName+" isn't a vanilla entity type");
            template=stockTemplate(id);
            if(!moddedClients&&(width!=template.width()||height!=template.height()||eyes!=template.eyeHeight()))
                throw new IllegalArgumentException("width, height and eye_height must match "+templateName+" without modded_clients");
        }
        String display=optionalId(fields,"display");
        if(display!=null&&template==null)throw new IllegalArgumentException("display requires a vanilla entity template");
        return new Entity(template,display,width,height,eyes,string(fields,"category","misc"),tracking,interval,
                bool(fields,"fire_immune",false),bool(fields,"summonable",true),bool(fields,"sync_velocity",true),
                bool(fields,"no_gravity",false),bool(fields,"no_physics",false),held(fields),
                bool(fields,"saved",true),bool(fields,"solo_rider",true),bool(fields,"attached",false),
                bool(fields,"pickable",false),bool(fields,"ignore_rider_moves",false),optionalId(fields,"pick_item"),
                flags(fields,ENTITY_CALLBACKS));
    }

    public static Template stockTemplate(int id){return Templates.VALUES.get(Objects.checkIndex(id,STOCK_ENTITIES));}
    private static final class Templates {
        static final List<Template> VALUES=load();
        private static List<Template> load() {
            try(var bytes=Objects.requireNonNull(TypedItemEntityRegistry.class.getResourceAsStream("entity-templates-26.4.1.tsv"));
                var reader=new BufferedReader(new InputStreamReader(bytes,StandardCharsets.US_ASCII))) {
                var rows=new ArrayList<Template>();
                for(String line;(line=reader.readLine())!=null;) {
                    if(line.startsWith("#"))continue;
                    String[] f=line.split("\t",-1);
                    int id=rows.size();
                    if(f.length!=6||Integer.parseInt(f[0])!=id||!STOCK.entityTypeName(id).equals(f[1]))
                        throw new IOException("entity template registry order differs");
                    var serializers=Arrays.stream(f[5].split(",")).map(Integer::parseInt).toList();
                    rows.add(new Template(id,f[1],Float.parseFloat(f[2]),Float.parseFloat(f[3]),Float.parseFloat(f[4]),serializers));
                }
                if(rows.size()!=STOCK_ENTITIES)throw new IOException("entity template count differs");
                return List.copyOf(rows);
            }catch(IOException|RuntimeException e){throw new ExceptionInInitializerError(e);}
        }
    }

    private static String canonicalName(String name){
        String full=identifier(name);
        if(!full.equals(name))throw new IllegalArgumentException("expected a canonical registry name");
        return full;
    }
    private static String identifier(String name) {
        Objects.requireNonNull(name);
        int colon=name.indexOf(':');
        String ns=colon<=0?"minecraft":name.substring(0,colon),path=colon<0?name:name.substring(colon+1);
        if(ns.equals("..")||!ns.matches("[a-z0-9_.-]*")||!path.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("invalid resource identifier "+name);
        return ns+":"+path;
    }
    private static String optionalId(Map<String,Tag> fields,String key){return fields.containsKey(key)?identifier(string(fields,key,null)):null;}
    private static String string(Map<String,Tag> fields,String key,String fallback) {
        if(!fields.containsKey(key))return fallback;
        if(fields.get(key) instanceof StringTag tag)return tag.value();
        throw new IllegalArgumentException(key+" isn't a string");
    }
    private static Number number(Tag value) {
        if(value instanceof ByteTag n)return n.value();
        if(value instanceof ShortTag n)return n.value();
        if(value instanceof IntTag n)return n.value();
        if(value instanceof LongTag n)return n.value();
        if(value instanceof FloatTag n)return n.value();
        if(value instanceof DoubleTag n)return n.value();
        return null;
    }
    private static Number requiredNumber(Map<String,Tag> fields,String key) {
        Number n=number(fields.get(key));
        if(n==null)throw new IllegalArgumentException(key+" isn't a number");
        return n;
    }
    private static int integer(Map<String,Tag> fields,String key,int fallback) {
        return fields.containsKey(key)?requiredNumber(fields,key).intValue():fallback;
    }
    private static float floating(Map<String,Tag> fields,String key,float fallback) {
        return fields.containsKey(key)?requiredNumber(fields,key).floatValue():fallback;
    }
    private static boolean bool(Map<String,Tag> fields,String key,boolean fallback) {
        return fields.containsKey(key)?requiredNumber(fields,key).doubleValue()!=0.0:fallback;
    }
    private static int flags(Map<String,Tag> fields,List<String> names) {
        if(!fields.containsKey("callbacks"))return 0;
        if(!(fields.get("callbacks") instanceof ListTag list))throw new IllegalArgumentException("callbacks isn't a list");
        int mask=0;
        for(Tag t:list.elements()) {
            if(!(t instanceof StringTag name)||!names.contains(name.value()))throw new IllegalArgumentException("unknown callback "+t);
            mask|=1<<names.indexOf(name.value());
        }
        return mask;
    }
    private static Held held(Map<String,Tag> fields) {
        if(!fields.containsKey("held"))return new Held(0,0,0);
        Tag tag=fields.get("held");var values=new ArrayList<Double>();
        if(tag instanceof ByteArrayTag bytes)for(byte n:bytes.value())values.add((double)n);
        else if(tag instanceof IntArrayTag ints)for(int n:ints.value())values.add((double)n);
        else if(tag instanceof LongArrayTag longs)for(long n:longs.value())values.add((double)n);
        else if(tag instanceof ListTag list)for(Tag item:list.elements()) {
            Number n=number(item);if(n!=null)values.add(n.doubleValue());
        }
        if(values.size()!=3||values.stream().anyMatch(v->!Double.isFinite(v)))
            throw new IllegalArgumentException("held isn't a list of 3 numbers");
        return new Held(values.get(0),values.get(1),values.get(2));
    }
}
