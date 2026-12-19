package calcite.world;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Detached cave/canyon stage, running through the same material and fresh aquifer pipeline. */
public final class CarverTerrain {
    static final class Invalid extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final String group;
        Invalid(String group,IllegalArgumentException cause) { super(cause); this.group=group; }
    }

    private static final NoiseTerrain.Level BELOW_ZERO=new NoiseTerrain.Level(-64,64);
    private final long seed;
    private final CarverAssets assets;
    private final SurfaceTerrain surface;
    private final CarverProviders.Bounds bounds;
    private final ClimateBiomeSource.Resolver climate;
    private final List<CarvingGeometry.Carver> fixed;
    private final Map<String,CarvingGeometry.Carver> references=new HashMap<>();
    private final Map<String,List<CarvingGeometry.Carver>> biomeLists=new HashMap<>();

    public CarverTerrain(SurfaceAssets surfaces,CarverAssets assets,String settings,long seed,ClimateBiomeSource source,
                         Object rule,Object custom) {
        this.seed=seed; this.assets=assets;
        var shape=surfaces.readSettings(settings);
        bounds=new CarverProviders.Bounds(shape.minY(),shape.height(),shape.sea());
        climate=source.resolver(new ClimateRouter(settings,seed));
        try { surface=new SurfaceTerrain(surfaces,settings,seed,source,rule); }
        catch(IllegalArgumentException bad) { throw new Invalid("rule",bad); }
        try { fixed=custom==null?null:assets.list(custom,references); }
        catch(IllegalArgumentException bad) { throw new Invalid("carvers",bad); }
    }

    public NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level) {
        return chunk(cx,cz,level,level,false);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.DensityAdjustment adjustment) {
        return chunk(cx,cz,level,level,false,adjustment);
    }

    NoiseTerrain.Chunk decorationChunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.DensityAdjustment adjustment,
                                       SurfaceTerrain.QuartLookup quartLookup) {
        return surface.chunk(cx,cz,level,level,()->new SurfaceTerrain.CarvePlan(
                CarvingGeometry.generate(seed,cx,cz,level,bounds,false,this::carvers),assets.uncarvable()),adjustment,quartLookup);
    }

    public NoiseTerrain.Chunk retrogen(int cx,int cz,NoiseTerrain.Level level,ChunkRetrogen saved) {
        return saved.apply(level,chunk(cx,cz,BELOW_ZERO,level,true));
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,boolean upgrading) {
        return chunk(cx,cz,level,biomeLevel,upgrading,null);
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,boolean upgrading,
                                     NoiseTerrain.DensityAdjustment adjustment) {
        return surface.chunk(cx,cz,level,biomeLevel,()->new SurfaceTerrain.CarvePlan(
                CarvingGeometry.generate(seed,cx,cz,level,bounds,upgrading,this::carvers),assets.uncarvable()),adjustment);
    }

    private List<CarvingGeometry.Carver> carvers(int x,int z) {
        if(fixed!=null) return fixed;
        String biome=climate.biomeAtQuart((x<<4)>>2,0,(z<<4)>>2);
        return biomeLists.computeIfAbsent(biome,key->assets.forBiome(key,references));
    }
}
