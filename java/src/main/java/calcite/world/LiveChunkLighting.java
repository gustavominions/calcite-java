package calcite.world;

import calcite.wire.PlayBlockActionPackets;
import calcite.world.LightSectionTopology.Section;
import calcite.world.SavedChunkFeed.LoadedChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Owner-thread lighting for the actual loaded columns of one dimension. Columns and their
 * source maps remain installed across edits. A caller finishes a step before using packets or
 * persisting its changes, and retains the returned documents until its storage writes succeed.
 */
public final class LiveChunkLighting {
    private static final int COLUMNS_PER_STEP = 64;
    private static final Comparator<ChunkPos> ORDER = Comparator.comparingInt(ChunkPos::x)
            .thenComparingInt(ChunkPos::z);
    private final Thread owner = Thread.currentThread();
    private final SavedChunkFeed.Dimension dimension;
    private final Map<ChunkPos, LoadedChunk> columns = new HashMap<>();
    private final Map<ChunkPos, SkyLightSources> sources = new HashMap<>();
    private final Set<ChunkPos> initialized = new HashSet<>();
    private final Set<ChunkPos> awaitingLight = new java.util.LinkedHashSet<>();
    private final Set<ChunkPos> relit = new HashSet<>();
    private WorldLighting lighting;
    private long localOwnerHandoffs;
    private java.util.function.ToLongFunction<ChunkPos> sourceOwners;
    private java.util.concurrent.Executor sourceWorkers=java.util.concurrent.ForkJoinPool.commonPool();

    /** Only the owner calls the published layout classifier; workers see private palette cuts. */
    public void publishSourceOwners(java.util.function.ToLongFunction<ChunkPos> owners,java.util.concurrent.Executor workers){
        check();sourceOwners=owners;sourceWorkers=Objects.requireNonNull(workers);
    }
    private LightUpdateBatch batch;
    private java.util.function.Supplier<WorldLighting.HorizontalRows> flatRowsSource;
    private WorldLighting.HorizontalRows flatRows;
    private final Map<ChunkPos,Boolean> flatRowsMatch=new HashMap<>();
    private long flatRowsProofs;
    /** Bound only by the actual stock uniform generator, before any admission. */
    public void bindUniformFlatRows(java.util.function.Supplier<WorldLighting.HorizontalRows> source){
        check();
        if(flatRowsSource!=null||flatRows!=null||!columns.isEmpty()||!dimension.hasSky())
            throw new IllegalStateException("uniform flat light binding after admission or wrong dimension");
        flatRowsSource=Objects.requireNonNull(source);
    }
    public boolean uniformFlatRowsCached(ChunkPos at){check();return Boolean.TRUE.equals(flatRowsMatch.get(at));}
    public long uniformFlatRowsProofs(){check();return flatRowsProofs;}
    private final Map<ChunkPos, Set<Integer>> lightSections = new HashMap<>();
    private final Map<ChunkPos, Set<Integer>> blockSections = new HashMap<>();
    private final Map<ChunkPos, Marks> notifications = new TreeMap<>(ORDER);

    private record Marks(Set<Integer> sky, Set<Integer> block) {
        Marks() { this(new TreeSet<>(), new TreeSet<>()); }
    }
    public record Step(List<LiveChunkEditor.Change> changes, List<LiveChunkEditor.LightChange> lights) {
        public Step { changes = List.copyOf(changes); lights = List.copyOf(lights); }
    }

    public LiveChunkLighting(SavedChunkFeed.Dimension dimension) {
        this.dimension = Objects.requireNonNull(dimension);
        lighting = newEngine();
        batch = new LightUpdateBatch(lighting, this::published);
    }
    private WorldLighting newEngine(){
        var states=LightStates.vanilla26_4_1();
        return new WorldLighting(dimension.minY(),dimension.sections(),dimension.hasSky(),states,
                at->{var c=columns.get(at);return c==null?null:c.world();},sources::get,true);
    }

    /** Only the ticketed server owner determines quiet bulk eligibility. */
    public void quietPregen(boolean enabled){check();lighting.setGoesOn(enabled);}

    /** Bounded local engine cut, considered only on an actual mode edge by
     * TicketedStockChunks. The facade, body references, source maps and
     * admission sets are not replaced. Pending ready/propagating work
     * stays on its original engine. Unlit halo bodies remain unlit. */
    public List<ChunkPos> ownerHandoffPositions(){
        check();return columns.keySet().stream().sorted(ORDER).toList();
    }
    public boolean boundedOwnerHandoff(){check();return columns.size()<=COLUMNS_PER_STEP;}
    public boolean settledOwnerHandoff(){
        check();
        return boundedOwnerHandoff()&&initialized.size()==columns.size()&&!hasReadyLight()
                &&!lighting.hasLightWork()&&lightSections.isEmpty()&&blockSections.isEmpty()
                &&notifications.isEmpty()&&relit.isEmpty();
    }
    public long localOwnerHandoffs(){check();return localOwnerHandoffs;}

    /** Native Export -> fresh local engine -> Came, for an already-owned
     * stock cut. No router, workers, storage or ticket authority here.
     * Keep the old engine if even one exported saved layer differs after
     * initializing the successor. This is a real engine replacement,
     * never a publication from a partially initialized candidate. */
    public Optional<Map<ChunkPos,ChunkPacket>> replaceSettledOwner(boolean quiet){
        check();
        if(columns.isEmpty()||!settledOwnerHandoff())return Optional.empty();
        var order=ownerHandoffPositions();
        var exports=order.stream().map(lighting::exportOwnerColumn).toList();
        var next=newEngine();
        next.initializeArrivals(exports,order);
        if(next.hasLightWork())next.runLightUpdates();
        if(next.hasLightWork()||exports.stream().anyMatch(old->!next.matchesOwnerExport(old)))return Optional.empty();
        next.setGoesOn(quiet);
        // Prepare all already-visible packet images before publishing the
        // new engine. The caller won't discover a failed projection after
        // replacing only part of its cached FULL rows.
        var packets=new java.util.LinkedHashMap<ChunkPos,ChunkPacket>();
        for(var at:order)if(!awaitingLight.contains(at)){
            var column=columns.get(at);
            packets.put(at,ChunkPacket.fromWorld(at,column.world(),next.lightData(at),column.projected()));
        }
        var ready=Map.copyOf(packets);
        lighting=next;batch=new LightUpdateBatch(next,this::published);
        flatRowsMatch.clear();localOwnerHandoffs++;
        return Optional.of(ready);
    }

    /** Admit a full, saved-lit column. The caller transfers ownership of its mutable body. */
    public void arrive(LoadedChunk column) {
        arriveAll(List.of(column));
    }

    /** Admit one group of columns in a single light initialization phase. */
    public void arriveAll(List<LoadedChunk> incoming) {
        arriveMixed(incoming.stream().map(c -> new Admission(c, true)).toList());
    }

    /**
     * Admit FULL bodies whose light is not yet correct. Their saved layers are installed
     * during initialization, and their sources are propagated once the surrounding 3x3
     * is initialized. Call finishStep to advance ready columns.
     */
    public void arriveUnlit(List<LoadedChunk> incoming) {
        arriveMixed(incoming.stream().map(c -> new Admission(c, false)).toList());
    }

    /** A column and its saved light validity, for a single initialization phase. */
    public record Admission(LoadedChunk column, boolean savedLit) {
        public Admission { Objects.requireNonNull(column); }
    }

    public void arriveMixed(List<Admission> incoming) {
        check();
        var group = List.copyOf(incoming);
        if (group.isEmpty()) return;
        var positions = new java.util.LinkedHashSet<ChunkPos>();
        var preparedSources = new HashMap<ChunkPos, SkyLightSources>();
        var arrivals = new ArrayList<WorldLighting.Arrival>();
        for (var admission : group) {
            var column = admission.column();
            var at = column.position();
            if (!positions.add(at) || columns.containsKey(at) || column.world().minY() != dimension.minY()
                    || column.world().sectionCount() != dimension.sections()
                    || column.world().blockRegistrySize() != LightStates.vanilla26_4_1().stateCount()
                    || column.block().size() != dimension.sections() + 2
                    || dimension.hasSky() && column.sky().size() != dimension.sections() + 2)
                throw new IllegalArgumentException("duplicate or incompatible light column");
            arrivals.add(new WorldLighting.Arrival(at, admission.savedLit(), column.block(),
                    dimension.hasSky() ? column.sky() : List.of()));
        }
        if(dimension.hasSky()){
            var proposed=prepareSkySources(group);
            for(var admission:group){
                var column=admission.column();var ready=proposed.get(column.position());
                var source=new SkyLightSources(column.world(),LightStates.vanilla26_4_1());
                if(ready==null||!source.install(ready))source.fillFrom();
                preparedSources.put(column.position(),source);
            }
        }
        for (var admission : group) {
            var column = admission.column();
            columns.put(column.position(), column);
        }
        sources.putAll(preparedSources);
        batch.addTask(() -> published(lighting.initializeArrivals(arrivals, List.copyOf(positions))));
        initialized.addAll(positions);
        for (var admission : group)
            if (!admission.savedLit()) awaitingLight.add(admission.column().position());
    }

    private record SourceJob(ChunkPos column,WorldChunk.SkySourceCut cut){}
    private Map<ChunkPos,SkyLightSources.Prepared> prepareSkySources(List<Admission> group){
        if(sourceOwners==null||Runtime.getRuntime().availableProcessors()<2||group.size()<4||group.size()>64)return Map.of();
        var byOwner=new TreeMap<Long,List<Admission>>();
        for(var arrival:group)byOwner.computeIfAbsent(sourceOwners.applyAsLong(arrival.column.position()),k->new ArrayList<>()).add(arrival);
        int count=Math.min(group.size(),Math.min(8,Runtime.getRuntime().availableProcessors()));
        var lanes=new ArrayList<ArrayList<SourceJob>>(count);
        for(int i=0;i<count;i++)lanes.add(new ArrayList<>());
        int n=0;
        // Even one region's independent arrival palettes have no cross-column
        // dependency; only the subsequent propagation may change neighboring light.
        for(var owned:byOwner.values())for(var arrival:owned){
            var column=arrival.column;
            lanes.get(n++%count).add(new SourceJob(column.position(),column.world().skySourceCut()));
        }
        var states=LightStates.vanilla26_4_1();
        var jobs=new ArrayList<java.util.concurrent.CompletableFuture<Map<ChunkPos,SkyLightSources.Prepared>>>(count);
        for(var lane:lanes){
            var cut=List.copyOf(lane);
            jobs.add(java.util.concurrent.CompletableFuture.supplyAsync(()->{
                var result=new HashMap<ChunkPos,SkyLightSources.Prepared>();
                for(var job:cut)result.put(job.column,SkyLightSources.prepare(job.cut,states));
                return result;
            },sourceWorkers));
        }
        java.util.concurrent.CompletableFuture.allOf(jobs.toArray(java.util.concurrent.CompletableFuture[]::new)).join();
        var result=new HashMap<ChunkPos,SkyLightSources.Prepared>();
        for(var job:jobs)job.join().forEach((at,source)->{
            if(result.putIfAbsent(at,source)!=null)throw new IllegalStateException("duplicate light-source receipt");
        });
        return result;
    }

    /** Whether this admitted column still needs its source propagation step. */
    public boolean isAwaitingLight(ChunkPos at) {
        check();
        return awaitingLight.contains(at);
    }

    /** No pending light edit will produce a document older than the
     * handed periodic terrain snapshot. Does not advance the light owner. */
    public boolean settledForPeriodicSave(){
        check();return !hasReadyLight()&&!lighting.hasLightWork()&&lightSections.isEmpty()
                &&blockSections.isEmpty()&&notifications.isEmpty()&&relit.isEmpty();
    }

    /** Read-only proof that no admitted light/edit work may still change
     * the requested snapshot. Do not advance the light engine for a resend. */
    public boolean settledForResend(ChunkPos at) {
        check();
        return columns.containsKey(at)&&!awaitingLight.contains(at)&&!hasReadyLight()
                &&!lighting.hasLightWork()&&lightSections.isEmpty()&&blockSections.isEmpty()
                &&notifications.isEmpty()&&relit.isEmpty();
    }

    /** Withdraw only after pending changes for this column have been collected and saved. */
    public void withdraw(ChunkPos at) {
        check();
        if (lightSections.containsKey(at) || blockSections.containsKey(at))
            throw new IllegalStateException("collect pending column changes before withdrawal");
        if (readyLightDependsOn(at))
            throw new IllegalStateException("finish ready light before withdrawing its initialized halo");
        if (columns.remove(at) == null) return;
        flatRowsMatch.remove(at);
        initialized.remove(at);
        awaitingLight.remove(at);
        sources.remove(at);
        notifications.remove(at);
        batch.addTask(() -> lighting.forgetChunk(at));
    }

    public Optional<LoadedChunk> column(ChunkPos at) {
        check();
        return Optional.ofNullable(columns.get(at));
    }

    public int lightValue(boolean sky, BlockPos pos) {
        check();
        if(sky&&!dimension.hasSky())return 0;
        var at=pos.chunk();
        if(!columns.containsKey(at))return sky?15:0;
        int y=pos.y()-dimension.minY();
        if((flatRowsSource!=null||flatRows!=null)&&y>=0&&y<(dimension.sections()<<4)
                &&pos.x()>=-30_000_000&&pos.x()<30_000_000&&pos.z()>=-30_000_000&&pos.z()<30_000_000){
            var match=flatRowsMatch.get(at);
            if(match==null&&!awaitingLight.contains(at)){
                if(flatRowsSource!=null){
                    try{flatRows=flatRowsSource.get();}
                    catch(IllegalArgumentException|IllegalStateException unsupported){flatRows=null;}
                    finally{flatRowsSource=null;} // also remember an uneven or refused reference
                }
                if(flatRows!=null){
                    match=flatRows.matches(lighting.horizontalRows(at));flatRowsProofs++;
                    flatRowsMatch.put(at,match);
                }
            }
            if(Boolean.TRUE.equals(match))return flatRows.value(sky,y);
        }
        return lighting.lightValue(sky,pos);
    }

    /** The stock BulkSectionAccess source only: no light check, block
     * update, neighbour notice, BE transition, POI or unsaved mark.
     * Prepare the complete ordered turn before modifying the live body. */
    public static final class GeneratedSectionPlan{
        private final LoadedChunk held;
        private final long version;
        private final List<StockWorldGeneration.RetainedSectionSet> sets;
        private GeneratedSectionPlan(LoadedChunk held,List<StockWorldGeneration.RetainedSectionSet> sets){
            this.held=held;version=held.world().blockVersion();this.sets=List.copyOf(sets);
        }
    }
    public static Optional<GeneratedSectionPlan> prepareGeneratedSections(LoadedChunk held,
            StockWorldGeneration.DetachedRetained receipt)throws java.io.IOException{
        if(held==null||!receipt.matchesSource(held.originalDocument()))return Optional.empty();
        return prepareGeneratedSections(held,receipt.edits(),held.originalDocument(),0);
    }
    /** Subsequent actual Done.Decorated receipts may continue only the
     * same caller-proved live document/version chain, or the exact original
     * pending arrival. An intervening ordinary mutation is not this source. */
    public static Optional<GeneratedSectionPlan> prepareGeneratedSections(LoadedChunk held,
            StockWorldGeneration.RetainedStream stream,List<StockWorldGeneration.RetainedDecorationCompletion> completions,
            ChunkNbtDocument expected,long version)throws java.io.IOException{
        if(held==null||expected==null||version<0)return Optional.empty();
        var input=stream.input(held.position());
        if(input==null||version==0&&!input.matchesSource(expected))return Optional.empty();
        var turns=new ArrayList<StockWorldGeneration.RetainedDecorationSets>(completions.size());int previous=0;
        for(var event:completions){
            if(event.stream()!=stream||event.ordinal()<=previous)return Optional.empty();
            previous=event.ordinal();
            var local=new ArrayList<StockWorldGeneration.RetainedSectionSet>();
            for(var set:event.decoration().sets()){
                var target=new ChunkPos(set.x()>>4,set.z()>>4);
                if(stream.input(target)==null||stream.input(target).use()!=StockWorldGeneration.RetainedUse.TERRAIN)return Optional.empty();
                if(target.equals(held.position()))local.add(set);
            }
            if(!local.isEmpty())turns.add(new StockWorldGeneration.RetainedDecorationSets(event.decoration().decoration(),local));
        }
        return prepareGeneratedSections(held,turns,expected,version);
    }
    private static Optional<GeneratedSectionPlan> prepareGeneratedSections(LoadedChunk held,
            List<StockWorldGeneration.RetainedDecorationSets> edits,ChunkNbtDocument expected,long version){
        var w=held.world();
        var overlay=new HashMap<BlockPos,Integer>();
        var ordered=new ArrayList<StockWorldGeneration.RetainedSectionSet>();
        if(w.minY()!=-64||w.sectionCount()!=24||w.blockVersion()!=version||held.originalDocument()!=expected)return Optional.empty();
        for(var turn:edits)for(var set:turn.sets()){
            var pos=new BlockPos(set.x(),set.y(),set.z());int state=set.state();
            if(!pos.chunk().equals(held.position())||pos.y()<w.minY()||pos.y()>=w.maxYExclusive()
                    ||held.entityPositions().contains(pos)||ordered.size()>=65536)return Optional.empty();
            int previous=overlay.getOrDefault(pos,w.block(pos.x()&15,pos.y(),pos.z()&15));
            if(!generatedTransition(previous,state))return Optional.empty();
            overlay.put(pos,state);ordered.add(set);
        }
        return Optional.of(new GeneratedSectionPlan(held,ordered));
    }
    private static boolean generatedTransition(int previous,int state){
        var facts=ChunkProperties.vanilla26_4_1();var lights=LightStates.vanilla26_4_1();
        // Keep the same dry, opaque, light/height/BE/POI-neutral gate for
        // a held body and for a still absent physical source.
        return previous>=0&&previous<lights.stateCount()&&state>=0&&state<lights.stateCount()
                &&lights.dampening(previous)==15&&lights.dampening(state)==15
                &&lights.properties(previous)==lights.properties(state)&&facts.heightMask(previous)==facts.heightMask(state)
                &&!facts.air(previous)&&!facts.air(state)&&!facts.fluid(previous)&&!facts.fluid(state)
                &&!facts.ticking(previous)&&!facts.ticking(state)&&!facts.tickingFluid(previous)&&!facts.tickingFluid(state)
                &&!BlockEntityStates.hasBlockEntity(previous)&&!BlockEntityStates.hasBlockEntity(state)
                &&StockPoiStates.type(previous)<0&&StockPoiStates.type(state)<0;
    }

    /** An absent physical source has no live body or ticket. Prove its
     * pending section changes against the exact original palettes plus the
     * accepted sparse prefix, without installing or mutating a WorldChunk. */
    public static final class PendingGeneratedSections{
        private final StockWorldGeneration.RetainedInput input;
        private final ChunkNbtDocument original;
        private final Map<Integer,RuntimePalette> palettes=new HashMap<>();
        private final Map<BlockPos,Integer> accepted=new HashMap<>();
        private final Set<BlockPos> blockEntities=new java.util.HashSet<>();
        private int revision;
        private PendingGeneratedSections(StockWorldGeneration.RetainedInput input)throws java.io.IOException{
            if(input.use()!=StockWorldGeneration.RetainedUse.TERRAIN)throw new IllegalArgumentException("not an imposter source");
            this.input=input;original=input.sourceDocument();
            var rows=(calcite.wire.NbtCodec.ListTag)original.tag().children().get("block_entities");
            for(var element:rows.elements()){
                var fields=((calcite.wire.NbtCodec.CompoundTag)element).children();
                blockEntities.add(new BlockPos(((calcite.wire.NbtCodec.IntTag)fields.get("x")).value(),
                    ((calcite.wire.NbtCodec.IntTag)fields.get("y")).value(),((calcite.wire.NbtCodec.IntTag)fields.get("z")).value()));
            }
        }
        private int originalState(BlockPos p){
            var palette=palettes.computeIfAbsent(p.sectionY(),section->original.section(section)
                .flatMap(row->row.palette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates())).orElseThrow());
            return palette.get(p.x()&15,p.y()&15,p.z()&15);
        }
        public Optional<PendingGeneratedPlan> prepare(StockWorldGeneration.RetainedDecorationCompletion event){
            if(event.stream().input(input.retainedPosition())!=input)return Optional.empty();
            var overlay=new HashMap<BlockPos,Integer>();
            for(var row:event.decoration().sets()){
                var pos=new BlockPos(row.x(),row.y(),row.z());
                if(!pos.chunk().equals(input.retainedPosition()))continue;
                if(pos.y()< -64||pos.y()>=320||blockEntities.contains(pos))return Optional.empty();
                Integer before=overlay.get(pos);if(before==null)before=accepted.get(pos);
                int previous=before==null?originalState(pos):before;
                if(!generatedTransition(previous,row.state()))return Optional.empty();
                overlay.put(pos,row.state());
            }
            return overlay.isEmpty()?Optional.empty():Optional.of(new PendingGeneratedPlan(this,revision,Map.copyOf(overlay)));
        }
        public void accept(PendingGeneratedPlan plan){
            if(plan.owner!=this||plan.revision!=revision)throw new IllegalStateException("pending retained proof changed");
            accepted.putAll(plan.overlay);revision++;
        }
    }
    public static final class PendingGeneratedPlan{
        private final PendingGeneratedSections owner;private final int revision;private final Map<BlockPos,Integer> overlay;
        private PendingGeneratedPlan(PendingGeneratedSections owner,int revision,Map<BlockPos,Integer> overlay){
            this.owner=owner;this.revision=revision;this.overlay=overlay;
        }
    }
    public static PendingGeneratedSections pendingGeneratedSections(StockWorldGeneration.RetainedInput input)throws java.io.IOException{
        return new PendingGeneratedSections(input);
    }

    /** Consume in the column owner's barrier, never a worker or a gameplay
     * replacement. The mutable world is shared with the existing simulation
     * and light readers, so its block/palette/group/tick cache version advances.
     * Preserve the old light sources and the installed layers. */
    public LoadedChunk generatedSections(GeneratedSectionPlan plan){
        return generatedSections(List.of(plan),plan.sets,Set.of()).get(plan.held.position());
    }
    /** An actual decoration may cross several imposter sections. Validate every
     * held plan and the global subsequence before changing any, then perform
     * those live writes in the exact supplied native order. Absent targets
     * have already been independently accepted for the level waiting queue. */
    public Map<ChunkPos,LoadedChunk> generatedSections(List<GeneratedSectionPlan> plans,
            List<StockWorldGeneration.RetainedSectionSet> ordered,Set<ChunkPos> waiting){
        check();
        var byPosition=new java.util.LinkedHashMap<ChunkPos,GeneratedSectionPlan>();
        var offsets=new HashMap<ChunkPos,Integer>();
        for(var plan:plans){
            var held=plan.held;var at=held.position();
            if(waiting.contains(at)||byPosition.putIfAbsent(at,plan)!=null||columns.get(at)!=held||
                    held.world().blockVersion()!=plan.version||lightSections.containsKey(at)||blockSections.containsKey(at)||relit.contains(at))
                throw new IllegalStateException("retained section owner changed");
            offsets.put(at,0);
        }
        for(var set:ordered){
            var at=new ChunkPos(set.x()>>4,set.z()>>4);var plan=byPosition.get(at);
            if(plan==null){if(!waiting.contains(at))throw new IllegalStateException("unowned retained target");continue;}
            int index=offsets.get(at);
            if(index>=plan.sets.size()||!plan.sets.get(index).equals(set))throw new IllegalStateException("retained source order changed");
            offsets.put(at,index+1);
        }
        for(var row:byPosition.entrySet())if(offsets.get(row.getKey())!=row.getValue().sets.size())
            throw new IllegalStateException("omitted retained section writes");
        var changed=new HashMap<ChunkPos,Set<Integer>>();
        for(var set:ordered){
            var at=new ChunkPos(set.x()>>4,set.z()>>4);var plan=byPosition.get(at);
            if(plan!=null&&plan.held.world().setBlock(set.x()&15,set.y(),set.z()&15,set.state())>=0)
                changed.computeIfAbsent(at,unused->new TreeSet<>()).add(set.y()>>4);
        }
        var result=new java.util.LinkedHashMap<ChunkPos,LoadedChunk>();
        for(var row:byPosition.entrySet()){
            var at=row.getKey();var held=row.getValue().held;var sections=changed.get(at);
            if(sections==null){result.put(at,held);continue;}
            var document=SavedWorldWritePlan.project(held,held.originalDocument(),Set.of(),sections,lighting,dimension.hasSky());
            var live=withDocument(held,document);columns.put(at,live);flatRowsMatch.remove(at);result.put(at,live);
        }
        return java.util.Collections.unmodifiableMap(result);
    }

    /** Queue an ordinary block edit. Call finishStep to collect all resulting publications. */
    public int editBlock(BlockPos pos, int state) {
        return editBlock(pos, state, false, false,null);
    }

    private static boolean movingPiston(int state) {
        var text = VanillaWorldRegistries.v26_4_1().commandText(state);
        return text.equals("minecraft:moving_piston") || text.startsWith("minecraft:moving_piston[");
    }

    private int editBlock(BlockPos pos, int state, boolean moving, boolean banner,calcite.wire.NbtCodec.CompoundTag cloneContainer) {
        check();
        Objects.requireNonNull(pos);
        if (!pos.equals(BlockPos.unpack(pos.pack())) || !columns.containsKey(pos.chunk())
                || pos.y() < dimension.minY() || pos.y() >= dimension.maxY()
                || state < 0 || state >= LightStates.vanilla26_4_1().stateCount())
            throw new IllegalArgumentException("invalid live block edit");
        var c = columns.get(pos.chunk());
        int old = c.world().block(pos.x() & 15, pos.y(), pos.z() & 15);
        if (old == state) return -1;
        if (moving) {
            boolean wasMoving = movingPiston(old), nowMoving = movingPiston(state);
            if ((!wasMoving && !nowMoving) || !wasMoving && (BlockEntityStates.hasBlockEntity(old) || c.entityPositions().contains(pos))
                    || !nowMoving && BlockEntityStates.hasBlockEntity(state))
                throw new IllegalArgumentException("invalid moving piston transition");
        } else if(cloneContainer!=null){
            if(!LiveChunkEditor.canCommandContainerReplace(c,pos,state,cloneContainer))
                throw new IllegalArgumentException("unowned command container retirement");
        } else if (banner ? state!=0 || !LiveChunkEditor.canRemoveBanner(c,pos)&&!LiveChunkEditor.canRemoveBell(c,pos) :
                !LiveChunkEditor.canReplace(c, pos, state)) {
            throw new IllegalArgumentException("block entity edits require the gameplay owner");
        }
        queueBlockEdit(pos,state);
        return old;
    }

    private void queueBlockEdit(BlockPos pos,int state){
        batch.addTask(() -> {
            if (lighting.editBlock(pos, state) < 0) throw new IllegalStateException("live block edit failed");
            blockSections.computeIfAbsent(pos.chunk(), ignored -> new TreeSet<>()).add(pos.sectionY());
        });
    }

    /** Already held canonical passive dry statue only. Ordinary cross-block
     * entity edits remain rejected by the normal editor. */
    public boolean canWeatherStockStatue(BlockPos pos,int before,int after,calcite.wire.NbtCodec.CompoundTag expected){
        check();return StockStatueWeathering.held(columns.get(pos.chunk()),pos,before,after,expected);
    }
    public Optional<LiveChunkEditor.Edit> weatherStockStatue(BlockPos pos,int before,int after,calcite.wire.NbtCodec.CompoundTag expected){
        if(!canWeatherStockStatue(pos,before,after,expected))return Optional.empty();
        queueBlockEdit(pos,after);
        var step=finishStep(); // same typed BE and exact saved/projected data; no lifecycle replacement
        return Optional.of(new LiveChunkEditor.Edit(new PlayBlockActionPackets.Update(pos.pack(),after),step.changes(),step.lights()));
    }

    // A FULL column can be lit only after its entire surrounding 3x3 is initialized.
    private boolean haloInitialized(ChunkPos at) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (!initialized.contains(new ChunkPos(at.x() + dx, at.z() + dz))) return false;
        return true;
    }

    /**
     * Whether a further owner step is runnable without another arrival. CAL-3068:
     * finishing a bounded batch must not strand ready work until unrelated input.
     * Incomplete halos are not work that the owner can advance.
     */
    public boolean hasReadyLight() {
        check();
        for (var at : awaitingLight) if (haloInitialized(at)) return true;
        return false;
    }

    /** An eligible unlit FULL body would lose its complete 3x3 if this
     * initialized column were removed. Finish and persist it before taking
     * away that halo (CAL-2659). An incomplete halo is never made ready here. */
    public boolean readyLightDependsOn(ChunkPos departing) {
        check();
        if (!initialized.contains(departing)) return false;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                var at = new ChunkPos(departing.x() + dx, departing.z() + dz);
                if (awaitingLight.contains(at) && haloInitialized(at)) return true;
            }
        return false;
    }

    // Propagate up to the pinned light service's 64-column step together.
    private void lightReady() {
        var ready = new ArrayList<ChunkPos>();
        for (var at : awaitingLight) {
            if (haloInitialized(at)) ready.add(at);
            if (ready.size() == COLUMNS_PER_STEP) break;
        }
        for (var at : ready) {
            lighting.propagateChunk(at);
            awaitingLight.remove(at);
            relit.add(at);
            var sections = lightSections.computeIfAbsent(at, ignored -> new TreeSet<>());
            int bottom = (dimension.minY() >> 4) - 1;
            for (int y = bottom; y <= bottom + dimension.sections() + 1; y++) sections.add(y);
        }
    }

    /** Snapshot the current owner view without draining lighting or publishing its changes. */
    public Optional<ChunkNbtDocument> snapshot(ChunkPos at) {
        check();
        var column = columns.get(at);
        return column == null ? Optional.empty() : Optional.of(snapshot(column, at));
    }

    private ChunkNbtDocument snapshot(LoadedChunk c, ChunkPos at) {
        if (!lightSections.containsKey(at) && !blockSections.containsKey(at) && !relit.contains(at))
            return c.originalDocument();
        var document = SavedWorldWritePlan.project(c, c.originalDocument(),
                lightSections.getOrDefault(at, Set.of()), blockSections.getOrDefault(at, Set.of()),
                lighting, dimension.hasSky());
        if (relit.contains(at)) {
            var fields = new java.util.LinkedHashMap<>(document.tag().children());
            fields.put("isLightOn", new calcite.wire.NbtCodec.ByteTag((byte) 1));
            document = document.withTag(new calcite.wire.NbtCodec.CompoundTag(fields));
        }
        return document;
    }

    /** Drain the remainder and project every changed column onto its latest document. */
    public Step finishStep() {
        check();
        lightReady();
        batch.finishStep();
        var changed = new TreeSet<>(ORDER);
        changed.addAll(lightSections.keySet());
        changed.addAll(blockSections.keySet());
        var changes = new ArrayList<LiveChunkEditor.Change>();
        for (var at : changed) {
            var c = columns.get(at);
            if (c == null) continue;
            var document = snapshot(c, at);
            var updated = withDocument(c, document);
            columns.put(at, updated);
            changes.add(new LiveChunkEditor.Change(at, packet(at).orElseThrow(), document));
        }
        var lights = new ArrayList<LiveChunkEditor.LightChange>();
        notifications.forEach((at, mark) -> {
            if (columns.containsKey(at))
                lights.add(new LiveChunkEditor.LightChange(at, lighting.lightData(at), mark.sky(), mark.block()));
        });
        lightSections.clear();
        blockSections.clear();
        notifications.clear();
        relit.clear();
        return new Step(changes, lights);
    }

    /** Single edit convenience for the gameplay owner. */
    public Optional<LiveChunkEditor.Edit> replace(BlockPos pos, int state) {
        return replace(pos, state, false, false,null);
    }

    /** The gameplay owner must supply the moving piston entity in the same save. */
    public Optional<LiveChunkEditor.Edit> replaceMoving(BlockPos pos, int state) {
        return replace(pos, state, true, false,null);
    }

    public Optional<LiveChunkEditor.Edit> removeBanner(BlockPos pos) {
        if(!LiveChunkEditor.canRemoveBanner(columns.get(pos.chunk()),pos))return Optional.empty();
        return replace(pos, 0, false, true,null);
    }
    public Optional<LiveChunkEditor.Edit> removeBell(BlockPos pos){
        if(!LiveChunkEditor.canRemoveBell(columns.get(pos.chunk()),pos))return Optional.empty();
        return replace(pos,0,false,true,null);
    }

    /** Only the checked ordinary stock skip-drop command transition. */
    public Optional<LiveChunkEditor.Edit> replaceCommandContainer(BlockPos pos,int state,calcite.wire.NbtCodec.CompoundTag expected){
        return replace(pos,state,false,false,Objects.requireNonNull(expected));
    }
    private Optional<LiveChunkEditor.Edit> replace(BlockPos pos, int state, boolean moving, boolean banner,calcite.wire.NbtCodec.CompoundTag cloneContainer) {
        var prior = columns.get(pos.chunk());
        int old = editBlock(pos, state, moving, banner,cloneContainer);
        if (old < 0) return Optional.empty();
        var step = finishStep();
        var changes = moving ? step.changes() : step.changes().stream()
                .map(c -> c.position().equals(pos.chunk())
                        ? LiveChunkEditor.projectEntityTransition(c, prior, pos, old, state) : c)
                .toList();
        return Optional.of(new LiveChunkEditor.Edit(new PlayBlockActionPackets.Update(pos.pack(), state),
                changes, step.lights()));
    }

    /** Obtain a packet after finishing the current step. */
    public Optional<ChunkPacket> packet(ChunkPos at) {
        check();
        var c = columns.get(at);
        return c == null ? Optional.empty() : Optional.of(ChunkPacket.fromWorld(at, c.world(), lighting.lightData(at), c.projected()));
    }

    /** Preserve document changes made by another owner, such as a scheduled tick save. */
    public void rebase(ChunkPos at, ChunkNbtDocument document) {
        check();
        var c = Objects.requireNonNull(columns.get(at), "light column");
        if (!at.equals(document.position())) throw new IllegalArgumentException("document moved a column");
        columns.put(at, withDocument(c, document));
    }

    /** Refresh document and block-entity projections after an independent owner saves them. */
    public void rebase(LoadedChunk decoded) {
        check();
        var at = decoded.position();
        var c = Objects.requireNonNull(columns.get(at), "light column");
        if (decoded.world().minY() != dimension.minY() || decoded.world().sectionCount() != dimension.sections())
            throw new IllegalArgumentException("document changed column bounds");
        columns.put(at, new LoadedChunk(at, c.world(), c.sky(), c.block(), decoded.projected(),
                decoded.entityPositions(), decoded.originalDocument(), c.sourceDigest()));
    }

    private static LoadedChunk withDocument(LoadedChunk c, ChunkNbtDocument doc) {
        return new LoadedChunk(c.position(), c.world(), c.sky(), c.block(), c.projected(), c.entityPositions(), doc, c.sourceDigest());
    }

    private void published(WorldLighting.Run run) {
        // Native note_light_flag's equivalent: only proven current visible
        // bodies lend the shared rows. Changes or removals revoke the receipt
        // (including inherited sky top changes) before another query.
        invalidateFlatRows(run.block().changed());invalidateFlatRows(run.block().removed());
        recordLayers(run.block().changed());
        recordNotifications(run.block().notificationTargets(), false);
        run.sky().ifPresent(s -> {
            invalidateFlatRows(s.changed());invalidateFlatRows(s.removed());
            recordLayers(s.changed());
            recordNotifications(s.notificationTargets(), true);
        });
    }

    private void invalidateFlatRows(Set<Section> sections){
        if(flatRowsMatch.isEmpty())return;
        for(var s:sections)flatRowsMatch.remove(new ChunkPos(s.x(),s.z()));
    }

    private void recordLayers(Set<Section> sections) {
        int first = (dimension.minY() >> 4) - 1;
        for (var s : sections) {
            var at = new ChunkPos(s.x(), s.z());
            if (!initialized.contains(at) || s.y() < first || s.y() > first + dimension.sections() + 1) continue;
            lightSections.computeIfAbsent(at, ignored -> new TreeSet<>()).add(s.y());
        }
    }

    private void recordNotifications(Set<Section> sections, boolean sky) {
        int first = (dimension.minY() >> 4) - 1;
        for (var s : sections) {
            var at = new ChunkPos(s.x(), s.z());
            int index = s.y() - first;
            if (!initialized.contains(at) || index < 0 || index > dimension.sections() + 1) continue;
            var mark = notifications.computeIfAbsent(at, ignored -> new Marks());
            (sky ? mark.sky() : mark.block()).add(index);
        }
    }

    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("live lighting requires its owner thread");
    }
}
