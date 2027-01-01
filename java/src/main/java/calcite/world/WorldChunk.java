package calcite.world;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Region-owner-confined block and biome sections plus adjacent-tick-stable vanilla heightmaps. */
public final class WorldChunk {
    public enum Heightmap {
        WORLD_SURFACE_WG, WORLD_SURFACE, OCEAN_FLOOR_WG, OCEAN_FLOOR, MOTION_BLOCKING, MOTION_BLOCKING_NO_LEAVES;
        int mask() { return 1<<ordinal(); }
    }
    public record Counts(int nonEmpty, int ticking, int fluid, int tickingFluid) {}
    private static final Heightmap[] LIVE={Heightmap.MOTION_BLOCKING, Heightmap.MOTION_BLOCKING_NO_LEAVES,
            Heightmap.OCEAN_FLOOR,Heightmap.WORLD_SURFACE};
    private static final int HEIGHTMAP_COUNT=Heightmap.values().length;
    private static final int LIVE_HEIGHT_MASK=(1<<4)|(1<<5)|(1<<3)|(1<<1);
    // Scratch belongs to the executing owner thread, never a shared chunk.
    private static final ThreadLocal<int[]> PRIME_PENDING=ThreadLocal.withInitial(()->new int[256]);
    private static final boolean STOCK_TICK_BITS_REFERENCE=Boolean.getBoolean("calcite.referenceStockTickBits");
    private StockTickBits[] stockTickBits;
    private final Section[] sections;
    private final BitStorage[] heights;
    private final StockHeightmaps nativeHeightmaps;
    private final int heightBits;
    private final int minY,maxY,bottomSection;
    private long nonEmptyMask;
    private long blockVersion;
    // Last actual edit not proved equivalent for the pinned ordinary
    // ground farm path evaluator. General geometry readers still use
    // blockVersion, including every material edit.
    private long stockFarmPathVersion;
    private WorldChunk checkedFlatGround;
    private boolean checkedFlatMatch;
    // A native Body.Flat/Saved receives CF_FLAT at body installation.
    // Once materialized by an actual state edit CF_LIVE excludes it for
    // the rest of this holder lifetime, even if another edit restores bytes.
    private boolean flatHolderMaterialized;
    private final ChunkProperties properties;
    private final int initialBiome;

    public WorldChunk(int minY,int sections,ChunkProperties properties) {
        this(minY, sections, properties, Objects.requireNonNull(properties, "properties").plainsBiome());
    }

    public WorldChunk(int minY,int sections,ChunkProperties properties,int initialBiome) {
        this(minY,sections,properties,initialBiome,false,null);
    }

    /** Explicit stock heightmap-layout comparison, never the default. */
    WorldChunk(int minY,int sections,ChunkProperties properties,int initialBiome,boolean nativeHeights){
        this(minY,sections,properties,initialBiome,nativeHeights,null);
    }

    private WorldChunk(int minY,int sections,ChunkProperties properties,int initialBiome,
                       boolean nativeHeights,StockHeightmaps inherited){
        if ((minY&15)!=0 || minY < -2032 || sections<1 || sections>254 || minY+sections*16>2032)
            throw new IllegalArgumentException("invalid chunk biome or vertical range");
        this.properties=Objects.requireNonNull(properties,"properties");
        if (initialBiome < 0 || initialBiome >= properties.biomeCount()) throw new IllegalArgumentException("invalid initial biome");
        this.initialBiome=initialBiome;
        this.minY=minY; bottomSection=minY>>4; maxY=minY+sections*16; this.sections=new Section[sections];
        heightBits=Integer.SIZE-Integer.numberOfLeadingZeros(sections*16);
        boolean selected=nativeHeights&&properties==ChunkProperties.vanilla26_4_1();
        this.nativeHeightmaps=selected?(inherited==null?new StockHeightmaps(minY,sections):inherited):null;
        this.heights=selected?null:new BitStorage[HEIGHTMAP_COUNT];
        Arrays.setAll(this.sections,i->new Section());
        if(heights!=null)Arrays.setAll(this.heights,i->new BitStorage(heightBits,256));
    }

    /** A private uniform-ground prototype has no outstanding work, users or light.
     * Materialize independently owned palettes and logical heights, preserving
     * wire order; an explicit native height layout may share only immutable maps. */
    WorldChunk copyUniformGround(){
        var shared=nativeHeightmaps==null?null:nativeHeightmaps.fork();
        var copy=new WorldChunk(minY,sections.length,properties,initialBiome,shared!=null,shared);
        for(int i=0;i<sections.length;i++){
            var section=sections[i];
            copy.restoreSection(minY+(i<<4),section.blocks.copyExact(),section.biomes.copyExact());
        }
        if(shared==null)for(var kind:Heightmap.values())copy.setHeightWords(kind,heightWords(kind));
        return copy;
    }

    /** Read-only equality of the ground packet inputs, without dense voxel scans or
     * allocations. Editing/restoring any detached block or biome palette, heights
     * or occupancy invalidates a uniform ground lighting receipt. */
    boolean matchesUniformGround(WorldChunk ground){
        if(properties!=ground.properties||minY!=ground.minY||maxY!=ground.maxY||nonEmptyMask!=ground.nonEmptyMask)return false;
        for(int i=0;i<sections.length;i++){
            var s=sections[i];var g=ground.sections[i];
            if(!s.blocks.sameExact(g.blocks)||!s.biomes.sameExact(g.biomes)
                    ||s.nonEmpty!=g.nonEmpty||s.fluid!=g.fluid)return false;
        }
        for(int i=0;i<HEIGHTMAP_COUNT;i++)if(!sameHeightWords(i,ground))return false;
        return true;
    }

    /** The immutable configured flat template, not a guessed local floor. */
    boolean matchesFlatBlocks(WorldChunk template){
        if(flatHolderMaterialized)return false;
        if(checkedFlatGround==template)return checkedFlatMatch;
        boolean same=properties==template.properties&&minY==template.minY&&maxY==template.maxY;
        for(Heightmap kind:LIVE)if(same&&!sameHeightWords(kind.ordinal(),template))same=false;
        for(int i=0;same&&i<sections.length;i++){
            if(sections[i].fluid!=0||template.sections[i].fluid!=0
                    ||sections[i].ticking!=template.sections[i].ticking
                    ||!sections[i].biomes.counts().equals(template.sections[i].biomes.counts())){same=false;break;}
            for(int y=0;y<16&&same;y++)same=stockUniformRow(minY+i*16+y)==template.stockUniformRow(minY+i*16+y);
        }
        checkedFlatGround=template;checkedFlatMatch=same;return same;
    }

    /** Worker read cut of the occupied block palettes, with no mutable chunk,
     * biome, heightmap or section-cache reference. Owned by one admission wave. */
    static final class SkySourceCut {
        private final int bottom;
        private final RuntimePalette[] palettes;
        private final boolean stock;
        private SkySourceCut(int bottom,RuntimePalette[] palettes,boolean stock){this.bottom=bottom;this.palettes=palettes;this.stock=stock;}
        boolean stock(){return stock;}
        RuntimePalette palette(int section){return palettes[section];}
        int bottom(){return bottom;}
        int sections(){return palettes.length;}
        boolean empty(int section){return palettes[section]==null;}
        int block(int section,int x,int y,int z){return palettes[section].get((y&15)*256+x+16*z);}
        boolean matches(WorldChunk body){
            if(bottom!=body.minY||palettes.length!=body.sections.length)return false;
            for(int i=0;i<palettes.length;i++){
                var s=body.sections[i];var p=palettes[i];
                if((s.nonEmpty==0)!=(p==null)||p!=null&&!p.sameExact(s.blocks))return false;
            }
            return true;
        }
    }
    SkySourceCut skySourceCut(){
        var palettes=new RuntimePalette[sections.length];
        for(int i=0;i<sections.length;i++)if(sections[i].nonEmpty!=0)palettes[i]=sections[i].blocks.copyExact();
        return new SkySourceCut(minY,palettes,stockSkySourceGeometry());
    }
    // The existing synchronous source scan owns the same held body; a
    // detached worker instead uses its copied SkySourceCut palette.
    boolean stockSkySourceGeometry(){return properties==ChunkProperties.vanilla26_4_1();}
    RuntimePalette skySourcePalette(int section){
        var row=sections[section];return row.nonEmpty==0?null:row.blocks;
    }

    /** Owner-local geometry revision; read-only, not a holder lease. */
    public long blockVersion(){return blockVersion;}
    /** The last unproved change, only for a pinned neutral passive farm
     * path's same-shape receipt. All other readers use blockVersion. */
    public long stockFarmPathVersion(){return stockFarmPathVersion;}
    private static final class FarmPathNeutral {
        private static final ChunkSectionNbt.Registry R=VanillaWorldRegistries.v26_4_1().blockStates();
        private static final int STONE=R.decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone"));
        private static final int GRASS=R.decode(new calcite.wire.NbtCodec.StringTag("minecraft:grass_block"));
        private static final int DIRT=R.decode(new calcite.wire.NbtCodec.StringTag("minecraft:dirt"));
        static boolean fullCube(int state){return state==STONE||state==GRASS||state==DIRT;}
    }
    public int minY() { return minY; }
    public int maxYExclusive() { return maxY; }
    public int sectionCount() { return sections.length; }
    int blockRegistrySize() { return properties.stateCount(); }
    public int block(int x,int y,int z) {
        int col=column(x,z);
        if(y<minY || y>=maxY) return 0;
        int i=(y>>4)-bottomSection;
        return sectionOnlyAir(i) ? 0 : sections[i].blocks.get((y&15)*256+col);
    }

    /** Returns the replaced state, or -1 if the chunk does not consider it a change. */
    public int setBlock(int x,int y,int z,int state) {
        return setBlock(x,y,z,state,properties==ChunkProperties.vanilla26_4_1());
    }

    /** Retained scalar owner for the paired local benchmark and non-stock fallback. */
    int setBlockScalarHeights(int x,int y,int z,int state){return setBlock(x,y,z,state,false);}

    private int setBlock(int x,int y,int z,int state,boolean groupedHeights){
        int col=column(x,z);
        Section s=checkedSectionFor(y);
        if(s.nonEmpty==0 && properties.air(state)) return -1;
        int old=s.blocks.getAndSet((y&15)*256+col,state);
        if(old==state) return -1;
        blockVersion++;
        if(properties!=ChunkProperties.vanilla26_4_1()
                ||!FarmPathNeutral.fullCube(old)||!FarmPathNeutral.fullCube(state))stockFarmPathVersion=blockVersion;
        flatHolderMaterialized=true;
        checkedFlatGround=null;
        s.forgetUniformRow(y&15);
        boolean wasEmpty=s.nonEmpty==0;
        s.count(old,-1); s.count(state,1);
        s.changedRow(y&15,!properties.air(old),!properties.air(state),wasEmpty);
        if(s.groups!=null)s.groups.put(x,y,z,state);
        if(STOCK_TICK_BITS_REFERENCE&&stockTickBits!=null){
            var bits=stockTickBits[(y>>4)-bottomSection];
            boolean ticking=properties.ticking(state)||properties.tickingFluid(state);
            if(bits!=null)bits.put(x,y,z,ticking);
            // Native rebit adds the first newly active section to a chunk
            // that already holds its bits, without a second chunk grant.
            else if(ticking)stockTickBits[(y>>4)-bottomSection]=buildStockTickBits((y>>4)-bottomSection);
        }
        updateOccupancy((y>>4)-bottomSection,s);
        if(groupedHeights)updateStockLiveHeightmaps(x,y,z,col,old,state);
        else for(Heightmap kind : LIVE) updateHeightmap(kind,x,y,z,state);
        return old;
    }

    public int biome(int x,int y,int z) {
        int col=column(x,z);
        return checkedSectionFor(y).biomes.get((y&15)*256+col);
    }
    public void setBiome(int x,int y,int z,int state) {
        int col=column(x,z);
        var palette=checkedSectionFor(y).biomes;
        if(palette.getAndSet((y&15)*256+col,state)!=state){
            flatHolderMaterialized=true;checkedFlatGround=null;
        }
    }

    public int height(Heightmap kind,int x,int z) {
        int i=kind.ordinal(),col=column(x,z);
        return nativeHeightmaps==null?minY+heights[i].get(col):nativeHeightmaps.height(i,col);
    }

    /** One bounded native MapData.update sample, before its height
     * predecessor/radius/dirty-pixel logic. Ordinary stock surfaces
     * require exact bound facts for visible fluid; ceiling has zero
     * depth. No terrain is loaded here. */
    public record DryMapPixel(int color,double height,int size,int waterDepth) {
        public DryMapPixel(int color,double height,int size){this(color,height,size,0);}
        public DryMapPixel {
            if(color<0||color>=SavedMapColors.BLOCKS.length||!Double.isFinite(height)||waterDepth<0||
                    size<1||size>16||Integer.bitCount(size)!=1)throw new IllegalArgumentException("map sample");
        }
        /** Native brightness for a known previous sampled height; the
         * caller still owns its scan/radius/dither and update cadence. */
        public byte shaded(double previous,int imgX,int imgY){
            if(!Double.isFinite(previous))throw new IllegalArgumentException("map predecessor");
            int odd=(imgX+imgY)&1,brightness=1;
            if(color==12){
                double diff=(double)waterDepth*.1+(double)odd*.2;
                if(diff<.5)brightness=2;else if(diff>.9)brightness=0;
            }else{
                double diff=(height-previous)*4.0/(size+4)+(odd-.5)*.4;
                if(diff>.6)brightness=2;else if(diff<-.6)brightness=0;
            }
            return (byte)(color<<2|brightness);
        }
    }
    private static final class DryMapFacts {
        static final int BEDROCK=SurfaceAssets.state("minecraft:bedrock");
        static final int DIRT_COLOR=SavedMapColors.stateNumber(SurfaceAssets.state("minecraft:dirt"));
        static final int STONE_COLOR=SavedMapColors.stateNumber(SurfaceAssets.state("minecraft:stone"));
        static final int WATER_COLOR=liquidColor("minecraft:water"),LAVA_COLOR=liquidColor("minecraft:lava");
        private static int liquidColor(String fluid){
            int color=SavedMapColors.stateNumber(SurfaceAssets.state(fluid));
            // Native legacy_block clamps liquid level 9..15 to 8 and
            // otherwise keeps that state (or a held fluid's source).
            // Its map color is the same for every pinned fluid level;
            // prove this before representing the conversion by a color.
            for(int level=0;level<16;level++){
                int state=SurfaceAssets.state(java.util.Map.of("id",fluid,"properties",
                        java.util.Map.of("level",Integer.toString(level))));
                if(SavedMapColors.stateNumber(state)!=color)return -1;
            }
            return color;
        }
    }
    /** Native ceiling branch samples the global aligned block origin
     * through its wrapping i32 dirt/stone hash, not the terrain's
     * actual blocks. The existing holder is still required by its caller. */
    public Optional<DryMapPixel> stockCeilingMapPixel(int worldX,int worldZ,int scale){
        if(scale<0||scale>4||properties.stateCount()!=ChunkProperties.vanilla26_4_1().stateCount())return Optional.empty();
        int size=1<<scale;
        if(((worldX|worldZ)&(size-1))!=0)return Optional.empty();
        int noise=worldX+worldZ*231871;
        noise=noise*noise*31287121+noise*11;
        int color=((noise>>20)&1)==0?DryMapFacts.DIRT_COLOR:DryMapFacts.STONE_COLOR;
        return Optional.of(new DryMapPixel(color,100.0,size));
    }
    public Optional<DryMapPixel> stockDryMapPixel(int x,int z,int scale){
        return stockMapPixel(x,z,scale,null);
    }
    private int mapFluid(int state,StockFluidFacts facts){
        if(facts==null)return properties.fluid(state)?-1:0;
        int fluid=facts.fluid(state);
        return fluid<0||fluid>2||(fluid!=0)!=properties.fluid(state)?-1:fluid;
    }
    /** Ordinary native non-ceiling sample. Visible fluids need the
     * existing exact pinned world facts; no shape/legacy guess. */
    public Optional<DryMapPixel> stockMapPixel(int x,int z,int scale,StockFluidFacts facts){
        if(scale<0||scale>4||properties.stateCount()!=ChunkProperties.vanilla26_4_1().stateCount())return Optional.empty();
        int size=1<<scale,area=size*size;
        // Native pixel origins are multiples of their scale, which
        // always divides the chunk side. No hidden neighbor access.
        if(x<0||z<0||x>16-size||z>16-size||(x&(size-1))!=0||(z&(size-1))!=0)return Optional.empty();
        // The measured direct scale-zero candidate cut allocation but
        // its wall median worsened. Keep that scale on the original path.
        if(area>1&&properties==ChunkProperties.vanilla26_4_1())return stockMapPixelDirect(x,z,size,area,facts);
        return stockMapPixelScalar(x,z,size,area,facts);
    }

    /** Only the existing owner-local sample uses this scratch. No sample
     * result, chunk reference or terrain state survives between calls. */
    private static final class MapColorTally{
        private static final ThreadLocal<MapColorTally> LOCAL=ThreadLocal.withInitial(MapColorTally::new);
        private final int[] counts=new int[SavedMapColors.BLOCKS.length],order=new int[counts.length];
        private int seen;
        static MapColorTally begin(){
            var t=LOCAL.get();
            for(int i=0;i<t.seen;i++)t.counts[t.order[i]]=0;
            t.seen=0;return t;
        }
        void add(int c){if(counts[c]++==0)order[seen++]=c;}
        int most(){
            int most=0,chosen=0;
            for(int i=0;i<seen;i++){int c=order[i];if(counts[c]>most){most=counts[c];chosen=c;}}
            return chosen;
        }
    }

    /** Same already-held row as block(x,y,z), including the established
     * normalization of empty sections to AIR. Inputs are the checked
     * local pixel coordinates and its checked WORLD_SURFACE interval. */
    private int mapBlock(int col,int y){
        int section=(y>>4)-bottomSection;
        return sectionOnlyAir(section)?0:sections[section].blocks.get(((y&15)<<8)|col);
    }

    private Optional<DryMapPixel> stockMapPixelDirect(int x,int z,int size,int area,StockFluidFacts facts){
        var tally=area==1?null:MapColorTally.begin();
        int waterDepth=0,chosen=0;double sampledHeight=0.0;
        int bedrock=DryMapFacts.BEDROCK;
        for(int dx=0;dx<size;dx++)for(int dz=0;dz<size;dz++){
            int col=((z+dz)<<4)|(x+dx),y=minY+heightValue(Heightmap.WORLD_SURFACE.ordinal(),col),state=bedrock;
            if(y>minY){
                state=mapBlock(col,--y);
                while(y>minY&&SavedMapColors.stateNumber(state)==0){
                    // Every block() read in a proved empty section is the
                    // same pinned map-color-none AIR. Stop at minY exactly
                    // when the native descent would; do not skip a mixed row.
                    if(sectionOnlyAir((y>>4)-bottomSection))y=Math.max(minY,(y&~15)-1);
                    else y--;
                    state=mapBlock(col,y);
                }
            }
            int color=SavedMapColors.stateNumber(state),fluid=mapFluid(state,facts);
            if(fluid<0)return Optional.empty();
            if(y>minY&&fluid!=0){
                int solid=y-1,belowFluid;
                do{
                    belowFluid=mapFluid(mapBlock(col,solid--),facts);
                    if(belowFluid<0)return Optional.empty();
                    waterDepth++;
                }while(solid>minY&&belowFluid!=0);
                if(!facts.sturdy(state,1)){
                    color=fluid==1?DryMapFacts.WATER_COLOR:DryMapFacts.LAVA_COLOR;
                    if(color<0)return Optional.empty();
                }
            }
            if(tally==null)chosen=color;else tally.add(color);
            // Preserve native dx-outer/dz-inner f64 division/addition,
            // even for the scalar scale-zero result.
            sampledHeight+=(double)y/area;
        }
        if(tally!=null)chosen=tally.most();
        return Optional.of(new DryMapPixel(chosen,sampledHeight,size,waterDepth/area));
    }

    /** Exact previous local traversal for rebound properties. */
    private Optional<DryMapPixel> stockMapPixelScalar(int x,int z,int size,int area,StockFluidFacts facts){
        int[] counts=new int[SavedMapColors.BLOCKS.length],order=new int[counts.length];
        int seen=0,waterDepth=0;double sampledHeight=0.0;
        int bedrock=DryMapFacts.BEDROCK;
        // Preserve native ddx-outer/ddz-inner order and first-encounter
        // tie break, as well as its per-column f64 division and addition.
        for(int dx=0;dx<size;dx++)for(int dz=0;dz<size;dz++){
            int bx=x+dx,bz=z+dz,y=height(Heightmap.WORLD_SURFACE,bx,bz),state=bedrock;
            if(y>minY){
                state=block(bx,--y,bz);
                while(y>minY&&SavedMapColors.stateNumber(state)==0)state=block(bx,--y,bz);
            }
            int color=SavedMapColors.stateNumber(state),fluid=mapFluid(state,facts);
            if(fluid<0)return Optional.empty();
            if(y>minY&&fluid!=0){
                // Native samples at least one block below the visible
                // fluid. It counts even the terminal dry below-block,
                // decrements solid before the minY test, and accepts
                // any stock fluid in the depth run (not just water).
                int solid=y-1,belowFluid;
                do{
                    belowFluid=mapFluid(block(bx,solid--,bz),facts);
                    if(belowFluid<0)return Optional.empty();
                    waterDepth++;
                }while(solid>minY&&belowFluid!=0);
                // Sturdy UP FULL retains the block's own map color.
                // Otherwise native FluidState.createLegacyBlock:
                // pinned water/lava levels share one proved color.
                if(!facts.sturdy(state,1)){
                    color=fluid==1?DryMapFacts.WATER_COLOR:DryMapFacts.LAVA_COLOR;
                    if(color<0)return Optional.empty();
                }
            }
            if(counts[color]++==0)order[seen++]=color;
            sampledHeight+=(double)y/area;
        }
        int most=0,chosen=0;
        for(int i=0;i<seen;i++){int color=order[i];if(counts[color]>most){most=counts[color];chosen=color;}}
        return Optional.of(new DryMapPixel(chosen,sampledHeight,size,waterDepth/area));
    }
    public long[] heightWords(Heightmap kind) {
        int i=kind.ordinal();return nativeHeightmaps==null?heights[i].words():nativeHeightmaps.words(i);
    }

    /** Loads a saved packed heightmap without rebuilding or changing its representation. */
    public void setHeightWords(Heightmap kind, long[] words) {
        int index = kind.ordinal();
        var stored = new BitStorage(heightBits, 256, words);
        for (int height : stored.values()) {
            if (height > maxY - minY) throw new IllegalArgumentException("heightmap entry outside dimension");
        }
        if(nativeHeightmaps==null)heights[index]=stored;
        else nativeHeightmaps.replace(index,stored);
        checkedFlatGround=null;
    }

    /** Replaces a section from an already parsed document, retaining its packet palette order. */
    void restoreSection(int y, RuntimePalette blocks, RuntimePalette biomes) {
        Section target=replaceSection(y,blocks,biomes);
        target.nonEmpty = target.ticking = target.fluid = target.tickingFluid = 0;
        for (RuntimePalette.Count count : target.blocks.counts()) target.count(count.value(), count.count());
        target.resetRows();
        updateOccupancy((y>>4)-bottomSection,target);
    }

    /** Native Section.from_counted_container, only for the checked stock
     * generator's freshly packed body and counts from the same dense scan. */
    void restoreStockSection(int y,StockGeneratedSections.Packed packed,RuntimePalette biomes){
        if(properties!=ChunkProperties.vanilla26_4_1())throw new IllegalArgumentException("expected stock generation owner");
        var target=replaceSection(y,packed.palette(),biomes);var c=packed.counts();
        target.nonEmpty=c.nonEmpty();target.ticking=c.ticking();target.fluid=c.fluid();target.tickingFluid=c.tickingFluid();
        target.resetRows();updateOccupancy((y>>4)-bottomSection,target);
    }

    private Section replaceSection(int y,RuntimePalette blocks,RuntimePalette biomes){
        Section target=checkedSectionFor(y);
        if((y&15)!=0)throw new IllegalArgumentException("section position not aligned");
        if(blocks!=null&&(blocks.kind()!=RuntimePalette.Kind.BLOCK_STATES||blocks.registrySize()!=properties.stateCount()))
            throw new IllegalArgumentException("wrong section block registry");
        if(biomes!=null){
            if(biomes.kind()!=RuntimePalette.Kind.BIOMES||biomes.registrySize()!=properties.biomeCount())
                throw new IllegalArgumentException("wrong section biome registry");
            target.biomes=biomes;
        }
        if(blocks!=null)target.blocks=blocks;
        checkedFlatGround=null;target.groups=null;
        if(STOCK_TICK_BITS_REFERENCE&&stockTickBits!=null){
            stockTickBits[(y>>4)-bottomSection]=null;
            boolean any=false;for(var bits:stockTickBits)if(bits!=null){any=true;break;}
            if(!any)stockTickBits=null;
        }
        return target;
    }
    ChunkSectionNbt copySectionPalettes(ChunkSectionNbt section, ChunkSectionNbt.Registry blocks,
                                      ChunkSectionNbt.Registry biomes) {
        Section current = checkedSectionFor(section.y() * 16);
        section = section.withPalette(RuntimePalette.Kind.BLOCK_STATES, blocks, current.blocks);
        if (!section.tag().children().containsKey("biomes"))
            section = section.withPalette(RuntimePalette.Kind.BIOMES, biomes, current.biomes);
        return section;
    }

    private boolean sectionOnlyAir(int i) {
        return i<Long.SIZE ? (nonEmptyMask & (1L<<i))==0 : sections[i].nonEmpty==0;
    }
    private void updateOccupancy(int i,Section section) {
        if(i>=Long.SIZE) return;
        if(section.nonEmpty==0) nonEmptyMask &= ~(1L<<i);
        else nonEmptyMask |= 1L<<i;
    }

    /** Native Section.non_empty_y_mask: a cleared bit proves every cell
     * of that local Y row is air. A just-restored nonempty section may have
     * conservative set bits until its counts have been materialized. */
    public int nonEmptyYMask(int section) {
        Section s=sections[section];
        return s.nonEmpty==0?0:s.nonEmptyY;
    }
    public int ensureYMask(int section) { return sections[section].ensureRows(); }

    /** Native chunk_air_rows's inclusive height range. Unknown/out-of-bounds
     * is not a proof. Only stock registries can use this proof for stock shapes. */
    public boolean stockAirRows(int y0,int y1) {
        if(y0>y1||y0<minY||y1>=maxY||properties.stateCount()!=ChunkProperties.vanilla26_4_1().stateCount())
            return false;
        int first=(y0>>4)-bottomSection,last=(y1>>4)-bottomSection;
        for(int i=first;i<=last;i++) {
            int lo=i==first?y0&15:0,hi=i==last?y1&15:15;
            int want=((1<<(hi-lo+1))-1)<<lo;
            if((nonEmptyYMask(i)&want)==0)continue;
            // Whole nonempty sections cannot be proved air; avoid eagerly
            // counting their 4096 cells when the requested span is full height.
            if(want==0xffff||(ensureYMask(i)&want)!=0)return false;
        }
        return true;
    }

    /** Exact flat-layer read for a held stock column (native flat_layer_state).
     * A mixed row is not a proof, even if its first cell is the expected floor.
     * An ordinary edited column may stop matching and become uniform again.
     * Like block(), an entirely empty section reads as canonical air. */
    public int stockUniformRow(int y) {
        if(y<minY||y>=maxY||properties!=ChunkProperties.vanilla26_4_1())return -1;
        var section=sectionFor(y);
        return section.nonEmpty==0?0:section.uniformRow(y&15);
    }

    public int highestSectionBase() {
        for(int i=sections.length-1;i>=0;i--) if(!sectionOnlyAir(i)) return minY+i*16;
        return minY;
    }

    /** Native Chunk.set_block, update_heightmaps_all_counted and
     * update_heightmaps_uncounted for the pinned ordinary stock state facts.
     * Occupancy/palettes above have already committed in their original order;
     * this touches only the four maintained heightmaps, never either WG map. */
    private void updateStockLiveHeightmaps(int x,int y,int z,int col,int old,int state){
        int mask=properties.heightMask(state)&LIVE_HEIGHT_MASK;
        if((properties.heightMask(old)&LIVE_HEIGHT_MASK)==mask)return;
        int target=y-minY+1;
        if(mask==LIVE_HEIGHT_MASK){
            // Preserve native MB, MBNL, OF, WS write order and packed padding.
            if(target>heightValue(4,col))writeHeight(4,col,target);
            if(target>heightValue(5,col))writeHeight(5,col,target);
            if(target>heightValue(3,col))writeHeight(3,col,target);
            if(target>heightValue(1,col))writeHeight(1,col,target);
        }else if(mask==0){
            int need=0;
            if(heightValue(4,col)==target)need|=1<<4;
            if(heightValue(5,col)==target)need|=1<<5;
            if(heightValue(3,col)==target)need|=1<<3;
            if(heightValue(1,col)==target)need|=1<<1;
            if(need==0)return;
            // Native's one descending scan supplies all remaining maps.
            // A whole air section is skipped; a nonempty section's exact
            // palette is read, including cave/void air and partial masks.
            for(int by=y-1;by>=minY;){
                int i=(by>>4)-bottomSection;
                if(sectionOnlyAir(i)){by=(by&~15)-1;continue;}
                int hit=properties.heightMask(sections[i].blocks.get((by&15)*256+col))&need;
                if(hit!=0){
                    setLiveHeightHits(col,by-minY+1,hit);
                    need&=~hit;
                    if(need==0)return;
                }
                by--;
            }
            setLiveHeightHits(col,0,need);
        }else{
            // Native mixed classification still invokes each scalar owner.
            for(Heightmap kind : LIVE)updateHeightmap(kind,x,y,z,state);
        }
    }

    private void setLiveHeightHits(int col,int height,int hits){
        if((hits&(1<<4))!=0)writeHeight(4,col,height);
        if((hits&(1<<5))!=0)writeHeight(5,col,height);
        if((hits&(1<<3))!=0)writeHeight(3,col,height);
        if((hits&(1<<1))!=0)writeHeight(1,col,height);
    }

    public boolean updateHeightmap(Heightmap kind,int x,int y,int z,int state) {
        checkedSectionFor(y);
        int col=column(x,z);
        int i=kind.ordinal();
        int top=minY+heightValue(i,col);
        if(y<=top-2) return false;
        if(properties.height(state,kind.mask())) {
            if(y>=top) { writeHeight(i,col,y+1-minY); return true; }
        } else if(y==top-1) {
            for(int by=y-1;by>=minY;) {
                Section section=sectionFor(by);
                if(section.nonEmpty==0) { by=(by&~15)-1; continue; }
                if(properties.height(section.blocks.get((by&15)*256+col),kind.mask())) {
                    writeHeight(i,col,by+1-minY); return true;
                }
                by--;
            }
            writeHeight(i,col,0);
            return true;
        }
        return false;
    }

    /** Vanilla priming overwrites columns with hits; columns without matches keep their old entries. */
    public void primeHeightmaps(Set<Heightmap> kinds) {
        if(kinds.isEmpty()){
            if(nativeHeightmaps!=null)nativeHeightmaps.preparePrime(0,false);
            return;
        }
        int selected=0;
        for(Heightmap kind:kinds)selected|=kind.mask();
        int top=(highestSectionBase()-minY)>>4;
        boolean nonempty=!sectionOnlyAir(top);
        if(nativeHeightmaps!=null)nativeHeightmaps.preparePrime(selected,nonempty);
        if(!nonempty)return; // Native priming retains old unmatched entries.
        Section highest=sections[top];
        // Direct native uniform section fast path. Set the 256 logical cells only;
        // fill() would also overwrite packed padding bits in saved heightmaps.
        if(highest.blocks.bits()==0&&(properties.heightMask(highest.blocks.get(0))&selected)==selected){
            for(int col=0;col<256;col++)setPrimeHits(col,(top+1)*16,selected);
            return;
        }
        int[] left=PRIME_PENDING.get();
        Arrays.fill(left,selected);
        int remaining=256;
        for(int i=top;i>=0&&remaining!=0;i--){
            Section s=sections[i];
            if(s.nonEmpty==0)continue;
            int base=i<<4;
            if(s.blocks.bits()==0){
                int mask=properties.heightMask(s.blocks.get(0))&selected;
                if(mask==0)continue;
                for(int col=0;col<256;col++){
                    int pending=left[col];
                    if(pending==0)continue;
                    int hit=pending&mask;
                    if(hit==0)continue;
                    setPrimeHits(col,base+16,hit);
                    left[col]=pending&~hit;
                    if(left[col]==0)remaining--;
                }
            }else{
                for(int col=0;col<256;col++){
                    int pending=left[col];
                    if(pending==0)continue;
                    for(int dy=15;dy>=0&&pending!=0;dy--){
                        int hit=properties.heightMask(s.blocks.get(dy*256+col))&pending;
                        if(hit==0)continue;
                        setPrimeHits(col,base+dy+1,hit);
                        pending&=~hit;
                    }
                    left[col]=pending;
                    if(pending==0)remaining--;
                }
            }
        }
    }

    /** Native prime_finals_flat over the original complete, checked stock
     * rows. No palette decoding or inferred height predicates. */
    void primeStockFinals(int[] states){primeStockFinals(states,null);}
    void primeStockFinals(NarrowRegionBlocks narrow){primeStockFinals(null,narrow);}
    private void primeStockFinals(int[] states,NarrowRegionBlocks narrow){
        if(properties!=ChunkProperties.vanilla26_4_1()||(narrow==null?states.length:narrow.length())!=sections.length*4096)
            throw new IllegalArgumentException("expected complete stock rows");
        int selected=Heightmap.WORLD_SURFACE.mask()|Heightmap.OCEAN_FLOOR.mask()|Heightmap.MOTION_BLOCKING.mask()|Heightmap.MOTION_BLOCKING_NO_LEAVES.mask();
        if(nativeHeightmaps!=null)nativeHeightmaps.preparePrime(selected,false);
        if((properties.heightMask(0)&selected)!=0){primeHeightmaps(Set.of(Heightmap.WORLD_SURFACE,Heightmap.OCEAN_FLOOR,Heightmap.MOTION_BLOCKING,Heightmap.MOTION_BLOCKING_NO_LEAVES));return;}
        int[] left=PRIME_PENDING.get();Arrays.fill(left,selected);int remaining=256;
        long[] active={-1L,-1L,-1L,-1L};
        for(int s=sections.length-1;s>=0&&remaining!=0;s--){
            if(sections[s].nonEmpty==0)continue;
            for(int y=15;y>=0&&remaining!=0;y--){
                int row=(s<<12)|(y<<8),height=(s<<4)+y+1;
                for(int group=0;group<4;group++)for(long mask=active[group];mask!=0;mask&=mask-1){
                    int bit=Long.numberOfTrailingZeros(mask),col=(group<<6)|bit;
                    int state=narrow==null?states[row+col]:narrow.present(row+col);
                    int pending=left[col],hit=properties.heightMask(state)&pending;
                    if(hit==0)continue;
                    setPrimeHits(col,height,hit);left[col]=pending&~hit;
                    if(left[col]==0){remaining--;active[group]&=~(1L<<bit);}
                }
            }
        }
    }

    private void setPrimeHits(int column,int height,int hits){
        for(int bits=hits;bits!=0;bits&=bits-1)
            writeHeight(Integer.numberOfTrailingZeros(bits),column,height);
    }

    /** True only means a block read may be needed; a set can leave a conservative stale bit. */
    public boolean mayRandomTick(int x,int y,int z) {
        column(x,z);
        if(y<minY||y>=maxY)return false;
        return (randomTickMask((y-minY)>>4)&CellGroups.group(y,z))!=0;
    }

    /** Read this after every random tick callback, which may change blocks. */
    public long randomTickMask(int section) {
        var s=sections[section];
        return s.ticking==0&&s.tickingFluid==0?0:s.groups().ticking;
    }

    /** Native TickBits of one actual stock section, retained only by the
     * block-ticking owner. 64 words, x then the low two z bits, four groups
     * per y. No mutable word array escapes this owner-local hint. */
    public static final class StockTickBits {
        private final long[] words=new long[64];
        public boolean mayTick(int positionBits){
            int group=(((positionBits>>16)&15)<<2)|(((positionBits>>8)&15)>>2);
            int bit=(((positionBits>>8)&3)<<4)|(positionBits&15);
            return (words[group]&(1L<<bit))!=0;
        }
        private void put(int x,int y,int z,boolean ticking){
            int group=((y&15)<<2)|(z>>2),bit=(z&3)<<4|x;
            if(ticking)words[group]|=1L<<bit;else words[group]&=~(1L<<bit);
        }
    }
    private static final StockTickBits NO_STOCK_TICKS=STOCK_TICK_BITS_REFERENCE?new StockTickBits():null;
    /** Same scope as native's 64-section TickBits mask. Custom and taller
     * bodies retain their original conservative group selector. */
    public static boolean stockTickBitsReferenceEnabled(){return STOCK_TICK_BITS_REFERENCE;}
    public boolean supportsStockTickBits(){
        return STOCK_TICK_BITS_REFERENCE&&properties==ChunkProperties.vanilla26_4_1()&&sections.length<=64;
    }
    /** Positive owner read. A cleared final ticking cell is still followed
     * by the remaining position RNG steps of this section's current wave. */
    public StockTickBits stockTickBits(int section){
        if(!supportsStockTickBits())return null;
        var s=sections[section];
        if(s.ticking==0&&s.tickingFluid==0)return NO_STOCK_TICKS;
        if(stockTickBits==null)stockTickBits=new StockTickBits[sections.length];
        if(stockTickBits[section]==null)stockTickBits[section]=buildStockTickBits(section);
        return stockTickBits[section];
    }
    private StockTickBits buildStockTickBits(int section){
        var s=sections[section];var bits=new StockTickBits();
        if(s.blocks.bits()==0)Arrays.fill(bits.words,-1L);
        else {
            // Native section_tick_bits skips the groups which provably
            // cannot contain a ticking block or fluid.
            long groups=randomTickMask(section);
            while(groups!=0){
                int word=Long.numberOfTrailingZeros(groups);groups&=groups-1;
                long ticks=0;
                for(int i=0;i<64;i++){
                    int state=s.blocks.get((word<<6)+i);
                    if(properties.ticking(state)||properties.tickingFluid(state))ticks|=1L<<i;
                }
                bits.words[word]=ticks;
            }
        }
        return bits;
    }
    /** No acquisition on this read. A restored section may need a new
     * grant; fall back to groups until the live owner can give it. */
    public StockTickBits heldStockTickBits(int section){
        return stockTickBits==null?null:stockTickBits[section];
    }
    public boolean wantsStockTickBits(){
        if(!supportsStockTickBits())return false;
        for(int i=0;i<sections.length;i++){
            var s=sections[i];
            if((s.ticking!=0||s.tickingFluid!=0)&&(stockTickBits==null||stockTickBits[i]==null))return true;
        }
        return false;
    }
    /** One native live chunk grant. Existing exact sections survive;
     * a rebuild includes just the currently ticking sections. */
    public void giveStockTickBits(){
        if(!wantsStockTickBits())return;
        var old=stockTickBits;var next=new StockTickBits[sections.length];
        for(int i=0;i<sections.length;i++){
            var s=sections[i];
            if(s.ticking==0&&s.tickingFluid==0)continue;
            next[i]=old!=null&&old[i]!=null?old[i]:buildStockTickBits(i);
        }
        stockTickBits=next;
    }
    public boolean holdsStockTickBits(){return stockTickBits!=null;}
    public int stockTickBitsBytes(){
        if(stockTickBits==null)return 0;
        int bytes=0;for(var bits:stockTickBits)if(bits!=null)bytes+=512;
        return bytes;
    }
    /** The ticking owner dropped this body from its actual weather cut.
     * No cache follows read-only snapshots, saving or a replacement body. */
    public void releaseStockTickBits(){stockTickBits=null;}

    /** 1: conducts, 0: clear, -1: read the actual state (unproved/invalidated, dynamic or custom). */
    public int knownConductor(int x,int y,int z) {
        column(x,z);
        if(y<minY||y>=maxY)return 0;
        var section=sectionFor(y);
        if(section.nonEmpty==0)return 0;
        return section.groups().known(x,y,z);
    }

    /** Dense immutable facts needed to select a natural-spawn origin. No live palette,
     * heightmap, or block entity reference may cross the owner boundary. */
    public static final class SpawnTerrain {
        private final int minY,maxY;
        private final short[] heights;
        private final long[] conduct,clear,mixed,told;
        private final long[][] words;
        private SpawnTerrain(int minY,int maxY,short[] heights,long[] conduct,long[] clear,long[] mixed,long[] told,long[][] words){
            this.minY=minY;this.maxY=maxY;this.heights=heights;this.conduct=conduct;this.clear=clear;
            this.mixed=mixed;this.told=told;this.words=words;
        }
        public int minY(){return minY;}
        public int maxYExclusive(){return maxY;}
        public int surface(int x,int z){return heights[column(x,z)];}
        public int knownConductor(int x,int y,int z){
            column(x,z);if(y<minY||y>=maxY)return 0;
            int section=(y-minY)>>4;
            return CellGroups.known(conduct[section],clear[section],mixed[section],told[section],words[section],x,y,z);
        }
    }

    /** Capture on the world owner; #1806 immutable mixed words belong to
     * the same sampled section as its copied certainty masks. */
    public SpawnTerrain spawnTerrain(){
        var heights=new short[256];var conduct=new long[sections.length];var clear=new long[sections.length];
        var mixed=new long[sections.length];var told=new long[sections.length];var words=new long[sections.length][];
        for(int i=0;i<256;i++)heights[i]=(short)(minY+heightValue(Heightmap.WORLD_SURFACE.ordinal(),i));
        for(int i=0;i<sections.length;i++){
            var section=sections[i];
            if(section.nonEmpty==0)clear[i]=~0L;
            else{
                var groups=section.groups();conduct[i]=groups.conduct;clear[i]=groups.clear;
                mixed[i]=groups.mixed;told[i]=groups.told;words[i]=groups.words();
            }
        }
        return new SpawnTerrain(minY,maxY,heights,conduct,clear,mixed,told,words);
    }

    public Counts counts(int section) {
        Section s=sections[section];
        return new Counts(s.nonEmpty,s.ticking,s.fluid,s.tickingFluid);
    }

    public void recount() {
        checkedFlatGround=null;
        if(STOCK_TICK_BITS_REFERENCE)stockTickBits=null;
        for(int i=0;i<sections.length;i++) {
            Section s=sections[i];
            s.groups=null;
            s.nonEmpty=s.ticking=s.fluid=s.tickingFluid=0;
            for(RuntimePalette.Count entry : s.blocks.counts()) s.count(entry.value(),entry.count());
            s.resetRows();
            updateOccupancy(i,s);
        }
    }

    /** Ordinary section encoding used by the vanilla section oracle. */
    public byte[] writeSections() { return writeSections(false); }

    /** Section encoding used by Calcite when sending a full chunk packet. */
    public byte[] writePacketSections() { return writeSections(true); }

    /** Only the biome palettes, from the bottom section up. */
    public byte[] writeBiomeSections() {
        int size=0;
        for(Section s:sections)size=Math.addExact(size,s.biomes.wireSize(false));
        var out=new SectionWireBuffer(size);
        for(Section s:sections)s.biomes.writeWire(out,false);
        return out.finish();
    }

    /** Native Chunk.write_sections -> Section.send/write: append each
     * section in order into one independently owned final image. */
    private byte[] writeSections(boolean alignedBlocks) {
        int size=0;
        for(Section s:sections)size=Math.addExact(size,4+s.blocks.wireSize(alignedBlocks)+s.biomes.wireSize(false));
        var out=new SectionWireBuffer(size);
        for(Section s:sections){
            out.i16(s.nonEmpty);out.i16(s.fluid);
            s.blocks.writeWire(out,alignedBlocks);s.biomes.writeWire(out,false);
        }
        return out.finish();
    }

    private int heightValue(int i,int col){return nativeHeightmaps==null?heights[i].get(col):nativeHeightmaps.get(i,col);}
    private void writeHeight(int i,int col,int value){
        if(nativeHeightmaps==null)heights[i].set(col,value);
        else nativeHeightmaps.set(i,col,value);
    }
    private boolean sameHeightWords(int i,WorldChunk other){
        if(nativeHeightmaps==null){
            return other.nativeHeightmaps==null?heights[i].sameWords(other.heights[i]):other.nativeHeightmaps.sameWords(i,heights[i]);
        }
        return other.nativeHeightmaps==null?nativeHeightmaps.sameWords(i,other.heights[i]):nativeHeightmaps.sameWords(i,other.nativeHeightmaps);
    }
    int nativeHeightmapSlots(){return nativeHeightmaps==null?6:nativeHeightmaps.allocatedSlots();}
    boolean sharesNativeHeightmaps(WorldChunk other){return nativeHeightmaps!=null&&nativeHeightmaps.shares(other.nativeHeightmaps);}
    private Section checkedSectionFor(int y) {
        if(y<minY || y>=maxY) throw new IndexOutOfBoundsException("block outside chunk vertical range");
        return sectionFor(y);
    }
    private Section sectionFor(int y) { return sections[(y-minY)>>4]; }
    private static int column(int x,int z) {
        Objects.checkIndex(x,16); Objects.checkIndex(z,16);
        return z*16+x;
    }

    private final class Section {
        RuntimePalette blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,properties.stateCount(),0);
        RuntimePalette biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,properties.biomeCount(),initialBiome);
        int nonEmpty,ticking,fluid,tickingFluid;
        int nonEmptyY;
        // Native uses sixteen u16 counts once rows are known. A null array
        // with a nonempty section deliberately means the mask is conservative.
        short[] yCounts;
        // Allocated only for nonuniform palettes actually examined by a held
        // flat movement proof. -2 unknown, -1 mixed, >=0 exact state ID.
        int[] uniformRows;
        void resetRows(){ yCounts=null;uniformRows=null;nonEmptyY=nonEmpty==0?0:0xffff; }
        void forgetUniformRow(int row){if(uniformRows!=null)uniformRows[row]=-2;}
        int uniformRow(int row){
            if(blocks.bits()==0)return blocks.get(0);
            if(uniformRows==null){
                uniformRows=new int[16];Arrays.fill(uniformRows,-2);
            }
            int state=uniformRows[row];
            if(state!=-2)return state;
            int first=row<<8;
            state=blocks.get(first);
            for(int i=first+1,end=first+256;i<end;i++)if(blocks.get(i)!=state){state=-1;break;}
            return uniformRows[row]=state;
        }
        void changedRow(int row,boolean oldNonEmpty,boolean newNonEmpty,boolean wasEmpty){
            if(oldNonEmpty==newNonEmpty)return;
            if(nonEmpty==0){resetRows();return;}
            int bit=1<<row;
            if(yCounts!=null){
                int count=yCounts[row]+(newNonEmpty?1:-1);
                yCounts[row]=(short)count;
                if(count==0)nonEmptyY&=~bit;
                else nonEmptyY|=bit;
            }else if(wasEmpty&&newNonEmpty){
                yCounts=new short[16];
                yCounts[row]=1;nonEmptyY=bit;
            }else nonEmptyY=0xffff;
        }
        int ensureRows(){
            if(nonEmpty==0){resetRows();return 0;}
            if(yCounts!=null)return nonEmptyY;
            var counts=new short[16];
            if(blocks.bits()==0){
                Arrays.fill(counts,(short)256);
                yCounts=counts;nonEmptyY=0xffff;
                return nonEmptyY;
            }
            int mask=0;
            for(int y=0;y<16;y++){
                int count=0;
                for(int i=y<<8,end=i+256;i<end;i++)if(!properties.air(blocks.get(i)))count++;
                counts[y]=(short)count;
                if(count!=0)mask|=1<<y;
            }
            yCounts=counts;nonEmptyY=mask;
            return mask;
        }
        CellGroups groups;
        CellGroups groups() {
            if(groups==null)groups=CellGroups.read(blocks,nonEmpty==0);
            return groups;
        }
        void count(int id,int delta) {
            if(properties.air(id)) return;
            nonEmpty+=delta;
            if(properties.ticking(id)) ticking+=delta;
            if(properties.fluid(id)) {
                fluid+=delta;
                if(properties.tickingFluid(id)) tickingFluid+=delta;
            }
        }
    }
}
