package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Ordered block facts and Anvil names for one generation registry. Biomes remain stock. */
public final class GeneratedBlockRegistry {
    private final ChunkProperties properties;
    private final ChunkSectionNbt.Registry names;
    private final LightStates light;
    private final boolean stockPrefix;
    private final List<State> appended;

    public GeneratedBlockRegistry(ChunkProperties properties,ChunkSectionNbt.Registry names) {
        this(properties,names,null,names==VanillaWorldRegistries.v26_4_1().blockStates(),List.of());
    }

    private GeneratedBlockRegistry(ChunkProperties properties,ChunkSectionNbt.Registry names,LightStates light,boolean stockPrefix,List<State> appended) {
        this.properties=Objects.requireNonNull(properties);
        this.names=Objects.requireNonNull(names);
        this.light=light;
        this.stockPrefix=stockPrefix;
        this.appended=List.copyOf(appended);
        if(names.size()!=properties.stateCount() || names.decode(new StringTag("minecraft:air"))!=0)
            throw new IllegalArgumentException("generated state facts and names do not match");
    }
    public ChunkProperties properties() { return properties; }
    public ChunkSectionNbt.Registry names() { return names; }

    boolean hasStockPrefix() { return stockPrefix; }

    LightStates lighting() {
        if(light==null) throw new IllegalArgumentException("generated registry lacks light facts");
        return light;
    }
    private static final class Stock {
        static final GeneratedBlockRegistry VALUE=new GeneratedBlockRegistry(
                ChunkProperties.vanilla26_4_1(),VanillaWorldRegistries.v26_4_1().blockStates(),LightStates.vanilla26_4_1(),true,List.of());
    }
    public static GeneratedBlockRegistry stock() { return Stock.VALUE; }

    /** One already-resolved state, in registry order. Its exact canonical disk name is the durable identity. */
    public record State(Tag name,ChunkProperties.CustomState facts,LightStates.CustomState light,
                        CustomBlockShape.Facts shapeOverride) {
        public State(Tag name,ChunkProperties.CustomState facts) { this(name,facts,null,null); }
        public State(Tag name,ChunkProperties.CustomState facts,LightStates.CustomState light) { this(name,facts,light,null); }
        public State { Objects.requireNonNull(name); Objects.requireNonNull(facts); }

        /** CAL-2676: initialize the supported detached generation rows from an already resolved
         * vanilla template and effective state overrides. This is not typed ABI registry admission. */
        public static State fromTemplate(Tag name,int template,TemplateSettings settings) {
            Objects.requireNonNull(settings);
            var base=ChunkProperties.vanilla26_4_1();
            Objects.checkIndex(template,base.stateCount());
            boolean air=settings.air==null?base.air(template):settings.air;
            boolean ticking=settings.randomTicks!=null?settings.randomTicks:
                    settings.randomTickCallback||settings.weathers||base.ticking(template);
            boolean fluid=settings.fluid==null?base.fluid(template):settings.fluid;
            boolean tickingFluid=settings.fluid==null&&base.tickingFluid(template);
            // states_table: explicit solidity is checked first, even when a shape is
            // empty or a state replaceable. This is not the geometrical legacy-solid test.
            boolean motion=settings.solid!=null?settings.solid:
                    !Boolean.TRUE.equals(settings.replaceable)&&(settings.collision!=null?
                        !settings.collision.isEmpty():base.height(template,WorldChunk.Heightmap.OCEAN_FLOOR.mask()));
            var shape=CustomBlockShape.derive(settings.collision,settings.support,settings.solid);
            return new State(name,new ChunkProperties.CustomState(air,ticking,fluid,tickingFluid,motion),
                    new LightStates.CustomState(template,settings.opacity,settings.emission,settings.occludes,settings.shapeOccludes),shape);
        }
    }

    /** Null settings inherit, including collision/support; empty shape explicitly replaces it.
     * Fluid represents presence of the resolved fluid, not registration of its numeric ID.
     * The explicit detached light table supports inherited template faces, opacity/emission, and native shape flags. */
    public record TemplateSettings(Boolean air,Boolean randomTicks,Boolean fluid,Boolean solid,
                                   Boolean replaceable,List<CustomBlockShape.Box> collision,
                                   List<CustomBlockShape.Box> support,Integer opacity,Integer emission,
                                   boolean randomTickCallback,boolean weathers,Boolean occludes,Boolean shapeOccludes) {
        public TemplateSettings(Boolean air,Boolean randomTicks,Boolean fluid,Boolean solid,
                                Boolean replaceable,List<CustomBlockShape.Box> collision,List<CustomBlockShape.Box> support,
                                Integer opacity,Integer emission,boolean randomTickCallback,boolean weathers){
            this(air,randomTicks,fluid,solid,replaceable,collision,support,opacity,emission,randomTickCallback,weathers,null,null);
        }
        public TemplateSettings {
            if(collision!=null) collision=List.copyOf(collision);
            if(support!=null) support=List.copyOf(support);
        }
        public static TemplateSettings inherited() {
            return new TemplateSettings(null,null,null,null,null,null,null,null,null,false,false);
        }
    }

    /** Explicit geometry/support metadata retained by the generated registry in state-ID order.
     * Null means no derived override supplied; stock/template and manually resolved states stay unchanged. */
    public CustomBlockShape.Facts shapeOverride(int state) {
        Objects.checkIndex(state,names.size());
        int offset=state-VanillaWorldRegistries.v26_4_1().blockStates().size();
        return offset>=0&&offset<appended.size()?appended.get(offset).shapeOverride():null;
    }

    /** Append canonical named states to the pinned stock registry without remapping its IDs. */
    public static GeneratedBlockRegistry withAppendedStates(List<State> ordered) {
        var stock=stock();
        var states=List.copyOf(ordered);
        if(states.isEmpty()) return stock;
        int base=stock.names.size();
        var facts=new ArrayList<ChunkProperties.CustomState>(states.size());
        var light=new ArrayList<LightStates.CustomState>();
        var ids=new HashMap<Tag,Integer>();
        for(var state:states) {
            Tag id=state.name();
            if(id instanceof CompoundTag tag) {
                var fields=tag.children();
                if(fields.size()!=2||!(fields.get("properties") instanceof CompoundTag p)||p.children().isEmpty()
                        ||p.children().values().stream().anyMatch(v->!(v instanceof StringTag)))
                    throw new IllegalArgumentException("invalid generated block state properties");
                id=fields.get("id");
            }
            if(!(id instanceof StringTag n)||!ClimateRouter.qualified(n.value()).equals(n.value())
                    ||VanillaWorldRegistries.v26_4_1().definedBlock(n.value())!=null)
                throw new IllegalArgumentException("invalid or stock generated block name");
            if(ids.putIfAbsent(state.name(),Math.addExact(base,facts.size()))!=null)
                throw new IllegalArgumentException("duplicate generated block state");
            facts.add(state.facts());
            if(state.light()!=null) light.add(state.light());
        }
        return new GeneratedBlockRegistry(stock.properties.withAppendedStates(facts),new ChunkSectionNbt.Registry() {
            public int size() { return Math.addExact(base,states.size()); }
            public Tag encode(int state) { return state<base?stock.names.encode(state):states.get(state-base).name(); }
            public int decode(Tag value) {
                Integer id=ids.get(value);
                return id==null?stock.names.decode(value):id;
            }
        },light.size()==states.size()?stock.light.withAppendedStates(light):null,true,states);
    }

    /** A resolved custom block's facts and light rows in its declared mixed-radix state order. */
    public record DeclaredBlock(GeneratedStateCodec.Schema schema,List<State> states) {
        public DeclaredBlock { Objects.requireNonNull(schema);states=List.copyOf(states); }
    }

    /** Register an already admitted block schema with its resolved facts; stock IDs remain unchanged. */
    public static GeneratedBlockRegistry withDeclaredBlocks(List<DeclaredBlock> declarations) {
        var blocks=List.copyOf(declarations);
        if(blocks.isEmpty())return stock();
        var codec=GeneratedStateCodec.withBlocks(blocks.stream().map(DeclaredBlock::schema).toList());
        var rows=new ArrayList<State>();
        int type=VanillaWorldRegistries.v26_4_1().blockTypeCount();
        for(var b:blocks) {
            int count=codec.stateCount(type),first=codec.firstState(type++);
            if(b.states().size()!=count)throw new IllegalArgumentException("declared state and fact counts differ");
            for(int i=0;i<count;i++) {
                State row=b.states().get(i);
                if(!row.name().equals(codec.encode(first+i)))throw new IllegalArgumentException("declared state and fact order differ");
                rows.add(row);
            }
        }
        var raw=withAppendedStates(rows);
        return new GeneratedBlockRegistry(raw.properties,codec,raw.light,true,raw.appended);
    }

    /** Only declared state schemas support native property and transform operations. */
    public GeneratedStateCodec stateCodec() {
        if(names instanceof GeneratedStateCodec codec)return codec;
        if(names==stock().names)return GeneratedStateCodec.stock();
        throw new IllegalStateException("generation registry has no declared state schema");
    }

    /** Read just the blocks and their current surface/floor for a generation neighbor; never requeue saved ticks. */
    public NoiseTerrain.Chunk readTerrain(ChunkNbtDocument document,NoiseTerrain.Level level) {
        return SavedTerrainColumns.terrain(document,level,this);
    }
}
