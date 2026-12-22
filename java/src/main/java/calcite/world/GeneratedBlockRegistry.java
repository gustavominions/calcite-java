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

    public GeneratedBlockRegistry(ChunkProperties properties,ChunkSectionNbt.Registry names) {
        this(properties,names,null,names==VanillaWorldRegistries.v26_4_1().blockStates());
    }

    private GeneratedBlockRegistry(ChunkProperties properties,ChunkSectionNbt.Registry names,LightStates light,boolean stockPrefix) {
        this.properties=Objects.requireNonNull(properties);
        this.names=Objects.requireNonNull(names);
        this.light=light;
        this.stockPrefix=stockPrefix;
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
                ChunkProperties.vanilla26_4_1(),VanillaWorldRegistries.v26_4_1().blockStates(),LightStates.vanilla26_4_1(),true);
    }
    public static GeneratedBlockRegistry stock() { return Stock.VALUE; }

    /** One already-resolved state, in registry order. Its exact canonical disk name is the durable identity. */
    public record State(Tag name,ChunkProperties.CustomState facts,LightStates.CustomState light) {
        public State(Tag name,ChunkProperties.CustomState facts) { this(name,facts,null); }
        public State { Objects.requireNonNull(name); Objects.requireNonNull(facts); }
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
        },light.size()==states.size()?stock.light.withAppendedStates(light):null,true);
    }

    /** Read just the blocks and their current surface/floor for a generation neighbor; never requeue saved ticks. */
    public NoiseTerrain.Chunk readTerrain(ChunkNbtDocument document,NoiseTerrain.Level level) {
        return SavedTerrainColumns.terrain(document,level,this);
    }
}
