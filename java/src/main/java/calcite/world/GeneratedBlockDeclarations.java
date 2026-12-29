package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Detached block declaration compiler for the supported generated-registry facts.
 * Native read_states applies effective overrides in list order, then state_templates
 * selects the vanilla template by exact shared property names/values. Does not admit
 * a plugin or silently implement unsupported live block behavior.
 */
public final class GeneratedBlockDeclarations {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final int BASE=STOCK.blockStates().size();
    private static final Set<String> STATE_FIELDS=Set.of("air","random_ticks","fluid","fluid_level","solid","replaceable",
            "collision","support","opacity","light","shown","occludes","shape_occludes");
    private static final Set<String> BLOCK_FIELDS=Set.of("template","properties","default","states","turned",
            "left_right","front_back","callbacks","weathers","item","block_entity");
    private static final List<String> CALLBACKS=List.of("neighbor","tick","random_tick","use","break","place","remove",
            "shape","inside","land","step_on","fall_on","projectile","minecart","neighbor_changed_entity",
            "before_break","drops","pick","open");

    public record Definition(String name,CompoundTag fields) {
        public Definition{Objects.requireNonNull(name);Objects.requireNonNull(fields);}
    }
    /** Passive predicate overrides after native declaration merge. Null inherits the template.
     * Fluid bits use the stock Facts byte layout (source bit, ID, amount). */
    public record PredicateOverrides(Boolean replaceable,Integer fluidBits) {
        public PredicateOverrides {
            if(fluidBits!=null&&fluidBits!=0) {
                int bits=fluidBits,id=(bits>>>4)&7,amount=bits&15;
                if(bits<0||bits>255||id<1||id>2||amount<1||amount>8||((bits&128)!=0&&amount!=8))
                    throw new IllegalArgumentException("invalid bound stock fluid bits");
            }
        }
    }

    /** Exact custom state template IDs in registry order, also used natively by spawn_templates. */
    public record Bound(GeneratedBlockRegistry registry,List<Integer> templates,Map<String,String> blockItems,
                        Map<String,Integer> callbacks,Map<String,String> blockEntities,List<Integer> shownStates,
                        List<PredicateOverrides> predicateOverrides) {
        public Bound(GeneratedBlockRegistry registry,List<Integer> templates,Map<String,String> blockItems,
                     Map<String,Integer> callbacks,Map<String,String> blockEntities,List<Integer> shownStates) {
            this(registry,templates,blockItems,callbacks,blockEntities,shownStates,List.of());
        }
        public Bound(GeneratedBlockRegistry registry,List<Integer> templates,Map<String,String> blockItems,Map<String,Integer> callbacks) {
            this(registry,templates,blockItems,callbacks,Map.of(),templates);
        }
        public Bound(GeneratedBlockRegistry registry,List<Integer> templates,Map<String,String> blockItems,
                     Map<String,Integer> callbacks,Map<String,String> blockEntities) {
            this(registry,templates,blockItems,callbacks,blockEntities,templates);
        }
        public Bound {
            Objects.requireNonNull(registry);templates=List.copyOf(templates);blockItems=Map.copyOf(blockItems);
            callbacks=Map.copyOf(callbacks);blockEntities=Map.copyOf(blockEntities);shownStates=List.copyOf(shownStates);predicateOverrides=List.copyOf(predicateOverrides);
            if(!predicateOverrides.isEmpty()&&predicateOverrides.size()!=templates.size())
                throw new IllegalArgumentException("predicate override count differs");
            if(registry.names().size()!=BASE+templates.size())throw new IllegalArgumentException("template count differs");
            if(shownStates.size()!=templates.size()||shownStates.stream().anyMatch(id->id<0||id>=BASE))
                throw new IllegalArgumentException("shown state count or stock IDs differ");
        }
        public int template(int state){Objects.checkIndex(state,registry.names().size());return state<BASE?state:templates.get(state-BASE);}
        /** The requested stock representation, not an approval or physics receipt. */
        public int shown(int state){Objects.checkIndex(state,registry.names().size());return state<BASE?state:shownStates.get(state-BASE);}
    }

    private record Settings(Boolean air,Boolean randomTicks,Integer fluid,Integer fluidLevel,Boolean solid,Boolean replaceable,
                            List<CustomBlockShape.Box> collision,List<CustomBlockShape.Box> support,Integer opacity,Integer light,
                            String shown,Boolean occludes,Boolean shapeOccludes) {
        Settings merge(Settings over) {
            return new Settings(prefer(over.air,air),prefer(over.randomTicks,randomTicks),prefer(over.fluid,fluid),
                    over.fluid!=null?over.fluidLevel:prefer(over.fluidLevel,fluidLevel),
                    prefer(over.solid,solid),prefer(over.replaceable,replaceable),prefer(over.collision,collision),
                    prefer(over.support,support),prefer(over.opacity,opacity),prefer(over.light,light),prefer(over.shown,shown),
                    prefer(over.occludes,occludes),prefer(over.shapeOccludes,shapeOccludes));
        }
        GeneratedBlockRegistry.TemplateSettings effective(boolean callback,boolean weather) {
            return new GeneratedBlockRegistry.TemplateSettings(air,randomTicks,fluid==null?null:fluid!=0,solid,replaceable,collision,support,
                    opacity,light,callback,weather,occludes,shapeOccludes);
        }
        PredicateOverrides predicateOverrides() {
            if(fluid==null)return new PredicateOverrides(replaceable,null);
            if(fluid==0)return new PredicateOverrides(replaceable,0);
            int n=fluidLevel==null?0:fluidLevel;
            return new PredicateOverrides(replaceable,(fluid<<4)|(n==0?128|8:n<8?8-n:8));
        }
    }
    private record Override(Map<String,Tag> when,Settings settings) {}
    private static <T> T prefer(T next,T previous){return next!=null?next:previous;}

    public static Bound bind(List<Definition> declarations) {
        var given=List.copyOf(declarations);
        var schemas=given.stream().map(d->GeneratedStateCodec.Schema.fromDefinition(d.name(),d.fields())).toList();
        var codec=GeneratedStateCodec.withBlocks(schemas);
        var all=new ArrayList<GeneratedBlockRegistry.DeclaredBlock>();
        var templates=new ArrayList<Integer>();
        var shownStates=new ArrayList<Integer>();
        var predicates=new ArrayList<PredicateOverrides>();
        var blockItems=new LinkedHashMap<String,String>();
        var blockEntities=new LinkedHashMap<String,String>();
        var callbackFlags=new LinkedHashMap<String,Integer>();
        int type=STOCK.blockTypeCount();
        for(int d=0;d<given.size();d++) {
            var declaration=given.get(d);var fields=declaration.fields().children();
            for(String key:fields.keySet())if(!BLOCK_FIELDS.contains(key)&&!STATE_FIELDS.contains(key))
                throw new UnsupportedOperationException("unbound block declaration field "+key);
            var base=settings(fields);
            // Native client_states checks base shown syntax with no inherited
            // values, even if every state later overrides it.
            if(base.shown()!=null)StockChunkBlockView.matchingState(new StringTag(declaration.name()),base.shown());
            var overrides=overrides(fields);
            int flags=callbacks(fields);callbackFlags.put(declaration.name(),flags);
            boolean callback=(flags&4)!=0,weather=optionalId(fields,"weathers")!=null;
            String item=optionalId(fields,"item");if(item!=null)blockItems.put(declaration.name(),item);
            // Retain the named association for the detached recipient type view.
            // The generated facts still do not create custom block entities or tickers.
            String blockEntity=optionalId(fields,"block_entity");if(blockEntity!=null)blockEntities.put(declaration.name(),blockEntity);
            String template=optionalId(fields,"template");
            // Native template_state falls back to stone where the template isn't a vanilla block.
            var block=STOCK.definedBlock(template==null?"minecraft:stone":template);
            if(block==null)block=STOCK.definedBlock("minecraft:stone");
            int count=codec.stateCount(type),first=codec.firstState(type++);
            var states=new ArrayList<GeneratedBlockRegistry.State>(count);
            for(int i=0;i<count;i++) {
                int state=first+i;
                Settings effective=base;
                for(var over:overrides)if(matches(codec,state,over.when()))effective=effective.merge(over.settings());
                int inherited=templateState(codec,state,block);
                templates.add(inherited);
                predicates.add(effective.predicateOverrides());
                shownStates.add(effective.shown()==null?inherited:
                        StockChunkBlockView.matchingState(codec.encodeFull(state),effective.shown()));
                states.add(GeneratedBlockRegistry.State.fromTemplate(codec.encode(state),inherited,effective.effective(callback,weather)));
            }
            all.add(new GeneratedBlockRegistry.DeclaredBlock(schemas.get(d),states));
        }
        return new Bound(GeneratedBlockRegistry.withDeclaredBlocks(all),templates,blockItems,callbackFlags,blockEntities,shownStates,predicates);
    }

    private static boolean matches(GeneratedStateCodec codec,int state,Map<String,Tag> when) {
        for(var pair:when.entrySet()) {
            String want=valueText(pair.getValue());
            String have=codec.propertyValue(state,pair.getKey());
            if(have==null)throw new IllegalArgumentException("there's no property "+pair.getKey());
            if(!have.equals(want))return false;
        }
        return true;
    }

    /** Different from with_properties_of: native matched_state uses exact names even with different value sets. */
    private static int templateState(GeneratedStateCodec codec,int state,VanillaWorldRegistries.Block template) {
        var props=template.props();
        int[] indices=template.indices(template.defaultOffset());
        int offset=0;
        for(int p=0;p<props.length;p++) {
            var property=props[p];
            String value=codec.propertyValue(state,property.name());
            if(value!=null) {
                // index_of, not the integer-property parser (e.g. custom "+01" does not match "1").
                for(int v=0;v<property.options().length;v++)if(property.options()[v].equals(value)){
                    indices[p]=v;break;
                }
            }
            offset=offset*property.options().length+indices[p];
        }
        return template.first()+offset;
    }

    private static List<Override> overrides(Map<String,Tag> fields) {
        if(!fields.containsKey("states"))return List.of();
        if(!(fields.get("states") instanceof ListTag list))throw new IllegalArgumentException("states isn't a list");
        var result=new ArrayList<Override>();
        for(Tag value:list.elements()) {
            if(!(value instanceof CompoundTag row))throw new IllegalArgumentException("a state override isn't a compound");
            var map=row.children();
            for(String key:map.keySet())if(!key.equals("when")&&!STATE_FIELDS.contains(key))
                throw new UnsupportedOperationException("unbound state override field "+key);
            Map<String,Tag> when=Map.of();
            if(map.containsKey("when")) {
                if(!(map.get("when") instanceof CompoundTag condition))throw new IllegalArgumentException("when isn't a compound");
                // Native NBT compound lookup iterates JavaHashMap key order.
                when=Collections.unmodifiableMap(new HashMap<>(condition.children()));
            }
            result.add(new Override(when,settings(map)));
        }
        return List.copyOf(result);
    }

    private static String valueText(Tag value) {
        if(value instanceof StringTag text)return text.value();
        if(value instanceof IntTag integer)return Integer.toString(integer.value());
        if(value instanceof ByteTag bool)return bool.value()!=0?"true":"false";
        throw new IllegalArgumentException("a property's value isn't a string");
    }

    private static Settings settings(Map<String,Tag> fields) {
        Integer fluid=null;String name=optionalId(fields,"fluid");
        if(name!=null) {
            // Only stock fluid IDs are bound at this detached facts boundary.
            // In a generation with no custom fluids, native fluid_bits treats unknown names as empty.
            fluid=switch(name){case "minecraft:water"->1;case "minecraft:lava"->2;default->0;};
        }
        String shown=null;
        if(fields.containsKey("shown")){
            if(!(fields.get("shown") instanceof StringTag text))throw new IllegalArgumentException("shown isn't a string");
            shown=text.value();
        }
        return new Settings(bool(fields,"air"),bool(fields,"random_ticks"),fluid,level(fields,"fluid_level"),bool(fields,"solid"),
                bool(fields,"replaceable"),boxes(fields,"collision"),boxes(fields,"support"),
                level(fields,"opacity"),level(fields,"light"),shown,bool(fields,"occludes"),bool(fields,"shape_occludes"));
    }

    private static Number number(Tag t) {
        if(t instanceof ByteTag v)return v.value();if(t instanceof ShortTag v)return v.value();
        if(t instanceof IntTag v)return v.value();if(t instanceof LongTag v)return v.value();
        if(t instanceof FloatTag v)return v.value();if(t instanceof DoubleTag v)return v.value();
        return null;
    }
    private static Number requiredNumber(Tag t,String key) {
        Number value=number(t);
        if(value==null)throw new IllegalArgumentException(key+" isn't a number");
        return value;
    }
    private static Integer level(Map<String,Tag> fields,String key) {
        if(!fields.containsKey(key))return null;
        int level=requiredNumber(fields.get(key),key).intValue();
        if(level<0||level>15)throw new IllegalArgumentException(key+" isn't from 0 to 15");
        return level;
    }
    private static Boolean bool(Map<String,Tag> fields,String key) {
        if(!fields.containsKey(key))return null;
        return requiredNumber(fields.get(key),key).doubleValue()!=0d;
    }
    private static String optionalId(Map<String,Tag> fields,String key) {
        if(!fields.containsKey(key))return null;
        if(!(fields.get(key) instanceof StringTag text))throw new IllegalArgumentException(key+" isn't an ID");
        String value=text.value();int colon=value.indexOf(':');
        String namespace=colon<=0?"minecraft":value.substring(0,colon),path=colon<0?value:value.substring(colon+1);
        if(namespace.equals("..")||!namespace.matches("[a-z0-9_.-]*")||!path.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException(key+" isn't an ID");
        return namespace+":"+path;
    }
    private static int callbacks(Map<String,Tag> fields) {
        if(!fields.containsKey("callbacks"))return 0;
        if(!(fields.get("callbacks") instanceof ListTag list))throw new IllegalArgumentException("callbacks isn't a list");
        int flags=0;
        for(Tag t:list.elements()) {
            if(!(t instanceof StringTag name)||!CALLBACKS.contains(name.value()))throw new IllegalArgumentException("unknown block callback "+t);
            flags|=1<<CALLBACKS.indexOf(name.value());
        }
        return flags;
    }
    private static List<CustomBlockShape.Box> boxes(Map<String,Tag> fields,String key) {
        if(!fields.containsKey(key))return null;
        if(!(fields.get(key) instanceof ListTag list))throw new IllegalArgumentException(key+" isn't a list of boxes");
        var result=new ArrayList<CustomBlockShape.Box>();
        for(Tag row:list.elements()) {
            var coords=new ArrayList<Double>();
            if(row instanceof ByteArrayTag a)for(byte n:a.value())coords.add((double)n);
            else if(row instanceof IntArrayTag a)for(int n:a.value())coords.add((double)n);
            else if(row instanceof LongArrayTag a)for(long n:a.value())coords.add((double)n);
            else if(row instanceof ListTag a)for(Tag n:a.elements()){
                Number value=number(n);if(value!=null)coords.add(value.doubleValue());
            }
            else throw new IllegalArgumentException("a box of "+key+" isn't a list of 6 numbers");
            if(coords.size()!=6)throw new IllegalArgumentException("a box of "+key+" doesn't have 6 numbers");
            result.add(new CustomBlockShape.Box(coords.get(0)/16d,coords.get(1)/16d,coords.get(2)/16d,
                    coords.get(3)/16d,coords.get(4)/16d,coords.get(5)/16d));
        }
        return List.copyOf(result);
    }
}
