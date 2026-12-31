package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static calcite.world.WorldChunk.Heightmap.*;

/** FlatLevelGeneratorSettings and the layers used before and after decoration adjustment. */
public final class FlatWorldSettings {
    static final int MAX_HEIGHT = 4064; // DimensionType.Y_SIZE
    public record Layer(int height, String block) {
        public Layer {
            if (height < 0 || height > MAX_HEIGHT) throw new IllegalArgumentException("invalid flat layer height");
            Objects.requireNonNull(block);
        }
    }

    /** A deferred layer is placed at the top-layer modification step if the position is air. */
    public record Fill(int height, int state) {}

    private final int[] layers;
    private final String biome;
    private final Object overrides;
    private final boolean features, lakes;

    public FlatWorldSettings(List<Layer> layers, String biome, Object structureOverrides,
                             boolean features, boolean lakes) {
        Objects.requireNonNull(layers);
        this.biome=ClimateRouter.qualified(Objects.requireNonNull(biome));
        var registry=VanillaWorldRegistries.v26_4_1();
        registry.biomes().decode(new calcite.wire.NbtCodec.StringTag(this.biome));
        this.overrides=copyHolder(structureOverrides);
        this.features=features;
        this.lakes=lakes;
        int length=0;
        for(var layer:layers) {
            length=Math.addExact(length,layer.height());
            if(length>MAX_HEIGHT) throw new IllegalArgumentException("flat layers exceed supported world height");
        }
        this.layers=new int[length];
        int at=0;
        for(var layer:layers) {
            int state=registry.blockStates().decode(new calcite.wire.NbtCodec.StringTag(layer.block()));
            Arrays.fill(this.layers,at,at+layer.height(),state);
            at+=layer.height();
        }
    }

    /** Read a new world's JsonOps generator-settings, rejecting a partial result. */
    public static FlatWorldSettings read(Object raw) {
        return FlatSettingsCodec.json(raw).requireSettings();
    }

    /** Read the saved compound without discarding NBT number or array types. */
    public static FlatWorldSettings readSaved(calcite.wire.NbtCodec.Tag raw) {
        return FlatSettingsCodec.saved(raw).requireSettings();
    }

    public String biome() { return biome; }
    public boolean lakes() { return lakes; }
    public boolean voidGen() { return Arrays.stream(layers).allMatch(s->s==0); }
    public boolean decorates() { return features&&(!voidGen()||biome.equals("minecraft:the_void")); }
    /** Native flat_gen.varies: explicit empty overrides differ from missing overrides. */
    public boolean varies(boolean structures) {
        if (structures && !(overrides instanceof List<?> list && list.isEmpty())) return true;
        if (lakes || decorates()) return true;
        for (Fill fill : fillLayers()) if (fill.state() != 0) return true;
        return false;
    }
    public int spawnHeight(NoiseTerrain.Level level) { return level.minY()+Math.min(level.height(),layers.length); }

    public int[] originalLayers() { return layers.clone(); }

    /** The structure registry supplies tag expansion. Missing or invalid overrides select all sets. */
    public List<String> structureSets(List<String> registered, Function<String,List<String>> tags) {
        var all=List.copyOf(registered);
        if(overrides==null) return all;
        try {
            List<?> values=overrides instanceof List<?> list?list:List.of(overrides);
            var selected=new java.util.HashSet<String>();
            for(Object value:values) {
                if(!(value instanceof String name)) return all;
                if(name.startsWith("#")) {
                    if(values.size()!=1) return all;
                    var expanded=tags.apply(ClimateRouter.qualified(name.substring(1)));
                    if(expanded==null) return all;
                    for(String id:expanded) selected.add(ClimateRouter.qualified(id));
                } else selected.add(ClimateRouter.qualified(name));
            }
            if(!all.containsAll(selected)) return all;
            return all.stream().filter(selected::contains).toList();
        } catch(IllegalArgumentException invalid) { return all; }
    }

    /** Before adjustment structures see every layer. After it, nonblocking layers are deferred. */
    public int[] adjustedLayers() {
        var properties=ChunkProperties.vanilla26_4_1();
        int[] adjusted=layers.clone();
        for(int i=0;i<adjusted.length;i++)
            if(!properties.height(adjusted[i],MOTION_BLOCKING.mask())) adjusted[i]=0;
        return adjusted;
    }

    public List<Fill> fillLayers() {
        var properties=ChunkProperties.vanilla26_4_1();
        var fills=new ArrayList<Fill>();
        for(int i=0;i<layers.length;i++)
            if(!properties.height(layers[i],MOTION_BLOCKING.mask())) fills.add(new Fill(i,layers[i]));
        return List.copyOf(fills);
    }

    /** Only the ordinary stock fixed-plains snow-layer cut verified by
     * the native first/later scheduler receipt gains the live phase.
     * Other flat settings retain the existing adjusted cohort path. */
    boolean stockInitialSnowLayerPhase(){
        if(features||lakes||!biome.equals("minecraft:plains"))return false;
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var tag=(java.util.function.Function<String,Integer>)name->reg.decode(new calcite.wire.NbtCodec.StringTag("minecraft:"+name));
        int snow=tag.apply("snow"),bedrock=tag.apply("bedrock"),grass=tag.apply("grass_block");
        if(layers.length<3||layers[0]!=bedrock||layers[layers.length-2]!=grass||layers[layers.length-1]!=snow)return false;
        var simple=java.util.Set.of(bedrock,tag.apply("stone"),tag.apply("dirt"),grass);
        for(int i=0;i<layers.length-1;i++)if(!simple.contains(layers[i]))return false;
        return true;
    }

    NoiseTerrain.Column column(NoiseTerrain.Level level, boolean adjusted) {
        var p=ChunkProperties.vanilla26_4_1();
        return new FlatTerrain(level.minY(),level.height(),adjusted?adjustedLayers():layers,
                s->p.height(s,MOTION_BLOCKING.mask()),s->p.height(s,OCEAN_FLOOR_WG.mask()),
                s->p.height(s,WORLD_SURFACE_WG.mask()),!adjusted).column();
    }

    public NoiseTerrain.Chunk terrain(NoiseTerrain.Level level, boolean adjusted) {
        var p=ChunkProperties.vanilla26_4_1();
        return new FlatTerrain(level.minY(),level.height(),adjusted?adjustedLayers():layers,
                s->p.height(s,MOTION_BLOCKING.mask()),s->p.height(s,OCEAN_FLOOR_WG.mask()),
                s->p.height(s,WORLD_SURFACE_WG.mask()),!adjusted).filled();
    }

    private static Object copyHolder(Object value) {
        return value instanceof List<?> list?java.util.Collections.unmodifiableList(new ArrayList<>(list)):value;
    }
}
