package calcite.world;

import calcite.wire.NbtCodec.StringTag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Fresh pre-surface blocks and aquifer marks for pinned built-in settings. */
public final class NoiseTerrain {
    private enum Setting {
        NETHER("nether",0,128,32,"lava"), END("end",0,128,0,"air"),
        CAVES("caves",-64,192,32,"water"), FLOATING_ISLANDS("floating_islands",0,256,-64,"water"),
        OVERWORLD("overworld",-64,384,63,"water",true), AMPLIFIED("amplified",-64,384,63,"water",true),
        LARGE_BIOMES("large_biomes",-64,384,63,"water",true);

        final String id, fluid;
        final int minY, height, sea;
        final boolean localAquifer;
        Setting(String id,int minY,int height,int sea,String fluid) { this(id,minY,height,sea,fluid,false); }
        Setting(String id,int minY,int height,int sea,String fluid,boolean localAquifer) {
            this.id=id; this.minY=minY; this.height=height; this.sea=sea; this.fluid=fluid; this.localAquifer=localAquifer;
        }

        static Setting from(String name) {
            for (var s:values()) if (name.equals(s.id)||name.equals("minecraft:"+s.id)) return s;
            throw new IllegalArgumentException("base terrain requires a pinned noise setting");
        }

        String solid() {
            return switch (this) {
                case NETHER -> "netherrack";
                case END -> "end_stone";
                default -> "stone";
            };
        }
    }

    /** Caller-owned dimension limits. */
    public record Level(int minY,int height) {
        public Level {
            if ((minY&15)!=0 || (height&15)!=0 || height<=0 || minY < -2032 || ((long)minY+height)>2032)
                throw new IllegalArgumentException("level must use whole sections within the world");
        }
        public int topExclusive() { return minY+height; }
    }

    /** Detached pre-surface chunk. Blocks use Y/Z/X; neither carving nor post-processing ran. */
    public static final class Chunk {
        private final Level level;
        private final int[] states, oceanFloor, worldSurface;
        private final NarrowRegionBlocks narrow;
        private final List<List<Integer>> marks;
        final ChunkProperties properties;
        final boolean wide;
        Chunk(Level level,int[] states,int[] oceanFloor,int[] worldSurface,List<List<Integer>> marks) {
            this(level,states,oceanFloor,worldSurface,marks,ChunkProperties.vanilla26_4_1(),false);
        }
        Chunk(Level level,int[] states,int[] oceanFloor,int[] worldSurface,List<List<Integer>> marks,
              ChunkProperties properties,boolean wide) {
            this.level=level; this.states=states; narrow=null;this.oceanFloor=oceanFloor; this.worldSurface=worldSurface;
            this.marks=marks; this.properties=Objects.requireNonNull(properties); this.wide=wide;
        }

        /** Synchronous final handoff of the already-owned mutable stock rows;
         * no dense world-height temporary is required to pack its sections. */
        Chunk(Level level,NarrowRegionBlocks narrow,int[] oceanFloor,int[] worldSurface,List<List<Integer>> marks){
            if(narrow.length()!=level.height()*256)throw new IllegalArgumentException("narrow generation height mismatch");
            this.level=level;states=null;this.narrow=narrow;this.oceanFloor=oceanFloor;this.worldSurface=worldSurface;
            this.marks=marks;properties=ChunkProperties.vanilla26_4_1();wide=false;
        }

        public Level level() { return level; }
        public int state(int x,int y,int z) {
            int i=(Objects.checkIndex(y-level.minY,level.height)<<8)|horizontal(x,z);
            return narrow==null?states[i]:narrow.get(i);
        }
        /** Independent section-major loan of the filled terrain. Never
         * expose the immutable source backing rows to the mutable owner. */
        int[] copyBlocks(){
            if(narrow!=null)return narrow.denseCopy();
            var copy=new int[level.height()*256];
            System.arraycopy(states,0,copy,0,copy.length);
            return copy;
        }
        /** Read-only direct raw output scan, only the already proved
         * stock narrow/dense layout. Other output owners retain scalar. */
        TerrainRunPairs terrainRunPairs(){
            int length=level.height()*256;
            if(wide||properties!=ChunkProperties.vanilla26_4_1()||
                    oceanFloor.length!=256||worldSurface.length!=256||marks.size()!=level.height()/16)
                return null;
            if(narrow!=null)return narrow.terrainRunPairs();
            return states.length!=length?null:TerrainRunPairs.dense(states,length);
        }
        NarrowRegionBlocks narrowRegionCopy(int[] nonAir){
            if(narrow!=null||wide||properties!=ChunkProperties.vanilla26_4_1())
                throw new IllegalArgumentException("expected stock fresh terrain source");
            return NarrowRegionBlocks.copy(states,nonAir);
        }
        void copyGenerationHeights(int[] floor,int[] surface){
            System.arraycopy(oceanFloor,0,floor,0,256);
            System.arraycopy(worldSurface,0,surface,0,256);
        }
        public int worldSurface(int x,int z) { return worldSurface[horizontal(x,z)]; }
        public int oceanFloor(int x,int z) { return oceanFloor[horizontal(x,z)]; }
        /** Section-local fluid offsets in X, then Z, then descending block Y order. */
        public List<Integer> fluidUpdates(int sectionY) { return marks.get(sectionY-(level.minY>>4)); }
        public PackedPalette section(int sectionY) {
            int at=Objects.checkIndex(sectionY-(level.minY>>4),level.height>>4)*4096;
            if(narrow!=null){int[] section=new int[4096];narrow.copySection(at,section);return PackedPalette.blocks(section);}
            return PackedPalette.blocks(Arrays.copyOfRange(states,at,at+4096));
        }
        StockGeneratedSections.Packed stockSection(int sectionY,StockGeneratedSections scratch){
            if(wide||properties!=ChunkProperties.vanilla26_4_1())throw new IllegalArgumentException("expected narrow stock terrain");
            int at=Objects.checkIndex(sectionY-(level.minY>>4),level.height>>4)*4096;
            return narrow==null?scratch.pack(states,at):scratch.pack(narrow,at);
        }
        /** Dense states remain privately owned by the generated column. */
        void primeStockFinals(WorldChunk owner){
            if(wide||properties!=ChunkProperties.vanilla26_4_1())throw new IllegalArgumentException("expected narrow stock terrain");
            if(narrow==null)owner.primeStockFinals(states);else owner.primeStockFinals(narrow);
        }
    }

    /** One base column, with no-hit heights equal to its clamped bottom, not the level bottom. */
    public static final class Column {
        private final int minY, floor, surface;
        private final int[] states;
        Column(int minY,int[] states,int floor,int surface) {
            this.minY=minY; this.states=states; this.floor=floor; this.surface=surface;
        }

        public int minY() { return minY; }
        public int height() { return states.length; }
        public int state(int y) { return states[Objects.checkIndex(y-minY,states.length)]; }
        public int worldSurface() { return surface; }
        public int oceanFloor() { return floor; }
    }

    private static final VanillaWorldRegistries REGISTRIES=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=stateId("air"), STONE=stateId("stone"), LAVA=stateId("lava");
    private final Setting settings;
    private final TerrainDensity density;
    private final long seed;
    private final int fluid, solid;
    private static final int PART_HEIGHT=192;
    // The measured primitive memo early owner is now the selected
    // ordinary default. The explicit former post-density comparison
    // still excludes early work unless both are deliberately requested.
    private static final boolean NATIVE_TILE_ROWS=Boolean.getBoolean("calcite.referenceNativeAquiferTiles");
    private static final boolean NATIVE_EARLY_TILES=Boolean.parseBoolean(System.getProperty(
            "calcite.referenceNativeEarlyAquiferTiles",NATIVE_TILE_ROWS?"false":"true"));
    // The measured stock base-column proof is now the ordinary default.
    private static final boolean STOCK_COLUMN_SKY=Boolean.parseBoolean(System.getProperty(
            "calcite.referenceStockColumnSkyPrefix","true"));
    private final FillScratch owned;

    /** Native SurfaceLevels.fn_density/fn_part: two bounded work buffers, not saved samples.
     * Only the single-writer fresh cohort supplies this; share neither context nor output with another owner. */
    static final class FillScratch {
        private final float[][] part;
        private final StockCornerFaces faces;
        FillScratch(){part=new float[2][];faces=null;}
        private FillScratch(StockCornerFaces faces){part=null;this.faces=Objects.requireNonNull(faces);}
        static FillScratch faces(StockCornerFaces faces){return new FillScratch(faces);}
        private TerrainDensity fields;
        private ClimateRouter.Context context;
        private StockTileWriter.Scratch tileWriter;

        StockTileWriter.Scratch tileWriter(){
            if(tileWriter==null)tileWriter=new StockTileWriter.Scratch();
            return tileWriter;
        }

        ClimateRouter.Context begin(TerrainDensity density) {
            if(fields==null){fields=density;context=density.context();}
            else if(fields!=density)throw new IllegalArgumentException("scratch belongs to another density graph");
            // Invalidates the sampler epoch and drops the previous column's short sky proof.
            context.blendAccess(null);
            return context;
        }
        float[] buffer(int i,int words){
            if(i<0||i>=part.length||words<=0||words>16*PART_HEIGHT*16)
                throw new IllegalArgumentException("outside stock density scratch");
            if(part[i]==null||part[i].length<words)part[i]=new float[words];
            return part[i];
        }
    }

    public NoiseTerrain(String noiseSettings,long seed) {
        this(noiseSettings,seed,null);
    }

    NoiseTerrain(String noiseSettings,long seed,Boolean legacyOverride) {
        this(noiseSettings,seed,legacyOverride,null);
    }

    NoiseTerrain(String noiseSettings,long seed,Boolean legacyOverride,FillScratch owned) {
        this.owned=owned;
        settings=Setting.from(noiseSettings);
        this.seed=seed;
        density=legacyOverride==null?new TerrainDensity(settings.id,seed):new TerrainDensity(settings.id,seed,legacyOverride);
        fluid=stateId(settings.fluid);
        solid=stateId(settings.solid());
    }

    @FunctionalInterface interface DensityAdjustment { float sample(int x,int y,int z); }

    public Chunk chunk(int chunkX,int chunkZ,Level level) {
        return chunk(chunkX,chunkZ,level,null);
    }

    Chunk chunk(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment) {
        return chunk(chunkX,chunkZ,level,adjustment,null);
    }

    Chunk chunk(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment,ClimateRouter.BlendAccess blend) {
        return fill(chunkX,chunkZ,level,adjustment,solid,blend);
    }

    /** The detached noise probes use a stone-only BlockRule instead of the preset material rule. */
    Chunk stoneChunk(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment) {
        return fill(chunkX,chunkZ,level,adjustment,STONE,null);
    }

    private Chunk fill(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment,int defaultSolid,ClimateRouter.BlendAccess blend) {
        return fill(chunkX,chunkZ,level,adjustment,defaultSolid,blend,null,false).chunk();
    }
    /** Real unblended stock fill from the CPU-produced D2619 corner receipt.
     * Optional reference lane, never the default or an advertised GPU engine. */
    Chunk chunkWithCpuCorners(int chunkX,int chunkZ,Level level){
        return chunkWithCpuCorners(chunkX,chunkZ,level,null);
    }

    Chunk chunkWithCpuCorners(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment){
        int low=Math.max(level.minY,settings.minY),high=Math.min(level.topExclusive(),settings.minY+settings.height);
        var given=high>low?density.cpuCornerReference(chunkX,chunkZ,low,high-low):null;
        return fill(chunkX,chunkZ,level,adjustment,solid,null,given,false).chunk();
    }
    NativeNoiseLayers.Inventory nativeNoiseLayers(){return density.nativeNoiseLayers(settings.localAquifer);}
    NativeStockCornerText.Generated nativeCornerText(NativeTerrainFill cut,int cx,int cz,Level level,NativeNoiseLayers.Mapping bound){
        cut.verify(this,cx,cz,level);
        return density.nativeCornerText(cut.corners(),bound);
    }
    List<String> nativeAquiferNoiseText(NativeNoiseLayers.Bound bound){
        if(!settings.localAquifer)throw new IllegalArgumentException("no stock layered aquifer");
        return density.nativeAquiferNoiseText(bound);
    }

    /** Native card_terrain clamps the stock shape to the requested world bounds
     * before translating either plan. The CPU fill stays bound to the original
     * level, even if another world extent clips to the very same noise rows. */
    private Level stockPlanExtent(Level level){
        int low=Math.max(settings.minY,level.minY());
        int high=Math.min(settings.minY+settings.height,level.topExclusive());
        if(high<=low)throw new IllegalArgumentException("empty stock plan extent");
        return new Level(low,high-low);
    }
    private void verifyStockPlanCut(NativeTerrainFill cut,int cx,int cz,Level level){
        cut.verify(this,cx,cz,level);
        var extent=stockPlanExtent(level);
        var grid=cut.corners();
        if(grid.low()!=extent.minY()||grid.height()!=extent.height())
            throw new IllegalArgumentException("stock plan grid differs from clamped shape");
    }

    /** Complete inert selected-stock source; still bound to the real CPU
     * receipt and verified immutable layer table, not an executable plan. */
    String nativeProgramText(NativeTerrainFill cut,int cx,int cz,Level level,NativeNoiseLayers.Bound bound){
        verifyStockPlanCut(cut,cx,cz,level);
        return NativeStockProgramText.emit(cut.corners(),cut.layout(),bound,
                nativeCornerText(cut,cx,cz,level,bound),nativeBlockText(cut,cx,cz,level),
                settings.sea,fluid==LAVA,settings.fluid.equals("water"),fluid==AIR,density.legacyRandom(),settings==Setting.END);
    }

    /** Construct the complete inert stock plan from selected Java facts,
     * including fresh seeded noise constants and first-use table order.
     * A native serialized plan is not required or read by this method. */
    NativeWorldgenPlan nativeStockPlan(NativeTerrainFill cut,int cx,int cz,Level level){
        verifyStockPlanCut(cut,cx,cz,level);
        var built=density.nativeNoiseConstruction(settings.localAquifer);
        var lowered=nativeCornerText(cut,cx,cz,level,built);
        String source=NativeStockProgramText.emit(cut.corners(),cut.layout(),built,lowered,
                nativeBlockText(cut,cx,cz,level),settings.sea,fluid==LAVA,settings.fluid.equals("water"),
                fluid==AIR,density.legacyRandom(),settings==Setting.END);
        return NativeWorldgenPlan.stock(source,built,lowered.columns(),cut.corners(),cut.layout());
    }

    record CornerPlan(NativeWorldgenPlan plan,NativeTerrainCorners reference){}

    /** Native translate(facts:none): only the independently owned CPU
     * corner grid, no material fill, surface levels or aquifer seed slots.
     * No device, executable or externally supplied result is involved. */
    CornerPlan nativeStockCornerPlan(int cx,int cz,Level level){
        var extent=stockPlanExtent(level);
        var corners=density.cpuCornerReference(cx,cz,extent.minY(),extent.height());
        var grid=corners.layout();
        // Native precompile_shape still compiles the aquifer's samplers,
        // while translate(facts:none) leaves the seed slots zero.
        var built=density.nativeNoiseConstruction(settings.localAquifer,false);
        var lowered=density.nativeCornerText(grid,built,false);
        var source=NativeStockProgramText.emitCorners(grid,built,lowered,settings==Setting.END);
        return new CornerPlan(NativeWorldgenPlan.stock(source,built,lowered.columns(),grid,null),corners);
    }

    /** Offline D2619 host oracle. Evaluate both native slot orders with
     * this CPU owner. No device output, external plan or terrain admission.
     * The first reverse-order cut supplies the stock plan, so constructing
     * it does not require an extra fill. All forward cuts are recomputed. */
    NativeWorldgenBatch.Check checkStockBatch(List<ChunkPos> input,int slice,Level level,boolean filling){
        var spots=List.copyOf(input);
        if(spots.isEmpty()||spots.size()>256||slice<0)throw new IllegalArgumentException("stock batch extent");
        var first=spots.getLast();
        if(filling){
            var cut=cpuFillReference(first.x(),first.z(),level);
            var batch=nativeStockPlan(cut,first.x(),first.z(),level).hostBatch();
            return batch.check(spots,slice,cut.nativeWords(),
                    p->cpuFillReference(p.x(),p.z(),level).nativeWords());
        }
        var cut=nativeStockCornerPlan(first.x(),first.z(),level);
        var extent=stockPlanExtent(level);
        return cut.plan().hostBatch().check(spots,slice,cut.reference().nativeWords(),
                p->density.cpuCornerReference(p.x(),p.z(),extent.minY(),extent.height()).nativeWords());
    }

    String nativeBlockText(NativeTerrainFill cut,int cx,int cz,Level level){
        cut.verify(this,cx,cz,level);
        var facts=ChunkProperties.vanilla26_4_1();
        return density.nativeBlockText(cut.corners(),cut.layout(),facts.fluid(fluid),facts.fluid(LAVA));
    }


    /** CPU producer of the stock, unblended D2619 packed fill. No device or disk input. */
    NativeTerrainFill cpuFillReference(int cx,int cz,Level level) {
        int low=Math.max(level.minY,settings.minY),high=Math.min(level.topExclusive(),settings.minY+settings.height);
        if(high<=low) throw new IllegalArgumentException("empty stock fill");
        var corners=density.cpuCornerReference(cx,cz,low,high-low);
        var cp=corners.layout();
        int bx=cx<<4,bz=cz<<4;
        var aq=settings.localAquifer?aquifer(bx,low,bz,bx+15,high-1,bz+15):null;
        var writer=new NativeTerrainFill.Writer(this,level,corners,AIR,solid,fluid,LAVA,aq);
        var context=density.context();
        for(int y0=low;y0<high;y0+=192) {
            int n=Math.min(192,high-y0);
            var volume=new TerrainNoise.Volume(16,n,16,bx,y0,bz,1,1,1);
            float[] samples=density.densityForBaseTerrain(context,volume,corners);
            for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int dy=0;dy<n;dy++) {
                int y=y0+dy;
                float d=samples[(x*16+z)*n+dy];
                int id=aq==null?material(y,d,solid):aq.substance(bx+x,y,bz+z,d);
                writer.block(x,y-cp.low(),z,id,aq!=null&&aq.marksFluid());
            }
        }
        return writer.finish();
    }

    interface FluidLookup {
        int at(int x,int y,int z);
        boolean marks();
    }

    record GivenFill(Chunk chunk,FluidLookup fluids) {}
    /** Both learned CPU and preseeded cell banks belong only to the
     * original chunk and clamped Y cut, including all its proven sky. */
    private static final class CutCarveFluids implements FluidLookup {
        private final int cx,cz,low,high;
        private final CarveFluids delegate;
        private CutCarveFluids(int cx,int cz,int low,int high,CarveFluids delegate) {
            this.cx=cx;this.cz=cz;this.low=low;this.high=high;this.delegate=delegate;
        }
        public int at(int x,int y,int z) {
            if((x>>4)!=cx||(z>>4)!=cz||y<low||y>=high)
                throw new IllegalArgumentException("carving outside filled cut");
            return delegate.at(x,y,z);
        }
        public boolean marks(){return delegate.marks();}
    }
    GivenFill consumeCpuFill(NativeTerrainFill given,int cx,int cz,Level level) {
        given.verify(this,cx,cz,level);
        var cp=given.corners();
        int bx=cx<<4,bz=cz<<4;
        var aq=settings.localAquifer?new TerrainAquifer(density,seed,settings.sea,AIR,fluid,LAVA,STONE,
                bx,cp.low(),bz,bx+15,cp.low()+cp.height()-1,bz+15,null,given):null;
        return new GivenFill(given.decode(),new CutCarveFluids(cx,cz,cp.low(),cp.low()+cp.height(),new CarveFluids(aq)));
    }

    /** Native Terrain.make gives the actual CPU fill's learned aquifer to
     * build_surface_fused_program. Neither a second aquifer nor an external
     * filled receipt is needed. Only a same-cut local caller can retain it. */
    record CpuFill(Chunk chunk,FluidLookup fluids) {}
    static boolean ordinaryCarveCut(int cx,int cz){
        final int extent=30_000_000>>4;
        return cx>=-extent&&cx<extent&&cz>=-extent&&cz<extent;
    }
    CpuFill fillForCarving(int cx,int cz,Level level,DensityAdjustment adjustment) {
        if(!ordinaryCarveCut(cx,cz))throw new IllegalArgumentException("outside ordinary terrain cut");
        return fill(cx,cz,level,adjustment,solid,null,null,true);
    }
    private CpuFill fill(int chunkX,int chunkZ,Level level,DensityAdjustment adjustment,int defaultSolid,ClimateRouter.BlendAccess blend,
                         NativeTerrainCorners given,boolean handoff) {
        int bx=chunkX<<4, bz=chunkZ<<4;
        int[] blocks=new int[level.height*256];
        if (AIR!=0) Arrays.fill(blocks,AIR);
        int[] floor=new int[256], surface=new int[256];
        Arrays.fill(floor,level.minY); Arrays.fill(surface,level.minY);
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        List<List<Integer>> marks=new ArrayList<>();
        for(int i=0;i<level.height>>4;i++) marks.add(new ArrayList<>());
        FluidLookup retained=null;
        if (high>low) {
            TerrainAquifer aquatic=settings.localAquifer?aquifer(bx,low,bz,bx+15,high-1,bz+15,blend):null;
            // The legal carving cut is the original clamped extent,
            // not the later sky-pruned density-volume ceiling.
            if(handoff)retained=new CutCarveFluids(chunkX,chunkZ,low,high,new CarveFluids(aquatic));
            final int segmentHeight=PART_HEIGHT; // keep the public volume bound; split only at full interpolation cells
            var scratch=adjustment==null&&blend==null&&given==null?owned:null;
            var context=scratch==null||scratch.part==null?density.context():scratch.begin(density);
            if(scratch==null||scratch.part==null)context.blendAccess(blend);
            // Native pre_sky_top: global air above the aquifer and proven
            // negative final density. Never change the given, beard or
            // blended owner, or the raw public density-volume contract.
            if(aquatic!=null&&adjustment==null&&blend==null&&given==null)
                high=density.stockSkyTop(context,bx,bz,low,high,aquatic.skyAbove());
            int h=high-low, parts=(h+segmentHeight-1)/segmentHeight;
            float[][] samples=scratch==null||scratch.part==null?new float[parts][]:scratch.part;
            // Only the explicit bulk reference selects a typed beardifier.
            // Ordinary, retained, blended, given and detached callbacks keep
            // their original individual sample path.
            StructureBeardifier bulk=blend==null&&given==null&&defaultSolid==solid&&ordinaryCarveCut(chunkX,chunkZ)
                    &&adjustment instanceof StructureBeardifier beard?beard:null;
            boolean[] applied=bulk==null?null:new boolean[parts];
            boolean ordinary=(NATIVE_TILE_ROWS||NATIVE_EARLY_TILES)&&aquatic!=null&&aquatic.ordinaryBoxProofs()&&adjustment==null&&blend==null&&given==null
                    &&defaultSolid==solid&&!density.legacyRandom()&&ordinaryCarveCut(chunkX,chunkZ);
            int[] rows=null;StockEarlyDensity compact=null;
            if(NATIVE_EARLY_TILES&&ordinary&&h>0&&(scratch==null||scratch.faces==null)){
                rows=new int[h*16];
                if(StockEarlyDensity.enabled()&&scratch==null&&StockTileWriter.enabled()&&h<=384&&(h&15)==0)
                    compact=new StockEarlyDensity(h);
                else for(int part=0;part<parts;part++){
                    int n=Math.min(segmentHeight,h-part*segmentHeight)*256;
                    samples[part]=scratch==null?new float[n]:scratch.buffer(part,n);
                }
                if(density.writeEarlyTiles(context,bx,low,bz,h,samples,rows,aquatic,compact)==null){rows=null;compact=null;}
            }
            // Only the guarded early material owner can use the new
            // Y-outer writer. The historic post-only lane stays intact.
            boolean earlyWriter=rows!=null&&StockTileWriter.enabled();
            if(rows==null)for(int part=0;part<parts;part++) {
                int start=part*segmentHeight, size=Math.min(segmentHeight,h-start);
                var volume=new TerrainNoise.Volume(16,size,16,bx,low+start,bz,1,1,1);
                if(scratch==null)samples[part]=density.densityForBaseTerrain(context,volume,given);
                else if(scratch.faces!=null)samples[part]=density.densityWithFaces(context,volume,scratch.faces);
                else density.writeBaseTerrain(context,volume,scratch.buffer(part,volume.size()));
                if(bulk!=null)applied[part]=bulk.addTo(samples[part],volume);
            }
            // Native D310 row reduction still applies to the actually
            // sampled unknown holes, never to untouched proved words.
            if(ordinary&&(NATIVE_TILE_ROWS||rows!=null))rows=ordinaryTileRows(samples,h,bx,low,bz,aquatic,rows,compact);
            if(earlyWriter){
                var writeScratch=scratch==null?new StockTileWriter.Scratch():scratch.tileWriter();
                StockTileWriter.fill(samples,rows,h,bx,low,bz,level.minY,defaultSolid,AIR,blocks,floor,surface,density,aquatic,marks,writeScratch,compact);
            }else for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
                int c=horizontal(x,z),tile=((z>>2)*4+(x>>2))*h;
                for(int y=high-1;y>=low;y--) {
                    int row=rows==null?TerrainAquifer.UNKNOWN_ROW:rows[tile+y-low],id;
                    if(TerrainAquifer.earlyRow(row)){
                        id=row==TerrainAquifer.SOLID_ROW?defaultSolid:row&~TerrainAquifer.EARLY_FLUID_ROW;
                        aquatic.clearMark();
                    }else{
                        int part=(y-low)/segmentHeight,local=(y-low)%segmentHeight;
                        float d=samples[part][(x*16+z)*Math.min(segmentHeight,h-part*segmentHeight)+local];
                        // In each pinned graph the beardifier is added at the final density root, before the aquifer.
                        if(adjustment!=null&&(applied==null||!applied[part]))d+=adjustment.sample(bx+x,y,bz+z);
                        if(aquatic==null)id=material(y,d,defaultSolid);
                        else if(row!=TerrainAquifer.UNKNOWN_ROW){
                            id=d>0f?defaultSolid:row;aquatic.clearMark();
                        }else id=aquatic.substance(bx+x,y,bz+z,d);
                    }
                    blocks[((y-level.minY)<<8)|c]=id;
                    if(id!=AIR) surface[c]=Math.max(surface[c],y+1);
                    if(id==defaultSolid) floor[c]=Math.max(floor[c],y+1);
                    if(aquatic!=null&&aquatic.marksFluid())
                        marks.get((y-level.minY)>>4).add(x|((y&15)<<4)|(z<<8));
                }
            }
        }
        return new CpuFill(new Chunk(level,blocks,floor,surface,marks.stream().map(List::copyOf).toList()),retained);
    }

    private static int[] ordinaryTileRows(float[][] samples,int height,int bx,int low,int bz,TerrainAquifer aquatic,int[] rows,StockEarlyDensity compact){
        if(rows==null){rows=new int[16*height];Arrays.fill(rows,TerrainAquifer.UNKNOWN_ROW);}
        // The selected Overworld family has native cell_height eight;
        // the fixed 192 split and level bounds are aligned to it.
        if((height&7)!=0)return rows;
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++){
            int tileId=tz*4+tx,tile=tileId*height;
            for(int start=0;start<height;start+=8){
                if(TerrainAquifer.earlyRow(rows[tile+start]))continue;
                int part=start/PART_HEIGHT,local=start%PART_HEIGHT,n=Math.min(PART_HEIGHT,height-part*PART_HEIGHT);
                float[] slice=compact==null?samples[part]:compact.tile(tileId);
                int cell=compact==null?local:compact.cellOffset(tileId,start);
                int nonSolid=0;
                // Native classify_tile_density only needs zero, or >=6,
                // nonpositive blocks for the row proof; every mixed row's
                // individual signs are still read at the actual writer.
                filled: for(int x=tx*4;x<tx*4+4;x++)for(int z=tz*4;z<tz*4+4;z++){
                    int at=compact==null?(x*16+z)*n+cell:cell+((((z&3)<<2)|(x&3))<<3);
                    for(int y=0;y<8;y++)if(!(slice[at+y]>0f)&&++nonSolid==6)break filled;
                }
                if(nonSolid==0)Arrays.fill(rows,tile+start,tile+start+8,TerrainAquifer.SOLID_ROW);
                else if(nonSolid>=6||aquatic.globalRows(low+start,low+start+8))aquatic.proveRows(rows,tile+start,bx+tx*4,low+start,bz+tz*4,low+start+8);
            }
        }
        return rows;
    }

    /** Native StructureWorld.base_height_program, distinct from the
     * getBaseColumn probe: no hit returns the WORLD bottom, including an
     * overlapping but empty noise cut. The stock solid/fluid categories
     * suffice for both height predicates here. */
    int baseHeight(int blockX,int blockZ,Level level,boolean oceanFloor){
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        if(high<=low)return level.minY;
        var aq=settings.localAquifer?aquifer(blockX,low,blockZ,blockX,high-1,blockZ):null;
        var whole=new TerrainNoise.Volume(1,high-low,1,blockX,low,blockZ,1,1,1);
        int y=density.highestBaseTerrain(density.context(),whole,(by,d)->{
            if(d>0f)return true;
            int id=aq==null?material(by,d,solid):aq.substance(blockX,by,blockZ,d);
            return id!=AIR&&(!oceanFloor||id==solid);
        });
        return y==Integer.MIN_VALUE?level.minY:y;
    }

    public Column column(int blockX,int blockZ,Level level) {
        return column(blockX,blockZ,level,solid);
    }

    Column stoneColumn(int blockX,int blockZ,Level level) {
        return column(blockX,blockZ,level,STONE);
    }

    private Column column(int blockX,int blockZ,Level level,int defaultSolid) {
        int low=Math.max(level.minY,settings.minY);
        int high=Math.min(level.topExclusive(),settings.minY+settings.height);
        int floor=low, surface=low;
        int[] blocks=new int[Math.max(0,high-low)];
        if (high>low) {
            TerrainAquifer aquatic=settings.localAquifer?aquifer(blockX,low,blockZ,blockX,high-1,blockZ):null;
            var volume=new TerrainNoise.Volume(1,high-low,1,blockX,low,blockZ,1,1,1);
            var context=density.context();
            float[] samples=STOCK_COLUMN_SKY&&settings==Setting.OVERWORLD&&aquatic!=null
                    ?density.stockColumnMaterialPrefix(context,volume,aquatic):null;
            if(samples==null)samples=density.densityForBaseTerrain(context,volume);
            else if(AIR!=0)Arrays.fill(blocks,samples.length,blocks.length,AIR);
            for(int y=low;y<low+samples.length;y++) {
                int id=aquatic==null?material(y,samples[y-low],defaultSolid):aquatic.substance(blockX,y,blockZ,samples[y-low]);
                blocks[y-low]=id;
                if(id!=AIR) surface=y+1;
                if(id==defaultSolid) floor=y+1;
            }
        }
        return new Column(low,blocks,floor,surface);
    }

    final class CarveFluids implements FluidLookup {
        private final TerrainAquifer local;
        private CarveFluids(TerrainAquifer local){ this.local=local; }
        CarveFluids(int bx,int low,int bz,int high,ClimateRouter.BlendAccess blend) {
            local=settings.localAquifer?aquifer(bx,low,bz,bx+15,high-1,bz+15,blend):null;
        }
        public int at(int x,int y,int z) { return local==null?material(y,0f,solid):local.substance(x,y,z,0f); }
        public boolean marks() { return local!=null&&local.marksFluid(); }
    }

    CarveFluids carveFluids(int bx,int low,int bz,int high) { return carveFluids(bx,low,bz,high,null); }
    CarveFluids carveFluids(int bx,int low,int bz,int high,ClimateRouter.BlendAccess blend) {
        return new CarveFluids(bx,low,bz,high,blend);
    }

    private TerrainAquifer aquifer(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        return aquifer(minX,minY,minZ,maxX,maxY,maxZ,null);
    }

    private TerrainAquifer aquifer(int minX,int minY,int minZ,int maxX,int maxY,int maxZ,ClimateRouter.BlendAccess blend) {
        return new TerrainAquifer(density,seed,settings.sea,AIR,fluid,LAVA,STONE,minX,minY,minZ,maxX,maxY,maxZ,blend);
    }

    private int material(int y,float d,int defaultSolid) {
        if (d>0f) return defaultSolid;
        if (y<Math.min(-54,settings.sea)) return LAVA;
        return y<settings.sea?fluid:AIR;
    }

    private static int horizontal(int x,int z) { return (Objects.checkIndex(z,16)<<4)|Objects.checkIndex(x,16); }
    private static int stateId(String name) { return REGISTRIES.blockStates().decode(new StringTag("minecraft:"+name)); }
}
