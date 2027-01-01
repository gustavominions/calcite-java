package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.ShortTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import static calcite.world.WorldChunk.Heightmap.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Mutable detached 3×3 worldgen write zone, with exact independent generation and final heightmaps. */
final class FeatureRegion {
    static final class OutOfRegion extends RuntimeException {
        OutOfRegion() { super("Exception generating new chunk"); }
    }
    record Pos(int x,int y,int z) {
        @Override public int hashCode() { return (y+z*31)*31+x; }
        Pos move(int a,int b,int c) { return new Pos(x+a,y+b,z+c); }
    }
    record Poi(Pos pos,int before,int after) {}
    record Tick(int kind,Pos pos,int priority) {}
    record Decorated(TerrainHandoff.Unlit terrain, SavedChunkTicks.Queues ticks) {}
    private record TickKey(int kind,Pos pos) {}
    static final class TickQueue {
        private final List<Tick> rows=new ArrayList<>();
        private final Set<TickKey> keys=new java.util.HashSet<>();
        boolean isEmpty(){return rows.isEmpty();}
        int size(){return rows.size();}
        List<Tick> values(){return java.util.Collections.unmodifiableList(rows);}
        boolean has(int kind,Pos p){return keys.contains(new TickKey(kind,p));}
        void schedule(Tick tick){if(keys.add(new TickKey(tick.kind,tick.pos)))rows.add(tick);}
        void restore(Saved tick){
            var p=tick.position();var pos=new Pos(p.x(),p.y(),p.z());
            // Read every saved row in list order; subsequent new ticks use ProtoChunkTicks' deduplication.
            rows.add(new Tick(tick.kind(),pos,tick.priority()));keys.add(new TickKey(tick.kind(),pos));
        }
    }
    private record BlockEntity(Tag data,boolean real,boolean authoredStaticOrder) {
        BlockEntity(Tag data,boolean real){this(data,real,false);}
    }
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    static final int AIR=SurfaceAssets.state("minecraft:air"),VOID=SurfaceAssets.state("minecraft:void_air");
    private static final int UPDATE_KNOWN_SHAPE=16;
    private static final Set<String> WHOLE_STRUCTURED_ENTITIES=Set.of(
            "minecraft:witch","minecraft:villager","minecraft:zombie_villager","minecraft:cow",
            "minecraft:pig","minecraft:sheep","minecraft:chicken","minecraft:horse","minecraft:donkey",
            "minecraft:chest_minecart","minecraft:item_frame","minecraft:elder_guardian","minecraft:evoker",
            "minecraft:vindicator","minecraft:shulker","minecraft:iron_golem","minecraft:cat",
            "minecraft:piglin","minecraft:piglin_brute","minecraft:hoglin","minecraft:allay");
    private final List<Chunk> chunks;
    private final FeatureFacts facts;
    private final SurfaceAssets surface;
    private final int sea,genDepth;
    private final long seed;
    private final boolean legacyRegionRandom;
    private WorldgenRandomBits regionRandom;
    private record StructureMobKey(long position,int type) {}
    private final Map<StructureMobKey,Integer> structureMobCounts=new HashMap<>();
    private final NoiseTerrain.Level level;
    private boolean skyLight=true;
    private boolean belowZeroWrites,sharedReadOnly,strictImposterWrites;
    private final int cx,cz;
    private final BiomeZoom zoom;
    @FunctionalInterface
    interface QuartBiomes { String at(int x, int y, int z); }
    @FunctionalInterface
    interface BlockBiomes { String at(int x, int y, int z); }
    private final QuartBiomes biomes;
    private BlockBiomes blockBiomes;
    private final List<Poi> poi=new ArrayList<>();
    private OreFeatures.Scratch oreScratch;
    OreFeatures.Scratch oreScratch() {
        if(oreScratch==null) oreScratch=new OreFeatures.Scratch();
        return oreScratch;
    }
    private int placementBudget=1<<20;
    // Explicit detached comparison lane only. Default ordinary and retained
    // generation still uses the established scalar placement owner.
    private boolean nativePlacementPlan;
    FeatureRegion withNativePlacementPlan(){nativePlacementPlan=true;return this;}
    boolean nativePlacementPlan(){return nativePlacementPlan&&liveTree==null;}
    // A live tree borrows only a bounded, verified dry image; it journals
    // the actual TreeFeature setters and defers shape faces to the live owner.
    private StockLiveTreePlan.Capture liveTree;
    FeatureRegion liveTree(StockLiveTreePlan.Capture capture){liveTree=java.util.Objects.requireNonNull(capture);return this;}
    boolean deferTreeEdges(TreeVoxelShape shape){
        if(liveTree==null)return false;
        liveTree.finish(shape);return true;
    }
    void sparseLiveTree(){if(liveTree!=null)throw new StockLiveTreePlan.Outside();}
    private FeatureSchedule placementSchedule;
    private String placementName;

    static final class Chunk {
        private static final WorldChunk.Heightmap[] FINAL_MAPS={
                WORLD_SURFACE,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES};
        private static final int FINAL_MASK=WORLD_SURFACE.mask()|OCEAN_FLOOR.mask()
                |MOTION_BLOCKING.mask()|MOTION_BLOCKING_NO_LEAVES.mask();
        final NoiseTerrain.Level level;
        final ChunkProperties properties;
        boolean wide;
        // Explicit, retained, shared and wide owners keep their original
        // complete dense rows. Ordinary stock fresh regions own u16 rows.
        final int[] blocks,baseFloor=new int[256],baseSurface=new int[256],nonAir;
        private final NarrowRegionBlocks narrow;
        final List<List<Integer>> post=new ArrayList<>();
        final int[][] finalHeights=new int[WorldChunk.Heightmap.values().length][];
        boolean imposter,retainedWhole;
        List<RuntimePalette> savedBiomes;
        boolean savedHeights;
        final Map<Pos,BlockEntity> blockEntities=new HashMap<>();
        // Track the actual real-map transitions. The native replay of put/remove
        // operations cannot be reconstructed from surviving tags or coordinates.
        private GeneratedBlockEntityOrder.RealPositions realOrder;
        void putReal(Pos at){
            if(realOrder==null)realOrder=new GeneratedBlockEntityOrder.RealPositions();
            realOrder.put(at);
        }
        void removeReal(Pos at){
            if(realOrder==null||!realOrder.contains(at))throw new IllegalStateException("untracked generated real block entity "+at);
            realOrder.remove(at);
        }
        // ProtoChunk's pending map is distinct from its real block-entity map.
        // Allocate only for a column that actually receives a marker.
        GeneratedBlockEntityOrder.PendingPositions pending;
        void putPending(Pos at){
            if(pending==null)pending=new GeneratedBlockEntityOrder.PendingPositions();
            pending.put(at);
        }
        void removePending(Pos at){if(pending!=null)pending.remove(at);}
        boolean hasRealBlockEntities(){return blockEntities.values().stream().anyMatch(BlockEntity::real);}
        final TickQueue blocksScheduled=new TickQueue(),fluidsScheduled=new TickQueue();
        final List<Tag> entities=new ArrayList<>();
        // Only the dedicated official non-mob anchors and End City ship
        // marker record these rows; no arbitrary saved body gets a new identity.
        java.util.BitSet parkedTemplateRows;
        private final Map<Integer,PoiChunkData.Slots> generatedPois=new HashMap<>();
        Chunk(NoiseTerrain.Chunk base) {this(base,false);}
        static Chunk freshStock(NoiseTerrain.Chunk base){return new Chunk(base,true);}
        private Chunk(NoiseTerrain.Chunk base,boolean ordinaryFresh) {
            level=base.level(); properties=base.properties; wide=base.wide;
            nonAir=new int[level.height()/16];
            if(ordinaryFresh&&!wide&&properties==PROPERTIES&&level.height()<=1024&&AIR==0){
                narrow=base.narrowRegionCopy(nonAir);blocks=null;
            }else{
                narrow=null;blocks=base.copyBlocks();
                for(int section=0;section<nonAir.length;section++){
                    int from=section<<12,to=from+4096;
                    if(Arrays.mismatch(blocks,from,to-1,blocks,from+1,to)==-1){
                        nonAir[section]=properties.air(blocks[from])?0:4096;
                    }else{
                        int count=0;
                        for(int i=from;i<to;i++)count+=properties.air(blocks[i])?0:1;
                        nonAir[section]=count;
                    }
                }
            }
            base.copyGenerationHeights(baseFloor,baseSurface);
            for(int i=0;i<level.height()/16;i++) post.add(new ArrayList<>(base.fluidUpdates((level.minY()>>4)+i)));
        }
        private boolean savedInput;
        void restoreSaved(ChunkNbtDocument document,boolean readOnly){
            restoreSaved(document,readOnly,false);
        }

        /** Native saved_block_entity enters a typed row into the imposter's
         * pending map even when its on-disk keepPacked byte is zero. */
        void putRetainedPacked(CompoundTag row){
            if(!imposter||!savedInput)throw new IllegalStateException("not a physical retained whole");
            var r=row.children();
            var p=new Pos(((IntTag)r.get("x")).value(),((IntTag)r.get("y")).value(),((IntTag)r.get("z")).value());
            if(blockEntities.putIfAbsent(p,new BlockEntity(row,false))!=null)throw new IllegalStateException("duplicate retained block entity");
            putPending(p);
        }
        /** Read the physical FULL's block-biome palettes, not transient noise biomes. */
        void restoreStructuredFullImposter(ChunkNbtDocument document){
            restoreSaved(document,true,true);
        }
        private void restoreSaved(ChunkNbtDocument document,boolean readOnly,boolean fullBlockBiomes){
            savedInput=true;
            imposter=readOnly;
            if(!readOnly){
                if(SavedPostProcessing.hasMarks(document)){
                    var saved=SavedPostProcessing.offsets(document,level.minY(),post.size());
                    for(int i=0;i<post.size();i++){post.get(i).clear();post.get(i).addAll(saved.get(i));}
                }
                var ticks=SavedChunkTicks.WORLDGEN.read(document.position(),document.tag());
                ticks.blocks().forEach(blocksScheduled::restore);
                ticks.fluids().forEach(fluidsScheduled::restore);
            }
            var reg=VanillaWorldRegistries.v26_4_1().biomes();
            var blockBiomes=new ArrayList<RuntimePalette>();
            for(int y=level.minY()>>4;y<level.topExclusive()>>4;y++){
                var section=document.section(y).orElseThrow(()->new IllegalArgumentException("saved terrain section missing"));
                var blocks=section.palette(RuntimePalette.Kind.BIOMES,reg);
                if(fullBlockBiomes?blocks.isEmpty():section.palette(RuntimePalette.Kind.NOISE_BIOMES,reg).isEmpty())
                    throw new IllegalArgumentException("saved terrain biome inputs missing");
                blocks.ifPresent(blockBiomes::add);
            }
            if(!blockBiomes.isEmpty()){
                if(blockBiomes.size()!=level.height()/16)throw new IllegalArgumentException("partial saved block biomes");
                savedBiomes=List.copyOf(blockBiomes);
            }
            var maps=document.tag().children().get("Heightmaps");
            if(maps!=null&&!(maps instanceof CompoundTag))throw new IllegalArgumentException("invalid saved heightmaps");
            if(maps instanceof CompoundTag heights)for(var entry:heights.children().entrySet()){
                var kind=WorldChunk.Heightmap.valueOf(entry.getKey());
                if(!(entry.getValue() instanceof LongArrayTag tag))throw new IllegalArgumentException("invalid saved heightmap");
                var values=new BitStorage(32-Integer.numberOfLeadingZeros(level.height()),256,tag.value()).values();
                for(int i=0;i<values.length;i++){
                    if(values[i]>level.height())throw new IllegalArgumentException("saved height outside dimension");
                    values[i]+=level.minY();
                }
                if(kind==WORLD_SURFACE_WG)System.arraycopy(values,0,baseSurface,0,256);
                else if(kind==OCEAN_FLOOR_WG)System.arraycopy(values,0,baseFloor,0,256);
                else{finalHeights[kind.ordinal()]=values;savedHeights=true;}
            }
            if(readOnly){
                System.arraycopy(prime(WorldChunk.Heightmap.WORLD_SURFACE),0,baseSurface,0,256);
                System.arraycopy(prime(WorldChunk.Heightmap.OCEAN_FLOOR),0,baseFloor,0,256);
            }
        }
        int rawBlock(int index){return narrow==null?blocks[index]:narrow.get(index);}
        int presentBlock(int index){return narrow==null?blocks[index]:narrow.present(index);}
        boolean heldBlockSection(int section){return narrow==null||narrow.holdsSection(section<<12);}
        void writeRawBlock(int index,int state){if(narrow==null)blocks[index]=state;else narrow.set(index,state);}
        int[] denseCopy(){return narrow==null?blocks.clone():narrow.denseCopy();}
        int logicalEntries(){return narrow==null?blocks.length:narrow.logicalLength();}
        long retainedBlockBytes(){return narrow==null?(long)blocks.length*Integer.BYTES:narrow.retainedBytes();}
        boolean narrowOwner(){return narrow!=null;}
        int state(Pos at) {
            int sy=at.y-level.minY();
            return nonAir[sy>>4]==0?AIR:presentBlock((sy<<8)|((at.z&15)<<4)|(at.x&15));
        }
        int store(Pos at,int state) {
            int sy=at.y-level.minY(),local=(sy<<8)|((at.z&15)<<4)|(at.x&15),section=sy>>4;
            if(state<0||state>=properties.stateCount()) throw new IllegalArgumentException("state outside generation registry");
            int old=rawBlock(local);
            writeRawBlock(local,state);
            if(state>0xffff) wide=true;
            nonAir[section]+= (properties.air(old)?0:-1)+(properties.air(state)?0:1);
            return old;
        }
        void updatePoi(Poi change) {
            var at=change.pos();
            int section=at.y>>4;
            var slots=generatedPois.get(section);
            if(change.before()>=0&&slots!=null)
                slots.remove(((at.x&15)<<8)|((at.z&15)<<4)|(at.y&15));
            if(change.after()>=0){
                var record=StockPoiStates.record(at.x,at.y,at.z,change.after());
                generatedPois.computeIfAbsent(section,unused->new PoiChunkData.Slots()).putNew(record);
            }
        }
        Map<Integer,PoiChunkData.Section> savedPois() {
            var sections=new HashMap<Integer,PoiChunkData.Section>();
            generatedPois.forEach((y,slots)->sections.put(y,new PoiChunkData.Section(true,slots.writeOrder())));
            return Map.copyOf(sections);
        }
        int height(WorldChunk.Heightmap kind,int x,int z) {
            int at=((z&15)<<4)|(x&15);
            if(kind==WORLD_SURFACE_WG) return baseSurface[at];
            if(kind==OCEAN_FLOOR_WG) return baseFloor[at];
            return prime(kind)[at];
        }
        int peek(WorldChunk.Heightmap kind,int x,int z) {
            int at=((z&15)<<4)|(x&15);
            if(kind==WORLD_SURFACE_WG||kind==OCEAN_FLOOR_WG||finalHeights[kind.ordinal()]!=null)
                return height(kind,x,z);
            return measure(kind,at);
        }
        private int measure(WorldChunk.Heightmap kind,int at) {
            return measureBelow(kind.mask(),at,level.height()-1);
        }
        private int measureBelow(int mask,int at,int relativeY) {
            boolean stock=properties.stateCount()==PROPERTIES.stateCount();
            int y=relativeY;
            while(y>=0) {
                int section=y>>4;
                if(stock&&nonAir[section]==0) {
                    y=(section<<4)-1;
                    continue;
                }
                int lower=section<<4;
                for(;y>=lower;y--) if(properties.height(presentBlock((y<<8)|at),mask))
                    return level.minY()+y+1;
            }
            return level.minY();
        }

        private int[] prime(WorldChunk.Heightmap kind) {
            if(finalHeights[kind.ordinal()]==null)primeMissing(kind.mask());
            return finalHeights[kind.ordinal()];
        }

        /** Native prime_missing: each unprimed map gets a value once from
         * the same downward walk of the held flat rows. Skip air sections,
         * and retire columns as soon as all their requested maps have hit. */
        private void primeMissing(int requested) {
            int selected=0;
            int bottom=level.minY();
            boolean stock=properties.stateCount()==PROPERTIES.stateCount();
            for(var kind:FINAL_MAPS) {
                int i=kind.ordinal();
                if((requested&kind.mask())==0||finalHeights[i]!=null)continue;
                var result=new int[256];
                finalHeights[i]=result;
                if(!stock){
                    for(int col=0;col<256;col++)result[col]=measure(kind,col);
                } else {
                    Arrays.fill(result,bottom);
                    selected|=kind.mask();
                }
            }
            if(selected==0)return;
            int section=nonAir.length-1;
            while(section>=0&&nonAir[section]==0)section--;
            if(section<0)return;
            int[] pending=new int[256];
            Arrays.fill(pending,selected);
            long[] active={-1L,-1L,-1L,-1L};
            int remaining=256;
            for(;section>=0&&remaining!=0;section--){
                if(nonAir[section]==0)continue;
                int lo=section<<4;
                for(int y=lo+15;y>=lo&&remaining!=0;y--){
                    int row=y<<8,value=bottom+y+1;
                    for(int group=0;group<4;group++){
                        long bits=active[group];
                        while(bits!=0){
                            int col=(group<<6)+Long.numberOfTrailingZeros(bits);
                            long one=Long.lowestOneBit(bits);
                            bits^=one;
                            int left=pending[col];
                            int hit=left&properties.heightMask(presentBlock(row+col));
                            if(hit==0)continue;
                            left&=~hit;
                            while(hit!=0){
                                finalHeights[Integer.numberOfTrailingZeros(hit)][col]=value;
                                hit&=hit-1;
                            }
                            pending[col]=left;
                            if(left==0){
                                active[group]&=~one;
                                remaining--;
                            }
                        }
                    }
                }
            }
        }
        void update(Pos p,int state) {
            int column=((p.z&15)<<4)|(p.x&15),missing=0;
            int stateMask=properties.heightMask(state);
            for(var kind:FINAL_MAPS) {
                int mask=kind.mask();
                var prior=finalHeights[kind.ordinal()];
                if(prior==null) { missing|=mask;continue; }
                int first=prior[column];
                if(p.y<first-1)continue;
                if((stateMask&mask)!=0) {
                    if(p.y>=first)prior[column]=p.y+1;
                } else if(p.y==first-1) {
                    prior[column]=measureBelow(mask,column,p.y-level.minY()-1);
                }
            }
            if(missing!=0)primeMissing(missing);
        }
        void emit(DataOutputStream out,boolean structured) throws IOException {
            int[] states=denseCopy();
            for(int i=0;i<nonAir.length;i++) if(nonAir[i]==0) Arrays.fill(states,i*4096,(i+1)*4096,AIR);
            TerrainOracle.writeChunk(new NoiseTerrain.Chunk(level,states,baseFloor,baseSurface,post,properties,wide),out);
            primeMissing(FINAL_MASK);
            for(var kind:FINAL_MAPS)
                for(int z=0;z<16;z++) for(int x=0;x<16;x++) out.writeInt(height(kind,x,z));
            var entries=blockEntities.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparingInt(Pos::y)
                    .thenComparingInt(Pos::z).thenComparingInt(Pos::x))).toList();
            out.writeInt(entries.size());
            for(var row:entries) { writePos(out,row.getKey()); out.write(NbtCodec.writeNetwork(row.getValue().data)); }
            writeTicks(out,blocksScheduled); writeTicks(out,fluidsScheduled);
            out.writeInt(entities.size());
            for(var row:entities) out.write(NbtCodec.writeNetwork(probeEntity(row,structured)));
        }
        private static Tag probeEntity(Tag row,boolean structured) {
            if(!(row instanceof CompoundTag compound))return row;
            var fields=compound.children();
            if(structured&&(!(fields.get("id") instanceof StringTag type)||!WHOLE_STRUCTURED_ENTITIES.contains(type.value()))) {
                var reduced=new HashMap<String,Tag>();
                for(String name:List.of("id","Pos","Rotation"))if(fields.containsKey(name))reduced.put(name,fields.get(name));
                return new CompoundTag(reduced);
            }
            if(!structured&&!fields.containsKey("UUID"))return row;
            var stable=new LinkedHashMap<>(fields);
            if(stable.containsKey("UUID"))stable.put("UUID",new IntArrayTag(new int[4]));
            if(structured&&stable.get("attributes") instanceof ListTag attributes) {
                var sorted=new ArrayList<>(attributes.elements());
                sorted.sort(Comparator.comparing(Chunk::attributeId));
                stable.put("attributes",new ListTag(attributes.elementType(),sorted));
            }
            return new CompoundTag(stable);
        }
        private static String attributeId(Tag tag) {
            return tag instanceof CompoundTag compound&&compound.children().get("id") instanceof StringTag name?name.value():"";
        }
        private void writeTicks(DataOutputStream out,TickQueue ticks) throws IOException {
            out.writeInt(ticks.size());
            for(var value:ticks.values()) {
                out.writeInt(value.kind); writePos(out,value.pos); out.writeInt(value.priority);
            }
        }
    }

    FeatureRegion(int cx,int cz,FeatureFacts facts,List<Chunk> chunks,long seed,ClimateBiomeSource.Resolver biomes,SurfaceAssets surface,int sea,int genDepth) {
        this(cx,cz,facts,chunks,seed,biomes,surface,sea,genDepth,false);
    }

    FeatureRegion(int cx,int cz,FeatureFacts facts,List<Chunk> chunks,long seed,ClimateBiomeSource.Resolver biomes,
                  SurfaceAssets surface,int sea,int genDepth,boolean legacyRegionRandom) {
        this(cx,cz,facts,chunks,seed,biomes==null?null:biomes::biomeAtQuart,surface,sea,genDepth,legacyRegionRandom);
    }

    static FeatureRegion withRetainedBiomes(int cx,int cz,FeatureFacts facts,List<Chunk> chunks,long seed,
                                            QuartBiomes biomes,SurfaceAssets surface,int sea,int genDepth) {
        return withRetainedBiomes(cx,cz,facts,chunks,seed,biomes,surface,sea,genDepth,false);
    }

    static FeatureRegion withRetainedBiomes(int cx,int cz,FeatureFacts facts,List<Chunk> chunks,long seed,
                                            QuartBiomes biomes,SurfaceAssets surface,int sea,int genDepth,boolean legacyRegionRandom) {
        return new FeatureRegion(cx,cz,facts,chunks,seed,biomes,surface,sea,genDepth,legacyRegionRandom);
    }

    FeatureRegion withBlockBiomes(BlockBiomes source) {
        blockBiomes=source;
        return this;
    }

    /** Restrict feature placement when an already decorated chunk is made again below zero. */
    FeatureRegion withBelowZeroWrites() {
        belowZeroWrites=true;
        return this;
    }

    /** A detached rank-union pair may not assume its later passes were part
     * of either independent center's cut. Allow only observational passes. */
    FeatureRegion withSharedReadOnly(){sharedReadOnly=true;return this;}
    /** The caller has no storage authority for any FULL neighbor. Native would
     * send its imposter writes to the live owner; this detached path must refuse
     * rather than silently drop one. The private center remains writable. */
    FeatureRegion withStrictImposterWrites(){strictImposterWrites=true;return this;}
    private void refuseImposterWrite(Chunk chunk){
        if(strictImposterWrites&&chunk.imposter)
            throw new UnsupportedOperationException("saved terrain requires a live imposter write");
    }

    static final class SharedWriteRequired extends UnsupportedOperationException{
        SharedWriteRequired(){super("shared feature pass needs an independent writable owner");}
    }
    private void refuseSharedWrite(){
        if(sharedReadOnly)throw new SharedWriteRequired();
    }

    private boolean writableY(int y) { return !belowZeroWrites||(y>=-64&&y<0); }

    private FeatureRegion(int cx,int cz,FeatureFacts facts,List<Chunk> chunks,long seed,QuartBiomes biomes,
                          SurfaceAssets surface,int sea,int genDepth,boolean legacyRegionRandom) {
        if(chunks.size()!=9) throw new IllegalArgumentException("a feature region needs nine freshly generated chunks");
        this.cx=cx; this.cz=cz; this.facts=facts; this.surface=surface; this.sea=sea; this.seed=seed; this.genDepth=genDepth; this.chunks=List.copyOf(chunks); this.biomes=biomes; zoom=BiomeZoom.forSeed(seed);
        this.legacyRegionRandom=legacyRegionRandom;
        level=chunks.getFirst().level;
        for(var c:chunks) {
            if(!level.equals(c.level)) throw new IllegalArgumentException("feature chunk heights differ");
            if(c.properties!=chunks.getFirst().properties) throw new IllegalArgumentException("feature chunk state registries differ");
        }
    }

    boolean whilePlacing(FeatureSchedule schedule,String name,java.util.function.BooleanSupplier work) {
        FeatureSchedule previous=placementSchedule; String old=placementName;
        placementSchedule=schedule; placementName=name;
        try { return work.getAsBoolean(); }
        finally { placementSchedule=previous; placementName=old; }
    }

    boolean allowsBiome(Pos where) {
        if(placementSchedule==null||placementName==null)
            throw new IllegalStateException("Tried to biome check an unregistered feature, or a feature that should not restrict the biome");
        return placementSchedule.enabled(biome(where),placementName);
    }

    void checkPlacementArea(long width,long depth) {
        if(width<=0||depth<=0||width>placementBudget/depth)throw new IllegalArgumentException("feature region expansion budget exhausted");
    }

    boolean canFitPlacementSteps(int count){ return count>=0&&placementBudget>=count; }

    void placementStep() {
        if(--placementBudget<0) throw new IllegalArgumentException("feature region expansion budget exhausted");
    }

    NoiseTerrain.Level level() { return level; }
    WorldgenRandomBits regionRandom() {
        if(regionRandom==null) {
            String name="minecraft:worldgen_region_random";
            regionRandom=legacyRegionRandom
                    ?new WorldgenRandom.Legacy(seed).forkPositional().fromHashOf(name).forkPositional().at(cx<<4,0,cz<<4)
                    :new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf(name).forkPositional().at(cx<<4,0,cz<<4);
        }
        return regionRandom;
    }
    FeatureRegion withSkyLight(boolean enabled) { skyLight=enabled;return this; }
    // Fresh generation regions have no initialized light data yet.
    int rawBrightness(Pos p) { return skyLight ? 15 : 0; }
    FeatureFacts facts() { return facts; }
    boolean cold(String biome,Pos at) { return SurfaceTemperatures.cold(surface,biome,at.x,at.y,at.z,sea); }
    SurfaceTemperatures.Column temperatureColumn(){return new SurfaceTemperatures.Column(surface);}
    long seed() { return seed; }
    int seaLevel() { return sea; }
    int nextStructureMobOrdinal(long position,int type) {
        return structureMobCounts.merge(new StructureMobKey(position,type),1,Integer::sum)-1;
    }
    int genDepth() { return genDepth; }

    boolean outside(int y) { return y<level.minY()||y>=level.topExclusive(); }

    int state(Pos at) {
        if(liveTree!=null)liveTree.check(at);
        var c=resolve(at.x,at.z);
        if(outside(at.y)) return VOID;
        return c==null?AIR:c.state(at);
    }

    int height(WorldChunk.Heightmap kind,int x,int z) {
        if(liveTree!=null)throw new StockLiveTreePlan.Outside();
        var c=resolve(x,z);
        return c==null?level.minY():c.height(kind,x,z);
    }

    int peekHeight(WorldChunk.Heightmap kind,int x,int z) {
        if(liveTree!=null)throw new StockLiveTreePlan.Outside();
        var c=resolve(x,z);
        return c==null?level.minY():c.peek(kind,x,z);
    }

    int section(Pos p) {
        if(outside(p.y)) return AIR;
        var c=resolve(p.x,p.z);
        return c==null?AIR:c.rawBlock(((p.y-level.minY())<<8)|((p.z&15)<<4)|(p.x&15));
    }

    // Only a fresh detached loan with the explicitly bound registry facts. As in
    // TerrainHandoff.requireRegistry, identity matters: same-sized tables can name
    // the same numerical state differently after a declaration reorder.
    boolean supportsDetachedCustomFeature(ChunkProperties registry) {
        if(belowZeroWrites)return false;
        for(var body:chunks)if(body.savedInput||body.imposter||body.properties!=registry)return false;
        return true;
    }

    boolean canWrite(Pos p) { return writableY(p.y)&&!outside(p.y)&&chunk(p.x,p.z)!=null; }

    /** A raw FlatPred read is only a borrowed, fresh stock column in
     * the explicit comparison lane. Any different owner resumes scalar
     * reads (including out-of-neighborhood and retained/imposter sources). */
    boolean stockPredicateEligible() {
        if(!nativePlacementPlan()||sharedReadOnly||belowZeroWrites||level.height()>1024)return false;
        for(var c:chunks)if(c.imposter||c.savedInput||c.wide||c.properties!=PROPERTIES)return false;
        return true;
    }
    /** The native ordinary detached feature owners require the same held stock
     * bodies; retained, shared, live and foreign state tables keep their paths. */
    boolean stockDetachedFeatureBodies(){
        if(liveTree!=null||sharedReadOnly||belowZeroWrites)return false;
        for(var c:chunks)if(c.imposter||c.savedInput||c.wide||c.properties!=PROPERTIES)return false;
        return true;
    }
    boolean stockDetachedTreeTracking(){ return stockDetachedFeatureBodies(); }
    Chunk stockPredicateColumn(int x,int z) {
        var c=chunk(x,z);
        return c!=null&&!c.imposter&&!c.savedInput&&!c.wide&&c.properties==PROPERTIES?c:null;
    }

    /** The stock native narrow ore kernel borrows only already-held fresh
     * columns. Do not bypass the existing shared, saved/imposter or
     * below-zero owner paths, or a declared numerical registry. */
    Chunk directOreColumn(int x,int z,int from,int to) {
        if(sharedReadOnly||belowZeroWrites||outside(from)||outside(to))return null;
        var c=chunk(x,z);
        return c!=null&&!c.imposter&&!c.savedInput&&!c.wide&&c.properties==PROPERTIES?c:null;
    }

    /** Section occupancy of the held rectangle inside the sphere's
     * possible vertical range. All ones is the conservative scalar
     * fallback for a different owner or a dimension above 64 sections. */
    long oreSections(int minX,int minZ,int maxX,int maxZ,int from,int to) {
        if(sharedReadOnly||belowZeroWrites||level.height()>1024)return -1L;
        int lo=(from-level.minY())>>4,hi=(to-level.minY())>>4;
        long occupied=0;
        for(int cz=minZ>>4;cz<=maxZ>>4;cz++)for(int cx=minX>>4;cx<=maxX>>4;cx++){
            var c=chunk(cx<<4,cz<<4);
            if(c==null)continue;
            if(c.imposter||c.savedInput||c.wide||c.properties!=PROPERTIES)return -1L;
            for(int section=lo;section<=hi;section++)
                if(c.nonAir[section]!=0)occupied|=1L<<section;
        }
        return occupied;
    }

    private List<StockWorldGeneration.RetainedSectionSet> retainedSets;
    void collectRetainedSets(List<StockWorldGeneration.RetainedSectionSet> sets){retainedSets=java.util.Objects.requireNonNull(sets);}
    void direct(Pos p,int state) {
        if(!writableY(p.y))return;
        var c=chunk(p.x,p.z);
        if(c!=null&&!outside(p.y)){
            if(c.imposter){
                if(!c.retainedWhole||retainedSets==null)throw new UnsupportedOperationException("saved terrain requires a live imposter section write");
                // Worker changes its private section and hands the level each effect,
                // in placement order; never mutate a caller-owned MCA/held body.
                if(retainedSets.size()>=65536)throw new UnsupportedOperationException("retained decoration effect budget exceeded");
                retainedSets.add(new StockWorldGeneration.RetainedSectionSet(p.x,p.y,p.z,state));
            }
            refuseSharedWrite();
            c.store(p,state);
        }
    }

    String biome(Pos at) {
        if(liveTree!=null)throw new StockLiveTreePlan.Outside();
        if(chunk(at.x,at.z)==null) throw new OutOfRegion();
        int y=Math.clamp(at.y,level.minY(),level.topExclusive()-1);
        var body=chunk(at.x,at.z);
        if(body.savedBiomes!=null){
            int id=body.savedBiomes.get((y-level.minY())>>4).get(at.x&15,y&15,at.z&15);
            return ((StringTag)VanillaWorldRegistries.v26_4_1().biomes().encode(id)).value();
        }
        if(blockBiomes!=null)return blockBiomes.at(at.x,y,at.z);
        var corner=zoom.corner(at.x,y,at.z);
        int quartY=Math.clamp(corner.y(),level.minY()>>2,(level.topExclusive()-1)>>2);
        return biomes.at(corner.x(),quartY,corner.z());
    }

    boolean set(Pos at,int state,int flags) {
        if(liveTree!=null)liveTree.write(at,state,flags,state(at));
        if(!writableY(at.y))return false;
        var c=chunk(at.x,at.z);
        if(c==null||state<0||state>=PROPERTIES.stateCount()) return false;
        refuseImposterWrite(c);
        if(c.imposter)return true;
        refuseSharedWrite();
        // ProtoChunk returns void air outside its height; the region still handles write side effects.
        boolean inHeight=!outside(at.y);
        int before=VOID;
        if(inHeight) {
            // Stock feature side effects require block, POI and entity facts for both states.
            if(c.properties!=PROPERTIES&&c.rawBlock(((at.y-level.minY())<<8)|((at.z&15)<<4)|(at.x&15))>=PROPERTIES.stateCount())return false;
            if(state==AIR&&c.nonAir[(at.y-level.minY())>>4]==0)before=AIR;
            else {
                before=c.store(at,state);
                c.update(at,state);
            }
        }
        int oldPoi=facts.poi(before),newPoi=facts.poi(state);
        if(before!=state&&oldPoi!=newPoi) {
            var change=new Poi(at,oldPoi,newPoi);
            poi.add(change);
            if(inHeight)c.updatePoi(change);
        }
        if(facts.blockEntity(state)) {
            var existing=c.blockEntities.get(at);
            if(existing==null||!existing.real) {
                var data=new HashMap<String,Tag>();
                data.put("x",new IntTag(at.x)); data.put("y",new IntTag(at.y)); data.put("z",new IntTag(at.z)); data.put("id",new StringTag("DUMMY"));
                c.blockEntities.put(at,new BlockEntity(new CompoundTag(data),false));
                c.putPending(at);
            }
        } else if(facts.blockEntity(before)) {
            var removed=c.blockEntities.remove(at);
            if(removed!=null&&removed.real)c.removeReal(at);
            c.removePending(at);
        }
        if((flags&UPDATE_KNOWN_SHAPE)==0) switch(FeatureFacts.block(state)) {
            case "minecraft:brown_mushroom","minecraft:red_mushroom" -> mark(at);
            case "minecraft:soul_sand","minecraft:magma_block" -> mark(at.move(0,1,0));
        }
        return true;
    }

    boolean blockEntity(Pos p,String block) {
        var c=resolve(p.x,p.z);
        if(c==null||!c.blockEntities.containsKey(p)||!FeatureFacts.block(state(p)).equals(block))return false;
        var be=c.blockEntities.get(p);
        if(c.retainedWhole&&!be.real&&be.data instanceof CompoundTag row&&row.children().containsKey("keepPacked")){
            // Source load_packed moves a validated stock instance from pending
            // to the private real map; the live block's contents are not changed.
            var data=new LinkedHashMap<>(row.children());data.remove("keepPacked");
            c.blockEntities.put(p,new BlockEntity(new CompoundTag(data),true));
            c.removePending(p);c.putReal(p);
        }
        return true;
    }

    int comparatorOutput(Pos p) {
        var c=resolve(p.x,p.z);
        if(c==null)return 0;
        var stored=c.blockEntities.get(p);
        if(stored!=null&&stored.real&&stored.data instanceof CompoundTag data
                &&data.children().get("id") instanceof StringTag id&&id.value().equals("minecraft:comparator")
                &&data.children().get("OutputSignal") instanceof IntTag signal)return signal.value();
        return 0;
    }

    boolean occupiedWorldgenHive(Pos p) {
        var c=resolve(p.x,p.z);
        if(c==null)return false;
        var stored=c.blockEntities.get(p);
        return stored!=null&&stored.real&&stored.data instanceof CompoundTag data
                &&data.children().get("bees") instanceof ListTag bees&&!bees.elements().isEmpty();
    }

    private void setBlockEntity(Pos p,String kind,HashMap<String,Tag> fields) {
        setBlockEntity(p,kind,fields,false);
    }

    private void setBlockEntity(Pos p,String kind,HashMap<String,Tag> fields,boolean authoredStaticOrder) {
        if(!writableY(p.y))return;
        var c=resolve(p.x,p.z);
        if(c==null||!c.blockEntities.containsKey(p)) return;
        if(c.imposter&&c.retainedWhole)throw new UnsupportedOperationException("retained block entity needs live change receipt");
        refuseImposterWrite(c);
        refuseSharedWrite();
        fields.putIfAbsent("components",new CompoundTag(Map.of()));
        fields.put("id",new StringTag(kind));
        fields.put("x",new IntTag(p.x)); fields.put("y",new IntTag(p.y)); fields.put("z",new IntTag(p.z));
        c.blockEntities.put(p,new BlockEntity(new CompoundTag(fields),true,authoredStaticOrder));
        c.putReal(p);c.removePending(p);
    }

    void resetSulfurCountdown(Pos p) {
        var c=resolve(p.x,p.z);
        if(c==null||!FeatureFacts.block(state(p)).equals("minecraft:potent_sulfur"))return;
        var entry=c.blockEntities.get(p);
        if(entry==null)return;
        var fields=new HashMap<String,Tag>();
        if(entry.real) {
            if(!(entry.data instanceof CompoundTag compound)
                    ||!new StringTag("minecraft:potent_sulfur").equals(compound.children().get("id")))return;
            fields.putAll(compound.children());
        }
        fields.put("countdown",new IntTag(-1));
        setBlockEntity(p,"minecraft:potent_sulfur",fields);
    }

    void gatewayExit(Pos p,int[] exit,boolean exact) {
        var c=resolve(p.x,p.z);
        if(c==null)return;
        var entry=c.blockEntities.get(p);
        if(entry==null)return;
        String kind="minecraft:end_gateway";
        var tags=new HashMap<String,Tag>();
        if(entry.real) {
            if(!(entry.data instanceof CompoundTag saved)||!new StringTag(kind).equals(saved.children().get("id")))return;
            tags.putAll(saved.children());
        } else {
            if(!FeatureFacts.block(state(p)).equals(kind))return;
            tags.put("Age",new LongTag(0));
        }
        tags.put("exit_portal",new IntArrayTag(exit));
        if(exact)tags.put("ExactTeleport",new ByteTag((byte)1));
        else tags.remove("ExactTeleport");
        setBlockEntity(p,kind,tags);
    }

    void chestLoot(Pos p,long seed) {
        var fields=new HashMap<String,Tag>();
        fields.put("LootTable",new StringTag("minecraft:chests/simple_dungeon"));
        if(seed!=0L) fields.put("LootTableSeed",new LongTag(seed));
        setBlockEntity(p,"minecraft:chest",fields);
    }

    void lootChest(Pos p,String table,long seed) {
        var fields=new HashMap<String,Tag>();
        fields.put("LootTable",new StringTag(table));
        if(seed!=0L) fields.put("LootTableSeed",new LongTag(seed));
        setBlockEntity(p,"minecraft:chest",fields);
    }

    void lootDispenser(Pos p,String table,long seed) {
        var fields=new HashMap<String,Tag>();
        fields.put("LootTable",new StringTag(table));
        if(seed!=0L) fields.put("LootTableSeed",new LongTag(seed));
        setBlockEntity(p,"minecraft:dispenser",fields);
    }

    /** Install a template's saved block entity after its rotated state has been placed. */
    void templateEntity(Pos p,int state,CompoundTag data,WorldgenRandom random) {
        if(data==null)return;
        String kind=StockTemplateBlockEntities.kind(state,data);
        var fields=new HashMap<String,Tag>(data.children());
        boolean randomizable=switch(kind) {
            case "minecraft:barrel","minecraft:chest","minecraft:trapped_chest","minecraft:crafter",
                 "minecraft:dispenser","minecraft:dropper","minecraft:hopper","minecraft:shulker_box",
                 "minecraft:decorated_pot" -> true;
            default -> false;
        };
        if(randomizable)fields.put("LootTableSeed",new LongTag(random.nextLong()));
        boolean authoredStatic=BlockEntitySaveOracle.authoredStaticStock(kind.substring(10),fields);
        setBlockEntity(p,kind,BlockEntitySaveOracle.loadTemplateFields(kind,fields),authoredStatic);
    }

    void lootBrushable(Pos p,String table,long seed) {
        var fields=new HashMap<String,Tag>();
        fields.put("LootTable",new StringTag(table));
        if(seed!=0L) fields.put("LootTableSeed",new LongTag(seed));
        setBlockEntity(p,"minecraft:brushable_block",fields);
    }

    /** Actual native ProtoChunk part-way save: keep original fields and key order,
     * including raw DUMMY markers, never a LevelChunk keepPacked projection. */
    static List<CompoundTag> partWayBlockEntityTags(Chunk chunk){
        if(chunk.savedInput||chunk.imposter)throw new IllegalStateException("only actual fresh proto block entities may be parked here");
        var order=GeneratedBlockEntityOrder.partWay(chunk.realOrder,chunk.pending);
        if(order.size()!=chunk.blockEntities.size())throw new IllegalStateException("proto block entity owner map disagrees with tags");
        var rows=new ArrayList<CompoundTag>(order.size());
        for(var at:order){var entity=chunk.blockEntities.get(at);
            if(entity==null||!(entity.data instanceof CompoundTag raw)||raw.children().containsKey("keepPacked")||
                    !(raw.children().get("id") instanceof StringTag id)||
                    entity.real==id.value().equals("DUMMY")||
                    (entity.real?(chunk.realOrder==null||!chunk.realOrder.contains(at)):(chunk.pending==null||!chunk.pending.contains(at))))
                throw new IllegalStateException("unresolved fresh proto block entity "+at);
            rows.add(raw);
        }
        return List.copyOf(rows);
    }

    /** Native full save map/key order for actual generated real and pending
     * block entities. Preserve the existing state/type validation and tags. */
    static List<CompoundTag> blockEntityTags(Chunk chunk) {
        if(!chunk.hasRealBlockEntities()){
            if(chunk.realOrder!=null&&chunk.realOrder.size()!=0)
                throw new IllegalStateException("generated real entity map retained an absent tag");
            return pendingTags(chunk);
        }
        var kept=new HashMap<Pos,CompoundTag>();
        var markers=new HashMap<Pos,CompoundTag>();
        if(chunk.realOrder==null)throw new IllegalStateException("generated real block entity map missing");
        int reals=0;
        for(var entry:chunk.blockEntities.entrySet()){
            var at=entry.getKey();var entity=entry.getValue();
            if(!entity.real){
                if(chunk.pending==null||!chunk.pending.contains(at)
                        ||!(entity.data instanceof CompoundTag marker)
                        ||!new StringTag("DUMMY").equals(marker.children().get("id")))
                    throw new UnsupportedOperationException("unresolved generated block entity at "+at);
                var saved=new LinkedHashMap<>(marker.children());
                saved.put("keepPacked",new ByteTag((byte)1));markers.put(at,new CompoundTag(saved));continue;
            }
            reals++;
            if(!chunk.realOrder.contains(at))throw new IllegalStateException("untracked generated real block entity at "+at);
            if(at.y<chunk.level.minY()||at.y>=chunk.level.topExclusive())continue;
            var data=(CompoundTag)entity.data;
            if(!(data.children().get("id") instanceof StringTag id))continue;
            // Bulk section writes can replace the block without updating the proto entity.
            String kind;
            try {kind=StockTemplateBlockEntities.kind(chunk.state(at),data);}
            catch(UnsupportedOperationException noBlockEntity){continue;}
            if(!kind.equals(id.value()))continue;
            // The new authenticated authored lane keeps the native fresh
            // map's keepPacked insertion; existing raw owners are unchanged.
            Map<String,Tag> saved;
            if(entity.authoredStaticOrder){
                saved=new HashMap<>();
                data.children().forEach(saved::put); // fresh native default table, including small rows
            }else saved=new LinkedHashMap<>(data.children());
            saved.put("keepPacked",new ByteTag((byte)0));kept.put(at,new CompoundTag(saved));
        }
        if(reals!=chunk.realOrder.size()||(chunk.pending==null?0:chunk.pending.size())!=markers.size())
            throw new IllegalStateException("generated entity owner map disagrees with tags");
        var result=new ArrayList<CompoundTag>();
        for(var at:GeneratedBlockEntityOrder.save(chunk.realOrder,chunk.pending,kept.keySet())){
            var tag=kept.get(at);if(tag==null)tag=markers.get(at);
            if(tag==null)throw new IllegalStateException("saved block entity order has no tag at "+at);
            result.add(tag);
        }
        return List.copyOf(result);
    }

    /** The existing ordinary dungeon factories create small real default
     * JavaHashMap tags. Preserve their actual saved set order, but copy
     * the map before inserting keepPacked as native saved_block_entities,
     * and retain the real ProtoChunk map-order handoff for the wire.
     * Other BE shapes/pending/authored/custom paths retain their old owner. */
    record NativeDungeonFullOrder(List<CompoundTag> saved,List<CompoundTag> packet){
        NativeDungeonFullOrder{saved=List.copyOf(saved);packet=List.copyOf(packet);}
    }
    static NativeDungeonFullOrder nativeDungeonFullOrder(Chunk chunk,List<CompoundTag> old){
        if(chunk.savedInput||chunk.imposter)return null;
        if(old.isEmpty())return new NativeDungeonFullOrder(List.of(),List.of());
        if(chunk.realOrder==null)return null;
        var byPlace=new HashMap<Pos,CompoundTag>();
        var ordered=new ArrayList<CompoundTag>();
        for(var tag:old){
            var f=tag.children();
            if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z)
                    ||!(f.get("id") instanceof StringTag id)||!new ByteTag((byte)0).equals(f.get("keepPacked")))return null;
            var at=new Pos(x.value(),y.value(),z.value());
            var owner=chunk.blockEntities.get(at);
            if(owner==null||!owner.real||owner.authoredStaticOrder||!chunk.realOrder.contains(at)
                    ||!(owner.data instanceof CompoundTag raw))return null;
            var fields=raw.children();
            if(!new CompoundTag(Map.of()).equals(fields.get("components")))return null;
            if(id.value().equals("minecraft:chest")){
                var required=Set.of("LootTable","components","id","x","y","z");
                if(!fields.keySet().containsAll(required)||!new StringTag("minecraft:chests/simple_dungeon").equals(fields.get("LootTable"))
                        ||fields.size()!=required.size()&&!(fields.size()==required.size()+1&&fields.get("LootTableSeed") instanceof LongTag))return null;
            }else if(id.value().equals("minecraft:mob_spawner")){
                if(!fields.keySet().equals(Set.of("components","id","x","y","z","Delay","MinSpawnDelay","MaxSpawnDelay",
                        "SpawnCount","MaxNearbyEntities","RequiredPlayerRange","SpawnRange","SpawnPotentials","SpawnData")))return null;
                for(var key:List.of("Delay","MinSpawnDelay","MaxSpawnDelay","SpawnCount","MaxNearbyEntities","RequiredPlayerRange","SpawnRange"))
                    if(!(fields.get(key) instanceof ShortTag))return null;
                if(!(fields.get("SpawnPotentials") instanceof ListTag list)||!list.elements().isEmpty()
                        ||!(fields.get("SpawnData") instanceof CompoundTag spawn)
                        ||!spawn.children().keySet().equals(Set.of("entity"))
                        ||!(spawn.children().get("entity") instanceof CompoundTag mob)
                        ||!mob.children().keySet().equals(Set.of("id"))||!(mob.children().get("id") instanceof StringTag))return null;
            }else return null;
            // Source map is the actual fresh FeatureRegion.chestLoot or
            // spawner HashMap projection. Do not sort or reconstruct values.
            var copied=new HashMap<String,Tag>();
            fields.forEach(copied::put);copied.put("keepPacked",f.get("keepPacked"));
            var row=new CompoundTag(copied);
            if(!row.equals(tag)||byPlace.put(at,row)!=null)throw new IllegalStateException("native dungeon save values changed");
            ordered.add(row);
        }
        // Native ordered_block_entity_map inserts each actually saved real
        // position in the ProtoChunk map's order into a fresh OpenHashMap.
        // Every saved tag here is a real tracked position; there are no
        // fallback/pending or foreign rows in this bounded lane.
        var wire=new GeneratedBlockEntityOrder.RealPositions();
        for(var at:chunk.realOrder.order())if(byPlace.containsKey(at))wire.put(at);
        if(wire.size()!=ordered.size())throw new IllegalStateException("incomplete native dungeon wire order");
        var packet=wire.order().stream().map(byPlace::get).toList();
        return new NativeDungeonFullOrder(ordered,packet);
    }

    /** Validate the destination before handing generated entities to the sidecar owner. */
    static List<CompoundTag> entityTags(ChunkPos pos,Chunk chunk) {
        var result=new ArrayList<CompoundTag>();
        for(var raw:chunk.entities) {
            if(!(raw instanceof CompoundTag entity)||!(entity.children().get("id") instanceof StringTag)
                    ||!(entity.children().get("Pos") instanceof ListTag xyz)||xyz.elements().size()!=3
                    ||!(xyz.elements().get(0) instanceof NbtCodec.DoubleTag x)
                    ||!(xyz.elements().get(2) instanceof NbtCodec.DoubleTag z)
                    ||!Double.isFinite(x.value())||!Double.isFinite(z.value())
                    ||Math.floor(x.value()/16)!=pos.x()||Math.floor(z.value()/16)!=pos.z())
                throw new IllegalArgumentException("invalid generated entity destination "+pos);
            int index=result.size();
            if(chunk.parkedTemplateRows!=null&&chunk.parkedTemplateRows.get(index)){
                boolean anchor=!entity.children().containsKey("UUID")
                        &&StockTemplateEntities.parkedStockAnchor(((StringTag)entity.children().get("id")).value());
                if(chunk.savedInput||chunk.imposter||(!anchor&&!isFreshEndCityElytraFrame(entity)))
                    throw new IllegalStateException("invalid parked stock template entity "+pos);
                var fields=new HashMap<String,Tag>(entity.children());
                fields.put("UUID",ParkedEntityUuids.at(pos,index));
                entity=new CompoundTag(fields);
            }
            result.add(entity);
        }
        return List.copyOf(result);
    }
    void spawner(Pos p,String mob) {
        var fields=new HashMap<String,Tag>();
        fields.put("Delay",new ShortTag((short)20));
        fields.put("MinSpawnDelay",new ShortTag((short)200));
        fields.put("MaxSpawnDelay",new ShortTag((short)800));
        fields.put("SpawnCount",new ShortTag((short)4));
        fields.put("MaxNearbyEntities",new ShortTag((short)6));
        fields.put("RequiredPlayerRange",new ShortTag((short)16));
        fields.put("SpawnRange",new ShortTag((short)4));
        fields.put("SpawnPotentials",new ListTag(0,List.of()));
        fields.put("SpawnData",new CompoundTag(Map.of("entity",new CompoundTag(Map.of("id",new StringTag(mob))))));
        setBlockEntity(p,"minecraft:mob_spawner",fields);
    }

    void bees(Pos p,int[] occupantTicks) {
        var bees=new ArrayList<Tag>();
        for(int ticks:occupantTicks) {
            var bee=new HashMap<String,Tag>();
            bee.put("entity_data",new CompoundTag(Map.of("id",new StringTag("minecraft:bee"))));
            bee.put("ticks_in_hive",new IntTag(ticks));
            bee.put("min_ticks_in_hive",new IntTag(600));
            bees.add(new CompoundTag(bee));
        }
        var fields=new HashMap<String,Tag>();
        fields.put("bees",new ListTag(10,bees));
        setBlockEntity(p,"minecraft:beehive",fields);
    }

    void addEntity(Pos p,Tag nbt) { addEntity(p,nbt,false); }

    void addParkedStockTemplateEntity(Pos p,CompoundTag nbt){
        if(!(nbt.children().get("id") instanceof StringTag id)||!StockTemplateEntities.parkedStockAnchor(id.value())
                ||nbt.children().containsKey("UUID"))throw new IllegalArgumentException("not a stock parked template row");
        addEntity(p,nbt,true);
    }
    /** The stock End City ship's Elytra DATA marker makes a fresh item frame
     * with a zero UUID. Like the native chunk parking path, retain that raw
     * row until the chunk/ordinal placeholder is assigned at handoff. */
    void addParkedEndCityElytraFrame(Pos p,CompoundTag nbt){
        if(!isFreshEndCityElytraFrame(nbt)
                ||!new NbtCodec.IntArrayTag(new int[]{p.x(),p.y(),p.z()}).equals(nbt.children().get("block_pos")))
            throw new IllegalArgumentException("not a stock End City elytra marker");
        addEntity(p,nbt,true);
    }

    private static boolean isFreshEndCityElytraFrame(CompoundTag entity){
        var fields=entity.children();
        if(!new StringTag("minecraft:item_frame").equals(fields.get("id"))
                ||!new NbtCodec.IntArrayTag(new int[4]).equals(fields.get("UUID"))
                ||!(fields.get("block_pos") instanceof NbtCodec.IntArrayTag anchor)||anchor.value().length!=3
                ||!(fields.get("Item") instanceof CompoundTag item)
                ||!item.children().equals(Map.of("id",new StringTag("minecraft:elytra"),"count",new IntTag(1)))
                ||!(fields.get("Facing") instanceof ByteTag facing)||facing.value()<2||facing.value()>5
                ||!new ByteTag((byte)0).equals(fields.get("ItemRotation"))
                ||!new NbtCodec.FloatTag(1).equals(fields.get("ItemDropChance"))
                ||!new ByteTag((byte)0).equals(fields.get("Invisible"))
                ||!new ByteTag((byte)0).equals(fields.get("Fixed")))return false;
        // Fresh marker only: never authorize additional or saved frame data.
        return fields.keySet().equals(Set.of("id","Pos","Motion","Rotation","fall_distance","Fire","Air",
                "OnGround","Invulnerable","PortalCooldown","UUID","block_pos","Item","ItemRotation",
                "ItemDropChance","Facing","Invisible","Fixed"));
    }

    private void addEntity(Pos p,Tag nbt,boolean parkedStockTemplate) {
        var chunk=resolve(p.x,p.z);
        if(chunk!=null)refuseImposterWrite(chunk);
        if(chunk!=null&&!chunk.imposter){
            refuseSharedWrite();
            if(parkedStockTemplate){
                if(chunk.savedInput)throw new UnsupportedOperationException("saved terrain needs its existing entity owner");
                if(chunk.parkedTemplateRows==null)chunk.parkedTemplateRows=new java.util.BitSet();
                chunk.parkedTemplateRows.set(chunk.entities.size());
            }
            chunk.entities.add(nbt);
        }
    }

    void mark(Pos at) {
        if(!writableY(at.y))return;
        var c=chunk(at.x,at.z);
        if(c!=null&&!outside(at.y))refuseImposterWrite(c);
        if(c!=null&&!c.imposter&&!outside(at.y)){
            refuseSharedWrite();
            c.post.get((at.y-level.minY())>>4).add((at.x&15)|((at.y&15)<<4)|((at.z&15)<<8));
        }
    }

    void schedule(boolean fluid,int kind,Pos at,int priority) {
        var c=chunk(at.x,at.z);
        if(c!=null)refuseImposterWrite(c);
        if(c!=null&&!c.imposter){refuseSharedWrite();(fluid?c.fluidsScheduled:c.blocksScheduled).schedule(new Tick(kind,at,priority));}
    }

    boolean hasBlockTick(int kind,Pos at) {
        var c=chunk(at.x,at.z);
        return c!=null&&c.blocksScheduled.has(kind,at);
    }

    /** Materializes an unstructured column after all contributing feature passes, without ticking it. */
    Decorated handoff(ChunkPos pos, Map<ChunkPos, List<RuntimePalette>> quartNeighborhood) {
        var chunk = chunk(Math.multiplyExact(pos.x(), 16), Math.multiplyExact(pos.z(), 16));
        if (chunk == null) throw new IllegalArgumentException("feature column outside the region");
        return handoff(pos, chunk, seed, quartNeighborhood);
    }

    static Decorated handoff(ChunkPos pos, Chunk chunk, long seed,
                             Map<ChunkPos, List<RuntimePalette>> quartNeighborhood) {
        if (!chunk.blockEntities.isEmpty() || !chunk.entities.isEmpty())
            throw new UnsupportedOperationException("feature handoff with entities is not yet supported");
        return handoffPrepared(pos,chunk,seed,quartNeighborhood);
    }

    static Decorated handoffPrepared(ChunkPos pos,Chunk chunk,long seed,
                                     Map<ChunkPos,List<RuntimePalette>> quartNeighborhood) {
        entityTags(pos,chunk);
        blockEntityTags(chunk);
        return handoffTerrain(pos,chunk,seed,quartNeighborhood);
    }

    /** Debug displays do not materialize real block entities during decoration. Native
     * saved_block_entities keeps the pending DUMMY markers in Java HashSet order. Do
     * not relax the existing generated-entity validation for other feature cohorts. */
    static FreshStockDecoration.Column debugHandoff(ChunkPos pos,Chunk chunk,long seed,
                                     Map<ChunkPos,List<RuntimePalette>> quartNeighborhood) {
        if(!chunk.entities.isEmpty())throw new IllegalStateException("unexpected debug worldgen entity");
        var markers=pendingTags(chunk);
        var decorated=handoffTerrain(pos,chunk,seed,quartNeighborhood);
        var empty=new CompoundTag(Map.of());
        return new FreshStockDecoration.Column(decorated.terrain(),decorated.ticks(),
                new CompoundTag(Map.of("starts",empty,"References",empty)),markers,List.of(),chunk.savedPois());
    }

    /** Resolve pending map order as native saved_block_entities: copy ProtoChunk's
     * map to LevelChunk's reserved map, then to getBlockEntitiesPos's HashSet. */
    private static List<CompoundTag> pendingTags(Chunk chunk) {
        if(chunk.blockEntities.isEmpty())return List.of();
        if(chunk.pending==null||!new java.util.HashSet<>(chunk.pending.order()).equals(chunk.blockEntities.keySet()))
            throw new UnsupportedOperationException("unresolved mixed generated block entities");
        var set=GeneratedBlockEntityOrder.save(null,chunk.pending,Set.of());
        var markers=new ArrayList<CompoundTag>();
        for(var at:set){
            var entity=chunk.blockEntities.get(at);
            if(entity.real||!(entity.data instanceof CompoundTag marker)
                    ||!new StringTag("DUMMY").equals(marker.children().get("id")))
                throw new UnsupportedOperationException("unresolved generated block entity at "+at);
            var fields=new LinkedHashMap<>(marker.children());
            fields.put("keepPacked",new ByteTag((byte)1));markers.add(new CompoundTag(fields));
        }
        return List.copyOf(markers);
    }

    private static Decorated handoffTerrain(ChunkPos pos,Chunk chunk,long seed,
                                     Map<ChunkPos,List<RuntimePalette>> quartNeighborhood) {
        var filled = chunk.narrow==null
                ?new NoiseTerrain.Chunk(chunk.level,chunk.blocks,chunk.baseFloor,chunk.baseSurface,chunk.post,chunk.properties,chunk.wide)
                :new NoiseTerrain.Chunk(chunk.level,chunk.narrow,chunk.baseFloor,chunk.baseSurface,chunk.post);
        var terrain = TerrainHandoff.assemble(pos, filled, seed, quartNeighborhood);
        if(chunk.savedBiomes!=null)for(int i=0;i<chunk.savedBiomes.size();i++)
            terrain.column().restoreSection(chunk.level.minY()+16*i,null,chunk.savedBiomes.get(i));
        if(chunk.savedHeights)for(var kind:WorldChunk.Heightmap.values()){
            var heights=chunk.finalHeights[kind.ordinal()];
            if(heights==null)continue;
            var words=new BitStorage(32-Integer.numberOfLeadingZeros(chunk.level.height()),256);
            for(int i=0;i<256;i++)words.set(i,heights[i]-chunk.level.minY());
            terrain.column().setHeightWords(kind,words.words());
        }
        return new Decorated(terrain, new SavedChunkTicks.Queues(
                protoTicks(chunk.blocksScheduled), protoTicks(chunk.fluidsScheduled)));
    }

    private static List<Saved> protoTicks(TickQueue ticks) {
        // Newly scheduled rows are deduped. All proto rows pack with zero delay.
        return ticks.values().stream().map(t -> new Saved(t.kind,
                new calcite.game.BlockPos(t.pos.x, t.pos.y, t.pos.z), 0, t.priority)).toList();
    }

    List<Poi> poiChanges() { return List.copyOf(poi); }

    void emit(DataOutputStream out) throws IOException {
        emit(out,false);
    }

    void emit(DataOutputStream out,boolean structured) throws IOException {
        for(var c:chunks) c.emit(out,structured);
        out.writeInt(poi.size());
        for(var p:poi) { writePos(out,p.pos); out.writeInt(p.before); out.writeInt(p.after); }
    }

    Chunk chunk(int x,int z) {
        int dx=(x>>4)-cx+1,dz=(z>>4)-cz+1;
        return dx>=0&&dx<3&&dz>=0&&dz<3?chunks.get(dz*3+dx):null;
    }

    private Chunk resolve(int x,int z) {
        int dx=(x>>4)-cx,dz=(z>>4)-cz;
        if(dx< -8||dx>8||dz< -8||dz>8) throw new OutOfRegion();
        return chunk(x,z);
    }

    private static void writePos(DataOutputStream out,Pos p) throws IOException { out.writeInt(p.x); out.writeInt(p.y); out.writeInt(p.z); }
}
