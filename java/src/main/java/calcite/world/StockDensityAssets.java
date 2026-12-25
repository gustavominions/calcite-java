package calcite.world;

import java.util.Map;

/** Density definitions from the checksum-verified local stock bundle. */
public final class StockDensityAssets {
    record Settings(boolean legacy, int minY, int height, int sea, Map<?,?> fields) {}
    private final Map<String,Object> definitions;
    private final Map<String,Object> settings;

    StockDensityAssets(Map<String,Object> definitions,Map<String,Object> settings) {
        this.definitions=Map.copyOf(definitions);
        this.settings=Map.copyOf(settings);
    }

    Object definition(String name) { return definitions.get(ClimateRouter.qualified(name)); }
    java.util.Set<String> namedFunctions() { return definitions.keySet(); }

    /** A named function in the actual selected stock noise settings, as the
     * generator's point density renderer asks for it. Unlike the legacy slice
     * API this uses that preset's noise anchors and random source. */
    public Field compilePoint(String settingsName,String name,long seed) {
        String id=ClimateRouter.qualified(name);
        if(!definitions.containsKey(id))throw new IllegalArgumentException("there's no stock density function "+id);
        var preset=settings(settingsName);
        var reader=new DensitySliceReader(Map.of("seed",Long.toString(seed),"legacy_random",preset.legacy,"cached",false),
                true,true,this,preset.minY,preset.height,preset.sea);
        return field(reader.extendedRoot(id));
    }

    Settings settings(String name) {
        Object raw=settings.get(ClimateRouter.qualified(name));
        if(raw==null) throw new UnsupportedOperationException("unknown stock noise settings "+name);
        var config=SurfaceAssets.map(raw);
        var noise=SurfaceAssets.map(config.get("noise"));
        return new Settings(Boolean.TRUE.equals(config.get("legacy_random_source")),SurfaceAssets.i(noise.get("min_y")),
                SurfaceAssets.i(noise.get("height")),SurfaceAssets.i(config.get("sea_level")),
                SurfaceAssets.map(config.get("noise_router")));
    }

    /** Compile a named stock graph once for use by detached terrain queries. */
    public Field compile(String name,long seed,boolean legacy,boolean cached) {
        var reader=new DensitySliceReader(Map.of("seed",Long.toString(seed),"legacy_random",legacy,"cached",cached),
                true,true,this,-64,384,63);
        return field(reader.extendedRoot(name));
    }

    /** Compile a field using the router's own settings, seed mode and vertical anchors. */
    public Field compileRouter(String name,String member,long seed,boolean cached) {
        var preset=settings(name);
        Object root=preset.fields.get(member);
        if(root==null) throw new UnsupportedOperationException("unknown stock noise router field "+member);
        var reader=new DensitySliceReader(Map.of("seed",Long.toString(seed),"legacy_random",preset.legacy,"cached",cached),
                true,true,this,preset.minY,preset.height,preset.sea);
        return field(reader.extendedRoot(root));
    }

    private static Field field(DirectDensitySlice.Root root) {
        return new Field(root.axes(),root.range(),root.sampler()::sample);
    }

    @FunctionalInterface public interface Sample { float at(int x,int y,int z); }
    public record Field(int axes,TerrainNoise.Range range,Sample sample) {}
}
