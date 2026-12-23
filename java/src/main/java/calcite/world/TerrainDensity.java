package calcite.world;

/** The built-in fresh-world density and preliminary surface fields, before aquifers and material selection. */
public final class TerrainDensity {
    private static final int FINAL=6, SURFACE=7;
    static final int BARRIER=8, FLOODEDNESS=9, SPREAD=10, LAVA=11, EXCLUSION=12, AQUIFER_SURFACE=13;
    private final ClimateRouter graph;
    private final boolean stockOverworld;

    public TerrainDensity(String settings,long seed) {
        graph=new ClimateRouter(settings,seed,true);
        String key=ClimateRouter.qualified(settings);
        stockOverworld=key.equals("minecraft:overworld")||key.equals("minecraft:amplified");
    }
    TerrainDensity(String settings,long seed,boolean legacyOverride) {
        graph=new ClimateRouter(settings,seed,true,legacyOverride);
        stockOverworld=false;
    }

    /** The owning thread keeps one scratch context per density graph. */
    public ClimateRouter.Context context() { return graph.context(); }

    public float densityAt(ClimateRouter.Context context,int blockX,int blockY,int blockZ) {
        requireAxis(blockX,1,1); requireAxis(blockY,1,1); requireAxis(blockZ,1,1);
        return graph.terrainValue(context,FINAL,blockX,blockY,blockZ,false);
    }

    public float preliminarySurface(ClimateRouter.Context context,int blockX,int blockZ) {
        requireAxis(blockX,1,1); requireAxis(blockZ,1,1);
        return preliminaryForTerrain(context,blockX,blockZ);
    }

    // Internal generation uses the packed-int world and is not a public density volume request.
    float preliminaryForTerrain(ClimateRouter.Context context,int blockX,int blockZ) {
        return graph.terrainValue(context,SURFACE,blockX,0,blockZ,false);
    }

    /** Packed by X/Z/Y, with Y contiguous, as the original probe writes density volumes. */
    public float[] densityVolume(ClimateRouter.Context context,TerrainNoise.Volume volume) {
        return volume(context,volume,FINAL);
    }

    /** A preliminary surface is an X/Z field; each requested Y repeats that column's value. */
    public float[] preliminarySurfaceVolume(ClimateRouter.Context context,TerrainNoise.Volume volume) {
        return volume(context,volume,SURFACE);
    }

    float scalarClimateDepth(ClimateRouter.Context context,int x,int y,int z) {
        return graph.terrainValue(context,4,x,y,z,false);
    }

    float aquiferPoint(ClimateRouter.Context context,int field,int x,int y,int z) {
        return graph.terrainValue(context,field,x,y,z,false);
    }

    // Internal queries may look at neighboring quarts outside the world border.
    float aquiferVolumePoint(ClimateRouter.Context context,int field,int x,int z) {
        return graph.terrainValue(context,field,x,0,z,true);
    }

    private float[] volume(ClimateRouter.Context context,TerrainNoise.Volume v,int field) {
        requireAxis(v.x(),v.width(),v.stepX());
        requireAxis(v.y(),v.height(),v.stepY());
        requireAxis(v.z(),v.depth(),v.stepZ());
        return volumeUnchecked(context,v,field);
    }

    ClimateRouter.EndColumnSampler stockEndColumnSampler() { return graph.stockEndColumnSampler(); }

    boolean provenEndMaterialCeiling() { return graph.provenEndMaterialCeiling(); }

    float[] stockEndChunkCorners(TerrainNoise.Volume v) {
        return graph.stockEndChunkCorners(graph.context(),v);
    }

    /** The two pinned ordinary graphs, with caller-side exclusion of external blending. */
    boolean pureStockAquifer() { return stockOverworld&&graph.pureStockAquifer(); }

    OverworldDenseGrid.MaterialVolume materialForBaseTerrain(ClimateRouter.Context context,
                                                            TerrainNoise.Volume v,int skyFloor) {
        return materialForBaseTerrain(context,v,skyFloor,null);
    }
    OverworldDenseGrid.MaterialVolume materialForBaseTerrain(ClimateRouter.Context context,
                                                            TerrainNoise.Volume v,int skyFloor,TerrainAquifer aquatic) {
        return stockOverworld?graph.stockOverworldChunkMaterials(context,v,skyFloor,aquatic):null;
    }

    float[] stockColumnMaterialPrefix(ClimateRouter.Context c,TerrainNoise.Volume v,int skyFloor) {
        return stockOverworld?graph.stockColumnMaterialPrefix(c,v,skyFloor):null;
    }

    float[] densityForBaseTerrain(ClimateRouter.Context context,TerrainNoise.Volume v,boolean rawStock) {
        // Do not hoist or reorder a mixed/callback material preparation request.
        var raw=rawStock&&stockOverworld?graph.stockOverworldChunkDensity(context,v):null;
        return raw!=null?raw:densityForBaseTerrain(context,v);
    }

    float[] densityForBaseTerrain(ClimateRouter.Context context,TerrainNoise.Volume v) {
        // Native generation accepts some whole packed-int coordinates beyond the public sampling border.
        // The caller has already checked the bounded aquifer grid, and Volume caps the sample count.
        var column=stockOverworld?graph.stockOverworldColumnDensity(context,v):null;
        if(column!=null)return column;
        var end=graph.stockEndChunkDensity(context,v);
        return end!=null?end:volumeUnchecked(context,v,FINAL);
    }

    // Keep the original box and corner cache threshold: only stop querying
    // after the proved stock End material prefix. Raw density still visits all Y.
    float[] endMaterialColumnPrefix(ClimateRouter.Context context,TerrainNoise.Volume column,int height) {
        var result=new float[height];
        if(column.height()>=128)context.beginBulkCorners(column);
        try {
            for(int dy=0;dy<height;dy++)
                result[dy]=graph.terrainBulkValue(context,FINAL,column.x(),column.y()+dy,column.z(),column);
            return result;
        } finally { context.endBulkCorners(); }
    }

    private float[] volumeUnchecked(ClimateRouter.Context context,TerrainNoise.Volume v,int field) {
        float[] out=new float[v.size()];
        int at=0;
        boolean bulk = field == FINAL;
        if (bulk && v.size() >= 128) context.beginBulkCorners(v);
        try {
            for(int x=0;x<v.width();x++) for(int z=0;z<v.depth();z++) for(int y=0;y<v.height();y++)
                out[at++]=bulk
                        ?graph.terrainBulkValue(context,field,v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),v)
                        :graph.terrainValue(context,field,v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),true);
            return out;
        } finally {
            if (bulk) context.endBulkCorners();
        }
    }
    // Leave room for the largest cell's corner and for end-island neighbor coordinates.
    private static void requireAxis(int min,int count,int step) {
        final int limit=30_000_000;
        if (min < -limit || (long)min+(count-1L)*step > limit)
            throw new IllegalArgumentException("terrain sample outside supported coordinate range");
    }
}
