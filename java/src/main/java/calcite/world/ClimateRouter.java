package calcite.world;

import calcite.data.JsonReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

/** Pinned base-pack climate fields sampled at blocks or climate quarts. Not a terrain column generator. */
public final class ClimateRouter {
    public record Target(long temperature, long humidity, long continentalness, long erosion, long depth, long weirdness) {
        public long coordinate(int axis) {
            return switch (axis) {
                case 0 -> temperature;
                case 1 -> humidity;
                case 2 -> continentalness;
                case 3 -> erosion;
                case 4 -> depth;
                case 5 -> weirdness;
                case 6 -> 0L;
                default -> throw new IndexOutOfBoundsException(axis);
            };
        }
    }
    @FunctionalInterface interface Sampler { float sample(Context c, int x, int y, int z); }

    /** Optional legacy terrain blending at block coordinates. */
    public interface BlendAccess {
        float alpha(int blockX, int blockZ);
        float offset(int blockX, int blockZ);
        float density(int blockX, int blockY, int blockZ, float input);
    }

    /** A sampling thread owns its own context. Context values are never shared across routers. */
    public static final class Context {
        private final ClimateRouter router;
        private final int[] generation, x, y, z;
        private final float[] results;
        private final boolean[] volumeValues, bulkValues;
        private boolean isVolume;
        private boolean fiveGridCorners;
        private StockSkyColumns skyColumns;
        // The pure XZ elevation remains on the existing axis-broadcast owner.
        private final StockCaveDensity.Elevation caveElevation=(x,y,z)->call(243,x,y,z);
        private TerrainNoise.Volume bulk;
        private StockCornerGrid.Scope corners;
        private StockAxisFields.Scope axes;
        private StockBulkRoot.Scratch bulkScratch;
        private StockFiveGrid.BoundMemo earlyBoundMemo;
        private DensityBlended.VolumeLoan earlyBlended;
        private StockCaveDensity.VolumeScratch caveVolumeScratch;
        StockCaveDensity.ShallowCounts caveShallowCounts(){
            return caveVolumeScratch==null?new StockCaveDensity.ShallowCounts(0,0,0):caveVolumeScratch.shallowCounts();
        }
        NoiseLattice.CellCounts caveCellCounts(){
            return caveVolumeScratch==null?new NoiseLattice.CellCounts(0,0,0):caveVolumeScratch.noise.cellCounts();
        }
        NoiseLattice.VectorCounts caveVectorCounts(){
            return caveVolumeScratch==null?new NoiseLattice.VectorCounts(0,0,0):caveVolumeScratch.noise.vectors();
        }
        private BlendAccess blendAccess;
        private int epoch;
        private final StockFindTop.Source findTopNodes=this::call;
        private final StockShiftedXz.Offsets shiftOffsets=this::call;
        private StockShiftedXz.Cell[] shiftMemo;
        private float[] findTopScratch;
        private Context(ClimateRouter router, int nodes) {
            this.router = router;
            generation = new int[nodes]; x = new int[nodes]; y = new int[nodes]; z = new int[nodes];
            results = new float[nodes]; volumeValues = new boolean[nodes]; bulkValues = new boolean[nodes];
        }
        private void begin() {
            if (++epoch == 0) {
                Arrays.fill(generation, 0);
                shiftMemo=null;
                epoch = 1;
            }
        }
        /** Install the blending data for subsequent samples, or null for stock defaults. */
        public void blendAccess(BlendAccess access) {
            blendAccess=access;
            skyColumns=null;
            // A caller may change the access between samples in the same epoch.
            begin();
        }
        float call(int node, int a, int b, int c) {
            if (generation[node] == epoch && x[node] == a && y[node] == b && z[node] == c && volumeValues[node] == isVolume && bulkValues[node] == (bulk != null))
                return results[node];
            var fn=router.functions[node];
            float v=axes!=null && isVolume && bulk==null ? axes.sample(node,a,b,c,fn,this) : fn.sample(this,a,b,c);
            generation[node]=epoch; x[node]=a; y[node]=b; z[node]=c; results[node]=v; volumeValues[node]=isVolume; bulkValues[node]=bulk!=null;
            return v;
        }
        private StockShiftedXz.Cell shiftCell(int slot) {
            if(shiftMemo==null) shiftMemo=new StockShiftedXz.Cell[router.shiftSlots];
            if(shiftMemo[slot]==null) shiftMemo[slot]=new StockShiftedXz.Cell();
            return shiftMemo[slot];
        }
        float asVolume(int node,int x,int y,int z) {
            boolean before=isVolume;
            isVolume=true;
            try { return call(node,x,y,z); }
            finally { isVolume=before; }
        }
    }

    private record Tables(Map<?,?> settings, List<?> nodes, List<?> noise, Map<?,?> tags,boolean stockTerrain) {}
    private static final class BuiltIn {
        static final Tables DATA = load("climate-router-26.4.1.json.gz");
        private static Tables load(String filename) {
            try (var resource = ClimateRouter.class.getResourceAsStream(filename);
                 var zip = new GZIPInputStream(Objects.requireNonNull(resource,"26.4.1 climate data"))) {
                byte[] data = zip.readNBytes(4 * 1024 * 1024 + 1);
                if (data.length > 4 * 1024 * 1024) throw new IOException("climate table exceeds its byte budget");
                var root = list(JsonReader.parseFrame(new String(data, StandardCharsets.UTF_8)));
                if (root.size()!=4) throw new IOException("invalid climate table");
                return new Tables((Map<?,?>)root.get(0),list(root.get(1)),list(root.get(2)),(Map<?,?>)root.get(3),
                        filename.equals("terrain-blending-26.4.1.json.gz")&&stockTerrainDigest(data));
            } catch (IOException e) {
                throw new IllegalStateException("reading pinned climate data",e);
            }
        }
    }

    /** Hardcoded cave DAG indices are admitted only for these exact decoded
     * official stock table bytes. All other data retain the graph interpreter. */
    private static boolean stockTerrainDigest(byte[] bytes){
        try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
                .equals("96acdd410dfa94246e799bd152e4f94fcda8f79e6ac6433e5d4ee04196e62935");}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static final class ClimateAxes {
        static final StockAxisFields AXES=new StockAxisFields(BuiltIn.DATA.nodes);
    }

    private static final class TerrainTables {
        static final Tables DATA = BuiltIn.load("terrain-blending-26.4.1.json.gz");
    }

    private static final class NativeNoiseOrder {
        static final Map<?,?> DATA=load();
        private static Map<?,?> load(){
            try(var resource=ClimateRouter.class.getResourceAsStream("native-noise-order-26.4.1.json.gz");
                var zip=new GZIPInputStream(Objects.requireNonNull(resource,"stock cache preparation order"))){
                byte[] bytes=zip.readNBytes(16_385);
                if(bytes.length>16_384)throw new IOException("native noise order exceeds its byte budget");
                return (Map<?,?>)JsonReader.parseFrame(new String(bytes,StandardCharsets.UTF_8));
            }catch(IOException e){throw new IllegalStateException("reading pinned native noise order",e);}
        }
    }

    private final Tables data;
    private final String setting;
    private final Sampler[] functions;
    private final TerrainNoise[] noises;
    private final int[] fields,gridSlotByNode;
    private record GridCell(int slot,int source,int x,int y,int z){}
    private final GridCell[] denseGridByNode;
    private final StockBulkRoot bulkFinal;
    private final StockFiveGrid.Plan fiveGrid;
    private StockCaveDensity stockCaves;
    private final StockAxisFields axisFields;
    private record DepthColumn(DensityGradient gradient,int horizontal){}
    private final DepthColumn depthColumn;
    private final long seed;
    private final boolean legacy;
    boolean legacyRandom() { return legacy; }
    private final WorldgenRandom.LegacyPositions previous;
    private final WorldgenRandom.XoroshiroPositions modern;
    private TerrainNoise endNoise;
    private final DensityBlended[] blendedNoises;
    private int gridSlots,shiftSlots;

    public ClimateRouter(String settings, long seed) { this(settings,seed,false); }

    ClimateRouter(String settings,long seed,boolean terrain) { this(settings,seed,terrain,null); }

    ClimateRouter(String settings,long seed,boolean terrain,Boolean legacyOverride) {
        data = terrain ? TerrainTables.DATA : BuiltIn.DATA;
        setting=qualified(settings);
        var raw = data.settings.get(setting);
        if (raw == null) throw new IllegalArgumentException("no climate settings "+settings);
        var roots = list(raw);
        this.seed = seed;
        legacy = legacyOverride!=null?legacyOverride:Boolean.TRUE.equals(roots.getFirst());
        previous = legacy ? new WorldgenRandom.Legacy(seed).forkPositional() : null;
        modern = legacy ? null : new WorldgenRandom.Xoroshiro(seed).forkPositional();
        noises = new TerrainNoise[data.noise.size()];
        functions = new Sampler[data.nodes.size()];
        blendedNoises=terrain?new DensityBlended[functions.length]:null;
        fields = new int[roots.size()-1];
        for (int i=0;i<fields.length;i++) fields[i]=integer(roots.get(i+1));
        // A topological table, so even a spline dependency can only reach an earlier node.
        gridSlotByNode=new int[functions.length];Arrays.fill(gridSlotByNode,-1);
        denseGridByNode=new GridCell[functions.length];
        for (int i=0;i<functions.length;i++){
            var node=list(data.nodes.get(i));
            if(node.getFirst().equals("grid")){
                gridSlotByNode[i]=gridSlots;
                int sx=integer(node.get(2)),sy=integer(node.get(3)),sz=integer(node.get(4));
                if(sx>1&&sy>1&&sz>1)denseGridByNode[i]=new GridCell(gridSlots,integer(node.get(1)),sx,sy,sz);
            }
            functions[i]=compile(i,node);
        }
        bulkFinal=terrain?StockBulkRoot.compile(data.nodes,fields[6]):null;
        // The native multi-grid expression is structurally recognized
        // from the actual pinned graph, not a hardcoded sampler ID.
        fiveGrid=bulkFinal!=null?StockFiveGrid.plan(data.nodes,fields[6]):null;
        axisFields=bulkFinal==null?null:new StockAxisFields(data.nodes);
        depthColumn=terrain?null:compileDepthColumn();
    }

    public Context context() { return new Context(this,functions.length); }

    /** Named stock Overworld nodes, as raw single points before climate quantization. */
    public static final class OverworldDensityPoints {
        private final ClimateRouter graph;

        public OverworldDensityPoints(long seed) {
            graph = new ClimateRouter("minecraft:overworld", seed);
        }

        public float at(String name, int x, int y, int z) {
            int field = switch (name) {
                case "minecraft:overworld/continents" -> 2;
                case "minecraft:overworld/erosion" -> 3;
                case "minecraft:overworld/ridges" -> 5;
                default -> throw new UnsupportedOperationException("density point is outside the stock loan");
            };
            return graph.terrainValue(graph.context(), field, x, y, z, false);
        }
    }

    public Target atQuart(Context context, int quartX, int quartY, int quartZ) {
        return atBlock(context,quartX<<2,quartY<<2,quartZ<<2);
    }

    /** Conservative native XZ eligibility: only literal or proven flat shifted noise roots. */
    boolean horizontalClimateRoots() {
        if(fields.length<6)return false;
        for(int axis:new int[]{0,1,2,3,5}){
            var n=list(data.nodes.get(fields[axis]));
            if(n.getFirst().equals("v"))continue;
            if(!n.getFirst().equals("n"))return false;
            if(StockShiftedXz.compile(data.nodes,integer(n.get(4)),integer(n.get(5)),
                    integer(n.get(6)),decimal(n,2),decimal(n,3),(x,z)->0f)==null)return false;
        }
        return true;
    }

    /** Native climate fill broadcasts the graph's XZ-only depth offset and
     * Y-only gradient. Recognize the exact stock add node; do not infer a
     * split from samples or enable this for a contextual terrain graph. */
    private DepthColumn compileDepthColumn(){
        var root=list(data.nodes.get(fields[4]));
        if(!root.getFirst().equals("add"))return null;
        var g=list(data.nodes.get(integer(root.get(1))));int offset=integer(root.get(2));
        if(!g.getFirst().equals("g")||integer(g.get(1))!=1||integer(g.get(6))!=0
                ||!ClimateAxes.AXES.horizontal(offset))return null;
        return new DepthColumn(DensityGradient.resolved(1,0,integer(g.get(2)),integer(g.get(3)),
                floating(g,4),floating(g,5)),offset);
    }
    boolean hasDepthColumn(){return depthColumn!=null;}
    /** The existing original offset is already in the context after a
     * full scalar climate sample. The same f32 value applies for all Y. */
    float climateDepthOffset(Context context,int qx,int qy,int qz){
        if(depthColumn==null||context.router!=this||context.blendAccess!=null||context.epoch==0||context.isVolume||context.bulk!=null)
            throw new IllegalArgumentException("unproved stock climate depth column");
        return context.call(depthColumn.horizontal,qx<<2,qy<<2,qz<<2);
    }
    float climateDepthFromOffset(float offset,int qy){
        if(depthColumn==null)throw new IllegalStateException("unproved depth column");
        return depthColumn.gradient.sample(0,qy<<2,0)+offset;
    }

    /** Native block_4x4_in's point-pure stock climate graph cut. The
     * only eligible graphs here are the ordinary pinned Overworld variants,
     * with the proved flat five channels and split raw depth add. */
    boolean stockClimateBlockEligible(){
        return data==BuiltIn.DATA&&!legacy&&depthColumn!=null&&horizontalClimateRoots()
                &&(setting.equals("minecraft:overworld")||setting.equals("minecraft:amplified")
                    ||setting.equals("minecraft:large_biomes"));
    }

    /** Each batch is one bounded private 16x16 quart-plane owner. The five
     * horizontal results are quantized once; keep the raw f32 depth offset
     * and original gradient/add/quantize order for every vertical sample.
     * No lookup table survives this source job or is used by point queries. */
    final class StockClimateBlock {
        private final long[] horizontal=new long[256*5];
        private final float[] depthOffsets=new float[256];
        private StockClimateBlock(Context context,int qx0,int qy,int qz0){
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int col=(z<<4)|x,i=col*5;
                var t=atQuart(context,qx0+x,qy,qz0+z);
                horizontal[i]=t.temperature();horizontal[i+1]=t.humidity();
                horizontal[i+2]=t.continentalness();horizontal[i+3]=t.erosion();horizontal[i+4]=t.weirdness();
                depthOffsets[col]=climateDepthOffset(context,qx0+x,qy,qz0+z);
            }
        }
        Target at(int col,int qy){
            int i=col*5;
            return new Target(horizontal[i],horizontal[i+1],horizontal[i+2],horizontal[i+3],
                    quantize(climateDepthFromOffset(depthOffsets[col],qy)),horizontal[i+4]);
        }
    }

    StockClimateBlock stockClimateBlock(Context context,int qx0,int qy,int qz0){
        if(!stockClimateBlockEligible()||context.router!=this||context.blendAccess!=null
                ||context.isVolume||context.bulk!=null)
            throw new IllegalArgumentException("unproved stock biome block graph owner");
        return new StockClimateBlock(context,qx0,qy,qz0);
    }

    /** Native find_horizontal_multi samples six point-pure stock climate
     * channels into a private plane before any last-leaf/RNG selection.
     * Preserve the compiled point bits and shared per-cell shift reads;
     * the original native volume admits those exact same point bits.
     * The job owner consumes only its freshly filled bounded prefix. */
    void stockHorizontalPlane(Context context,int qx0,int qy,int qz0,int side,float[] plane){
        if(!stockClimateBlockEligible()||context.router!=this||context.blendAccess!=null
                ||context.isVolume||context.bulk!=null||side<3||side>255
                ||(side&1)==0||plane.length<side*side*6)
            throw new IllegalArgumentException("unproved stock horizontal plane");
        int at=0,y=qy<<2;
        for(int z=0;z<side;z++)for(int x=0;x<side;x++){
            begin(context);
            int bx=(qx0+x)<<2,bz=(qz0+z)<<2;
            for(int field=0;field<6;field++)plane[at++]=context.call(fields[field],bx,y,bz);
        }
    }

    long climateDepthAtQuart(Context context,int qx,int qy,int qz) {
        begin(context);
        return quantize(context.call(fields[4],qx<<2,qy<<2,qz<<2));
    }

    public Target atBlock(Context context,int x,int y,int z) {
        begin(context);
        return new Target(quantize(context.call(fields[0],x,y,z)),quantize(context.call(fields[1],x,y,z)),
                quantize(context.call(fields[2],x,y,z)),quantize(context.call(fields[3],x,y,z)),
                quantize(context.call(fields[4],x,y,z)),quantize(context.call(fields[5],x,y,z)));
    }

    public float erosionAtBlock(Context context,int x,int y,int z) {
        begin(context);
        return context.call(fields[3],x,y,z);
    }

    float terrainValue(Context context,int field,int x,int y,int z,boolean volume) {
        begin(context);
        return volume ? context.asVolume(fields[field],x,y,z) : context.call(fields[field],x,y,z);
    }

    /** Native corner pack from the actual compiled stock input samplers.
     * Only the already-supported root DAG participates; nested grids belong
     * to their parent input's normal CPU evaluation. */
    NativeTerrainCorners cpuCornerReference(int cx,int cz,int low,int height){
        if(bulkFinal==null)throw new IllegalArgumentException("stock root has no supported corner plan");
        var bindings=new ArrayList<NativeTerrainCorners.Binding>();
        for(int node:bulkFinal.gridNodes()){
            var raw=list(data.nodes.get(node));
            if(!raw.getFirst().equals("grid")||integer(raw.get(2))!=integer(raw.get(4)))
                throw new IllegalArgumentException("unsupported stock grid shape");
            bindings.add(new NativeTerrainCorners.Binding(node,integer(raw.get(1)),gridSlotByNode[node],
                    integer(raw.get(2)),integer(raw.get(3))));
        }
        var context=context();
        return NativeTerrainCorners.capture(this,bindings,gridSlots,cx,cz,low,height,(source,x,y,z)->{
            begin(context);return context.asVolume(source,x,y,z);
        });
    }

    /** Native pre_sky_top for the authenticated stock five-grid expression.
     * Prove only a contiguous suffix above the aquifer, before evaluating
     * interpolated corners. The public raw density is never replaced. */
    int stockSkyTop(Context c,int bx,int bz,int low,int high,int minimum){
        if(c.router!=this||c.blendAccess!=null||!data.stockTerrain||legacy||fiveGrid==null
                ||(bx&15)!=0||(bz&15)!=0||(low&15)!=0||(high&15)!=0||low<-64||high>320
                ||bx< -30_000_000||bz< -30_000_000||bx>29_999_984||bz>29_999_984
                ||high-16<minimum)return high;
        // Exact decoded-table digest guards this source cut. Each main root
        // is mul(.64, blend_density, bottom slide(top slide(cave range))).
        // The shallow cave branch is min(input, entrance * 5), so only its
        // cheap upstream input needs an upper bound. Its old blended sampler
        // has the native seed-independent Fbm range.
        int body,slide,offset,jagged,factor;
        switch(fiveGrid.main()){
            case 276 -> {body=155;slide=97;offset=94;jagged=114;factor=151;}
            case 488 -> {body=473;slide=439;offset=436;jagged=449;factor=470;}
            case 557 -> {body=542;slide=439;offset=527;jagged=533;factor=539;}
            default -> {return high;}
        }
        var previous=c.axes;
        int bottom=Math.max(low,(minimum+7)&~7);
        if(bottom>=high)return high;
        try{
            begin(c);
            // Native cheap_bounds retains exact XZ fields. Borrow those
            // same 25 values in the subsequent selected corner body, for
            // this fill's context only. No cross-chunk or Y cache.
            c.axes=axisFields.scope(new TerrainNoise.Volume(5,2,5,bx,0,bz,4,8,4));
            var columns=new StockSkyColumns(body,bx,bz);
            for(int x=0;x<5;x++)for(int z=0;z<5;z++){
                int i=x*5+z,px=bx+x*4,pz=bz+z*4;
                columns.offset[i]=c.asVolume(offset,px,0,pz);
                columns.jagged[i]=c.asVolume(jagged,px,0,pz);
                columns.factor[i]=c.asVolume(factor,px,0,pz);
            }
            c.skyColumns=columns;
            double old=widenUpper(blendedNoises[156].range().max());
            if(!Double.isFinite(old))return high;
            int top=high;
            if(!skyPlane(c,bx,bz,top,columns,slide,old))return high;
            for(int y=high-8;y>=bottom;y-=8){
                if(!skyPlane(c,bx,bz,y,columns,slide,old))break;
                top=y;
            }
            // Retain whole section boundaries, including the original
            // 192-block segment split and all rare/contextual fallbacks.
            return (top+15)&~15;
        }finally{c.axes=previous;}
    }

    private boolean skyPlane(Context c,int bx,int bz,int y,StockSkyColumns columns,int slide,double old){
        // In the authenticated graph the lower slide must select the
        // upper expression exactly. No beardifier or blend is admitted.
        if(c.asVolume(96,bx,y,bz)!=1f)return false;
        float alpha=c.asVolume(slide,bx,y,bz);
        if(!Float.isFinite(alpha)||alpha<0f||alpha>1f)return false;
        if(alpha==0f)return true; // source literal -.078125 * .64
        for(int i=0;i<25;i++){
            if(!negativeSkyCorner(columns.sample(i,y),alpha,old))return false;
        }
        return true;
    }

    private static boolean negativeSkyCorner(float b,float alpha,double old){
        if(!Float.isFinite(b))return false;
        double hi=widenUpper((double)b+old);
        double lo=-widenUpper(-(double)b+old);
        if(lo< -1_000_000d||hi>=1.5625d)return false;
        // Source selector is the shallow min(input,entrance*5). Native
        // f64 widen_pair bounds the increasing upper slide and scale.
        double upper=alpha==1f?hi:widenUpper(-.078125d+widenUpper(alpha*widenUpper(hi+.078125d)));
        return widenUpper(upper*(double).64f)< -0.0001d;
    }

    /** Material-only ordinary singleton: the actual incident corners of
     * each omitted cell must satisfy the existing native sky proof. The
     * original whole volume remains the interpolation owner; retained
     * floats are real five-grid values, never placeholders for air. */
    float[] stockColumnMaterialPrefix(Context c,TerrainNoise.Volume v,int minimum){
        if(c.router!=this||c.blendAccess!=null||!data.stockTerrain||legacy||fiveGrid==null
                ||fiveGrid.main()!=557||fields[6]!=561||!StockFiveGrid.columnEligible(v)
                ||minimum>v.y()+v.height()-8)return null;
        int x0=v.x()&~3,z0=v.z()&~3;
        int nx=(v.x()==x0)?1:2,nz=(v.z()==z0)?1:2;
        int high=v.y()+v.height(),bottom=Math.max(v.y(),(minimum+7)&~7);
        if(bottom>=high)return null;
        var beforeCorners=c.corners;var beforeBulk=c.bulk;var beforeAxes=c.axes;
        var beforeSky=c.skyColumns;boolean beforeFiveGrid=c.fiveGridCorners;
        try{
            begin(c);
            c.corners=new StockCornerGrid.Scope(v,gridSlots);c.bulk=null;
            // The selected compiled grid actually reads these aligned
            // coordinates, not an unaligned singleton's X/Z plane.
            // Retain only their pure XZ fields for this call.
            c.axes=axisFields.scope(new TerrainNoise.Volume(nx,(v.height()>>3)+1,nz,x0,v.y(),z0,4,8,4));
            c.skyColumns=null;c.fiveGridCorners=true;
            double old=widenUpper(blendedNoises[156].range().max());
            if(!Double.isFinite(old))return null;
            if(!columnSkyPlane(c,x0,z0,nx,nz,high,old))return null;
            int top=high;
            for(int y=high-8;y>=bottom;y-=8){
                if(!columnSkyPlane(c,x0,z0,nx,nz,y,old))break;
                top=y;
            }
            if(top==high)return null;
            float[] prefix=new float[top-v.y()];
            StockFiveGrid.sampleColumnPrefix(fiveGrid,v,c::asVolume,prefix);
            return prefix;
        }finally{
            c.corners=beforeCorners;c.bulk=beforeBulk;c.axes=beforeAxes;
            c.skyColumns=beforeSky;c.fiveGridCorners=beforeFiveGrid;
            // Never leave a proof-specific cached scalar/volume sample.
            begin(c);
        }
    }

    private boolean columnSkyPlane(Context c,int x0,int z0,int nx,int nz,int y,double old){
        if(c.asVolume(96,x0,y,z0)!=1f)return false;
        float alpha=c.asVolume(439,x0,y,z0);
        if(!Float.isFinite(alpha)||alpha<0f||alpha>1f)return false;
        if(alpha==0f)return true;
        for(int ix=0;ix<nx;ix++)for(int iz=0;iz<nz;iz++)
            if(!negativeSkyCorner(c.asVolume(542,x0+4*ix,y,z0+4*iz),alpha,old))return false;
        return true;
    }

    /** Exact three named stock source bodies at the 25 retained corners.
     * The graph is ((gradient + offset) + jagged) * factor, quarter_negative, *4.
     * The native zero-first multiplication semantics are preserved. */
    private static final class StockSkyColumns{
        private static final DensityGradient DEPTH=DensityGradient.resolved(1,0,-64,320,1.5f,-1.5f);
        final int body,bx,bz;
        final float[] offset=new float[25],jagged=new float[25],factor=new float[25];
        StockSkyColumns(int body,int bx,int bz){this.body=body;this.bx=bx;this.bz=bz;}
        int index(int x,int z){
            int a=x-bx,b=z-bz;
            return (a&3)==0&&(b&3)==0&&a>=0&&a<=16&&b>=0&&b<=16?(a>>2)*5+(b>>2):-1;
        }
        float sample(int i,int y){
            float a=(DEPTH.sample(0,y,0)+offset[i])+jagged[i];
            float b=a==0f?0f:a*factor[i];
            float c=b>0f?b:b*.25f;
            return c==0f?0f:c*4f;
        }
    }

    /** Native sampler.calx widen_pair upper endpoint. */
    private static double widenUpper(double hi){
        return !Double.isFinite(hi)||Math.abs(hi)>1e30?Double.POSITIVE_INFINITY:hi+(Math.abs(hi)*1e-5+1e-6);
    }

    void terrainBulkVolume(Context context,int field,TerrainNoise.Volume box,float[] out) {
        terrainBulkVolume(context,field,box,out,null);
    }
    void terrainBulkVolume(Context context,int field,TerrainNoise.Volume box,float[] out,NativeTerrainCorners given) {
        terrainBulkVolume(context,field,box,out,given,null);
    }
    void terrainBulkVolume(Context context,int field,TerrainNoise.Volume box,float[] out,NativeTerrainCorners given,StockCornerFaces faces) {
        if(given!=null){
            if(field!=6||bulkFinal==null||context.blendAccess!=null)
                throw new IllegalArgumentException("stock given corners require unblended final density");
            given.verify(this,box);
        }
        if(context.router!=this) throw new IllegalArgumentException("sampler context belongs to another router");
        var previous=context.corners;
        var previousBox=context.bulk;
        var previousAxes=context.axes;
        var previousFiveGrid=context.fiveGridCorners;
        context.corners=context.blendAccess==null?new StockCornerGrid.Scope(box,gridSlots,given):null;
        try {
            if(field==6 && bulkFinal!=null && context.corners!=null) {
                begin(context);
                context.axes=box.size()>1?axisFields.scope(box):null;
                if(given==null&&fiveGrid!=null&&(StockFiveGrid.eligible(box)||StockFiveGrid.columnEligible(box))){
                    // Corners retain the original scalar-volume context.
                    // The fixed five-grid expression and the verified
                    // pure cave subtree avoid recursive dispatch.
                    context.bulk=null;
                    context.fiveGridCorners=true;
                    StockFiveGrid.Corner source=context::asVolume;
                    if(box.width()==16){
                        // Only the authenticated pure stock graph, no supplied or
                        // blended corners. Singleton and general raw owners stay unchanged.
                        var kept=data.stockTerrain&&!legacy?faces:null;
                        if(kept!=null)kept.bind(this,fiveGrid);
                        StockFiveGrid.sample(fiveGrid,box,source,out,kept);
                    }else StockFiveGrid.sampleColumn(fiveGrid,box,source,out);
                    return;
                }
                context.bulk=box;
                if(context.bulkScratch==null) context.bulkScratch=bulkFinal.scratch();
                StockBulkRoot.Grid grids=box.stepX()==1&&box.stepY()==1&&box.stepZ()==1&&box.width()>1&&box.height()>1&&box.depth()>1
                        ?new DenseGridSource(context):context::asVolume;
                bulkFinal.fill(grids,context.bulkScratch,box,out);
                return;
            }
            int at=0;
            for(int x=0;x<box.width();x++) for(int z=0;z<box.depth();z++) for(int y=0;y<box.height();y++)
                out[at++]=terrainBulkValue(context,field,box.x()+x*box.stepX(),box.y()+y*box.stepY(),box.z()+z*box.stepZ(),box);
        } finally {
            context.corners=previous;
            context.bulk=previousBox;
            context.axes=previousAxes;
            context.fiveGridCorners=previousFiveGrid;
        }
    }

    /** Ordinary material-only CPU cut. No public raw-density call can
     * use proved-but-unwritten output words. The explicit full lattice
     * is a bounded corner volume, not a larger public block volume. */
    StockFiveGrid.EarlyStats terrainEarlyTiles(Context context,int bx,int low,int bz,int height,float[][] out,int[] rows,TerrainAquifer aq,StockEarlyDensity compact){
        if(context.router!=this||context.blendAccess!=null||!data.stockTerrain||legacy||fiveGrid==null||!aq.ordinaryBoxProofs()
                ||(bx&15)!=0||(bz&15)!=0||(low&15)!=0||(height&15)!=0||height<=0||height>384||low<-64||low+height>320
                ||bx< -30_000_000||bz< -30_000_000||bx>29_999_984||bz>29_999_984||rows.length!=16*height)return null;
        int parts=(height+191)/192;
        if(compact==null){
            if(out.length<parts)return null;
            for(int p=0;p<parts;p++)
                if(out[p]==null||out[p].length<256*Math.min(192,height-p*192))return null;
        }else if(!compact.freshFor(height))return null;
        var whole=new TerrainNoise.Volume(5,(height>>3)+1,5,bx,low,bz,4,8,4);
        var previous=context.corners;var previousBox=context.bulk;var previousAxes=context.axes;
        var previousBlended=context.earlyBlended;
        boolean previousFiveGrid=context.fiveGridCorners;
        try{
            begin(context);
            context.corners=new StockCornerGrid.Scope(whole,gridSlots);
            context.axes=axisFields.scope(whole);context.bulk=null;context.fiveGridCorners=true;
            // Authenticated stock old blended source. A lazy local
            // full corner-volume loan follows native compiled Lerp;
            // no point, foreign grid, blended or given cut uses it.
            context.earlyBlended=DensityBlended.nativeVolumeEnabled()&&blendedNoises[156]!=null
                    ?blendedNoises[156].new VolumeLoan(whole):null;
            if(context.earlyBoundMemo==null)context.earlyBoundMemo=new StockFiveGrid.BoundMemo();
            StockFiveGrid.MainVolume mainVolume=StockCaveDensity.nativeVolumeEnabled()&&stockCaves!=null
                    ?(node,v,values,present)->remainingCaveMain(context,node,v,values,present):null;
            return StockFiveGrid.earlyFill(fiveGrid,bx,low,bz,height,context::asVolume,out,rows,aq,context.earlyBoundMemo,mainVolume,compact);
        }finally{
            context.corners=previous;context.bulk=previousBox;context.axes=previousAxes;context.fiveGridCorners=previousFiveGrid;
            context.earlyBlended=previousBlended;
        }
    }

    /** Stock main nodes are root-authenticated by the exact table digest
     * and existing five-grid/early-proof guard. This is the native
     * Choice/Select volume, followed by the original two Y-only Lerp
     * slides, neutral beard input and constant multiplication. */
    private void remainingCaveMain(Context c,int node,TerrainNoise.Volume v,float[] values,boolean[] present){
        int terrain=switch(node){case 276->157;case 488->474;case 557->543;default->-1;};
        if(terrain<0||c.router!=this||!c.fiveGridCorners||c.bulk!=null||c.blendAccess!=null
                ||!data.stockTerrain||legacy||v.width()!=5||v.depth()!=5||v.height()>49
                ||v.stepX()!=4||v.stepY()!=8||v.stepZ()!=4||values.length!=v.size()||present.length!=v.size())return;
        if(c.caveVolumeScratch==null)c.caveVolumeScratch=new StockCaveDensity.VolumeScratch();
        var s=c.caveVolumeScratch;int ny=v.height(),topNode=node==276?97:439;
        float bottomConstant=node==276?.4f:.1171875f,topConstant=-.078125f;
        for(int y=0;y<ny;y++){
            int by=v.y()+y*v.stepY();
            s.bottomAlpha[y]=c.asVolume(96,v.x(),by,v.z());
            s.topAlpha[y]=c.asVolume(topNode,v.x(),by,v.z());
        }
        int i=0;
        for(int x=0;x<5;x++)for(int z=0;z<5;z++)for(int y=0;y<ny;y++,i++){
            boolean live=!present[i]&&s.bottomAlpha[y]!=0f&&s.topAlpha[y]!=0f;
            s.active[i]=(byte)(live?1:0);
            if(live)s.terrain[i]=c.asVolume(terrain,v.x()+x*4,v.y()+y*8,v.z()+z*4);
        }
        stockCaves.fill(v,s.terrain,s.active,s.output,(x,y,z)->c.asVolume(243,x,y,z),s,StockCaveDensity.shallowMinEnabled());
        for(i=0;i<v.size();i++)if(!present[i]){
            int y=i%ny;float bottom=s.bottomAlpha[y],top=s.topAlpha[y],vMain;
            if(bottom==0f)vMain=bottomConstant;
            else{
                float a=top==0f?topConstant:top==1f?s.output[i]:topConstant+top*(s.output[i]-topConstant);
                vMain=bottom==1f?a:bottomConstant+bottom*(a-bottomConstant);
            }
            values[i]=vMain==0f?0f:vMain*.64f;present[i]=true;
        }
    }

    /** Stock base-height band evaluation with the exact original whole
     * column boundary; changing the volume per band changes interpolation
     * at singleton/aligned axes. No interval/sign approximation. */
    int terrainHighest(Context context,int field,TerrainNoise.Volume whole,StockBulkRoot.MaterialMatch match){
        if(context.router!=this||context.blendAccess!=null||whole.width()!=1||whole.depth()!=1||whole.stepY()!=1)
            throw new IllegalArgumentException("expected unblended stock column");
        var previous=context.corners;
        var previousBox=context.bulk;
        var previousAxes=context.axes;
        context.corners=new StockCornerGrid.Scope(whole,gridSlots);
        try{
            if(field==6&&bulkFinal!=null){
                begin(context);context.bulk=whole;context.axes=whole.size()>1?axisFields.scope(whole):null;
                if(context.bulkScratch==null)context.bulkScratch=bulkFinal.scratch();
                return bulkFinal.highest(context::asVolume,context.bulkScratch,whole,match);
            }
            for(int y=whole.y()+whole.height()-1;y>=whole.y();y--){
                float d=terrainBulkValue(context,field,whole.x(),y,whole.z(),whole);
                if(match.test(y,d))return y+1;
            }
            return Integer.MIN_VALUE;
        }finally{context.corners=previous;context.bulk=previousBox;context.axes=previousAxes;}
    }

    private static final class DenseGridSource implements StockBulkRoot.Grid {
        private final Context c;
        DenseGridSource(Context c){this.c=c;}
        public float at(int node,int x,int y,int z){return c.asVolume(node,x,y,z);}
        public void column(int node,int x,int y,int z,int step,int mask,float[] out){
            GridCell cell=c.router.denseGridByNode[node];
            if(cell==null||step!=1){StockBulkRoot.Grid.super.column(node,x,y,z,step,mask,out);return;}
            StockCornerGrid grid=c.corners.get(cell.slot,cell.x,cell.y,cell.z);
            if(grid==null){StockBulkRoot.Grid.super.column(node,x,y,z,step,mask,out);return;}
            // These are the same corner calls as bulkGrid. No dynamic root
            // dispatch, whole-volume check or context epoch writes per lane.
            var box=c.bulk;
            c.bulk=null;
            try { grid.denseColumn(c,cell.source,x,y,z,mask,out); }
            finally { c.bulk=box; }
        }
    }

    float terrainBulkValue(Context context,int field,int x,int y,int z,TerrainNoise.Volume v) {
        begin(context);
        context.bulk=v;
        try { return context.asVolume(fields[field],x,y,z); }
        finally { context.bulk=null; }
    }

    private void begin(Context context) {
        if (context.router!=this) throw new IllegalArgumentException("sampler context belongs to another router");
        context.begin();
    }

    public static long quantize(float coordinate) { return (long)(coordinate * 10000.0f); }

    static List<String> biomeTag(String key) {
        var tag = BuiltIn.DATA.tags.get(qualified(key));
        if (tag==null) throw new IllegalArgumentException("unknown biome tag");
        return list(tag).stream().map(String.class::cast).toList();
    }

    private Sampler compile(int node,List<?> n) {
        String op=(String)n.getFirst();
        return switch(op) {
            case "v" -> { float value=floating(n,1); yield (c,x,y,z)->value; }
            case "n0" -> {
                var noise=noise(integer(n.get(1)));
                double xz=decimal(n,2), ys=decimal(n,3);
                yield (c,x,y,z)->{
                    if (!c.isVolume) return noise.sample(x*xz,y*ys,z*xz);
                    if (ys!=0.0 && c.bulk!=null && c.bulk.height()>1)
                        return noise.volumePoint3d(x,y,z,xz,ys,1f);
                    return noise.volumePoint(x,y,z,xz,ys,1f);
                };
            }
            case "n" -> {
                var noise=noise(integer(n.get(1)));
                double xz=decimal(n,2), ys=decimal(n,3);
                int sx=integer(n.get(4)), sy=integer(n.get(5)), sz=integer(n.get(6));
                Sampler original=(c,x,y,z)->noise.sample(x*xz+c.call(sx,x,y,z), y*ys+c.call(sy,x,y,z), z*xz+c.call(sz,x,y,z));
                var flat=StockShiftedXz.compile(data.nodes,sx,sy,sz,xz,ys,(x,z)->noise.sample(x,0.0,z));
                if(flat==null) yield original;
                int slot=shiftSlots++;
                yield (c,x,y,z)->c.blendAccess==null?flat.sample(c.shiftCell(slot),c.epoch,c.isVolume,c.shiftOffsets,x,y,z)
                        :original.sample(c,x,y,z);
            }
            case "a","b" -> {
                var noise=noise(integer(n.get(1)));
                var shift = op.equals("a") ? DensityNoise.Shift.A : DensityNoise.Shift.B;
                yield (c,x,y,z)->c.isVolume?shift.volume(noise,x,y,z):shift.point(noise,x,y,z);
            }
            case "g" -> {
                var gradient = DensityGradient.resolved(integer(n.get(1)), integer(n.get(6)),
                        integer(n.get(2)), integer(n.get(3)), floating(n,4), floating(n,5));
                yield (c,x,y,z)->gradient.sample(x,y,z);
            }
            case "l" -> {
                int a=integer(n.get(1)), f=integer(n.get(2)), s=integer(n.get(3));
                yield (c,x,y,z)->{
                    float alpha=c.call(a,x,y,z);
                    if(alpha==0f) return c.call(f,x,y,z);
                    if(alpha==1f) return c.call(s,x,y,z);
                    float first=c.call(f,x,y,z);
                    return first+alpha*(c.call(s,x,y,z)-first);
                };
            }
            case "s" -> spline(n);
            case "add","sub","mul","div","min","max" -> {
                int a=integer(n.get(1)), b=integer(n.get(2));
                if(data.stockTerrain&&!legacy&&op.equals("mul")&&(node==155||node==473||node==542))
                    yield (c,x,y,z)->{
                        var saved=c.skyColumns;
                        int i=saved!=null&&saved.body==node&&c.isVolume&&c.bulk==null&&c.fiveGridCorners?saved.index(x,z):-1;
                        if(i>=0)return saved.sample(i,y);
                        float v=c.call(a,x,y,z);
                        return v==0f?0f:v*c.call(b,x,y,z);
                    };
                yield switch(op) {
                    case "add" -> (c,x,y,z)->c.call(a,x,y,z)+c.call(b,x,y,z);
                    case "sub" -> (c,x,y,z)->c.call(a,x,y,z)-c.call(b,x,y,z);
                    case "mul" -> (c,x,y,z)->{ float v=c.call(a,x,y,z); return v==0f?0f:v*c.call(b,x,y,z); };
                    case "div" -> (c,x,y,z)->{ float v=c.call(a,x,y,z); return v==0f?0f:v/c.call(b,x,y,z); };
                    case "min" -> (c,x,y,z)->Math.min(c.call(a,x,y,z),c.call(b,x,y,z));
                    default -> (c,x,y,z)->Math.max(c.call(a,x,y,z),c.call(b,x,y,z));
                };
            }
            case "clamp" -> {
                int src=integer(n.get(1)); float low=floating(n,2), high=floating(n,3);
                yield (c,x,y,z)->Math.clamp(c.call(src,x,y,z),low,high);
            }
            case "slice" -> {
                int axis=integer(n.get(1)), at=integer(n.get(2)), src=integer(n.get(3));
                yield (c,x,y,z)->c.call(src,axis==0?at:x,axis==1?at:y,axis==2?at:z);
            }
            case "d" -> {
                var distance = DensityDistance.resolved(integer(n.get(1)), integer(n.get(2)), integer(n.get(3)), integer(n.get(4)));
                yield (c,x,y,z)->distance.sample(x,y,z);
            }
            case "end" -> {
                if(endNoise==null) {
                    var r=new WorldgenRandom.Legacy(seed);
                    r.consume(17292);
                    endNoise=TerrainNoise.simplex(r,true);
                }
                yield (c,x,y,z)->endIslands(endNoise,x/8,z/8);
            }
            case "abs","squeeze","cube","square","half_negative","quarter_negative" -> {
                int src=integer(n.get(1));
                var transform=DensityUnary.named(op);
                yield (c,x,y,z)->transform.sample(c.call(src,x,y,z));
            }
            case "range" -> {
                int src=integer(n.get(1)), inside=integer(n.get(4)), outside=integer(n.get(5));
                float low=floating(n,2), high=floating(n,3);
                if(data.stockTerrain&&!legacy&&(node==271||node==484||node==553)
                        &&(src==157||src==474||src==543)&&low==-1_000_000f&&high==1.5625f){
                    if(stockCaves==null)stockCaves=new StockCaveDensity(this::noise);
                    var caves=stockCaves;
                    yield (c,x,y,z)->{
                        float v=c.call(src,x,y,z);
                        if(c.fiveGridCorners&&c.isVolume&&c.bulk==null)
                            return caves.sample(v,x,y,z,c.caveElevation);
                        return c.call(DensitySelector.inRange(v,low,high)?inside:outside,x,y,z);
                    };
                }
                yield (c,x,y,z)->{
                    float v=c.call(src,x,y,z);
                    return c.call(DensitySelector.inRange(v,low,high)?inside:outside,x,y,z);
                };
            }
            case "select" -> {
                int src=integer(n.get(1));
                var boundaries=list(n.get(2));
                var alternatives=list(n.get(3));
                float[] limits=new float[boundaries.size()];
                int[] choices=new int[alternatives.size()];
                for (int i=0;i<limits.length;i++) limits[i]=floating(boundaries,i);
                for (int i=0;i<choices.length;i++) choices[i]=integer(alternatives.get(i));
                if (limits.length+1!=choices.length) throw new IllegalArgumentException("invalid density select");
                yield (c,x,y,z)->{
                    float v=c.call(src,x,y,z);
                    return c.call(choices[DensitySelector.intervalIndex(v,limits)],x,y,z);
                };
            }
            case "grid" -> {
                int src=integer(n.get(1)), sx=integer(n.get(2)),sy=integer(n.get(3)),sz=integer(n.get(4));
                int slot=gridSlots++;
                yield (c,x,y,z)->linearGrid(c,slot,src,sx,sy,sz,x,y,z);
            }
            case "top" -> {
                int src=integer(n.get(1)), bound=integer(n.get(2)), low=integer(n.get(3)), cell=integer(n.get(4));
                var plan=StockFindTop.compile(data.nodes,src);
                yield (c,x,y,z)->{
                    int top=(int)Math.floor(c.call(bound,x,0,z)/(float)cell)*cell;
                    if(top<=low) return low;
                    if(plan!=null && c.blendAccess==null) {
                        if(c.findTopScratch==null) c.findTopScratch=new float[StockFindTop.SCRATCH];
                        plan.prepare(c.findTopNodes,c.findTopScratch,x,z);
                        for(int by=top;by>=low;by-=cell) if(plan.at(c.findTopScratch,by)>0f) return by;
                        return low;
                    }
                    for(int by=top;by>=low;by-=cell) if(c.call(src,x,by,z)>0f) return by;
                    return low;
                };
            }
            case "old" -> blended(node,n);
            case "ba" -> (c,x,y,z)->c.blendAccess==null?1f:c.blendAccess.alpha(x,z);
            case "bo" -> (c,x,y,z)->c.blendAccess==null?0f:c.blendAccess.offset(x,z);
            case "bd" -> {
                int src=integer(n.get(1));
                yield (c,x,y,z)->{
                    float input=c.call(src,x,y,z);
                    return c.blendAccess==null?input:c.blendAccess.density(x,y,z,input);
                };
            }
            default -> throw new IllegalArgumentException("unknown climate opcode "+op);
        };
    }

    private Sampler spline(List<?> n) {
        int src=integer(n.get(1));
        var elements=list(n.get(2));
        int length=elements.size();
        float[] p=new float[length], d=new float[length];
        int[] child=new int[length];
        for(int i=0;i<length;i++) {
            var point=list(elements.get(i));
            p[i]=floating(point,0); d[i]=floating(point,1); child[i]=integer(point.get(2));
        }
        int last=length-1;
        return (c,x,y,z)->{
            float v=c.call(src,x,y,z);
            if (Float.isNaN(v)) return Float.NaN;
            if (v<=p[0] || v>=p[last]) {
                int k=v<=p[0]?0:last;
                float held=c.call(child[k],x,y,z);
                return d[k]==0f?held:held+d[k]*(v-p[k]);
            }
            int right=1;
            while (right<last && v>=p[right]) right++;
            int left=right-1;
            float a=c.call(child[left],x,y,z), b=c.call(child[right],x,y,z);
            float span=p[right]-p[left], delta=b-a, t=(v-p[left])/span;
            float curveA=d[left]*span-delta, curveB=-d[right]*span+delta;
            return (a+t*delta)+t*(1f-t)*(curveA+t*(curveB-curveA));
        };
    }

    private Sampler blended(int node,List<?> n) {
        var parameters = new DensityBlended.Parameters(decimal(n,1), decimal(n,2), decimal(n,3), decimal(n,4), decimal(n,5));
        WorldgenRandomBits random=legacy?new WorldgenRandom.Legacy(seed):modern.fromHashOf("minecraft:terrain");
        var sampler = new DensityBlended(random, parameters);
        if(blendedNoises!=null)blendedNoises[node]=sampler;
        if(node!=156||!DensityBlended.nativeVolumeEnabled())
            return (c,x,y,z)->c.isVolume?sampler.inVolume(x,y,z):sampler.sample(x,y,z);
        return (c,x,y,z)->{
            var loan=c.earlyBlended;
            if(c.isVolume&&c.fiveGridCorners&&c.bulk==null&&loan!=null&&loan.contains(x,y,z))return loan.get(x,y,z);
            return c.isVolume?sampler.inVolume(x,y,z):sampler.sample(x,y,z);
        };
    }

    private static float linearGrid(Context c,int slot,int src,int sx,int sy,int sz,int x,int y,int z) {
        if (c.bulk!=null) return bulkGrid(c,slot,src,sx,sy,sz,x,y,z,c.bulk);
        int dx=Math.floorMod(x,sx),dy=Math.floorMod(y,sy),dz=Math.floorMod(z,sz);
        if ((dx|dy|dz)==0 && !c.isVolume) return c.call(src,x,y,z);
        int a=x-dx,b=y-dy,e=z-dz;
        float u=(float)dx/sx,v=(float)dy/sy,w=(float)dz/sz;
        float x0=1f-u,y0=1f-v,z0=1f-w;
        float c00=x0*c.asVolume(src,a,b,e)+u*c.asVolume(src,a+sx,b,e);
        float c10=x0*c.asVolume(src,a,b+sy,e)+u*c.asVolume(src,a+sx,b+sy,e);
        float c01=x0*c.asVolume(src,a,b,e+sz)+u*c.asVolume(src,a+sx,b,e+sz);
        float c11=x0*c.asVolume(src,a,b+sy,e+sz)+u*c.asVolume(src,a+sx,b+sy,e+sz);
        return y0*(z0*c00+w*c01)+v*(z0*c10+w*c11);
    }

    private static boolean gridAligned(int min,int step,int count,int size) {
        return Math.floorMod(min,size)==0 && (count==1 || step%size==0);
    }

    // The original bulk upscaler uses step arithmetic in its innermost linear axis,
    // unlike the weighted X/Z/Y scalar interpolation. Aligned axes use nearest samples.
    private static float bulkGrid(Context c,int slot,int src,int sx,int sy,int sz,int x,int y,int z,TerrainNoise.Volume box) {
        boolean ax=gridAligned(box.x(),box.stepX(),box.width(),sx);
        boolean ay=gridAligned(box.y(),box.stepY(),box.height(),sy);
        boolean az=gridAligned(box.z(),box.stepZ(),box.depth(),sz);
        c.bulk=null;
        try {
            var grid=c.corners!=null &&
                    inAxis(x,box.x(),box.stepX(),box.width()) && inAxis(y,box.y(),box.stepY(),box.height()) &&
                    inAxis(z,box.z(),box.stepZ(),box.depth()) ? c.corners.get(slot,sx,sy,sz) : null;
            if (ax&&ay&&az) return (x%sx|y%sy|z%sz)==0?corner(c,grid,src,x,y,z):c.asVolume(src,x,y,z);
            boolean dense=box.stepX()==1&&box.stepY()==1&&box.stepZ()==1&&box.width()>1&&box.height()>1&&box.depth()>1;
            if(dense&&grid!=null&&sx>1&&sy>1&&sz>1) return grid.denseSample(c,src,x,y,z);
            int px=box.width()==1?1:box.stepX(),py=box.height()==1?1:box.stepY(),pz=box.depth()==1?1:box.stepZ();
            boolean fallback=(!ax && (sx%px!=0||Math.floorMod(box.x(),sx)%px!=0))||
                    (!ay && (sy%py!=0||Math.floorMod(box.y(),sy)%py!=0))||
                    (!az && (sz%pz!=0||Math.floorMod(box.z(),sz)%pz!=0));
            if (fallback) {
                px=py=pz=1;
                ax=box.width()==1&&Math.floorMod(box.x(),sx)==0 || sx==1;
                ay=box.height()==1&&Math.floorMod(box.y(),sy)==0 || sy==1;
                az=box.depth()==1&&Math.floorMod(box.z(),sz)==0 || sz==1;
            } else if (dense) {
                // InterpolatedFunction's dense specialization treats X/Z as linear.
                ax=az=false; ay=sy==1;
            }
            var dx=Math.floorMod(x,sx); var dy=Math.floorMod(y,sy); var dz=Math.floorMod(z,sz);
            int x0=x-dx,y0=y-dy,z0=z-dz;
            int x1=ax?x0:Math.min(x0+sx,maxCorner(box.x(),box.stepX(),box.width(),sx));
            int y1=ay?y0:Math.min(y0+sy,maxCorner(box.y(),box.stepY(),box.height(),sy));
            int z1=az?z0:Math.min(z0+sz,maxCorner(box.z(),box.stepZ(),box.depth(),sz));
            float u=ax?0f:(float)(dx/px)/(sx/px), w=az?0f:(float)(dz/pz)/(sz/pz);
            float c00=blendX(c,grid,src,x0,x1,y0,z0,u,ax), c01=blendX(c,grid,src,x0,x1,y0,z1,u,ax);
            if (ay) return az?c00:c00+(c01-c00)*(1f/(sz/pz))*(dz/pz);
            float c10=blendX(c,grid,src,x0,x1,y1,z0,u,ax), c11=blendX(c,grid,src,x0,x1,y1,z1,u,ax);
            float w0=az?c00:(1f-w)*c00+w*c01, w1=az?c10:(1f-w)*c10+w*c11;
            return w0+(w1-w0)*(1f/(sy/py))*(dy/py);
        } finally { c.bulk=box; }
    }

    private static boolean inAxis(int p,int min,int step,int count) {
        return p>=min && (long)p<=min+(count-1L)*step;
    }

    private static float corner(Context c,StockCornerGrid grid,int src,int x,int y,int z) {
        return grid==null?c.asVolume(src,x,y,z):grid.sample(c,src,x,y,z);
    }

    private static float blendX(Context c,StockCornerGrid grid,int src,int x0,int x1,int y,int z,float a,boolean aligned) {
        float v=corner(c,grid,src,x0,y,z);
        return aligned?v:(1f-a)*v+a*corner(c,grid,src,x1,y,z);
    }

    private static int maxCorner(int start,int step,int count,int size) {
        int end=start+(count-1)*step;
        int mod=Math.floorMod(end,size);
        return mod==0?end:end+size-mod;
    }

    /** Offline native layer/axis binding of the actual compiled stock
     * sampler instances, not a new graph or a new source of terrain. */
    NativeStockCornerText.Generated nativeCornerText(NativeTerrainCorners.Layout grid,NativeNoiseLayers.Mapping bound) {
        return nativeCornerText(grid,bound,true);
    }
    NativeStockCornerText.Generated nativeCornerText(NativeTerrainCorners.Layout grid,NativeNoiseLayers.Mapping bound,boolean aquifer) {
        if(bulkFinal==null||!Arrays.equals(bulkFinal.gridNodes(),grid.grids().stream().mapToInt(NativeTerrainCorners.Binding::node).toArray()))
            throw new IllegalArgumentException("not a stock corner compiler root");
        return NativeStockCornerText.emit(data.nodes,grid,bound,index->blendedNoises[index].nativeParts(),index->noises[index],endNoise,fields,aquifer);
    }
    List<String> nativeAquiferNoiseText(NativeNoiseLayers.Bound bound) {
        if(fields.length<14)throw new IllegalArgumentException("stock root has no layered aquifer");
        var out=new ArrayList<String>();
        String[] names={"wall","flooded","spread","lavas"};
        for(int i=0;i<names.length;i++){
            var raw=list(data.nodes.get(fields[8+i]));
            if(!raw.getFirst().equals("n0"))throw new IllegalArgumentException("not a stock aquifer noise function");
            var n=noises[integer(raw.get(1))];
            out.add(NativeStockCornerText.directNoiseFunction(names[i],bound.layerStart(n),n.nativeLayerCount(),decimal(raw,2),decimal(raw,3)));
        }
        return List.copyOf(out);
    }

    String nativeBlockText(NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill,boolean fluidFlows,boolean lavaFlows) {
        if(bulkFinal==null||!Arrays.equals(bulkFinal.gridNodes(),grid.grids().stream().mapToInt(NativeTerrainCorners.Binding::node).toArray()))
            throw new IllegalArgumentException("stock root/grid text differs");
        return NativeStockBlockText.emit(data.nodes,fields[6],grid,fill,fluidFlows,lavaFlows,
                index->noises[index].normalParametersRange());
    }

    /** Prepared cache order is extracted from the verified stock archive.
     * The rows reference the existing compiled Java graph, not native
     * serialized constants. Grid/layer data are then computed from them. */
    NativeNoiseLayers.Construction nativeNoiseConstruction(boolean aquifer){return nativeNoiseConstruction(aquifer,aquifer);}
    NativeNoiseLayers.Construction nativeNoiseConstruction(boolean aquifer,boolean seededAquifer){
        if(seededAquifer&&!aquifer)throw new IllegalArgumentException("aquifer seeds without owner");
        var used=new boolean[functions.length];
        nativeReachable(fields[6],used);
        if(aquifer)for(int i=8;i<fields.length;i++)nativeReachable(fields[i],used);
        var order=new ArrayList<TerrainNoise>();
        for(Object row:list(NativeNoiseOrder.DATA.get(setting))){
            int id=integer(row);
            if(id<0||id>=used.length||!used[id])throw new IllegalArgumentException("noise owner outside selected stock roots");
            var n=list(data.nodes.get(id));String op=(String)n.getFirst();
            switch(op){
                case "n","n0","a","b" -> order.add(noises[integer(n.get(1))]);
                case "old" -> {var p=blendedNoises[id].nativeParts();order.add(p.lower());order.add(p.upper());order.add(p.center());}
                case "end" -> order.add(endNoise);
                default -> throw new IllegalArgumentException("not a native stock noise owner");
            }
        }
        // Explicit coverage of actual selected noise owners, not just
        // values used by emitted branches (native export includes both).
        var seen=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<TerrainNoise,Boolean>());
        seen.addAll(order);
        for(int i=0;i<used.length;i++)if(used[i]){
            var n=list(data.nodes.get(i));
            boolean covered=switch((String)n.getFirst()){
                case "n","n0","a","b" -> seen.contains(noises[integer(n.get(1))]);
                case "old" -> {var p=blendedNoises[i].nativeParts();yield seen.contains(p.lower())&&seen.contains(p.upper())&&seen.contains(p.center());}
                case "end" -> seen.contains(endNoise);
                default -> true;
            };
            if(!covered)throw new IllegalArgumentException("native stock preparation misses a reachable noise");
        }
        long[] seeds=nativeAquiferSeeds(seededAquifer);
        return new NativeNoiseLayers.Construction(seeds[0],seeds[1],order);
    }

    private long[] nativeAquiferSeeds(boolean aquifer){
        long lo=0,hi=0;
        if(aquifer){
            if(legacy)lo=previous.fromHashOf("minecraft:aquifer").forkPositional().seed();
            else {
                var r=modern.fromHashOf("minecraft:aquifer").forkPositional();
                lo=r.lo();hi=r.hi();
            }
        }
        return new long[]{lo,hi};
    }

    NativeNoiseLayers.Inventory nativeNoiseLayers(boolean aquifer) {
        if(bulkFinal==null)throw new IllegalArgumentException("no stock density plan");
        long[] seeds=nativeAquiferSeeds(aquifer);
        var out=new NativeNoiseLayers.Inventory(seeds[0],seeds[1]);
        var used=new boolean[functions.length];
        // Only the selected density, surface and aquifer roots. Native
        // Functions precompile_shape does not take unrelated biome roots.
        for(int i=6;i<fields.length;i++)nativeReachable(fields[i],used);
        for(int i=0;i<used.length;i++)if(used[i]){
            var n=list(data.nodes.get(i));String op=(String)n.getFirst();
            switch(op){
                case "n0" -> out.use(noises[integer(n.get(1))],decimal(n,2),decimal(n,3));
                case "a" -> out.use(noises[integer(n.get(1))],.25,0.0);
                case "n","b" -> out.add(noises[integer(n.get(1))]);
                case "old" -> blendedNoises[i].nativeNoiseLayers(out);
                case "end" -> out.add(endNoise);
                default -> {}
            }
        }
        return out;
    }
    private void nativeReachable(int node,boolean[] used){
        if(used[node])return;
        used[node]=true;
        var n=list(data.nodes.get(node));
        switch((String)n.getFirst()){
            case "n" -> {for(int i=4;i<7;i++)nativeReachable(integer(n.get(i)),used);}
            case "abs","square","cube","squeeze","half_negative","quarter_negative","bd","clamp","grid" ->
                    nativeReachable(integer(n.get(1)),used);
            case "add","sub","mul","div","min","max","top" -> {
                nativeReachable(integer(n.get(1)),used);nativeReachable(integer(n.get(2)),used);
            }
            case "l" -> {for(int i=1;i<4;i++)nativeReachable(integer(n.get(i)),used);}
            case "range" -> {for(int i:new int[]{1,4,5})nativeReachable(integer(n.get(i)),used);}
            case "s" -> {
                nativeReachable(integer(n.get(1)),used);
                for(var point:list(n.get(2)))nativeReachable(integer(list(point).get(2)),used);
            }
            case "select" -> {
                nativeReachable(integer(n.get(1)),used);
                for(var choice:list(n.get(3)))nativeReachable(integer(choice),used);
            }
            case "slice" -> nativeReachable(integer(n.get(3)),used);
            case "n0","a","b","old","end","v","ba","bo","g","d" -> {}
            default -> throw new IllegalArgumentException("unsupported native stock layer traversal");
        }
    }

    static TerrainNoise stockNoise(String key, long seed, boolean legacy) {
        key = qualified(key);
        for (var row : TerrainTables.DATA.noise) {
            var raw = list(row);
            if (!key.equals(raw.getFirst())) continue;
            boolean nether = legacyNether(key);
            var random = nether ? netherRandom(key, seed)
                    : legacy ? new WorldgenRandom.Legacy(seed).forkPositional().fromHashOf(key)
                    : new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf(key);
            return createNoise(raw, random, nether);
        }
        throw new UnsupportedOperationException("no pinned stock normal noise " + key);
    }

    private TerrainNoise noise(int index) {
        if (noises[index]!=null) return noises[index];
        var raw=list(data.noise.get(index));
        String key=(String)raw.getFirst();
        boolean nether=legacyNether(key);
        WorldgenRandomBits random=nether?netherRandom(key,seed)
                :legacy?previous.fromHashOf(key):modern.fromHashOf(key);
        return noises[index]=createNoise(raw,random,nether);
    }

    private static boolean legacyNether(String key) {
        return key.equals("minecraft:nether/temperature") || key.equals("minecraft:nether/vegetation");
    }

    private static WorldgenRandom.Legacy netherRandom(String key, long seed) {
        return new WorldgenRandom.Legacy(seed + (key.endsWith("vegetation") ? 1 : 0));
    }

    private static TerrainNoise createNoise(List<?> raw, WorldgenRandomBits random, boolean nether) {
        List<Double> modifiers=new ArrayList<>();
        for (var d:list(raw.get(5))) modifiers.add(((Number)d).doubleValue());
        var p=new TerrainNoise.NormalParameters(decimal(raw,1),integer(raw.get(2)),integer(raw.get(3)),
                TerrainNoise.Normalization.values()[integer(raw.get(4))],modifiers);
        return TerrainNoise.normal(random,p,nether);
    }

    private static float endIslands(TerrainNoise noise,int x,int z) {
        int cx=x/2,cz=z/2,sx=x%2,sz=z%2;
        float height=-100f;
        for(int dx=-12;dx<=12;dx++) for(int dz=-12;dz<=12;dz++) {
            long ix=cx+dx,iz=cz+dz;
            if (ix*ix+iz*iz<=4096 || !(noise.sample((double)ix,(double)iz)<-.9f)) continue;
            float size=(Math.abs((float)ix)*3439f+Math.abs((float)iz)*147f)%13f+9f;
            float a=sx-dx*2,b=sz-dz*2, density=Math.clamp(100f-(float)Math.sqrt(a*a+b*b)*size,-100f,80f);
            height=Math.max(height,density);
        }
        return (height-8f)/128f;
    }

    static List<?> list(Object value) {
        if (value instanceof List<?> list) return list;
        throw new IllegalArgumentException("expected array");
    }
    static int integer(Object value) {
        if (value instanceof Long n) return Math.toIntExact(n);
        throw new IllegalArgumentException("expected int");
    }
    private static float floating(List<?> n,int i) { return ((Number)n.get(i)).floatValue(); }
    private static double decimal(List<?> n,int i) { return ((Number)n.get(i)).doubleValue(); }
    static String qualified(String string) {
        int p=string.indexOf(':');
        String namespace=p<=0?"minecraft":string.substring(0,p);
        String value=p<0?string:string.substring(p+1);
        if (namespace.equals("..") || !namespace.matches("[a-z0-9_.-]*") || !value.matches("[a-z0-9/._-]*"))
            throw new IllegalArgumentException("invalid resource location "+string);
        return namespace+":"+value;
    }
}
