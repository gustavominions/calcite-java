package calcite.world;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
    // Only the explicit CPU reference owns retained origin paths. A normal
    // short-lived chunk/cohort still uses the existing scalar mask owner.
    private CarvingGeometry.RecordedPaths referencePaths;
    private final Map<String,CarvingGeometry.Carver> references=new HashMap<>();
    private final Map<String,List<CarvingGeometry.Carver>> biomeLists=new HashMap<>();
    private record MaskKey(int x,int z,NoiseTerrain.Level level,boolean upgrading) {}
    // A worker can revisit a column for decoration or a repeated terrain request.
    // Masks are immutable once generated and independent of structure density.
    private final Map<MaskKey,CarvingGeometry.Mask> masks=new LinkedHashMap<>(64,0.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<MaskKey,CarvingGeometry.Mask> eldest) {
            return size()>256;
        }
    };

    public CarverTerrain(SurfaceAssets surfaces,CarverAssets assets,String settings,long seed,ClimateBiomeSource source,
                         Object rule,Object custom) {
        this(surfaces,assets,settings,seed,source,rule,custom,null);
    }
    CarverTerrain(SurfaceAssets surfaces,CarverAssets assets,String settings,long seed,ClimateBiomeSource source,
                  Object rule,Object custom,NoiseTerrain.FillScratch scratch) {
        this.seed=seed; this.assets=assets;
        var shape=surfaces.readSettings(settings);
        bounds=new CarverProviders.Bounds(shape.minY(),shape.height(),shape.sea());
        climate=source.resolver(new ClimateRouter(settings,seed));
        try { surface=new SurfaceTerrain(surfaces,settings,seed,source,rule,scratch); }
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

    NoiseTerrain.Chunk chunkWithCpuReference(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.DensityAdjustment adjustment) {
        return surface.chunkWithCpuReference(cx,cz,level,()->new SurfaceTerrain.CarvePlan(
                referenceMask(cx,cz,level),assets.uncarvable()),adjustment);
    }

    NoiseTerrain.Chunk decorationChunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.DensityAdjustment adjustment,
                                       SurfaceTerrain.QuartLookup quartLookup) {
        return surface.chunk(cx,cz,level,level,()->new SurfaceTerrain.CarvePlan(
                mask(cx,cz,level,false),assets.uncarvable()),adjustment,quartLookup);
    }

    public NoiseTerrain.Chunk retrogen(int cx,int cz,NoiseTerrain.Level level,ChunkRetrogen saved) {
        return retrogen(cx,cz,level,saved,null);
    }

    /** Regenerate the below-zero range using the target chunk's old-neighborhood carving filter. */
    public NoiseTerrain.Chunk retrogen(int cx,int cz,NoiseTerrain.Level level,ChunkRetrogen saved,
                                       LegacyCarvingFilter filter) {
        if(filter!=null) filter.requireTarget(cx,cz);
        return saved.apply(level,chunk(cx,cz,BELOW_ZERO,level,true,null,filter));
    }

    /**
     * Regenerate a saved below-zero chunk using the old areas available in its neighborhood.
     * The target's own blending_data is included automatically when present.
     */
    public NoiseTerrain.Chunk retrogen(ChunkNbtDocument document,NoiseTerrain.Level level,
                                      Collection<ChunkNbtDocument> neighbors) {
        var pos=document.position();
        var documents=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var neighbor:neighbors) documents.put(neighbor.position(),neighbor);
        documents.put(pos,document);
        var old=documents.values();
        var filter=LegacyCarvingFilter.fromDocuments(pos,old);
        var blender=new LegacyTerrainBlender.Region(old,level).at(pos);
        var generated=blendedChunk(pos.x(),pos.z(),BELOW_ZERO,level,true,null,filter,blender,null);
        return ChunkRetrogen.read(document,level).apply(level,generated);
    }

    NoiseTerrain.Chunk blendedChunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.DensityAdjustment adjustment,
            LegacyCarvingFilter filter,LegacyTerrainBlender blender,SurfaceTerrain.QuartLookup quartLookup) {
        return blendedChunk(cx,cz,level,level,false,adjustment,filter,blender,quartLookup);
    }

    NoiseTerrain.Chunk blendedRetrogen(int cx,int cz,NoiseTerrain.Level level,ChunkRetrogen saved,
            NoiseTerrain.DensityAdjustment adjustment,LegacyCarvingFilter filter,LegacyTerrainBlender blender,
            SurfaceTerrain.QuartLookup quartLookup) {
        return saved.apply(level,blendedChunk(cx,cz,BELOW_ZERO,level,true,adjustment,filter,blender,quartLookup));
    }

    private NoiseTerrain.Chunk blendedChunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
            boolean upgrading,NoiseTerrain.DensityAdjustment adjustment,LegacyCarvingFilter filter,
            LegacyTerrainBlender blender,SurfaceTerrain.QuartLookup quartLookup) {
        if(filter!=null) filter.requireTarget(cx,cz);
        if(quartLookup==null) quartLookup=blender==null?climate::biomeAtQuart:(x,y,z)->blender.biomeAtQuart(x,y,z,climate);
        return surface.chunk(cx,cz,level,biomeLevel,()->new SurfaceTerrain.CarvePlan(
                mask(cx,cz,level,upgrading).filtered(filter),assets.uncarvable()),adjustment,quartLookup,
                blender==null||blender.empty()?null:blender);
    }

    /** Generate a new column with the carving filter derived from adjacent old chunks. */
    public NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,LegacyCarvingFilter filter) {
        if(filter!=null) filter.requireTarget(cx,cz);
        return chunk(cx,cz,level,level,false,null,filter);
    }

    NoiseTerrain.Chunk filteredChunk(int cx,int cz,NoiseTerrain.Level level,
                                     NoiseTerrain.DensityAdjustment adjustment,LegacyCarvingFilter filter) {
        if(filter!=null) filter.requireTarget(cx,cz);
        return chunk(cx,cz,level,level,false,adjustment,filter);
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,boolean upgrading) {
        return chunk(cx,cz,level,biomeLevel,upgrading,null);
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,boolean upgrading,
                                     NoiseTerrain.DensityAdjustment adjustment) {
        return chunk(cx,cz,level,biomeLevel,upgrading,adjustment,null);
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,boolean upgrading,
                                     NoiseTerrain.DensityAdjustment adjustment,LegacyCarvingFilter filter) {
        return surface.chunk(cx,cz,level,biomeLevel,()->new SurfaceTerrain.CarvePlan(
                mask(cx,cz,level,upgrading).filtered(filter),assets.uncarvable()),adjustment);
    }

    private CarvingGeometry.Mask mask(int x,int z,NoiseTerrain.Level level,boolean upgrading) {
        var key=new MaskKey(x,z,level,upgrading);
        return masks.computeIfAbsent(key,k->CarvingGeometry.generate(seed,k.x(),k.z(),k.level(),bounds,k.upgrading(),this::carvers));
    }

    private CarvingGeometry.Mask referenceMask(int x,int z,NoiseTerrain.Level level){
        if(fixed!=null)return mask(x,z,level,false);
        if(referencePaths==null)referencePaths=new CarvingGeometry.RecordedPaths(seed,bounds,this::carvers);
        return referencePaths.generate(x,z,level,false);
    }

    private List<CarvingGeometry.Carver> carvers(int x,int z) {
        if(fixed!=null) return fixed;
        String biome=climate.biomeAtQuart((x<<4)>>2,0,(z<<4)>>2);
        return biomeLists.computeIfAbsent(biome,key->assets.forBiome(key,references));
    }
}
