package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static calcite.world.SurfaceAssets.map;
import static calcite.world.SurfaceAssets.state;
import static calcite.world.SurfaceAssets.text;
import static calcite.world.SurfaceRuleCodec.bool;
import static calcite.world.SurfaceRuleCodec.integer;
import static calcite.world.SurfaceRuleCodec.number;

/** Pinned surface material interpreter; detached from the live chunk scheduler. */
public final class SurfaceTerrain {
    private static final int NONE=-1;
    private static final int AIR=state("minecraft:air"), STONE=state("minecraft:stone"),
            WATER=state("minecraft:water"), DIRT=state("minecraft:dirt"), PACKED_ICE=state("minecraft:packed_ice"), SNOW=state("minecraft:snow_block");
    private static final ChunkProperties BLOCKS=ChunkProperties.vanilla26_4_1();
    private static final int WS=WorldChunk.Heightmap.WORLD_SURFACE.mask();
    private static final int OF=WorldChunk.Heightmap.OCEAN_FLOOR.mask();
    private static final int BOTTOM_CEILING=-32512;
    // ClimateRouter's chunk_surface_level field.
    private static final int PRELIMINARY_SURFACE=7;
    @FunctionalInterface private interface Rule {
        int choose(Cursor cursor);
        /** Native apply_spans: only yet-unanswered solid positions enter a rule. */
        default void paint(Cursor c,SolidRun run,BitSet remaining,Spans scratch,int depth){
            for(int i=remaining.previousSetBit(run.top-run.base);i>=0;i=remaining.previousSetBit(i-1)){
                run.at(c,i);int state=choose(c);
                if(state!=NONE){scratch.made[i]=state;remaining.clear(i);}
            }
        }
    }
    @FunctionalInterface private interface Condition {
        boolean matches(Cursor c);
        default void select(Cursor c,SolidRun run,BitSet remaining,BitSet pass){
            for(int i=remaining.previousSetBit(run.top-run.base);i>=0;i=remaining.previousSetBit(i-1)){
                run.at(c,i);if(matches(c))pass.set(i);
            }
        }
    }
    @FunctionalInterface private interface ColumnCondition extends Condition {
        @Override default void select(Cursor c,SolidRun run,BitSet remaining,BitSet pass){
            run.at(c,run.top-run.base);if(matches(c))pass.or(remaining);
        }
    }
    @FunctionalInterface private interface Partition { void split(Cursor c,SolidRun run,BitSet remaining,BitSet pass); }
    private static Condition partition(Condition scalar,Partition partition){
        return new Condition(){
            public boolean matches(Cursor c){return scalar.matches(c);}
            public void select(Cursor c,SolidRun run,BitSet remaining,BitSet pass){partition.split(c,run,remaining,pass);}
        };
    }
    private record SolidRun(int base,int top,int bottom,int aboveTop,int ceiling,int water){
        void at(Cursor c,int i){c.y=base+i;c.above=top-c.y+aboveTop;c.below=c.y-ceiling+1;c.water=water;}
        void atLeast(BitSet remaining,BitSet pass,long height){
            pass.or(remaining);int cut=(int)Math.clamp(height-base,0L,(long)top-base+1);pass.clear(0,cut);
        }
        void atMost(BitSet remaining,BitSet pass,long height){
            pass.or(remaining);int cut=(int)Math.clamp(height-base+1,0L,(long)top-base+1);
            if(cut<pass.length())pass.clear(cut,pass.length());
        }
    }
    /** Scratch is per column request, not shared by saved or live worlds. */
    private static final class Spans{
        final int[] made;
        final BitSet remaining=new BitSet();
        final BitSet[] masks=new BitSet[98];
        Spans(int height){made=new int[height];}
        BitSet mask(int depth){
            if(masks[depth]==null)masks[depth]=new BitSet(made.length);
            var bits=masks[depth];bits.clear();return bits;
        }
    }
    private static Rule blockRule(int state){
        return new Rule(){
            public int choose(Cursor c){return state;}
            public void paint(Cursor c,SolidRun run,BitSet remaining,Spans scratch,int depth){
                for(int i=remaining.nextSetBit(0);i>=0;){
                    int end=remaining.nextClearBit(i);Arrays.fill(scratch.made,i,end,state);i=remaining.nextSetBit(end);
                }
                remaining.clear();
            }
        };
    }
    private static Rule sequenceRule(List<Rule> children){
        return new Rule(){
            public int choose(Cursor c){
                for(var branch:children){int value=branch.choose(c);if(value!=NONE)return value;}
                return NONE;
            }
            public void paint(Cursor c,SolidRun run,BitSet remaining,Spans scratch,int depth){
                for(var branch:children){if(remaining.isEmpty())return;branch.paint(c,run,remaining,scratch,depth+1);}
            }
        };
    }
    private static Rule conditionRule(Condition pred,Rule then){
        return new Rule(){
            public int choose(Cursor c){return pred.matches(c)?then.choose(c):NONE;}
            public void paint(Cursor c,SolidRun run,BitSet remaining,Spans scratch,int depth){
                var pass=scratch.mask(depth);pred.select(c,run,remaining,pass);
                if(pass.isEmpty())return;
                remaining.andNot(pass);then.paint(c,run,pass,scratch,depth+1);remaining.or(pass);
            }
        };
    }
    @FunctionalInterface private interface Positional { WorldgenRandomBits at(int x,int y,int z); }

    private final SurfaceAssets assets;
    private final SurfaceAssets.Settings settings;
    private final int defaultBlock;
    private final NoiseTerrain terrain;
    private final ClimateRouter density;
    private final ClimateBiomeSource.Resolver climate;
    private final long seed;
    private final BiomeZoom zoom;
    private final Positional position;
    private final WorldgenRandom.LegacyPositions legacy;
    private final WorldgenRandom.XoroshiroPositions modern;
    private final Map<String,TerrainNoise> noises=new HashMap<>();
    private final Map<TerrainNoise,Integer> columnNoiseSlots=new java.util.IdentityHashMap<>();
    private final TerrainNoise primary;
    private final int[] bands;
    private final Rule root;
    private final StockOreVeins stockVeins;
    private String missingRuleNoise;
    private boolean oreRule;

    public SurfaceTerrain(SurfaceAssets assets,String name,long seed,ClimateBiomeSource source,Object custom) {
        this(assets,name,seed,source,custom,null);
    }
    SurfaceTerrain(SurfaceAssets assets,String name,long seed,ClimateBiomeSource source,Object custom,NoiseTerrain.FillScratch scratch) {
        this.assets=java.util.Objects.requireNonNull(assets,"verified surface assets");
        settings=assets.readSettings(name);
        defaultBlock=switch(settings.name()) {
            case "minecraft:nether" -> state("minecraft:netherrack");
            case "minecraft:end" -> state("minecraft:end_stone");
            default -> STONE;
        };
        this.seed=seed;
        terrain=new NoiseTerrain(name,seed,null,scratch);
        density=new ClimateRouter(name,seed,true);
        climate=source.resolver(new ClimateRouter(name,seed));
        zoom=BiomeZoom.forSeed(seed);
        legacy=settings.legacy()?new WorldgenRandom.Legacy(seed).forkPositional():null;
        modern=settings.legacy()?null:new WorldgenRandom.Xoroshiro(seed).forkPositional();
        position=legacy==null?modern::at:legacy::at;
        primary=noise("minecraft:surface");
        bands=clayBands(fromHash("minecraft:clay_bands"));
        stockVeins=custom==null?StockOreVeins.stock(assets,settings,this::noise):null;
        root=compileRule(custom==null?settings.rule():custom,0);
    }

    record CarvePlan(CarvingGeometry.Mask mask,Set<Integer> protectedStates) {}
    @FunctionalInterface interface QuartLookup { String at(int x,int y,int z); }

    public NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level) {
        return chunk(cx,cz,level,null);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,Supplier<CarvePlan> carve) {
        return chunk(cx,cz,level,level,carve);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,Supplier<CarvePlan> carve) {
        return chunk(cx,cz,level,biomeLevel,carve,null);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment) {
        return chunk(cx,cz,level,biomeLevel,carve,adjustment,climate::biomeAtQuart);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment,QuartLookup quartLookup) {
        return chunk(cx,cz,level,biomeLevel,carve,adjustment,quartLookup,null);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment,QuartLookup quartLookup,
                             LegacyTerrainBlender blender) {
        return chunk(cx,cz,level,biomeLevel,carve,adjustment,quartLookup,blender,false);
    }

    /** Reference receipt follows the native choice: a beardified chunk can
     * take the sampler corners, not the already-filled blocks. */
    NoiseTerrain.Chunk chunkWithCpuReference(int cx,int cz,NoiseTerrain.Level level,
            Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment) {
        return chunk(cx,cz,level,level,carve,adjustment,climate::biomeAtQuart,null,true);
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment,QuartLookup quartLookup,
                             LegacyTerrainBlender blender,boolean reference) {
        SurfaceBiomeEdge.verify(climate,cx,cz,biomeLevel);
        int lo=Math.max(level.minY(),settings.minY());
        int hi=Math.min(level.topExclusive(),settings.minY()+settings.height());
        NoiseTerrain.FluidLookup retained=null;
        NoiseTerrain.Chunk from;
        if(reference && hi>lo) {
            if(adjustment!=null) from=terrain.chunkWithCpuCorners(cx,cz,level,adjustment);
            else {
                var given=terrain.consumeCpuFill(terrain.cpuFillReference(cx,cz,level),cx,cz,level);
                from=given.chunk();retained=given.fluids();
            }
        } else if(carve!=null&&blender==null&&NoiseTerrain.ordinaryCarveCut(cx,cz)){
            var filled=terrain.fillForCarving(cx,cz,level,adjustment);
            from=filled.chunk();retained=filled.fluids();
        } else from=terrain.chunk(cx,cz,level,adjustment,blender);
        if(hi<=lo) return from;
        CarvePlan plan=carve==null?null:carve.get();
        if(plan!=null&&plan.mask.size()==0) plan=null;
        NoiseTerrain.FluidLookup carvedFluids=plan==null?null:
                retained==null?terrain.carveFluids(cx<<4,lo,cz<<4,hi,blender):retained;
        if(missingRuleNoise!=null) throw new IllegalStateException(
                "Missing element ResourceKey[minecraft:worldgen/noise / "+missingRuleNoise+"]");
        int n=level.height()*256;
        int[] blocks=new int[n], floor=new int[256], surface=new int[256];
        Arrays.fill(floor,level.minY()); Arrays.fill(surface,level.minY());
        for(int y=level.minY();y<level.topExclusive();y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++)
            blocks[((y-level.minY())<<8)|(z<<4)|x]=from.state(x,y,z);
        boolean[] needsFluid=new boolean[n];
        for(int section=level.minY()>>4;section<level.topExclusive()>>4;section++)
            for(int off:from.fluidUpdates(section)) {
                int y=(section<<4)+(off>>4&15);
                needsFluid[((y-level.minY())<<8)|((off>>8&15)<<4)|(off&15)]=true;
            }
        Map<BiomeZoom.Quart,String> biomes=new HashMap<>();
        // As the original material run does, read block biomes through the quart zoom.
        var context=density.context();
        context.blendAccess(blender);
        var preliminaryVolume=new TerrainNoise.Volume(16,1,16,cx<<4,0,cz<<4,1,1,1);
        int oreTop=lo;
        if(oreRule)for(int x=0;x<16;x++)for(int z=0;z<16;z++)
            oreTop=Math.max(oreTop,Math.min(hi,from.worldSurface(x,z)));
        var c=new Cursor(context,biomes,biomeLevel.minY()>>2,(biomeLevel.topExclusive()-1)>>2,
                quartLookup,preliminaryVolume,lo,Math.max(lo+1,oreTop),hi,blender==null);
        int[] ceiling=new int[hi-lo];
        var spans=new Spans(hi-lo);
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            int at=(z<<4)|x, bx=(cx<<4)+x, bz=(cz<<4)+z;
            c.reset(bx,bz,
                     Math.max(lo,from.worldSurface(Math.min(15,x+1),z))-Math.max(lo,from.worldSurface(Math.max(0,x-1),z)),
                     Math.max(lo,from.worldSurface(x,Math.min(15,z+1)))-Math.max(lo,from.worldSurface(x,Math.max(0,z-1))));
            int bottom=lo+BOTTOM_CEILING;
            int initial=Math.max(lo,Math.min(hi,from.worldSurface(x,z)));
            c.y=initial;
            String topBiome=c.biome();
            int top=topBiome.equals("minecraft:eroded_badlands")
                    ?badlands(blocks,at,bx,bz,initial,lo,hi,level):initial;
            for(int y=lo;y<top;y++) {
                int id=blocks[((y-level.minY())<<8)|at];
                if(BLOCKS.air(id)||BLOCKS.fluid(id)) bottom=y+1;
                ceiling[y-lo]=bottom;
            }
            // The native material owner paints original solid runs before
            // flushing carves; neither newly made air nor ore feeds a later
            // rule's stone depth. Keep the original water/ceiling of each run.
            paintRuns(c,blocks,at,lo,top,level,ceiling,spans);
            int above=0, water=Integer.MIN_VALUE;
            boolean carvedTop=false;
            for(int y=top-1;y>=lo;y--) {
                int idx=((y-level.minY())<<8)|at, old=blocks[idx];
                boolean carved=plan!=null&&plan.mask.carved(x,y,z);
                if(BLOCKS.air(old)) {
                    above=0; water=Integer.MIN_VALUE;
                    if(!carved) carvedTop=false;
                } else if(BLOCKS.fluid(old)) {
                    if(water==Integer.MIN_VALUE) water=y+1;
                    if(!carved) carvedTop=false;
                } else {
                    c.y=y; c.above=++above; c.below=y-ceiling[y-lo]+1; c.water=water;
                    int next=spans.made[y-lo];
                    if(carved&&(next==NONE||!plan.protectedStates.contains(next))) {
                        int removed=carvedFluids.at(bx,y,bz);
                        if(removed!=STONE) {
                            carvedTop|=c.above==1;
                            blocks[idx]=removed;
                            if(removed!=AIR&&carvedFluids.marks()) needsFluid[idx]=true;
                            continue;
                        }
                    }
                    if(carvedTop) {
                        if(next==DIRT) {
                            c.above=1;
                            next=root.choose(c);
                        }
                        carvedTop=false;
                    }
                    if(next==NONE) next=AIR;
                    blocks[idx]=next;
                    if(BLOCKS.fluid(next)) needsFluid[idx]=true;
                }
            }
            if(topBiome.equals("minecraft:frozen_ocean")||topBiome.equals("minecraft:deep_frozen_ocean"))
                iceberg(blocks,at,bx,bz,initial,c.preliminary(),topBiome,level,plan==null?null:plan.mask);
        }
        // ProtoChunk.getBlockState reads canonical air from a section with no non-air blocks,
        // even when that section's palette contains an explicit cave-air state.
        for(int section=0;section<level.height()/16;section++) {
            int start=section*4096,end=start+4096;
            boolean occupied=false;
            for(int b=start;b<end;b++) if(!BLOCKS.air(blocks[b])) { occupied=true; break; }
            if(!occupied) Arrays.fill(blocks,start,end,AIR);
        }
        var marks=new ArrayList<List<Integer>>();
        for(int i=0;i<level.height()/16;i++) marks.add(new ArrayList<>());
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
            int at=(z<<4)|x;
            for(int y=level.topExclusive()-1;y>=level.minY();y--) {
                int offset=((y-level.minY())<<8)|at;
                int id=blocks[offset];
                if(surface[at]==level.minY() && BLOCKS.height(id,WS)) surface[at]=y+1;
                if(floor[at]==level.minY() && BLOCKS.height(id,OF)) floor[at]=y+1;
                if(needsFluid[offset]) marks.get((y-level.minY())>>4).add(x|((y&15)<<4)|(z<<8));
            }
        }
        return new NoiseTerrain.Chunk(level,blocks,floor,surface,marks.stream().map(List::copyOf).toList());
    }

    private void paintRuns(Cursor cursor,int[] blocks,int column,int low,int high,NoiseTerrain.Level level,
                           int[] ceiling,Spans scratch){
        Arrays.fill(scratch.made,NONE);
        int above=0,water=Integer.MIN_VALUE;
        for(int y=high-1;y>=low;){
            int old=blocks[((y-level.minY())<<8)|column];
            if(BLOCKS.air(old)){above=0;water=Integer.MIN_VALUE;y--;continue;}
            if(BLOCKS.fluid(old)){if(water==Integer.MIN_VALUE)water=y+1;y--;continue;}
            int top=y;
            do{y--;if(y<low)break;old=blocks[((y-level.minY())<<8)|column];}
            while(!BLOCKS.air(old)&&!BLOCKS.fluid(old));
            int bottom=y+1;
            var run=new SolidRun(low,top,bottom,above+1,ceiling[top-low],water);
            var remaining=scratch.remaining;remaining.clear();remaining.set(bottom-low,top-low+1);
            root.paint(cursor,run,remaining,scratch,0);
            above+=top-bottom+1;
        }
    }

    private int badlands(int[] blocks,int column,int x,int z,int height,int lo,int hi,NoiseTerrain.Level level) {
        double surface=Math.abs((double)noise("minecraft:badlands_surface").sample(x,0,z)*8.25);
        double pillar=noise("minecraft:badlands_pillar").sample(x*0.2,0,z*0.2)*15.0f;
        double buffer=Math.min(surface,pillar);
        if(buffer<=0.0) return height;
        double roof=Math.abs((double)noise("minecraft:badlands_pillar_roof").sample(x*.75,0,z*.75)*1.5);
        int start=Math.min((int)Math.floor(64.0+Math.min(buffer*buffer*2.5,Math.ceil(roof*50.0)+24.0)),hi-1);
        if(height>start) return height;
        for(int y=start;y>=lo;y--) {
            int id=at(blocks,column,y,level);
            if(!BLOCKS.air(id)&&!BLOCKS.fluid(id)) break;
            if(water(id)) return height;
        }
        for(int y=start;y>=lo&&BLOCKS.air(at(blocks,column,y,level));y--) {
            blocks[((y-level.minY())<<8)|column]=defaultBlock;
            height=Math.max(height,y+1);
        }
        return height;
    }

    private void iceberg(int[] blocks,int column,int x,int z,int initial,int lowest,String biome,NoiseTerrain.Level level,CarvingGeometry.Mask mask) {
        double surface=Math.abs((double)noise("minecraft:iceberg_surface").sample(x,0,z)*8.25);
        double pillar=noise("minecraft:iceberg_pillar").sample(x*1.28,0,z*1.28)*15.0f;
        double buffer=Math.min(surface,pillar);
        if(buffer<=1.8) return;
        double roof=Math.abs((double)noise("minecraft:iceberg_pillar_roof").sample(x*1.17,0,z*1.17)*1.5);
        double height=Math.min(buffer*buffer*1.2,Math.ceil(roof*40.0)+14.0);
        int sea=settings.sea();
        if(SurfaceTemperatures.at(assets,biome,x,sea,z,sea)>0.1f) height-=2.0;
        if(height<=2.0) return;
        int bottom=(int)(sea-height-7.0), top=(int)(height+sea);
        var random=position.at(x,0,z);
        int maxSnow=2+random.nextInt(4), minSnow=sea+18+random.nextInt(10), count=0;
        for(int y=Math.max(initial,top+1);y>=lowest;y--) {
            int id=at(blocks,column,y,level);
            boolean ice=(BLOCKS.air(id)&&y<top&&random.nextDouble()>0.01)
                    ||(water(id)&&y>bottom&&y<sea&&random.nextDouble()>0.15);
            if(ice) {
                int rock=PACKED_ICE;
                if(count<=maxSnow&&y>minSnow) { rock=SNOW; count++; }
                if(y>=level.minY()&&y<level.topExclusive()&&(mask==null||!mask.carved(x&15,y,z&15)))
                    blocks[((y-level.minY())<<8)|column]=rock;
            }
        }
    }

    private static int at(int[] data,int column,int y,NoiseTerrain.Level level) {
        if(y<level.minY()||y>=level.topExclusive()) return AIR;
        return data[((y-level.minY())<<8)|column];
    }

    private static boolean water(int state) {
        if(state==WATER) return true;
        if(!BLOCKS.fluid(state)) return false;
        return VanillaWorldRegistries.v26_4_1().commandText(state).startsWith("minecraft:water[");
    }

    private record OreFields(OreDensity.Field shape,OreDensity.Field richness,OreDensity.Field gap,
                             boolean prepareShape,boolean privateSamplers) {}

    private final class Cursor {
        final ClimateRouter.Context densityScratch;
        final Map<BiomeZoom.Quart,String> biomeCache;
        final int lowQuart,highQuart;
        final QuartLookup quartLookup;
        final TerrainNoise.Volume preliminaryVolume;
        final int oreBottom,oreTop;
        final String[] blockBiomes;
        final int[] biomeEpoch;
        final SurfaceTemperatures.Column temperatures=new SurfaceTemperatures.Column(assets);
        private java.util.IdentityHashMap<Object,OreFields> preparedOres;
        final boolean stockOreCut;
        private StockOreVeins.Buffers oreBuffers;
        final double[] noise2=new double[columnNoiseSlots.size()];
        final int[] noiseEpoch=new int[columnNoiseSlots.size()];
        int epoch;
        int x,y,z,above,below,water,surfaceDepth,minSurface;
        boolean steep;
        Cursor(ClimateRouter.Context densityScratch,Map<BiomeZoom.Quart,String> biomes,int lowQuart,int highQuart,
               QuartLookup quartLookup,TerrainNoise.Volume preliminaryVolume,int oreBottom,int oreTop,int high,boolean unblended) {
            this.preliminaryVolume=preliminaryVolume;
            this.oreBottom=oreBottom;this.oreTop=oreTop;
            int bx=preliminaryVolume.x(),bz=preliminaryVolume.z();
            stockOreCut=stockVeins!=null&&unblended&&oreTop-oreBottom>=8
                    &&bx>=-30_000_000&&bx<=30_000_000-16&&bz>=-30_000_000&&bz<=30_000_000-16;
            blockBiomes=new String[high-oreBottom+1];biomeEpoch=new int[blockBiomes.length];
            this.densityScratch=densityScratch; this.biomeCache=biomes; this.lowQuart=lowQuart; this.highQuart=highQuart;
            this.quartLookup=quartLookup;
        }
        StockOreVeins.Buffers stockOres(){
            if(!stockOreCut)return null;
            if(oreBuffers==null)oreBuffers=stockVeins.fill(preliminaryVolume.x(),preliminaryVolume.z(),oreBottom,oreTop);
            return oreBuffers;
        }
        OreFields prepare(Object id,java.util.function.Supplier<OreFields> factory) {
            if(preparedOres==null)preparedOres=new java.util.IdentityHashMap<>();
            return preparedOres.computeIfAbsent(id,unused->{
                var fields=factory.get();
                if(fields.prepareShape) {
                    // The native shape is the initial terrain's narrowed volume,
                    // not a volume widened later by an eroded-badlands pillar.
                    fields.shape.beginVolume(new TerrainNoise.Volume(16,oreTop-oreBottom,16,
                            preliminaryVolume.x(),oreBottom,preliminaryVolume.z(),1,1,1));
                }
                return fields;
            });
        }
        void reset(int x,int z,int slopeX,int slopeZ) {
            temperatures.reset(x,z);
            this.x=x; this.z=z; steep=slopeX<=-4||slopeZ>=4;
            surfaceDepth=(int)((double)primary.sample(x,0,z)*2.75+3.0+position.at(x,0,z).nextDouble()*0.25);
            minSurface=Integer.MIN_VALUE;
            epoch++;
        }
        double noise(TerrainNoise n,int slot,boolean threeD) {
            if(threeD)return n.volumePoint(x,y,z,1.0,1.0,1f);
            if(noiseEpoch[slot]!=epoch){
                noise2[slot]=(double)n.sample(x,0,z);
                noiseEpoch[slot]=epoch;
            }
            return noise2[slot];
        }
        String biome() {
            int i=y-oreBottom,at=i>=0&&i<blockBiomes.length?i:-1;
            // Native Runs.block_biome retains one block-biome result per Y
            // as successive conditions partition the same column.
            if(at>=0&&biomeEpoch[at]==epoch)return blockBiomes[at];
            BiomeZoom.Quart corner=zoom.corner(x,y,z);
            // Persisted noise biome palettes clamp Y to the neighbor chunk's vertical range.
            var key=new BiomeZoom.Quart(corner.x(),Math.clamp(corner.y(),lowQuart,highQuart),corner.z());
            String biome=biomeCache.computeIfAbsent(key,k->quartLookup.at(k.x(),k.y(),k.z()));
            if(at>=0){blockBiomes[at]=biome;biomeEpoch[at]=epoch;}
            return biome;
        }
        int preliminary() {
            if(minSurface==Integer.MIN_VALUE) {
                // The preliminary surface is filled over a chunk volume in the original.
                // Bulk interpolation can differ from the scalar path at cell boundaries.
                float value=density.terrainBulkValue(densityScratch,PRELIMINARY_SURFACE,x,0,z,preliminaryVolume);
                minSurface=(int)Math.floor(value)+surfaceDepth-8;
            }
            return minSurface;
        }
    }

    private Rule compileRule(Object value,int recursion) {
        if(recursion>96) throw new IllegalArgumentException("surface rule too deep");
        if(value instanceof String key) return compileRule(assets.rules.get(ClimateRouter.qualified(key)),recursion+1);
        var fields=map(value);
        return switch(SurfaceRuleCodec.type(fields)) {
            case "minecraft:block","block" -> {
                int id=state(fields.get("result_state"));
                yield blockRule(id);
            }
            case "minecraft:sequence","sequence" -> {
                var children=ClimateRouter.list(fields.get("sequence")).stream().map(v->compileRule(v,recursion+1)).toList();
                yield sequenceRule(children);
            }
            case "minecraft:bandlands","bandlands" -> {
                var noise=noise("minecraft:clay_bands_offset");
                int slot=columnSlot(noise);
                yield cursor->bands[(cursor.y+Math.round((float)cursor.noise(noise,slot,false)*4.0f)+192)%192];
            }
            case "minecraft:ore_vein","ore_vein" -> {
                oreRule=true;
                final class DepthReference implements OreDensity.Field {
                    private TerrainDensity overworld;
                    private ClimateRouter.Context context;
                    public float at(int x,int y,int z,boolean volume) {
                        if(overworld==null) {
                            overworld=new TerrainDensity("overworld",seed,settings.legacy());
                            context=overworld.context();
                        }
                        return overworld.scalarClimateDepth(context,x,y,z);
                    }
                }
                java.util.function.Supplier<OreFields> factory=()->{
                    var fieldsReader=new OreDensity(assets,this::noise,new DepthReference(),settings,seed);
                    var shape=fieldsReader.read(fields.get("density"),recursion+1);
                    boolean prepare=fieldsReader.preparedVolume();
                    var richness=fieldsReader.read(fields.get("richness"),recursion+1);
                    var gap=fieldsReader.read(fields.get("filler_gap"),recursion+1);
                    return new OreFields(shape,richness,gap,prepare,fieldsReader.preparedVolume());
                };
                var original=factory.get(); // validate once, before the first terrain operation
                Object oreId=new Object();
                int ore=state(fields.get("ore_block")), raw=state(fields.get("raw_ore_block")), filler=state(fields.get("filler_block"));
                float chance=SurfaceRuleCodec.floatRange(fields.get("raw_ore_chance"),0f,1f);
                Positional rnd=factory("minecraft:ore");
                int kind=stockVeins==null?-1:StockOreVeins.kind(fields);
                yield new Rule(){
                    public int choose(Cursor cursor){
                        var chosen=original.privateSamplers?cursor.prepare(oreId,factory):original;
                        int x=cursor.x,y=cursor.y,z=cursor.z;
                        var stock=kind<0?null:cursor.stockOres();
                        float valueAt=stock!=null&&stock.inside(x,y,z)?stock.density(kind,x,y,z)
                                :chosen.shape.at(x,y,z,y>=cursor.oreBottom&&y<cursor.oreTop);
                        if(valueAt<=0f)return NONE;
                        var source=rnd.at(x,y,z);
                        if(source.nextFloat()>valueAt)return NONE;
                        if(source.nextFloat()<chosen.richness.at(x,y,z,false)&&chosen.gap.at(x,y,z,false)<0f)
                            return source.nextFloat()<chance?raw:ore;
                        return filler;
                    }
                    public void paint(Cursor c,SolidRun run,BitSet remaining,Spans scratch,int depth){
                        var stock=kind<0?null:c.stockOres();
                        if(stock==null||run.base<stock.low||run.top>=stock.high){
                            Rule.super.paint(c,run,remaining,scratch,depth);return;
                        }
                        // Native apply_spans skips every non-positive density
                        // and still consumes the original positional draws.
                        int base=stock.maskStart(kind);
                        for(long bits=stock.mask(kind,c.x,c.z);bits!=0;){
                            int top=63-Long.numberOfLeadingZeros(bits);
                            bits^=1L<<top;
                            int i=base+top-run.base;
                            if(i<0||i>run.top-run.base||!remaining.get(i))continue;
                            run.at(c,i);int state=choose(c);
                            if(state!=NONE){scratch.made[i]=state;remaining.clear(i);}
                        }
                    }
                };
            }
            case "minecraft:condition","condition" -> {
                var predicate=compileCondition(fields.get("if_true"),recursion+1);
                var next=compileRule(fields.get("then_run"),recursion+1);
                yield conditionRule(predicate,next);
            }
            default -> throw new IllegalArgumentException("unsupported material rule: "+fields.get("type"));
        };
    }

    private Condition compileCondition(Object value,int recursion) {
        if(recursion>96) throw new IllegalArgumentException("surface condition too deep");
        if(value instanceof String key) return compileCondition(assets.conditions.get(ClimateRouter.qualified(key)),recursion+1);
        var f=map(value);
        return switch(SurfaceRuleCodec.type(f)) {
            case "minecraft:biome","biome" -> {
                Set<String> names=SurfaceRuleCodec.biomes(f.get("biome_is"));
                yield cursor->names.contains(cursor.biome());
            }
            case "minecraft:noise_threshold","noise_threshold" -> {
                String key=ClimateRouter.qualified(text(f.get("noise")));
                double lo=number(f.get("min_threshold")),hi=number(f.get("max_threshold"));
                boolean threeD=f.get("is_3d")!=null&&bool(f.get("is_3d"));
                if(!assets.noises.containsKey(key)) {
                    if(missingRuleNoise==null) missingRuleNoise=key;
                    yield cursor->false;
                }
                var noise=noise(key);
                int slot=threeD?-1:columnSlot(noise);
                Condition predicate=cursor->{double v=cursor.noise(noise,slot,threeD);return v>=lo&&v<=hi;};
                yield threeD?predicate:(ColumnCondition)predicate::matches;
            }
            case "minecraft:vertical_gradient","vertical_gradient" -> {
                String id=ClimateRouter.qualified(text(f.get("random_name")));
                Positional random=factory(id);
                int trueAt=anchor(f.get("true_at_and_below")),falseAt=anchor(f.get("false_at_and_above"));
                Condition scalar=cursor->cursor.y<=trueAt || (cursor.y<falseAt
                        && random.at(cursor.x,cursor.y,cursor.z).nextFloat() < 1.0-((double)cursor.y-trueAt)/(falseAt-(double)trueAt));
                yield partition(scalar,(c,r,in,out)->{
                    r.atMost(in,out,trueAt);
                    int hi=Math.min(r.top,falseAt-1)-r.base,lo=Math.max(r.bottom,trueAt+1)-r.base;
                    if(hi>=lo)for(int i=in.previousSetBit(hi);i>=lo;i=in.previousSetBit(i-1)){
                        r.at(c,i);if(scalar.matches(c))out.set(i);
                    }
                });
            }
            case "minecraft:y_above","y_above" -> {
                int at=anchor(f.get("anchor")),m=multiplier(f.get("surface_depth_multiplier"));
                boolean add=bool(f.get("add_stone_depth"));
                yield partition(cursor->cursor.y+(add?cursor.above:0)>=at+m*cursor.surfaceDepth,(c,r,in,out)->{
                    int cutoff=at+m*c.surfaceDepth;
                    if(add){if(r.top+r.aboveTop>=cutoff)out.or(in);}else r.atLeast(in,out,cutoff);
                });
            }
            case "minecraft:water","water" -> {
                int at=integer(f.get("offset")),m=multiplier(f.get("surface_depth_multiplier"));
                boolean add=bool(f.get("add_stone_depth"));
                yield partition(cursor->cursor.water==Integer.MIN_VALUE
                        || cursor.y+(add?cursor.above:0)>=cursor.water+at+m*cursor.surfaceDepth,(c,r,in,out)->{
                    if(r.water==Integer.MIN_VALUE){out.or(in);return;}
                    int cutoff=r.water+at+m*c.surfaceDepth;
                    if(add){if(r.top+r.aboveTop>=cutoff)out.or(in);}else r.atLeast(in,out,cutoff);
                });
            }
            case "minecraft:temperature","temperature" -> cursor->
                    !(cursor.temperatures.at(cursor.biome(),cursor.y,settings.sea())>=0.15f);
            case "minecraft:steep","steep" -> (ColumnCondition)cursor->cursor.steep;
            case "minecraft:hole","hole" -> (ColumnCondition)cursor->cursor.surfaceDepth<=0;
            case "minecraft:above_preliminary_surface","above_preliminary_surface" -> partition(cursor->cursor.y>=cursor.preliminary(),
                    (c,r,in,out)->r.atLeast(in,out,c.preliminary()));
            case "minecraft:not","not" -> {
                var inner=compileCondition(f.get("invert"),recursion+1);
                yield partition(cursor->!inner.matches(cursor),(c,r,in,out)->{inner.select(c,r,in,out);out.xor(in);});
            }
            case "minecraft:stone_depth","stone_depth" -> {
                int offset=integer(f.get("offset")),range=integer(f.get("secondary_depth_range"));
                boolean add=bool(f.get("add_surface_depth"));
                String kind=text(f.get("surface_type"));
                boolean ceiling=kind.equals("ceiling");
                if(!ceiling&&!kind.equals("floor")) throw new IllegalArgumentException("stone_depth surface_type");
                TerrainNoise secondary=range==0?null:noise("minecraft:surface_secondary");
                int slot=range==0?-1:columnSlot(secondary);
                yield partition(cursor->(ceiling?cursor.below:cursor.above)
                        <=1+offset+(add?cursor.surfaceDepth:0)
                        +(range==0?0:(int)((cursor.noise(secondary,slot,false)+1.0)/2.0*range)),(c,r,in,out)->{
                    int most=1+offset+(add?c.surfaceDepth:0)+(range==0?0:(int)((c.noise(secondary,slot,false)+1.0)/2.0*range));
                    if(ceiling)r.atMost(in,out,(long)r.ceiling+most-1);
                    else r.atLeast(in,out,(long)r.top+r.aboveTop-most);
                });
            }
            default -> throw new IllegalArgumentException("unsupported material condition: "+f.get("type"));
        };
    }

    private WorldgenRandomBits fromHash(String key) {
        return legacy==null?modern.fromHashOf(key):legacy.fromHashOf(key);
    }

    private static int[] clayBands(WorldgenRandomBits random) {
        int[] out=new int[192];
        Arrays.fill(out,state("minecraft:terracotta"));
        int orange=state("minecraft:orange_terracotta");
        for(int i=0;i<192;i++) {
            i+=random.nextInt(5)+1;
            if(i<192) out[i]=orange;
        }
        color(out,random,1,state("minecraft:yellow_terracotta"));
        color(out,random,2,state("minecraft:brown_terracotta"));
        color(out,random,1,state("minecraft:red_terracotta"));
        int white=state("minecraft:white_terracotta"),gray=state("minecraft:light_gray_terracotta");
        int count=9+random.nextInt(7);
        for(int n=0,start=0;n<count&&start<192;n++,start+=random.nextInt(16)+4) {
            out[start]=white;
            if(start>1&&random.nextBoolean()) out[start-1]=gray;
            if(start+1<192&&random.nextBoolean()) out[start+1]=gray;
        }
        return out;
    }

    private static void color(int[] out,WorldgenRandomBits random,int base,int id) {
        int n=6+random.nextInt(10);
        for(int i=0;i<n;i++) {
            int length=base+random.nextInt(3),start=random.nextInt(192);
            Arrays.fill(out,start,Math.min(start+length,192),id);
        }
    }

    private Positional factory(String key) {
        if(legacy==null) {
            var child=modern.fromHashOf(key).forkPositional();
            return child::at;
        }
        var child=legacy.fromHashOf(key).forkPositional();
        return child::at;
    }

    private int columnSlot(TerrainNoise noise) {
        Integer existing=columnNoiseSlots.get(noise);
        if(existing!=null)return existing;
        int slot=columnNoiseSlots.size();
        columnNoiseSlots.put(noise,slot);
        return slot;
    }

    private TerrainNoise noise(String key) {
        return noises.computeIfAbsent(key,id->TerrainNoise.normal(legacy==null?modern.fromHashOf(id):legacy.fromHashOf(id),
                assets.noiseParameters(id),false));
    }

    private static int multiplier(Object v) {
        int n=integer(v);
        if(n<-20||n>20) throw new IllegalArgumentException("surface depth multiplier out of range");
        return n;
    }

    private int anchor(Object value) {
        Map<?,?> f=map(value);
        Integer a=SurfaceRuleCodec.anchorPart(f.get("absolute")),b=SurfaceRuleCodec.anchorPart(f.get("above_bottom"));
        Integer t=SurfaceRuleCodec.anchorPart(f.get("below_top")),w=SurfaceRuleCodec.anchorPart(f.get("relative_to_sea_level"));
        Integer inner=t!=null?w==null?Integer.valueOf(settings.minY()+settings.height()-1-t):null
                :w==null?null:Integer.valueOf(settings.sea()+w);
        Integer middle=b!=null?inner==null?Integer.valueOf(settings.minY()+b):null:inner;
        if(a!=null&&middle==null) return a;
        if(a==null&&middle!=null) return middle;
        throw new IllegalArgumentException("invalid vertical anchor");
    }

}
