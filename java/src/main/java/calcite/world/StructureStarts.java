package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;

import java.io.IOException;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Weighted creation of supported scattered structure starts, as a detached saved NBT boundary. */
final class StructureStarts {
    record Box(int minX,int minY,int minZ,int maxX,int maxY,int maxZ) {
        IntArrayTag tag() { return new IntArrayTag(new int[]{minX,minY,minZ,maxX,maxY,maxZ}); }
    }

    record Piece(String id,Box box,int direction,int depth,Map<String,Tag> extra) {
        CompoundTag tag() {
            var fields=new HashMap<String,Tag>();
            fields.put("id",new StringTag(id));
            fields.put("BB",box.tag());
            fields.put("O",new IntTag(direction));
            fields.put("GD",new IntTag(depth));
            fields.putAll(extra);
            return new CompoundTag(fields);
        }
    }

    record Start(String id,int cx,int cz,int references,List<Piece> pieces) {
        Start(String id,int cx,int cz,List<Piece> pieces){this(id,cx,cz,0,pieces);}
        Start {if(references<0)throw new IllegalArgumentException("negative saved structure reference count");}
        CompoundTag tag() {
            var fields=new HashMap<String,Tag>();
            fields.put("ChunkX",new IntTag(cx));
            fields.put("ChunkZ",new IntTag(cz));
            fields.put("references",new IntTag(references));
            fields.put("Children",new ListTag(10,pieces.stream().map(p->(Tag)p.tag()).toList()));
            return new CompoundTag(fields);
        }
    }

    private final StructureAssets assets;
    private final SurfaceAssets surfaces;
    private final StructurePlacements placement;
    private final JigsawPools jigsawPools;
    private final long seed;
    private final NoiseTerrain.Level level;
    private final int sea,noiseBottom;
    private final CarverProviders.Bounds gen;
    private final NoiseTerrain terrain;
    private final NoiseTerrain.Column flatColumn;
    private final Set<String> possibleBiomes;
    private final ClimateBiomeSource.Resolver biomes;
    private final Map<ChunkPos,List<Start>> starts=new HashMap<>();
    private final StructureChunkBits emptyStarts=new StructureChunkBits();
    private final StructureStarts pristine;
    private StructureStartIndex index;
    private boolean nativeBlockSpreads;
    private final StructureChunkBits referenceWindows=new StructureChunkBits();
    // A fresh scheduler's mathematical STARTS extent is separate
    // from the mutable terrain/decoration closure. Never acquire a
    // new starting column on a dependent terrain/placement lookup.
    private Set<ChunkPos> scheduledBlocks;
    private Set<ChunkPos> madeBlocks;
    private ChunkPos buildingBlock;
    private StructurePlacements.RingStages scheduledRings;

    StructurePlacements.RingStages prepareStockRingStages(){return placement.prepareStockRingStages();}

    StructureStarts(SurfaceAssets surfaces,StructureAssets assets,StructurePlacements placement,long seed,String settings,
                    NoiseTerrain.Level level,ClimateBiomeSource source) {
        this(surfaces,assets,placement,seed,settings,level,source,null);
    }

    StructureStarts(SurfaceAssets surfaces,StructureAssets assets,StructurePlacements placement,long seed,String settings,
                    NoiseTerrain.Level level,ClimateBiomeSource source,JigsawPools jigsawPools) {
        this.assets=assets; this.surfaces=surfaces; this.placement=placement; this.seed=seed; this.level=level;
        this.jigsawPools=jigsawPools;
        possibleBiomes=Set.copyOf(source.possibleBiomes());
        var dimension=surfaces.readSettings(settings);
        sea=dimension.sea();
        noiseBottom=dimension.minY();
        gen=new CarverProviders.Bounds(Math.max(dimension.minY(),level.minY()),Math.min(dimension.height(),level.height()),sea);
        terrain=new NoiseTerrain(settings,seed);
        flatColumn=null;
        biomes=source.resolver(new ClimateRouter(settings,seed));
        pristine=null;
    }

    /** Flat generation uses its own constant base column and fixed biome for structure decisions. */
    StructureStarts(SurfaceAssets surfaces,StructureAssets assets,StructurePlacements placement,long seed,
                    NoiseTerrain.Level level,FlatWorldSettings flat,ClimateBiomeSource source,JigsawPools pools) {
        this(surfaces,assets,placement,seed,level,flat,source,pools,true);
    }
    StructureStarts(SurfaceAssets surfaces,StructureAssets assets,StructurePlacements placement,long seed,
                    NoiseTerrain.Level level,FlatWorldSettings flat,ClimateBiomeSource source,JigsawPools pools,boolean adjusted) {
        this.assets=assets;this.surfaces=surfaces;this.placement=placement;this.seed=seed;this.level=level;
        jigsawPools=pools;possibleBiomes=Set.copyOf(source.possibleBiomes());
        // Native FlatLevelSource.getMinY is zero, distinct from the
        // level's bottom used by the actual flat columns and bounds.
        sea=-63;noiseBottom=0;gen=new CarverProviders.Bounds(level.minY(),level.height(),sea);
        terrain=null;flatColumn=flat.column(level,adjusted);
        biomes=source.resolver(new ClimateRouter("minecraft:overworld",seed));
        pristine=null;
    }

    private StructureStarts(StructureStarts base) {
        assets=base.assets; surfaces=base.surfaces; placement=base.placement; jigsawPools=base.jigsawPools;
        seed=base.seed; level=base.level; sea=base.sea; noiseBottom=base.noiseBottom; gen=base.gen;
        terrain=base.terrain; flatColumn=base.flatColumn; possibleBiomes=base.possibleBiomes;
        biomes=base.biomes; pristine=base;
    }

    StructureStarts placementView() {
        return new StructureStarts(this);
    }
    /** Native scheduler.retro_starts with an explicitly empty saved
     * center: a fresh nonempty start is admitted only when its entire
     * piece extent lies from -64 through -1. No saved set is occupied. */
    boolean retrogenAddsBelowZeroStart(ChunkPos center){
        for(var start:startsAt(center.x(),center.z())){
            if(start.pieces().isEmpty())continue;
            int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
            for(var piece:start.pieces()){
                low=Math.min(low,piece.box().minY());high=Math.max(high,piece.box().maxY());
            }
            if(low>=-64&&high<=-1)return true;
        }
        return false;
    }

    /** One private native reference-index view after the caller proved
     * all 289 physical start maps explicitly empty and no fresh start
     * at the upgrading center qualifies. Neighboring FULL starts are
     * retained (in_fresh_order with an empty saved list is empty).
     * Never use this scoped view as a general placement owner. */
    StructureStarts retainedEmptyRetrogenWindow(ChunkPos center){
        var view=placementView();
        for(int z=center.z()-8;z<=center.z()+8;z++)for(int x=center.x()-8;x<=center.x()+8;x++)
            view.putStarts(new ChunkPos(x,z),List.of());
        return view;
    }

    /** Native in_fresh_order retains each saved Start (its i32
     * reference count included). For this bounded stock source every
     * other serialized field, including every piece, must match the
     * actual fresh geometry exactly. No old piece parser or placement
     * authority is inferred from the counter. */
    StructureStarts retainedReferenceCountWindow(ChunkPos center,Map<ChunkPos,CompoundTag> physical){
        var view=placementView();
        for(int z=center.z()-8;z<=center.z()+8;z++)for(int x=center.x()-8;x<=center.x()+8;x++){
            var pos=new ChunkPos(x,z);var actual=startsAt(x,z);var saved=physical.get(pos);
            if(saved==null||saved.children().size()!=actual.size())
                throw new UnsupportedOperationException("structured retrogen saved starts differ from stock proof at "+pos);
            var retained=new ArrayList<Start>();
            for(var fresh:actual){
                if(!(saved.children().get(fresh.id()) instanceof CompoundTag raw)
                        ||!(raw.children().get("references") instanceof IntTag count)||count.value()<0)
                    throw new UnsupportedOperationException("structured retrogen saved starts differ from stock proof at "+pos);
                var start=new Start(fresh.id(),fresh.cx(),fresh.cz(),count.value(),fresh.pieces());
                if(!start.tag().equals(raw))
                    throw new UnsupportedOperationException("structured retrogen saved starts differ from stock proof at "+pos);
                retained.add(start);
            }
            view.putStarts(pos,List.copyOf(retained));
        }
        return view;
    }

    /** Native in_fresh_order over explicitly saved starts. For an
     * already-decorated/lit positive source, the old canonical immutable
     * stock jigsaw loader may prove geometry that differs from the current
     * prediction; no absent fresh start is inserted. */
    StructureStarts retainedSavedJigsawWindow(ChunkPos center,Map<ChunkPos,CompoundTag> physical,
                                             SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts){
        return retainedSavedJigsawWindow(center,physical,geometry,templates,facts,false);
    }

    /** Additional canonical stock strongholds and template families are
     * admitted only after decoration; leave the existing saved jigsaw
     * preterrain/TERRAIN no-placement owner unchanged. */
    StructureStarts retainedSavedJigsawWindow(ChunkPos center,Map<ChunkPos,CompoundTag> physical,
             SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts,boolean allowTerminalTemplates){
        var view=placementView();
        for(int z=center.z()-8;z<=center.z()+8;z++)for(int x=center.x()-8;x<=center.x()+8;x++){
            var pos=new ChunkPos(x,z);var saved=physical.get(pos);
            if(saved==null)throw new UnsupportedOperationException("missing explicit saved start map at "+pos);
            // Match native fresh ordering, then the remaining loaded HashMap entries.
            var remaining=new HashMap<>(saved.children());var retained=new ArrayList<Start>();
            for(var fresh:startsAt(x,z)){
                var tag=remaining.remove(fresh.id());
                if(tag!=null)retained.add(provedSavedStart(pos,fresh.id(),tag,geometry,templates,facts,allowTerminalTemplates));
            }
            for(var entry:remaining.entrySet())
                retained.add(provedSavedStart(pos,entry.getKey(),entry.getValue(),geometry,templates,facts,allowTerminalTemplates));
            view.putStarts(pos,List.copyOf(retained));
        }
        return view;
    }

    private static Start provedSavedStart(ChunkPos pos,String name,Tag tag,
                                          SavedTemplateGeometry geometry,StockStructureTemplates templates,FeatureFacts facts,
                                          boolean allowTerminalTemplates){
        if(tag instanceof CompoundTag raw){
            if(allowTerminalTemplates&&name.equals("minecraft:stronghold")){
                var loaded=SavedTemplateStarts.exactStockStrongholdStart(name,pos,raw,geometry);
                if(loaded.isPresent())return loaded.orElseThrow();
                throw new UnsupportedOperationException("saved start has no exact stock stronghold loader proof at "+pos+" for "+name);
            }
            if(allowTerminalTemplates&&(name.equals("minecraft:mineshaft")||name.equals("minecraft:mineshaft_mesa"))){
                var loaded=SavedTemplateStarts.exactStockMineshaftStart(name,pos,raw,geometry);
                if(loaded.isPresent())return loaded.orElseThrow();
                throw new UnsupportedOperationException("saved start has no exact stock mineshaft loader proof at "+pos+" for "+name);
            }
            if(allowTerminalTemplates&&geometry.stockScatteredKind(name)!=null){
                var loaded=SavedTemplateStarts.exactStockScatteredStart(name,pos,raw,geometry);
                if(loaded.isPresent())return loaded.orElseThrow();
                throw new UnsupportedOperationException("saved start has no exact stock scattered loader proof at "+pos+" for "+name);
            }
            if(allowTerminalTemplates&&geometry.stockTemplateStructure(name)!=null){
                var loaded=SavedTemplateStarts.exactStockTemplateStart(name,pos,raw,geometry,templates);
                if(loaded.isPresent())return loaded.orElseThrow();
                throw new UnsupportedOperationException("saved start has no exact stock template loader proof at "+pos+" for "+name);
            }
            // In the old-geometry route every positive physical start needs
            // the actual saved loader proof, even if a fresh prediction
            // happens to match it. No unknown neighboring piece is ignored.
            var loaded=SavedTemplateStarts.exactStockJigsawStart(name,pos,raw,geometry,templates,facts);
            if(loaded.isPresent())return loaded.orElseThrow();
        }
        throw new UnsupportedOperationException("saved start has no exact stock jigsaw loader proof at "+pos+" for "+name);
    }

    private NoiseTerrain.Column column(int x,int z) {
        return flatColumn==null?terrain.column(x,z,level):flatColumn;
    }

    static CompoundTag keyedTags(List<Start> starts) {
        var result=new HashMap<String,Tag>();
        for(var start:starts) result.put(start.id(),start.tag());
        return new CompoundTag(result);
    }

    byte[] serialized(int cx,int cz) throws IOException {
        return NbtCodec.writeNetwork(keyedTags(startsAt(cx,cz)));
    }

    void bearded(int cx,int cz,DataOutputStream out) throws IOException {
        var references=new StructureReferences(assets,this,cx,cz);
        references.write(out);
        var deformation=references.adjustment();
        var filled=terrain.stoneChunk(cx,cz,level,deformation.affected()==null?null:deformation::value);
        TerrainOracle.writeChunk(filled,out);
    }

    boolean independentColdStartBlocks(List<ChunkPos> blocks){
        return pristine==null&&placement.independentColdStartBlocks(blocks);
    }
    void beginScheduledBlocks(List<ChunkPos> blocks){beginScheduledBlocks(blocks,null);}
    void beginScheduledBlocks(List<ChunkPos> blocks,StructurePlacements.RingStages rings){
        if(pristine!=null||nativeBlockSpreads||scheduledBlocks!=null||!starts.isEmpty()
                ||emptyStarts.regionCount()!=0||index!=null
                ||(rings==null?!independentColdStartBlocks(blocks):!rings.belongsTo(placement)))
            throw new IllegalStateException("fresh admitted stock starts required");
        if(rings!=null)rings.claimScheduled();
        scheduledRings=rings;
        scheduledBlocks=Set.copyOf(blocks);
        if(scheduledBlocks.size()!=blocks.size())throw new IllegalStateException("duplicate start block");
        madeBlocks=new HashSet<>();
    }
    /** Actual native 4x4 STARTS order with the already-tested scalar
     * structure factory. The independent spread-mask experiment is
     * not enabled by this functional scheduler port. */
    void advanceScheduledBlock(ChunkPos block){
        if(scheduledBlocks==null||!scheduledBlocks.contains(block)||madeBlocks.contains(block)||buildingBlock!=null)
            throw new IllegalStateException("outside pending scheduled starts");
        int x0=Math.multiplyExact(block.x(),4),z0=Math.multiplyExact(block.z(),4);
        int limit=30_000_000>>4;
        if(x0<-limit||z0<-limit||x0>limit-4||z0>limit-4)
            throw new IllegalStateException("scheduled starts outside world");
        if(scheduledRings!=null)scheduledRings.enterBlock(block);
        buildingBlock=block;
        try{
            for(int z=z0;z<z0+4;z++)for(int x=x0;x<x0+4;x++)startsAt(x,z);
            madeBlocks.add(block);
        }finally{
            buildingBlock=null;
            if(scheduledRings!=null)scheduledRings.leaveBlock();
        }
    }
    /** Immutable existing receipt; does not trigger another factory or
     * grant a terrain body. Read only after the whole block succeeds. */
    List<List<Start>> scheduledBlockRows(ChunkPos block){
        if(madeBlocks==null||!madeBlocks.contains(block))throw new IllegalStateException("start block not made");
        var rows=new ArrayList<List<Start>>(16);
        int x0=block.x()<<2,z0=block.z()<<2;
        for(int z=z0;z<z0+4;z++)for(int x=x0;x<x0+4;x++){
            var at=new ChunkPos(x,z);
            var row=starts.get(at);
            if(row==null&&!emptyStarts.contains(x,z))throw new IllegalStateException("missing scheduled start row");
            rows.add(row==null?List.of():row);
        }
        return List.copyOf(rows);
    }

    /** Explicit native 4x4 source comparison owner. Retained views keep
     * their physical start authority and ordinary scalar defaults. */
    StructureStarts withNativeBlockSpreads(){
        if(pristine!=null||!starts.isEmpty()||emptyStarts.regionCount()!=0||index!=null)
            throw new IllegalStateException("block spread comparison requires a fresh starts owner");
        nativeBlockSpreads=true;return this;
    }
    /** Original native job visits its block in z-major/x-minor order. */
    List<List<Start>> startsBlock(int bx,int bz){
        if(!nativeBlockSpreads)throw new IllegalStateException("block spread source comparison not selected");
        int x0=Math.multiplyExact(bx,4),z0=Math.multiplyExact(bz,4);
        var spread=placement.prepareBlockSpread(x0,z0);
        var rows=new ArrayList<List<Start>>(16);
        for(int z=z0;z<z0+4;z++)for(int x=x0;x<x0+4;x++)rows.add(startsAt(x,z,spread,null));
        return List.copyOf(rows);
    }
    List<Start> startsAt(int cx,int cz) {return startsAt(cx,cz,null,null);}
    private List<Start> startsAt(int cx,int cz,StructurePlacements.BlockSpread spread,
                                 Map<ChunkPos,StructurePlacements.BlockSpread> window){
        if(emptyStarts.contains(cx,cz))return List.of();
        var p=new ChunkPos(cx,cz);
        var found=starts.get(p);
        if(found!=null)return found;
        if(scheduledBlocks!=null&&!new ChunkPos(cx>>2,cz>>2).equals(buildingBlock))
            throw new IllegalStateException("start read before its admitted block: "+p);
        if(pristine==null&&spread==null&&window!=null){
            final int limit=30_000_000>>4;
            int x0=cx&~3,z0=cz&~3;
            if(x0>=-limit&&x0<=limit-4&&z0>=-limit&&z0<=limit-4)
                spread=window.computeIfAbsent(new ChunkPos(x0,z0),at->placement.prepareBlockSpread(at.x(),at.z()));
        }
        var built=pristine==null?build(cx,cz,spread):pristine.startsAt(cx,cz);
        putStarts(p,built);
        return built;
    }

    /** Each bit is an exact successful empty computation or an explicit
     * retained empty start map in this same view. It does not make an
     * uncomputed start empty or transfer another view's authority. */
    private void putStarts(ChunkPos pos,List<Start> rows){
        if(rows.isEmpty()){
            boolean wasPositive=starts.remove(pos)!=null;
            emptyStarts.insert(pos.x(),pos.z());
            if(wasPositive&&index!=null)index.put(pos,rows);
        }else{
            emptyStarts.remove(pos.x(),pos.z());
            starts.put(pos,rows);
            if(index!=null)index.put(pos,rows);
        }
    }

    List<StructureStartIndex.Hit> referenceCandidates(int cx,int cz) {
        if(index==null) {
            index=new StructureStartIndex(name->switch(String.valueOf(assets.definition(name).get("terrain_adaptation"))) {
                case "bury" -> StructureBeardifier.BURY;
                case "beard_thin" -> StructureBeardifier.THIN;
                case "beard_box" -> StructureBeardifier.BEARD_BOX;
                case "encapsulate" -> StructureBeardifier.ENCAPSULATE;
                default -> 0;
            });
            starts.forEach((k,v)->{if(!v.isEmpty())index.put(k,v);});
        }
        if(!referenceWindows.contains(cx,cz)) {
            // A 17x17 reference scan uses at most 25 native block masks;
            // release them at the call boundary, preserve original scan order.
            Map<ChunkPos,StructurePlacements.BlockSpread> spreads=nativeBlockSpreads?new HashMap<>():null;
            // A completed adjacent reference window has already prepared
            // every start in the overlap. As in StartsCame's native bit
            // coverage, never infer completion from a missing start.
            // Only the uncovered strip needs the original x-then-z scan.
            if(referenceWindows.contains(cx-1,cz)){
                for(int z=cz-8;z<=cz+8;z++)startsAt(cx+8,z,null,spreads);
            }else if(referenceWindows.contains(cx+1,cz)){
                for(int z=cz-8;z<=cz+8;z++)startsAt(cx-8,z,null,spreads);
            }else if(referenceWindows.contains(cx,cz-1)){
                for(int x=cx-8;x<=cx+8;x++)startsAt(x,cz+8,null,spreads);
            }else if(referenceWindows.contains(cx,cz+1)){
                for(int x=cx-8;x<=cx+8;x++)startsAt(x,cz-8,null,spreads);
            }else{
                for(int x=cx-8;x<=cx+8;x++)for(int z=cz-8;z<=cz+8;z++)startsAt(x,z,null,spreads);
            }
            // A failed build leaves this center incomplete, as before.
            referenceWindows.insert(cx,cz);
        }
        return index.intersecting(cx,cz);
    }

    /** Retain post-processing changes to a piece's saved bounds and flags. */
    void replacePiece(Start start,int index,Piece replacement) {
        var pos=new ChunkPos(start.cx(),start.cz());
        var current=new ArrayList<>(startsAt(start.cx(),start.cz()));
        for(int i=0;i<current.size();i++) if(current.get(i).id().equals(start.id())) {
            var active=current.get(i);
            var pieces=new ArrayList<>(active.pieces());
            pieces.set(index,replacement);
            current.set(i,new Start(active.id(),active.cx(),active.cz(),active.references(),List.copyOf(pieces)));
            var updated=List.copyOf(current);
            putStarts(pos,updated);
            return;
        }
        throw new IllegalStateException("missing structure start");
    }

    private List<Start> build(int cx,int cz,StructurePlacements.BlockSpread spread) {
        var result=new ArrayList<Start>();
        var seen=new HashSet<String>();
        var eligible=placement.eligible();
        for(int i=0;i<eligible.size();i++) {
            var entry=eligible.get(i);
            if(entry.members().stream().anyMatch(m->seen.contains(m.name()))) continue;
            if(!(spread==null?placement.canStart(entry,cx,cz):spread.permits(i,cx,cz))) continue;
            var next=weighted(entry.members(),cx,cz);
            if(next!=null) { result.add(next); seen.add(next.id); }
        }
        return List.copyOf(result);
    }

    /** One set's native starts_at probe, never installed in the real starts cache. */
    java.util.Optional<String> probeSet(String name,int cx,int cz){
        var entry=placement.eligible().stream().filter(e->e.name().equals(name)).findFirst();
        if(entry.isEmpty()||!placement.canStart(entry.orElseThrow(),cx,cz))return java.util.Optional.empty();
        var found=weighted(entry.orElseThrow().members(),cx,cz,true);
        return found==null?java.util.Optional.empty():java.util.Optional.of(found.id());
    }
    private Start weighted(List<StructurePlacements.Member> options,int cx,int cz){
        return weighted(options,cx,cz,false);
    }
    private Start weighted(List<StructurePlacements.Member> options,int cx,int cz,boolean probe) {
        if(options.size()==1) return generate(options.getFirst(),cx,cz,probe);
        var candidates=new ArrayList<>(options);
        int total=candidates.stream().mapToInt(StructurePlacements.Member::weight).sum();
        var rng=WorldgenRandom.legacy(0);
        rng.setLargeFeatureSeed(seed,cx,cz);
        while(!candidates.isEmpty()) {
            int pick=rng.nextInt(total);
            int index=0;
            while((pick-=candidates.get(index).weight())>=0) index++;
            var candidate=candidates.remove(index);
            var result=generate(candidate,cx,cz,probe);
            if(result!=null) return result;
            total-=candidate.weight();
        }
        return null;
    }

    private Start generate(StructurePlacements.Member choice,int cx,int cz,boolean probe) {
        if(choice.biomes().stream().noneMatch(possibleBiomes::contains)) return null;
        var definition=assets.definition(choice.name());
        String type=SurfaceAssets.text(definition.get("type"));
        int x=cx<<4,z=cz<<4;
        var rng=WorldgenRandom.legacy(0);
        rng.setLargeFeatureSeed(seed,cx,cz);
        var allowed=choice.biomes();
        List<Piece> templates=switch(type) {
            case "minecraft:igloo" -> igloo(x,z,allowed,rng);
            case "minecraft:shipwreck" -> shipwreck(x,z,allowed,rng,SurfaceAssets.bool(definition.get("is_beached")));
            case "minecraft:ocean_ruin" -> oceanRuin(x,z,allowed,rng,"cold".equals(definition.get("biome_temp")),
                    (float)SurfaceAssets.number(definition.get("large_probability")),(float)SurfaceAssets.number(definition.get("cluster_probability")));
            case "minecraft:nether_fossil" -> fossil(x,z,allowed,rng,CarverProviders.height(definition.get("height")));
            case "minecraft:ruined_portal" -> portal(x,z,allowed,rng,ClimateRouter.list(definition.get("setups")));
            case "minecraft:mineshaft" -> MineshaftStarts.generate(x,z,"mesa".equals(definition.get("mineshaft_type")),rng,this,allowed);
            case "minecraft:fortress" -> FortressStarts.generate(x,z,rng,this,allowed);
            case "minecraft:stronghold" -> StrongholdStarts.generate(cx,cz,seed,rng,this,allowed);
            case "minecraft:end_city" -> EndCityStarts.generate(x,z,rng,this,allowed);
            case "minecraft:woodland_mansion" -> MansionStarts.generate(x,z,rng,this,allowed);
            case "minecraft:jigsaw" -> jigsawPools!=null && definition.get("start_pool") instanceof String root
                    && jigsawPools.has(ClimateRouter.qualified(root))
                    ? jigsawStart(definition,allowed,x,z,rng,probe) : null;
            default -> null;
        };
        if(templates!=null) return templates.isEmpty()?null:new Start(choice.name(),cx,cz,templates);
        Piece result=switch(type) {
            case "minecraft:buried_treasure" -> center(x,z,allowed,true)
                    ?new Piece("minecraft:btp",new Box(x+9,90,z+9,x+9,90,z+9),-1,0,Map.of()):null;
            case "minecraft:desert_pyramid" -> scattered(x,z,21,15,21,allowed,rng,"minecraft:tedp",true,
                    "hasPlacedChest0","hasPlacedChest1","hasPlacedChest2","hasPlacedChest3");
            case "minecraft:jungle_temple" -> scattered(x,z,12,10,15,allowed,rng,"minecraft:tejp",true,
                    "placedMainChest","placedHiddenChest","placedTrap1","placedTrap2");
            case "minecraft:swamp_hut" -> scattered(x,z,7,7,9,allowed,rng,"minecraft:tesh",false,"Witch","Cat");
            case "minecraft:ocean_monument" -> monument(x,z,allowed,rng);
            default -> throw new UnsupportedOperationException("structure start not yet ported: "+type);
        };
        return result==null?null:new Start(choice.name(),cx,cz,List.of(result));
    }

    private static final String[] ROTATION={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final String[] BEACHED={"with_mast","sideways_full","sideways_fronthalf","sideways_backhalf",
            "rightsideup_full","rightsideup_fronthalf","rightsideup_backhalf","with_mast_degraded",
            "rightsideup_full_degraded","rightsideup_fronthalf_degraded","rightsideup_backhalf_degraded"};
    private static final String[] WRECKS={"with_mast","upsidedown_full","upsidedown_fronthalf","upsidedown_backhalf","sideways_full",
            "sideways_fronthalf","sideways_backhalf","rightsideup_full","rightsideup_fronthalf","rightsideup_backhalf",
            "with_mast_degraded","upsidedown_full_degraded","upsidedown_fronthalf_degraded","upsidedown_backhalf_degraded",
            "sideways_full_degraded","sideways_fronthalf_degraded","sideways_backhalf_degraded","rightsideup_full_degraded",
            "rightsideup_fronthalf_degraded","rightsideup_backhalf_degraded"};
    private static final int[] WARM={1,2,3,4,5,6,7,8}, LARGE_WARM={4,5,6,7}, LARGE_COLD={1,2,3,8};
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int AIR=SurfaceAssets.state("minecraft:air");

    private List<Piece> jigsawStart(Map<?,?> definition,Set<String> allowed,int x,int z,
                                    WorldgenRandom rng,boolean probe){
        var context=new JigsawPlacement.Context(){
            public int bottom(){return level.minY();}
            public int top(){return level.topExclusive()-1;}
            public int surfaceHeight(int a,int b){return first(a,b,false)+1;}
            public boolean validBiome(int a,int y,int b){return valid(a,y,b,allowed);}
        };
        var config=JigsawPlacement.Config.read(definition);
        return probe?JigsawPlacement.probe(jigsawPools,context,config,x,z,seed,gen,rng)
                :JigsawPlacement.generate(jigsawPools,context,config,x,z,seed,gen,rng);
    }

    private List<Piece> igloo(int x,int z,Set<String> allowed,WorldgenRandom rng) {
        if(!center(x,z,allowed,false)) return List.of();
        var pieces=new ArrayList<Piece>(); int rotation=rng.nextInt(4);
        if(rng.nextDouble()<.5) {
            int depth=rng.nextInt(8)+4;
            pieces.add(template("minecraft:iglu","minecraft:igloo/bottom",x,87-depth*3,z-2,rotation,3,7,rot(rotation)));
            for(int i=0;i<depth-1;i++)
                pieces.add(template("minecraft:iglu","minecraft:igloo/middle",x+2,87-i*3,z+4,rotation,1,1,rot(rotation)));
        }
        pieces.add(template("minecraft:iglu","minecraft:igloo/top",x,90,z,rotation,3,5,rot(rotation)));
        return List.copyOf(pieces);
    }

    private List<Piece> shipwreck(int x,int z,Set<String> allowed,WorldgenRandom rng,boolean beached) {
        if(!center(x,z,allowed,!beached)) return List.of();
        int rotation=rng.nextInt(4); String[] names=beached?BEACHED:WRECKS;
        String name="minecraft:shipwreck/"+names[rng.nextInt(names.length)];
        var size=assets.size(name);
        boolean moved=size.x()>32||size.y()>32;
        var flags=new java.util.LinkedHashMap<String,Tag>();
        flags.put("isBeached",flag(beached)); flags.put("Rot",new StringTag(ROTATION[rotation]));
        flags.put("height_adjusted",flag(moved));
        var piece=template("minecraft:shipwreck",name,x,90,z,rotation,4,15,flags);
        if(!moved) return List.of(piece);
        var b=piece.box;
        int sx=b.maxX-b.minX+1,sz=b.maxZ-b.minZ+1;
        int y;
        if(beached) y=lowest(b.minX,sx,b.minZ,sz)-size.y()/2-rng.nextInt(3);
        else y=(first(b.minX,b.minZ,false)+first(b.minX,b.minZ+sz,false)
                +first(b.minX+sx,b.minZ,false)+first(b.minX+sx,b.minZ+sz,false))/4;
        var data=new java.util.LinkedHashMap<>(piece.extra);
        data.put("TPY",new IntTag(y));
        return List.of(new Piece(piece.id,piece.box,piece.direction,piece.depth,data));
    }

    private List<Piece> oceanRuin(int x,int z,Set<String> allowed,WorldgenRandom rng,boolean cold,float largeChance,float clusterChance) {
        if(!center(x,z,allowed,true)) return List.of();
        int rotation=rng.nextInt(4);
        boolean large=rng.nextFloat()<=largeChance;
        var pieces=new ArrayList<Piece>();
        ruin(pieces,rng,x,z,rotation,cold,large,large?.9f:.8f);
        if(large&&rng.nextFloat()<=clusterChance) {
            int[] endpoint=transform(15,15,rotation,0,0);
            int ox=Math.min(x,x+endpoint[0]),oz=Math.min(z,z+endpoint[1]);
            var parent=new Box(ox,90,oz,Math.max(x,x+endpoint[0]),90,Math.max(z,z+endpoint[1]));
            var positions=new ArrayList<ChunkPos>();
            positions.add(offset(rng,ox-16,1,8,oz+16,1,7));
            positions.add(offset(rng,ox-16,1,8,oz,1,7));
            positions.add(offset(rng,ox-16,1,8,oz-16,4,8));
            positions.add(offset(rng,ox,1,7,oz+16,1,7));
            positions.add(offset(rng,ox,1,7,oz-16,4,6));
            positions.add(offset(rng,ox+16,1,7,oz+16,3,8));
            positions.add(offset(rng,ox+16,1,7,oz,1,7));
            positions.add(offset(rng,ox+16,1,7,oz-16,4,8));
            for(int i=0,count=rng.nextIntBetween(4,8);i<count&&!positions.isEmpty();i++) {
                var pos=positions.remove(rng.nextInt(positions.size()));
                int r=rng.nextInt(4), px=pos.x(),pz=pos.z();
                int[] block=transform(5,6,r,0,0);
                int minX=Math.min(px,px+block[0]),maxX=Math.max(px,px+block[0]);
                int minZ=Math.min(pz,pz+block[1]),maxZ=Math.max(pz,pz+block[1]);
                if(minX>parent.maxX||maxX<parent.minX||minZ>parent.maxZ||maxZ<parent.minZ)
                    ruin(pieces,rng,px,pz,r,cold,false,.8f);
            }
        }
        return List.copyOf(pieces);
    }

    private void ruin(List<Piece> pieces,WorldgenRandom rng,int x,int z,int r,boolean cold,boolean large,float integrity) {
        int[] options=large?(cold?LARGE_COLD:LARGE_WARM):WARM;
        int n=options[rng.nextInt(options.length)];
        String prefix="minecraft:underwater_ruin/"+(large?"big_":"");
        if(!cold) pieces.add(ruinPiece(prefix+"warm_"+n,x,z,r,integrity,false,large));
        else {
            pieces.add(ruinPiece(prefix+"brick_"+n,x,z,r,integrity,true,large));
            pieces.add(ruinPiece(prefix+"cracked_"+n,x,z,r,.7f,true,large));
            pieces.add(ruinPiece(prefix+"mossy_"+n,x,z,r,.5f,true,large));
        }
    }

    private Piece ruinPiece(String name,int x,int z,int r,float integrity,boolean cold,boolean large) {
        var fields=new java.util.LinkedHashMap<String,Tag>();
        fields.put("Rot",new StringTag(ROTATION[r])); fields.put("Integrity",new FloatTag(integrity));
        fields.put("BiomeType",new StringTag(cold?"COLD":"WARM")); fields.put("IsLarge",flag(large));
        return template("minecraft:orp",name,x,90,z,r,0,0,fields);
    }

    private List<Piece> portal(int x,int z,Set<String> allowed,WorldgenRandom rng,List<?> setups) {
        var setup=SurfaceAssets.map(setups.getFirst());
        if(setups.size()>1) {
            float weight=0f;
            for(var each:setups) weight+=scalar(SurfaceAssets.map(each),"weight");
            float choice=rng.nextFloat();
            setup=null;
            for(var each:setups) {
                var candidate=SurfaceAssets.map(each);
                choice-=scalar(candidate,"weight")/weight;
                if(choice<0f) { setup=candidate; break; }
            }
            if(setup==null) throw new IllegalStateException();
        }
        float chance=scalar(setup,"air_pocket_probability");
        boolean pocket=chance==1f||(chance!=0f&&rng.nextFloat()<chance);
        String name="minecraft:ruined_portal/"+(rng.nextFloat()<.05f?"giant_portal_"+(1+rng.nextInt(3)):"portal_"+(1+rng.nextInt(10)));
        var size=assets.size(name);
        int rotation=rng.nextInt(4);
        boolean mirror=rng.nextFloat()>=.5f;
        int px=size.x()/2,pz=size.z()/2;
        var box=templateBox(size,x,0,z,rotation,mirror?2:0,px,pz);
        String placement=SurfaceAssets.text(setup.get("placement"));
        boolean oceanFloor=placement.equals("on_ocean_floor");
        int centerX=box.minX+(box.maxX-box.minX+1)/2,centerZ=box.minZ+(box.maxZ-box.minZ+1)/2;
        int height=first(centerX,centerZ,oceanFloor),min=level.minY()+15,span=size.y();
        int y=switch(placement) {
            case "in_nether" -> pocket?rng.nextIntBetween(32,100):rng.nextFloat()<.5f?rng.nextIntBetween(27,29):rng.nextIntBetween(29,100);
            case "in_mountain" -> within(rng,70,height-span);
            case "underground" -> within(rng,min,height-span);
            case "partly_buried" -> height-span+rng.nextIntBetween(2,8);
            default -> height;
        };
        var surrounding=new NoiseTerrain.Column[] {column(box.minX,box.minZ),column(box.maxX,box.minZ),
                column(box.minX,box.maxZ),column(box.maxX,box.maxZ)};
        int kind=oceanFloor?WorldChunk.Heightmap.OCEAN_FLOOR.mask():WorldChunk.Heightmap.WORLD_SURFACE.mask();
        while(y>min) {
            int count=0;
            for(var column:surrounding) if(PROPERTIES.height(state(column,y),kind)&&++count==3) break;
            if(count==3) break;
            y--;
        }
        if(!valid(x,y,z,allowed)) return List.of();
        boolean cold=SurfaceAssets.bool(setup.get("can_be_cold"))
                &&SurfaceTemperatures.cold(surfaces,biomes.biomeAtQuart(x>>2,y>>2,z>>2),x,y,z,sea);
        var props=new HashMap<String,Tag>();
        props.put("cold",flag(cold)); props.put("mossiness",new FloatTag(scalar(setup,"mossiness")));
        props.put("air_pocket",flag(pocket)); props.put("overgrown",flag(SurfaceAssets.bool(setup.get("overgrown"))));
        props.put("vines",flag(SurfaceAssets.bool(setup.get("vines"))));
        props.put("replace_with_blackstone",flag(SurfaceAssets.bool(setup.get("replace_with_blackstone"))));
        var fields=new java.util.LinkedHashMap<String,Tag>();
        fields.put("Rotation",new StringTag(ROTATION[rotation])); fields.put("Mirror",new StringTag(mirror?"FRONT_BACK":"NONE"));
        fields.put("VerticalPlacement",new StringTag(placement)); fields.put("Properties",new CompoundTag(props));
        return List.of(template("minecraft:rupo",name,x,y,z,rotation,mirror,px,pz,fields));
    }

    private static float scalar(Map<?,?> input,String name) { return (float)SurfaceAssets.number(input.get(name)); }
    private static int within(WorldgenRandom rng,int low,int high) { return low<high?rng.nextIntBetween(low,high):high; }

    private List<Piece> fossil(int x,int z,Set<String> allowed,WorldgenRandom random,CarverProviders.Height height) {
        x+=random.nextInt(16); z+=random.nextInt(16);
        int y=height.draw(random,gen);
        var column=column(x,z);
        while(y>sea) {
            int current=state(column,y--), below=state(column,y);
            // The base-noise column here has only solid initial terrain, air, and preset/aquifer fluids.
            if(PROPERTIES.air(current)&&!PROPERTIES.air(below)&&!PROPERTIES.fluid(below)) break;
        }
        if(y<=sea||!valid(x,y,z,allowed)) return List.of();
        int rotation=random.nextInt(4),n=1+random.nextInt(14);
        return List.of(template("minecraft:nefos","minecraft:nether_fossils/fossil_"+n,x,y,z,rotation,0,0,rot(rotation)));
    }

    private static ChunkPos offset(WorldgenRandom rng,int x,int loX,int hiX,int z,int loZ,int hiZ) {
        return new ChunkPos(x+rng.nextIntBetween(loX,hiX),z+rng.nextIntBetween(loZ,hiZ));
    }

    int lowest(int x,int z,int width,int depth) {
        return Math.min(Math.min(first(x,z,false),first(x,z+depth,false)),
                Math.min(first(x+width,z,false),first(x+width,z+depth,false)));
    }

    private static int state(NoiseTerrain.Column column,int y) {
        return y>=column.minY()&&y<column.minY()+column.height()?column.state(y):AIR;
    }

    private static Map<String,Tag> rot(int rotation) { return Map.of("Rot",new StringTag(ROTATION[rotation])); }
    private static ByteTag flag(boolean value) { return new ByteTag((byte)(value?1:0)); }

    Piece template(String id,String name,int x,int y,int z,int r,int pivotX,int pivotZ,Map<String,Tag> extras) {
        return template(id,name,x,y,z,r,false,pivotX,pivotZ,extras);
    }

    private Piece template(String id,String name,int x,int y,int z,int r,boolean mirror,int px,int pz,Map<String,Tag> extras) {
        return template(id,name,x,y,z,r,mirror?2:0,px,pz,extras);
    }

    Piece template(String id,String name,int x,int y,int z,int r,int mirror,int px,int pz,Map<String,Tag> extras) {
        var bounds=templateBox(assets.size(name),x,y,z,r,mirror,px,pz);
        var data=new java.util.LinkedHashMap<String,Tag>();
        data.put("TPX",new IntTag(x)); data.put("TPY",new IntTag(y)); data.put("TPZ",new IntTag(z));
        data.put("Template",new StringTag(name));
        data.putAll(extras);
        return new Piece(id,bounds,2,0,data);
    }

    private static Box templateBox(StructureAssets.TemplateSize size,int x,int y,int z,int rotation,int mirror,int px,int pz) {
        int[] a=transform(0,0,rotation,px,pz),b=transform((mirror==2?-1:1)*(size.x()-1),(mirror==1?-1:1)*(size.z()-1),rotation,px,pz);
        return new Box(x+Math.min(a[0],b[0]),y,z+Math.min(a[1],b[1]),x+Math.max(a[0],b[0]),y+size.y()-1,z+Math.max(a[1],b[1]));
    }

    static int[] transform(int x,int z,int rotation,int px,int pz) {
        return switch(rotation) {
            case 1 -> new int[]{px+pz-z,pz-px+x};
            case 2 -> new int[]{2*px-x,2*pz-z};
            case 3 -> new int[]{px-pz+z,px+pz-x};
            default -> new int[]{x,z};
        };
    }

    private Piece monument(int x,int z,Set<String> allowed,WorldgenRandom random) {
        Set<String> surrounding=assets.biomes("#minecraft:required_ocean_monument_surrounding");
        for(int qz=(z+9-29)>>2;qz<=((z+9+29)>>2);qz++)
            for(int qx=(x+9-29)>>2;qx<=((x+9+29)>>2);qx++)
                if(!biomes.allInColumn(qx,(sea-29)>>2,(sea+29)>>2,qz,surrounding)) return null;
        if(!center(x,z,allowed,true)) return null;
        return new Piece("minecraft:omb",box(x-29,39,z-29,58,23,58,false),face(random),0,Map.of());
    }

    private Piece scattered(int x,int z,int width,int height,int depth,Set<String> allowed,WorldgenRandom random,String id,
                            boolean corners,String... flags) {
        if(!potential(x+8,z+8,allowed)) return null;
        if(corners) {
            int a=first(x,z,false),b=first(x,z+depth,false);
            int c=first(x+width,z,false),d=first(x+width,z+depth,false);
            if(Math.min(Math.min(a,b),Math.min(c,d))<sea) return null;
        }
        if(!valid(x+8,first(x+8,z+8,false),z+8,allowed)) return null;
        int facing=face(random);
        var fields=new java.util.LinkedHashMap<String,Tag>();
        fields.put("Width",new IntTag(width)); fields.put("Height",new IntTag(height)); fields.put("Depth",new IntTag(depth));
        fields.put("HPos",new IntTag(-1));
        for(String flag:flags) fields.put(flag,new ByteTag((byte)0));
        return new Piece(id,box(x,64,z,width,height,depth,(facing&1)==1),facing,0,fields);
    }

    private boolean center(int x,int z,Set<String> allowed,boolean oceanFloor) {
        return potential(x+8,z+8,allowed)&&valid(x+8,first(x+8,z+8,oceanFloor),z+8,allowed);
    }

    boolean potential(int x,int z,Set<String> allowed) {
        return biomes.anyInColumn(x>>2,(level.minY()-1)>>2,(level.topExclusive()-1)>>2,z>>2,allowed);
    }

    boolean valid(int x,int y,int z,Set<String> allowed) {
        return allowed.contains(biomes.biomeAtQuart(x>>2,y>>2,z>>2));
    }

    int generatorBottom() { return noiseBottom; }
    int seaLevel() { return sea; }

    int first(int x,int z,boolean oceanFloor) {
        if(flatColumn==null)return terrain.baseHeight(x,z,level,oceanFloor)-1;
        return (flatColumn.height()==0?level.minY():oceanFloor?flatColumn.oceanFloor():flatColumn.worldSurface())-1;
    }

    private static int face(WorldgenRandom random) {
        // Direction.Plane.HORIZONTAL: north, east, south, west; compound tag stores the 2D index.
        return (random.nextInt(4)+2)&3;
    }

    private static Box box(int x,int y,int z,int across,int height,int depth,boolean rotated) {
        return new Box(x,y,z,x+(rotated?depth:across)-1,y+height-1,z+(rotated?across:depth)-1);
    }
}
