package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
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
    @FunctionalInterface private interface Rule { int choose(Cursor cursor); }
    @FunctionalInterface private interface Condition { boolean matches(Cursor cursor); }
    @FunctionalInterface private interface Positional { WorldgenRandomBits at(int x,int y,int z); }

    private final SurfaceAssets assets;
    private final SurfaceAssets.Settings settings;
    private final int defaultBlock;
    private final NoiseTerrain terrain;
    private final ClimateRouter density;
    private final ClimateBiomeSource.Resolver climate;
    private final QuartLookup ownQuarts;
    private final String fixedBiome;
    private final long seed;
    private final BiomeZoom zoom;
    private final Positional position;
    private final WorldgenRandom.LegacyPositions legacy;
    private final WorldgenRandom.XoroshiroPositions modern;
    private final Map<String,TerrainNoise> noises=new HashMap<>();
    private final TerrainNoise primary;
    private final int[] bands;
    private final Rule root;
    private final OreDensity.ChunkScope oreCorners;
    private String missingRuleNoise;
    private StockNoiseMemo noiseMemo;

    void useNoiseMemo(StockNoiseMemo memo) {
        noiseMemo=java.util.Objects.requireNonNull(memo);
    }

    public SurfaceTerrain(SurfaceAssets assets,String name,long seed,ClimateBiomeSource source,Object custom) {
        this.assets=java.util.Objects.requireNonNull(assets,"verified surface assets");
        settings=assets.readSettings(name);
        defaultBlock=switch(settings.name()) {
            case "minecraft:nether" -> state("minecraft:netherrack");
            case "minecraft:end" -> state("minecraft:end_stone");
            default -> STONE;
        };
        this.seed=seed;
        terrain=new NoiseTerrain(name,seed);
        density=new ClimateRouter(name,seed,true);
        climate=source.resolver(new ClimateRouter(name,seed));
        ownQuarts=climate::biomeAtQuart;
        fixedBiome=source.fixedBiome()?climate.biomeAtQuart(0,0,0):null;
        zoom=BiomeZoom.forSeed(seed);
        legacy=settings.legacy()?new WorldgenRandom.Legacy(seed).forkPositional():null;
        modern=settings.legacy()?null:new WorldgenRandom.Xoroshiro(seed).forkPositional();
        position=legacy==null?modern::at:legacy::at;
        primary=noise("minecraft:surface");
        bands=clayBands(fromHash("minecraft:clay_bands"));
        boolean stock=custom==null&&settings.rule().equals("minecraft:overworld");
        oreCorners=stock?new OreDensity.ChunkScope():null;
        root=stock?compileOverworld():compileRule(custom==null?settings.rule():custom,0);
    }

    ClimateBiomeSource.History history() { return climate.history(); }
    void restoreHistory(ClimateBiomeSource.History history) { climate.restoreHistory(history); }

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
        return chunk(cx,cz,level,biomeLevel,carve,adjustment,ownQuarts);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment,QuartLookup quartLookup) {
        return chunk(cx,cz,level,biomeLevel,carve,adjustment,quartLookup,null);
    }

    NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment,QuartLookup quartLookup,
                             LegacyTerrainBlender blender) {
        return chunk(cx,cz,level,biomeLevel,carve,adjustment,quartLookup,blender,null);
    }

    NoiseTerrain.Chunk chunkWithFreshBase(int cx,int cz,NoiseTerrain.Level level,Supplier<CarvePlan> carve,
                                         StockBasePrefetch.Body base) {
        if(oreCorners==null||!settings.name().equals("minecraft:overworld")||noiseMemo!=null)
            throw new IllegalArgumentException("base prefetch requires ordinary stock Overworld surface");
        return chunk(cx,cz,level,level,carve,null,ownQuarts,null,java.util.Objects.requireNonNull(base));
    }

    private NoiseTerrain.Chunk chunk(int cx,int cz,NoiseTerrain.Level level,NoiseTerrain.Level biomeLevel,
                             Supplier<CarvePlan> carve,NoiseTerrain.DensityAdjustment adjustment,QuartLookup quartLookup,
                             LegacyTerrainBlender blender,StockBasePrefetch.Body base) {
        SurfaceBiomeEdge.verify(climate,cx,cz,biomeLevel);
        var from=base!=null?base.take(settings.name(),seed,cx,cz,level)
                :noiseMemo==null?terrain.chunk(cx,cz,level,adjustment,blender)
                :noiseMemo.chunk(terrain,cx,cz,level,adjustment,blender);
        int lo=Math.max(level.minY(),settings.minY());
        int hi=Math.min(level.topExclusive(),settings.minY()+settings.height());
        if(hi<=lo) return from;
        CarvePlan plan=carve==null?null:carve.get();
        if(plan!=null&&plan.mask.size()==0) plan=null;
        var carvedFluids=plan==null?null:terrain.carveFluids(cx<<4,lo,cz<<4,hi,blender);
        if(missingRuleNoise!=null) throw new IllegalStateException(
                "Missing element ResourceKey[minecraft:worldgen/noise / "+missingRuleNoise+"]");
        if(oreCorners!=null) oreCorners.select(cx<<4,cz<<4);
        // Both generation and the noise memo return an exclusively owned chunk.
        // Keep its storage and only retain the wrapper for heights and fluid marks.
        int[] blocks=from.takeStates(), floor=new int[256], surface=new int[256];
        Arrays.fill(floor,level.minY()); Arrays.fill(surface,level.minY());
        int fluidWords=(level.height()+63)>>>6;
        long[] needsFluid=new long[256*fluidWords];
        for(int section=level.minY()>>4;section<level.topExclusive()>>4;section++)
            for(int off:from.fluidUpdates(section)) {
                int y=(section<<4)+(off>>4&15);
                markFluid(needsFluid,fluidWords,((off>>8&15)<<4)|(off&15),y-level.minY());
            }
        // As the original material run does, read block biomes through the quart zoom.
        var context=density.context();
        context.blendAccess(blender);
        var tile=density.new SurfaceTile(context,cx<<4,cz<<4);
        var c=new Cursor(biomeLevel.minY()>>2,(biomeLevel.topExclusive()-1)>>2,quartLookup,tile,
                fixedBiome!=null&&quartLookup==ownQuarts?null:zoom.new ColumnCorners(cx<<4,lo,cz<<4,hi));
        int[] ceiling=new int[hi-lo];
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
                    int next=root.choose(c);
                    if(carved&&(next==NONE||!plan.protectedStates.contains(next))) {
                        int removed=carvedFluids.at(bx,y,bz);
                        if(removed!=STONE) {
                            carvedTop|=c.above==1;
                            blocks[idx]=removed;
                            if(removed!=AIR&&carvedFluids.marks()) markFluid(needsFluid,fluidWords,at,y-level.minY());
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
                    if(BLOCKS.fluid(next)) markFluid(needsFluid,fluidWords,at,y-level.minY());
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
                int id=blocks[((y-level.minY())<<8)|at];
                if(surface[at]==level.minY() && BLOCKS.height(id,WS)) surface[at]=y+1;
                if(floor[at]==level.minY() && BLOCKS.height(id,OF)) floor[at]=y+1;
                if(surface[at]!=level.minY() && floor[at]!=level.minY()) break;
            }
            for(int word=fluidWords-1;word>=0;word--) {
                long bits=needsFluid[at*fluidWords+word];
                while(bits!=0) {
                    int bit=63-Long.numberOfLeadingZeros(bits);
                    int y=level.minY()+(word<<6)+bit;
                    marks.get((y-level.minY())>>4).add(x|((y&15)<<4)|(z<<8));
                    bits&=~(1L<<bit);
                }
            }
        }
        return new NoiseTerrain.Chunk(level,blocks,floor,surface,marks.stream().map(List::copyOf).toList());
    }

    private static void markFluid(long[] bits,int words,int column,int y) {
        bits[column*words+(y>>>6)]|=1L<<(y&63);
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

    private final class Cursor {
        final String[] biomeCache;
        Map<BiomeZoom.Quart,String> wrappedBiomes;
        final int lowQuart,highQuart;
        final QuartLookup quartLookup;
        final ClimateRouter.SurfaceTile tile;
        final BiomeZoom.ColumnCorners corners;
        final Map<TerrainNoise,Double> noise2=new HashMap<>();
        int x,y,z,above,below,water,surfaceDepth,minSurface;
        int biomeY;
        String blockBiome;
        boolean steep;
        Cursor(int lowQuart,int highQuart,QuartLookup quartLookup,ClimateRouter.SurfaceTile tile,
               BiomeZoom.ColumnCorners corners) {
            this.corners=corners;
            this.tile=tile;
            this.lowQuart=lowQuart; this.highQuart=highQuart;
            this.biomeCache=corners==null?null:new String[Math.multiplyExact(highQuart-lowQuart+1,36)];
            this.quartLookup=quartLookup;
        }
        void reset(int x,int z,int slopeX,int slopeZ) {
            this.x=x; this.z=z; steep=slopeX<=-4||slopeZ>=4;
            surfaceDepth=(int)((double)primary.sample(x,0,z)*2.75+3.0+position.at(x,0,z).nextDouble()*0.25);
            minSurface=Integer.MIN_VALUE;
            blockBiome=null;
            noise2.clear();
        }
        double noise(TerrainNoise n,boolean threeD) {
            return threeD?n.volumePoint(x,y,z,1.0,1.0,1f):noise2.computeIfAbsent(n,k->(double)k.sample(x,0,z));
        }
        String biome() {
            // An external or blended lookup can override even a fixed source.
            if(corners==null) return fixedBiome;
            // Several predicates query the same block before material selection completes.
            if(blockBiome!=null&&biomeY==y) return blockBiome;
            int corner=corners.cornerIndex(x,y,z);
            if(corner>=0) {
                // Cache by the clamped quart, exactly as the original map did.
                int qy=Math.clamp(corners.quartY(corner),lowQuart,highQuart);
                int at=corners.cacheIndex(corner,qy,lowQuart);
                blockBiome=biomeCache[at];
                if(blockBiome==null)
                    biomeCache[at]=blockBiome=quartLookup.at(corners.quartX(corner),qy,corners.quartZ(corner));
            } else {
                // Wrapped block coordinates can fall outside the local lattice.
                var q=corners.corner(x,y,z);
                int qy=Math.clamp(q.y(),lowQuart,highQuart);
                int at=corners.cacheIndex(q.x(),qy,q.z(),lowQuart,highQuart);
                if(at>=0) {
                    blockBiome=biomeCache[at];
                    if(blockBiome==null) biomeCache[at]=blockBiome=quartLookup.at(q.x(),qy,q.z());
                } else {
                    var key=new BiomeZoom.Quart(q.x(),qy,q.z());
                    if(wrappedBiomes==null) wrappedBiomes=new HashMap<>();
                    blockBiome=wrappedBiomes.computeIfAbsent(key,k->quartLookup.at(k.x(),k.y(),k.z()));
                }
            }
            biomeY=y;
            return blockBiome;
        }
        int preliminary() {
            if(minSurface==Integer.MIN_VALUE) {
                // The preliminary surface is filled over a chunk volume in the original.
                // Bulk interpolation can differ from the scalar path at cell boundaries.
                float value=tile.at(x,z);
                minSurface=(int)Math.floor(value)+surfaceDepth-8;
            }
            return minSurface;
        }
    }

    // SurfaceAssets verifies the complete 26.4.1 export. Compile its top-level
    // choices in file order, preserving each noise and positional RNG factory.
    // Custom rules always use the recursive compiler, even for named references.
    private Rule compileOverworld() {
        var sequence=ClimateRouter.list(map(assets.rules.get(settings.rule())).get("sequence"));
        Rule bedrock=compileRule(sequence.get(0),2);
        Rule copper=compileRule(sequence.get(1),2);
        Rule iron=compileRule(sequence.get(2),2);
        Rule surface=compileRule(map(sequence.get(3)).get("then_run"),3);
        var underground=ClimateRouter.list(map(assets.rules.get(sequence.get(4))).get("sequence"));
        Rule sulfur=compileRule(map(underground.get(0)).get("then_run"),5);
        Rule ice=compileRule(map(underground.get(1)).get("then_run"),5);
        Rule deepslate=compileRule(underground.get(2),4);
        int stone=state(map(sequence.get(5)).get("result_state"));
        int bedrockEnd=settings.minY()+5;
        return c->{
            int y=c.y,block;
            if(y<bedrockEnd&&(block=bedrock.choose(c))!=NONE)return block;
            if(y>=0&&y<50&&(block=copper.choose(c))!=NONE)return block;
            if(y>=-60&&y< -8&&(block=iron.choose(c))!=NONE)return block;
            if(y>=c.preliminary()&&(block=surface.choose(c))!=NONE)return block;
            // Even an ordinary stone block advances a history-sensitive biome search.
            String biome=c.biome();
            if(biome.equals("minecraft:sulfur_caves")&&(block=sulfur.choose(c))!=NONE)return block;
            if(biome.equals("minecraft:ice_caves")&&(block=ice.choose(c))!=NONE)return block;
            if(y<8&&(block=deepslate.choose(c))!=NONE)return block;
            return stone;
        };
    }

    private Rule compileRule(Object value,int recursion) {
        if(recursion>96) throw new IllegalArgumentException("surface rule too deep");
        if(value instanceof String key) return compileRule(assets.rules.get(ClimateRouter.qualified(key)),recursion+1);
        var fields=map(value);
        return switch(SurfaceRuleCodec.type(fields)) {
            case "minecraft:block","block" -> {
                int id=state(fields.get("result_state"));
                yield cursor->id;
            }
            case "minecraft:sequence","sequence" -> {
                var children=ClimateRouter.list(fields.get("sequence")).stream()
                        .map(v->compileRule(v,recursion+1)).toArray(Rule[]::new);
                yield cursor->{
                    for (var branch:children) {
                        int output=branch.choose(cursor);
                        if(output!=NONE) return output;
                    }
                    return NONE;
                };
            }
            case "minecraft:bandlands","bandlands" -> {
                var noise=noise("minecraft:clay_bands_offset");
                yield cursor->bands[(cursor.y+Math.round((float)cursor.noise(noise,false)*4.0f)+192)%192];
            }
            case "minecraft:ore_vein","ore_vein" -> {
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
                var fieldsReader=new OreDensity(assets,this::noise,new DepthReference(),oreCorners);
                var shape=fieldsReader.read(fields.get("density"),recursion+1);
                var richness=fieldsReader.read(fields.get("richness"),recursion+1);
                var gap=fieldsReader.read(fields.get("filler_gap"),recursion+1);
                int ore=state(fields.get("ore_block")), raw=state(fields.get("raw_ore_block")), filler=state(fields.get("filler_block"));
                float chance=SurfaceRuleCodec.floatRange(fields.get("raw_ore_chance"),0f,1f);
                Positional rnd=factory("minecraft:ore");
                yield cursor->{
                    int x=cursor.x,y=cursor.y,z=cursor.z;
                    float valueAt=shape.at(x,y,z,true);
                    if(valueAt<=0f) return NONE;
                    var source=rnd.at(x,y,z);
                    if(source.nextFloat()>valueAt) return NONE;
                    if(source.nextFloat()<richness.at(x,y,z,false)&&gap.at(x,y,z,false)<0f)
                        return source.nextFloat()<chance?raw:ore;
                    return filler;
                };
            }
            case "minecraft:condition","condition" -> {
                var predicate=compileCondition(fields.get("if_true"),recursion+1);
                var next=compileRule(fields.get("then_run"),recursion+1);
                yield cursor->predicate.matches(cursor)?next.choose(cursor):NONE;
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
                yield cursor->{ double v=cursor.noise(noise,threeD); return v>=lo&&v<=hi; };
            }
            case "minecraft:vertical_gradient","vertical_gradient" -> {
                String id=ClimateRouter.qualified(text(f.get("random_name")));
                Positional random=factory(id);
                int trueAt=anchor(f.get("true_at_and_below")),falseAt=anchor(f.get("false_at_and_above"));
                yield cursor->cursor.y<=trueAt || (cursor.y<falseAt
                        && random.at(cursor.x,cursor.y,cursor.z).nextFloat() < 1.0-((double)cursor.y-trueAt)/(falseAt-(double)trueAt));
            }
            case "minecraft:y_above","y_above" -> {
                int at=anchor(f.get("anchor")),m=multiplier(f.get("surface_depth_multiplier"));
                boolean add=bool(f.get("add_stone_depth"));
                yield cursor->cursor.y+(add?cursor.above:0)>=at+m*cursor.surfaceDepth;
            }
            case "minecraft:water","water" -> {
                int at=integer(f.get("offset")),m=multiplier(f.get("surface_depth_multiplier"));
                boolean add=bool(f.get("add_stone_depth"));
                yield cursor->cursor.water==Integer.MIN_VALUE
                        || cursor.y+(add?cursor.above:0)>=cursor.water+at+m*cursor.surfaceDepth;
            }
            case "minecraft:temperature","temperature" -> cursor->
                    !(SurfaceTemperatures.at(assets,cursor.biome(),cursor.x,cursor.y,cursor.z,settings.sea())>=0.15f);
            case "minecraft:steep","steep" -> cursor->cursor.steep;
            case "minecraft:hole","hole" -> cursor->cursor.surfaceDepth<=0;
            case "minecraft:above_preliminary_surface","above_preliminary_surface" -> cursor->cursor.y>=cursor.preliminary();
            case "minecraft:not","not" -> {
                var inner=compileCondition(f.get("invert"),recursion+1);
                yield cursor->!inner.matches(cursor);
            }
            case "minecraft:stone_depth","stone_depth" -> {
                int offset=integer(f.get("offset")),range=integer(f.get("secondary_depth_range"));
                boolean add=bool(f.get("add_surface_depth"));
                String kind=text(f.get("surface_type"));
                boolean ceiling=kind.equals("ceiling");
                if(!ceiling&&!kind.equals("floor")) throw new IllegalArgumentException("stone_depth surface_type");
                TerrainNoise secondary=range==0?null:noise("minecraft:surface_secondary");
                yield cursor->(ceiling?cursor.below:cursor.above)
                        <=1+offset+(add?cursor.surfaceDepth:0)
                        +(range==0?0:(int)((cursor.noise(secondary,false)+1.0)/2.0*range));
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
