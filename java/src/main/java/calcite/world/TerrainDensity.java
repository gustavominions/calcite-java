package calcite.world;

/** The built-in fresh-world density and preliminary surface fields, before aquifers and material selection. */
public final class TerrainDensity {
    private static final int FINAL=6, SURFACE=7;
    static final int BARRIER=8, FLOODEDNESS=9, SPREAD=10, LAVA=11, EXCLUSION=12, AQUIFER_SURFACE=13;
    private final ClimateRouter graph;
    private volatile SharedSurfaceLevels sharedBulkLevels;

    SharedSurfaceLevels sharedBulkLevels() {
        var levels=sharedBulkLevels;
        if(levels!=null) return levels;
        synchronized(this) {
            if(sharedBulkLevels==null) sharedBulkLevels=new SharedSurfaceLevels();
            return sharedBulkLevels;
        }
    }

    public TerrainDensity(String settings,long seed) { graph=new ClimateRouter(settings,seed,true); }
    TerrainDensity(String settings,long seed,boolean legacyOverride) { graph=new ClimateRouter(settings,seed,true,legacyOverride); }

    boolean legacyRandom() { return graph.legacyRandom(); }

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

    int stockSkyTop(ClimateRouter.Context c,int bx,int bz,int low,int high,int minimum){
        return graph.stockSkyTop(c,bx,bz,low,high,minimum);
    }

    float[] stockColumnMaterialPrefix(ClimateRouter.Context context,TerrainNoise.Volume v,TerrainAquifer aquatic){
        return aquatic.ownsColumnCut(this,v)
                ?graph.stockColumnMaterialPrefix(context,v,aquatic.skyAbove()):null;
    }

    float[] densityForBaseTerrain(ClimateRouter.Context context,TerrainNoise.Volume v) {
        // Native generation accepts some whole packed-int coordinates beyond the public sampling border.
        // The caller has already checked the bounded aquifer grid, and Volume caps the sample count.
        return volumeUnchecked(context,v,FINAL);
    }

    int highestBaseTerrain(ClimateRouter.Context context,TerrainNoise.Volume whole,StockBulkRoot.MaterialMatch match){
        return graph.terrainHighest(context,FINAL,whole,match);
    }

    NativeNoiseLayers.Inventory nativeNoiseLayers(boolean aquifer){return graph.nativeNoiseLayers(aquifer);}
    NativeNoiseLayers.Construction nativeNoiseConstruction(boolean aquifer){return graph.nativeNoiseConstruction(aquifer);}
    NativeNoiseLayers.Construction nativeNoiseConstruction(boolean aquifer,boolean seededAquifer){return graph.nativeNoiseConstruction(aquifer,seededAquifer);}
    NativeStockCornerText.Generated nativeCornerText(NativeTerrainCorners.Layout grid,NativeNoiseLayers.Mapping bound,boolean aquifer){return graph.nativeCornerText(grid,bound,aquifer);}
    NativeStockCornerText.Generated nativeCornerText(NativeTerrainCorners.Layout grid,NativeNoiseLayers.Mapping bound){return graph.nativeCornerText(grid,bound);}
    java.util.List<String> nativeAquiferNoiseText(NativeNoiseLayers.Bound bound){return graph.nativeAquiferNoiseText(bound);}

    String nativeBlockText(NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill,boolean fluidFlows,boolean lavaFlows) {
        return graph.nativeBlockText(grid,fill,fluidFlows,lavaFlows);
    }


    NativeTerrainCorners cpuCornerReference(int chunkX,int chunkZ,int low,int height){
        return graph.cpuCornerReference(chunkX,chunkZ,low,height);
    }
    float[] densityForBaseTerrain(ClimateRouter.Context context,TerrainNoise.Volume v,NativeTerrainCorners given){
        if(given==null)return densityForBaseTerrain(context,v);
        float[] out=new float[v.size()];
        graph.terrainBulkVolume(context,FINAL,v,out,given);
        return out;
    }

    /** Write just the active prefix. Stock bulk samplers use the logical box, never the capacity. */
    void writeBaseTerrain(ClimateRouter.Context context,TerrainNoise.Volume v,float[] out) {
        if(out.length<v.size())throw new IllegalArgumentException("density destination too small");
        graph.terrainBulkVolume(context,FINAL,v,out);
    }

    StockFiveGrid.EarlyStats writeEarlyTiles(ClimateRouter.Context context,int bx,int low,int bz,int height,
                                                float[][] out,int[] rows,TerrainAquifer aq){
        return writeEarlyTiles(context,bx,low,bz,height,out,rows,aq,null);
    }

    StockFiveGrid.EarlyStats writeEarlyTiles(ClimateRouter.Context context,int bx,int low,int bz,int height,
                                                float[][] out,int[] rows,TerrainAquifer aq,StockEarlyDensity compact){
        return aq.ownsEarlyCut(this,bx,low,bz,height)
                ?graph.terrainEarlyTiles(context,bx,low,bz,height,out,rows,aq,compact):null;
    }

    float[] densityWithFaces(ClimateRouter.Context context,TerrainNoise.Volume v,StockCornerFaces faces) {
        float[] out=new float[v.size()];
        graph.terrainBulkVolume(context,FINAL,v,out,null,faces);
        return out;
    }

    private float[] volumeUnchecked(ClimateRouter.Context context,TerrainNoise.Volume v,int field) {
        float[] out=new float[v.size()];
        if(field==FINAL) {
            graph.terrainBulkVolume(context,field,v,out);
            return out;
        }
        int at=0;
        for(int x=0;x<v.width();x++) for(int z=0;z<v.depth();z++) for(int y=0;y<v.height();y++)
            out[at++]=graph.terrainValue(context,field,v.x()+x*v.stepX(),v.y()+y*v.stepY(),v.z()+z*v.stepZ(),true);
        return out;
    }
    // Leave room for the largest cell's corner and for end-island neighbor coordinates.
    private static void requireAxis(int min,int count,int step) {
        final int limit=30_000_000;
        if (min < -limit || (long)min+(count-1L)*step > limit)
            throw new IllegalArgumentException("terrain sample outside supported coordinate range");
    }
}
