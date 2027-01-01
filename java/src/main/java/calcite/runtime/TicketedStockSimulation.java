package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ChunkDistanceManager.Demand;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldTick;
import calcite.world.PreparedTickChecks;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldClocks;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.random.RandomGenerator;

/** Owner-thread scheduled work for a ticketed level. Block and fluid callbacks mutate the live level. */
public final class TicketedStockSimulation implements AutoCloseable {
    public interface Hooks {
        /** Retry pending durable world changes before processing this dimension's work. */
        default void beginTick() throws IOException {}
        void block(Owned tick);
        void fluid(Owned tick);
        default void precipitate(int x,int z,RandomGenerator random) throws IOException {}
        /** Run the selected block and fluid random ticks at this position. */
        default void randomTick(calcite.game.BlockPos pos,RandomGenerator random) {}
        /** Tick block entities only in the currently block-ticking columns. */
        default void blockEntities(Set<ChunkPos> columns) throws IOException {}
        /** A simulation-owned column has actually been unpinned, not merely checkpointed. */
        default void released(ChunkPos column) {}
        /** Persist dirty world data and these queues before the holder is released. */
        void save(ChunkPos chunk,SavedChunkTicks.Queues queues,long gameTime)throws IOException;
        default void beforeUnpack(ChunkPos chunk) {}
        default void unavailable(calcite.world.ChunkPos chunk,IOException failure) {}
    }
    private final Thread owner=Thread.currentThread();
    private final TicketedStockLevel level;
    private final PlayerChunkWorkQueue chunkWork;
    private final Hooks hooks;
    private final ScheduledBlockTicks blocks=new ScheduledBlockTicks(),fluids=new ScheduledBlockTicks();
    private final PreparedTickChecks checks=new PreparedTickChecks(blocks,fluids);
    private final PreparedOverworldTick clock;
    private final java.util.function.LongSupplier sharedTime;
    private final Set<ChunkPos> registered=new LinkedHashSet<>();
    private final Map<ChunkPos,Demand> prepared=new LinkedHashMap<>();
    private final java.util.function.LongConsumer scheduledWake=this::wakeScheduled;
    private long blockTicksGeneration,fluidTicksGeneration;
    private IntSupplier randomTickSpeed=()->3;
    private RandomGenerator levelRandom=new java.util.Random();
    private int blockRandom=levelRandom.nextInt();
    private final WeatherProposalPlan.Kept regionalWeatherPlan=new WeatherProposalPlan.Kept();
    private RegionLayout.Snapshot regionCut;
    private RegionLayout.WeatherOwnership weatherWorkCut;
    private List<ChunkPos> lastWeatherColumns=List.of();
    List<ChunkPos> lastWeatherColumns(){check();return lastWeatherColumns;}
    void publishWeatherWorkCut(RegionLayout.WeatherOwnership cut){check();weatherWorkCut=cut;}
    private int regionDimension;
    private java.util.concurrent.Executor regionWorkers=java.util.concurrent.ForkJoinPool.commonPool();
    void publishWeatherRegionCut(RegionLayout.Snapshot cut,int dimension,java.util.concurrent.Executor workers){
        check();regionCut=cut;weatherWorkCut=cut;regionDimension=dimension;regionWorkers=Objects.requireNonNull(workers);
    }
    private boolean closed;

    public TicketedStockSimulation(TicketedStockLevel level,LevelData metadata,SavedWorldClocks clocks,Hooks hooks){
        this(level,metadata,clocks,hooks,null);
    }
    TicketedStockSimulation(TicketedStockLevel level,LevelData metadata,SavedWorldClocks clocks,Hooks hooks,
                            java.util.function.LongSupplier sharedTime){
        this.level=Objects.requireNonNull(level);this.hooks=Objects.requireNonNull(hooks);
        chunkWork=new PlayerChunkWorkQueue(level);
        clock=new PreparedOverworldTick(metadata,clocks,blocks,fluids);
        this.sharedTime=sharedTime;
        level.bindScheduledWake(scheduledWake);
    }
    public long gameTime(){return sharedTime==null?clock.gameTime():sharedTime.getAsLong();}
    /** Bind the level random stream and the current game rule before the first tick. */
    /** Sheep color fallback draws from the existing owner stream, not the parent's body RNG. */
    int drawSlimeOrbPick(){check();return levelRandom.nextInt(40);}
    boolean nextSheepColor(){check();return levelRandom.nextBoolean();}
    float nextSunWearFloat(){check();return levelRandom.nextFloat();}
    // Entity fallOn consumes this draw even when a nonliving body cannot trample.
    void drawFarmlandFall(){check();levelRandom.nextFloat();}
    // Native entities.honey_draws: one sound trial, then one event-53
    // trial, even for a silent body or an empty audience.
    int drawLivingHoney(){check();return (levelRandom.nextInt(5)==0?1:0)|(levelRandom.nextInt(5)==0?2:0);}
    boolean mobFarmlandFall(double distance){check();return (double)levelRandom.nextFloat()<distance-0.5;}
    public void bindRandomTicks(IntSupplier speed,RandomGenerator random){
        requireIdleTurn();randomTickSpeed=Objects.requireNonNull(speed);levelRandom=Objects.requireNonNull(random);
        // Production seeds both independent streams as native does. Retain the
        // legacy injection contract for arbitrary RandomGenerator test owners.
        blockRandom=levelRandom instanceof StockLevelRandom stock?stock.initialBlockRandom():levelRandom.nextInt();
    }
    public boolean scheduleBlock(Tick tick){check();return schedule(false,blocks,tick);}
    public boolean scheduleFluid(Tick tick){check();return schedule(true,fluids,tick);}
    private boolean schedule(boolean fluid,ScheduledBlockTicks queue,Tick tick){
        if(!(hooks instanceof ManagedScheduledBlocks managed))return queue.schedule(tick);
        managed.verifySchedule(fluid,tick);
        boolean duplicate=queue.has(tick.kind(),tick.position()),loaded=queue.schedule(tick);
        managed.acceptSchedule(fluid,tick,loaded,duplicate);return loaded;
    }
    boolean hasBlockTick(int kind,calcite.game.BlockPos pos){check();return blocks.has(kind,pos);}
    /** Native clone copies the running block batch (including already-run)
     * then live heap-array queue rows. No fluid queue is copied. Saved
     * unadmitted containers are fenced until their native owner is active. */
    java.util.Optional<List<Tick>> cloneBlockTickCut(calcite.game.BlockPos min,calcite.game.BlockPos max,
            int dx,int dy,int dz)throws IOException{
        check();
        if(hooks instanceof ManagedScheduledBlocks)return java.util.Optional.empty();
        for(int x=min.x()>>4;x<=max.x()>>4;x++)for(int z=min.z()>>4;z<=max.z()>>4;z++){
            var at=new ChunkPos(x,z);var held=level.editable(new calcite.world.ChunkPos(x,z));
            if(held.isEmpty())return java.util.Optional.empty();
            var queued=blocks.save(at,gameTime());
            if(queued.isEmpty()){
                var raw=held.orElseThrow().originalDocument().tag().children().get("block_ticks");
                if(raw!=null&&(!(raw instanceof calcite.wire.NbtCodec.ListTag list)||!list.elements().isEmpty()))return java.util.Optional.empty();
            }else if(queued.orElseThrow().size()!=blocks.scheduled(at).size())return java.util.Optional.empty();
        }
        var out=new java.util.ArrayList<Tick>();
        for(var owned:runningBlocks)if(inCloneArea(owned.tick().position(),min,max))out.add(owned.tick());
        out.addAll(blocks.inArea(min,max));
        for(var tick:out){
            var target=tick.position().offset(dx,dy,dz).chunk();
            if(!registered.contains(target)||!blocks.loaded(target)||!fluids.loaded(target)||
                    level.editable(new calcite.world.ChunkPos(target.x(),target.z())).isEmpty())return java.util.Optional.empty();
        }
        return java.util.Optional.of(List.copyOf(out));
    }
    boolean cloneSourceTicksAbsent(calcite.game.BlockPos min,calcite.game.BlockPos max)throws IOException{
        var cut=cloneBlockTickCut(min,max,0,0,0);
        return cut.isPresent()&&cut.orElseThrow().isEmpty();
    }
    void cloneBlockTicks(List<Tick> source,int dx,int dy,int dz)throws IOException{
        check();if(source.isEmpty())return;
        long low=source.getFirst().order(),high=low;
        for(var tick:source){low=Math.min(low,tick.order());high=Math.max(high,tick.order());}
        var touched=new LinkedHashSet<ChunkPos>();
        for(var tick:source){
            var target=tick.position().offset(dx,dy,dz);
            var copy=new Tick(tick.kind(),target,tick.trigger(),tick.priority(),tick.order()-low+high+1);
            boolean existed=blocks.has(copy.kind(),target);
            if(!scheduleBlock(copy))throw new IOException("clone target lost scheduled owner");
            if(!existed)touched.add(target.chunk());
        }
        for(var at:touched)hooks.save(at,new SavedChunkTicks.Queues(
                blocks.save(at,gameTime()).orElseThrow(),fluids.save(at,gameTime()).orElseThrow()),gameTime());
    }
    private static boolean inCloneArea(calcite.game.BlockPos pos,calcite.game.BlockPos min,calcite.game.BlockPos max){
        return pos.x()>=min.x()&&pos.x()<=max.x()&&pos.y()>=min.y()&&pos.y()<=max.y()&&pos.z()>=min.z()&&pos.z()<=max.z();
    }
    private record RunningBlock(int kind,calcite.game.BlockPos pos){}
    private List<ScheduledBlockTicks.Owned> runningBlocks=List.of();
    private int runningBlockAt;
    private Set<RunningBlock> remainingBlocks;
    /** Native willTickThisTick is the remaining collected batch, not
     * future queued work. Construct membership only if a receiver asks. */
    boolean willBlockTickThisTick(int kind,calcite.game.BlockPos pos){
        check();
        if(runningBlockAt>=runningBlocks.size())return false;
        if(remainingBlocks==null){
            remainingBlocks=new HashSet<>();
            for(int i=runningBlockAt;i<runningBlocks.size();i++){
                var t=runningBlocks.get(i).tick();
                remainingBlocks.add(new RunningBlock(t.kind(),t.position()));
            }
        }
        return remainingBlocks.contains(new RunningBlock(kind,pos));
    }
    private void drainBlocks(long time){
        long generation=level.scheduledGeneration();
        boolean recheck=blockTicksGeneration!=generation;
        blockTicksGeneration=generation;
        runningBlocks=blocks.collectReady(time,65_536,this::dueChunkTicking,recheck);
        try{
            while(runningBlockAt<runningBlocks.size()){
                var owned=runningBlocks.get(runningBlockAt++);var t=owned.tick();
                if(remainingBlocks!=null)remainingBlocks.remove(new RunningBlock(t.kind(),t.position()));
                hooks.block(owned);
            }
        }finally{runningBlocks=List.of();runningBlockAt=0;remainingBlocks=null;}
    }

    /**
     * One owner turn's prepared scheduled-work receipt. Never a worker loan:
     * its Work closure holds the actual level's registered queues/full cut.
     * Each part can be accepted only once. In particular the block/fluids
     * drain and its intervening readiness check remain one ordered part.
     */
    static final class PreparedTurn {
        private final boolean normal,sourceOrder;
        private final long gameTime;
        private PreparedTickChecks.Work work;
        private boolean ready,busy,scheduled,chunkPhase,natural,blockEntities,weather,ownerBodies;
        private PreparedTurn(boolean normal,long gameTime,boolean sourceOrder){this.normal=normal;this.gameTime=gameTime;this.sourceOrder=sourceOrder;}
    }
    private PreparedTurn pendingTurn;
    private boolean failedTurn;

    private void requireIdleTurn(){
        check();
        if(failedTurn||pendingTurn!=null)throw new IllegalStateException("simulation turn is outstanding or failed");
    }
    private void requireTurn(PreparedTurn turn){
        check();
        if(failedTurn||turn==null||pendingTurn!=turn||!turn.ready||turn.busy)
            throw new IllegalStateException("stale, foreign or busy simulation turn");
    }
    private void failTurn(){
        // A hook may have changed gameplay or removed due work. Do not
        // retry this turn. The owner may still close and save its queues.
        failedTurn=true;
        if(pendingTurn!=null)pendingTurn.work=null;
        pendingTurn=null;
    }
    @FunctionalInterface interface TurnAction{void run()throws IOException;}
    private void runPart(PreparedTurn turn,TurnAction part)throws IOException{
        turn.busy=true;
        try{part.run();}
        catch(IOException|RuntimeException|Error failure){failTurn();throw failure;}
        finally{turn.busy=false;}
    }

    /** Run dimension work against the shared world's already advanced game time. */
    public void tickAt(boolean runsNormally,long gameTime,int newWorkBudget)throws IOException{
        runCurrentOrder(prepareTurn(runsNormally,gameTime,newWorkBudget));
    }

    /** Run once after the shared ticket graph settles and before connection ticks. */
    public void tick(boolean runsNormally,boolean advanceTime,int newWorkBudget,java.util.function.LongConsumer functions)throws IOException{
        requireIdleTurn();if(newWorkBudget<0)throw new IllegalArgumentException("negative chunk work budget");
        clock.advanceClocks(runsNormally,advanceTime);
        clock.tickTime(runsNormally,functions);
        runCurrentOrder(prepareTurn(runsNormally,clock.gameTime(),newWorkBudget));
    }
    private void runCurrentOrder(PreparedTurn turn)throws IOException{
        drainScheduled(turn);
        runBlockEntities(turn);
        runWeather(turn);
        finishTurn(turn);
    }

    PreparedTurn prepareTurn(boolean runsNormally,long gameTime,int newWorkBudget)throws IOException{
        return openTurn(runsNormally,gameTime,newWorkBudget,false);
    }

    PreparedTurn prepareBeforeTickets(boolean runsNormally,long gameTime)throws IOException{
        return openTurn(runsNormally,gameTime,0,true);
    }

    private PreparedTurn openTurn(boolean runsNormally,long gameTime,int newWorkBudget,boolean beforeTickets)throws IOException{
        requireIdleTurn();if(newWorkBudget<0)throw new IllegalArgumentException("negative chunk work budget");
        var turn=new PreparedTurn(runsNormally,gameTime,beforeTickets);
        pendingTurn=turn;
        turn.busy=true;
        try{
            hooks.beginTick();
            turn.work=refreshQueues(gameTime,beforeTickets?heldFull():advanceFull(newWorkBudget));
            turn.chunkPhase=!beforeTickets;
            turn.ready=true;
            return turn;
        }catch(IOException|RuntimeException|Error failure){failTurn();throw failure;}
        finally{turn.busy=false;}
    }

    private Set<ChunkPos> heldFull(){
        var full=new LinkedHashSet<ChunkPos>();
        for(var at:level.fullDemand())if(level.available(at))full.add(new ChunkPos(at.x(),at.z()));
        return full;
    }
    private Set<ChunkPos> advanceFull(int budget){
        var full=new LinkedHashSet<ChunkPos>();
        for(var at:chunkWork.advance(budget,hooks::unavailable))
            full.add(new ChunkPos(at.x(),at.z()));
        level.promoteWaitingBodies();
        return full;
    }
    private PreparedTickChecks.Work refreshQueues(long gameTime,Set<ChunkPos> full)throws IOException{
        for(var old:List.copyOf(registered))if(!full.contains(old))release(old,gameTime);
        for(var at:full)if(!registered.contains(at))checks.note(at);
        var bodies=level.blockBodies();
        prepared.keySet().removeIf(at->!bodies.containsKey(new calcite.world.ChunkPos(at.x(),at.z())));
        bodies.forEach((at,demand)->{
            var key=new ChunkPos(at.x(),at.z());
            if(!demand.equals(prepared.put(key,demand))){
                checks.note(key);
                // Admission to the simulation's own prepared view is another
                // positive readiness transition, even without a range change.
                wakeScheduled(key.pack());
            }
        });
        var work=new PreparedTickChecks.Work(){
            public java.util.Optional<SavedChunkTicks.Queues> fullTicks(ChunkPos at){
                return level.full(new calcite.world.ChunkPos(at.x(),at.z())).map(g->g.ticks());
            }
            public boolean sendable(ChunkPos at){return full.contains(at)&&prepared.containsKey(at);}
            public void registered(ChunkPos at){
                level.pin(new calcite.world.ChunkPos(at.x(),at.z()));registered.add(at);
            }
            public void beforeUnpack(ChunkPos at){
                if(hooks instanceof LiveSimulationHooks live)
                    try{live.beforeDryLeafPostUnpack(at,gameTime,blocks,fluids);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                hooks.beforeUnpack(at);
            }
        };
        checks.check(gameTime,work);
        return work;
    }

    void drainScheduled(PreparedTurn turn)throws IOException{
        requireTurn(turn);
        if(turn.scheduled)throw new IllegalStateException("scheduled work already consumed");
        runPart(turn,()->{
            if(turn.normal){
                drainBlocks(turn.gameTime);
                checks.check(turn.gameTime,turn.work);
                long generation=level.scheduledGeneration();
                boolean recheck=fluidTicksGeneration!=generation;
                fluidTicksGeneration=generation;
                fluids.collectReady(turn.gameTime,65_536,this::dueChunkTicking,recheck).forEach(hooks::fluid);
            }
        });
        turn.work=null;
        turn.scheduled=true;
    }
    void advanceChunkPhase(PreparedTurn turn,int budget)throws IOException{
        requireTurn(turn);
        if(!turn.scheduled||turn.chunkPhase)throw new IllegalStateException("chunk phase out of order or consumed");
        if(budget<0)throw new IllegalArgumentException("negative chunk work budget");
        runPart(turn,()->{
            level.ageTickets(turn.normal);
            advanceFull(budget);
            level.settleBetweenTicks();
            refreshQueues(turn.gameTime,heldFull());
            level.clearResidentReadSlots();
        });
        turn.chunkPhase=true;
    }

    @FunctionalInterface interface NaturalAction{void run(RandomGenerator ownerRandom)throws IOException;}
    void runNaturalSpawn(PreparedTurn turn,NaturalAction action)throws IOException{
        requireTurn(turn);
        if(!turn.sourceOrder||!turn.scheduled||!turn.chunkPhase||turn.natural||turn.weather)
            throw new IllegalStateException("natural phase out of order or consumed");
        Objects.requireNonNull(action);
        runPart(turn,()->{if(turn.normal)action.run(levelRandom);});
        turn.natural=true;
    }

    void runOwnerBodies(PreparedTurn turn,TurnAction bodies)throws IOException{
        requireTurn(turn);
        if(!turn.sourceOrder||!turn.weather||turn.ownerBodies||turn.blockEntities)
            throw new IllegalStateException("owner bodies out of order or consumed");
        Objects.requireNonNull(bodies);
        runPart(turn,()->{if(turn.normal)bodies.run();});
        turn.ownerBodies=true;
    }

    void runBlockEntities(PreparedTurn turn)throws IOException{runBlockEntities(turn,()->{});}
    void runBlockEntities(PreparedTurn turn,TurnAction after)throws IOException{
        requireTurn(turn);
        if(!turn.scheduled||!turn.chunkPhase||turn.blockEntities||(turn.sourceOrder&&!turn.ownerBodies))
            throw new IllegalStateException("block entity part out of order or consumed");
        Objects.requireNonNull(after);
        runPart(turn,()->{
            if(turn.normal)hooks.blockEntities(tickingNow());
            after.run();
        });
        turn.blockEntities=true;
    }
    void runWeather(PreparedTurn turn)throws IOException{
        requireTurn(turn);
        if(!turn.scheduled||!turn.chunkPhase||turn.weather||(turn.sourceOrder&&!turn.natural))throw new IllegalStateException("weather part out of order or consumed");
        runPart(turn,()->{
            if(turn.normal){
                if(turn.sourceOrder){
                    lastWeatherColumns=level.weatherColumns();
                    randomTicks(lastWeatherColumns);
                }else randomTicks(tickingNow());
            }
        });
        turn.weather=true;
    }
    void finishTurn(PreparedTurn turn){
        requireTurn(turn);
        if(!turn.scheduled||!turn.chunkPhase||!turn.blockEntities||!turn.weather||(turn.sourceOrder&&(!turn.ownerBodies||!turn.natural)))
            throw new IllegalStateException("simulation turn parts still outstanding");
        pendingTurn=null;
    }
    private void wakeScheduled(long chunk) {
        // Native range-entry wake is a notification, never a tick execution.
        var at=ChunkPos.unpack(chunk);
        blocks.wakeStalled(at);fluids.wakeStalled(at);
    }

    private boolean dueChunkTicking(ChunkPos at) {
        return prepared.containsKey(at)&&level.blocksTicking(new calcite.world.ChunkPos(at.x(),at.z()));
    }
    /** Exact paired prepared queues and current ticking body, not just a
     * dependency FULL or a ticket range. Used by the private fluid footprint. */
    boolean adoptedQueueReady(ChunkPos at){
        check();return registered.contains(at)&&blocks.loaded(at)&&fluids.loaded(at)&&dueChunkTicking(at);
    }
    Set<ChunkPos> tickingNow(){
        var ticking=new LinkedHashSet<ChunkPos>();
        for(var at:prepared.keySet())if(level.blocksTicking(new calcite.world.ChunkPos(at.x(),at.z())))ticking.add(at);
        return ticking;
    }
    // Exact native tick-bit ownership follows the actual selected weather
    // body, not a speculative regional proposal or coordinate-only cache.
    private java.util.IdentityHashMap<calcite.world.WorldChunk,Boolean> stockTickOwners,stockTickNow;
    private void endStockTickOwners(){
        for(var previous:stockTickOwners.keySet())if(!stockTickNow.containsKey(previous))previous.releaseStockTickBits();
        stockTickOwners.clear();
        var prior=stockTickOwners;stockTickOwners=stockTickNow;stockTickNow=prior;
    }
    private void clearStockTickOwners(){
        if(stockTickOwners==null)return;
        for(var world:stockTickOwners.keySet())world.releaseStockTickBits();
        for(var world:stockTickNow.keySet())world.releaseStockTickBits();
        stockTickOwners.clear();stockTickNow.clear();
    }
    /** Measured native exact bit lane. A regional proposal still uses the
     * original conservative group receipt, not these owner-local bits. */
    private void randomTicksExactSparse(calcite.world.WorldChunk world,ChunkPos column,int section,int speed,
            calcite.world.ChunkProperties properties,RegionalWeatherSelections.Selection selection){
        var bits=world.stockTickBits(section);
        int roll=0;
        if(selection!=null){
            long mask=world.randomTickMask(section);
            if(blockRandom==selection.section().start()&&mask==selection.section().mask()){
                long hits=selection.rolls();int index=0;boolean stale=false;
                while(hits!=0){
                    roll=Long.numberOfTrailingZeros(hits)+1;
                    blockRandom=selection.states()[index++];hits&=hits-1;
                    if(bits.mayTick(blockRandom>>2)&&selectedTick(world,column,section,properties)){
                        bits=world.stockTickBits(section);
                        if(world.randomTickMask(section)!=mask||!selection.admission().current(level)){stale=true;break;}
                    }
                }
                if(!stale){blockRandom=selection.section().end();roll=speed;}
            }
        }
        for(;roll<speed;roll++){
            blockRandom=blockRandom*3+1013904223;
            if(bits.mayTick(blockRandom>>2)&&selectedTick(world,column,section,properties))
                // Callback may change any cells or restore this section.
                bits=world.stockTickBits(section);
        }
    }

    /** Explicit parity/performance reference only; the default keeps the
     * prior original group selector untouched. */
    private void randomTicksWithStockBits(Iterable<ChunkPos> columns)throws IOException {
        int speed=randomTickSpeed.getAsInt();
        // Only the measured sparse speed-50 stock regime uses the native
        // exact bits. The default speed3 and dense/unmeasured cases retain
        // their previous selector and never construct this per-cell cache.
        boolean exactSpeed=speed==50;
        if(exactSpeed&&stockTickOwners==null){
            stockTickOwners=new java.util.IdentityHashMap<>();stockTickNow=new java.util.IdentityHashMap<>();
        }
        if(!exactSpeed&&stockTickOwners!=null&&!stockTickOwners.isEmpty())clearStockTickOwners();
        if(speed<=0){regionalWeatherPlan.clear(level);return;}
        var properties=calcite.world.ChunkProperties.vanilla26_4_1();
        var proposed=weatherProposals(columns,speed);
        try{
        for(var column:columns){
            var chunk=level.editable(new calcite.world.ChunkPos(column.x(),column.z()));
            if(chunk.isEmpty())continue;
            var world=chunk.orElseThrow().world();
            boolean exactBody=exactSpeed&&world.supportsStockTickBits(),ownsBits=false;
            // Native precipitation rolls precede section selection, including empty columns.
            for(int roll=0;roll<speed;roll++)if(levelRandom.nextInt(48)==0){
                blockRandom=blockRandom*3+1013904223;
                int bits=blockRandom>>2;
                hooks.precipitate((column.x()<<4)+(bits&15),(column.z()<<4)+((bits>>8)&15),levelRandom);
            }
            for(int section=0;section<world.sectionCount();section++){
                var counts=world.counts(section);
                if(counts.ticking()==0&&counts.tickingFluid()==0)continue;
                var selection=proposed==null?null:proposed.get(column,section,level);
                if(exactBody&&counts.ticking()+counts.tickingFluid()<=128){
                    if(!ownsBits){stockTickNow.put(world,Boolean.TRUE);ownsBits=true;}
                    randomTicksExactSparse(world,column,section,speed,properties,selection);
                    continue;
                }
                long mask=world.randomTickMask(section);
                int roll=0;
                if(selection!=null&&blockRandom==selection.section().start()&&mask==selection.section().mask()){
                    long hits=selection.rolls();int index=0;boolean stale=false;
                    while(hits!=0){
                        roll=Long.numberOfTrailingZeros(hits)+1;
                        blockRandom=selection.states()[index++];hits&=hits-1;
                        if(selectedTick(world,column,section,properties)){
                            // A callback can change the next selection even inside this section.
                            // Discard the remainder unless the live mask is still identical.
                            if(world.randomTickMask(section)!=mask||!selection.admission().current(level)){stale=true;break;}
                        }
                    }
                    if(!stale){blockRandom=selection.section().end();roll=speed;}
                    else mask=world.randomTickMask(section);
                }
                for(;roll<speed;roll++){
                    blockRandom=blockRandom*3+1013904223;
                    int bits=blockRandom>>2;
                    int localY=(bits>>16)&15,z=(bits>>8)&15;
                    if((mask&(1L<<((localY<<2)|(z>>2))))!=0&&selectedTick(world,column,section,properties))
                        mask=world.randomTickMask(section);
                }
            }
        }
        }finally{if(exactSpeed)endStockTickOwners();}
    }
    private RegionalWeatherSelections weatherProposals(Iterable<ChunkPos> columns,int speed){
        if(regionCut!=null&&regionCut.playersApart(regionDimension)&&speed>0&&speed<=64&&
                Runtime.getRuntime().availableProcessors()>1&&columns instanceof java.util.Collection<?> held&&
                held.size()>=8&&held.size()<=512){
            var random=levelRandom instanceof StockLevelRandom stock?stock.snapshot():
                    levelRandom instanceof calcite.world.WorldgenRandom.Legacy legacy?legacy.snapshot():null;
            if(random!=null){
                var cut=new java.util.ArrayList<ChunkPos>(held.size());
                for(var column:columns)cut.add(column);
                return RegionalWeatherSelections.prepare(regionalWeatherPlan.capture(weatherWorkCut,regionDimension,cut,level),
                        level,speed,blockRandom,random,regionWorkers);
            }
        }
        // Same native fallback principle: no complete readiness log after
        // bypassing the regional proposal path. Resume with a new full check.
        regionalWeatherPlan.clear(level);
        return null;
    }

    private void randomTicks(Iterable<ChunkPos> columns)throws IOException {
        if(calcite.world.WorldChunk.stockTickBitsReferenceEnabled()){
            randomTicksWithStockBits(columns);return;
        }
        int speed=randomTickSpeed.getAsInt();
        if(speed<=0){regionalWeatherPlan.clear(level);return;}
        var properties=calcite.world.ChunkProperties.vanilla26_4_1();
        var proposed=weatherProposals(columns,speed);
        for(var column:columns){
            var chunk=level.editable(new calcite.world.ChunkPos(column.x(),column.z()));
            if(chunk.isEmpty())continue;
            var world=chunk.orElseThrow().world();
            // Native precipitation rolls precede section selection, including empty columns.
            for(int roll=0;roll<speed;roll++)if(levelRandom.nextInt(48)==0){
                blockRandom=blockRandom*3+1013904223;
                int bits=blockRandom>>2;
                hooks.precipitate((column.x()<<4)+(bits&15),(column.z()<<4)+((bits>>8)&15),levelRandom);
            }
            for(int section=0;section<world.sectionCount();section++){
                var counts=world.counts(section);
                if(counts.ticking()==0&&counts.tickingFluid()==0)continue;
                long mask=world.randomTickMask(section);
                int roll=0;
                var selection=proposed==null?null:proposed.get(column,section,level);
                if(selection!=null&&blockRandom==selection.section().start()&&mask==selection.section().mask()){
                    long hits=selection.rolls();int index=0;boolean stale=false;
                    while(hits!=0){
                        roll=Long.numberOfTrailingZeros(hits)+1;
                        blockRandom=selection.states()[index++];hits&=hits-1;
                        if(selectedTick(world,column,section,properties)){
                            // A callback can change the next selection even inside this section.
                            // Discard the remainder unless the live mask is still identical.
                            if(world.randomTickMask(section)!=mask||!selection.admission().current(level)){stale=true;break;}
                        }
                    }
                    if(!stale){blockRandom=selection.section().end();roll=speed;}
                    else mask=world.randomTickMask(section);
                }
                for(;roll<speed;roll++){
                    blockRandom=blockRandom*3+1013904223;
                    int bits=blockRandom>>2;
                    int localY=(bits>>16)&15,z=(bits>>8)&15;
                    if((mask&(1L<<((localY<<2)|(z>>2))))!=0&&selectedTick(world,column,section,properties))
                        mask=world.randomTickMask(section);
                }
            }
        }
    }
    private boolean selectedTick(calcite.world.WorldChunk world,ChunkPos column,int section,calcite.world.ChunkProperties properties){
        int bits=blockRandom>>2,x=bits&15,z=(bits>>8)&15;
        int y=world.minY()+section*16+((bits>>16)&15);
        int state=world.block(x,y,z);
        if(!properties.ticking(state)&&!properties.tickingFluid(state))return false;
        hooks.randomTick(new calcite.game.BlockPos((column.x()<<4)+x,y,(column.z()<<4)+z),levelRandom);
        return true;
    }
    record QueueSnapshot(ChunkPos position,SavedChunkTicks.Queues queues){}
    private java.util.List<QueueSnapshot> periodicSnapshots(long gameTime)throws IOException{
        var snapshots=new java.util.ArrayList<QueueSnapshot>();
        for(var at:List.copyOf(registered)){
            var b=blocks.save(at,gameTime).orElseThrow();var f=fluids.save(at,gameTime).orElseThrow();
            var pos=new calcite.world.ChunkPos(at.x(),at.z());
            var previous=level.full(pos).orElseThrow(()->new IOException("checkpoint tick column is no longer held")).ticks();
            if(b.isEmpty()&&f.isEmpty()&&previous.blocks().isEmpty()&&previous.fluids().isEmpty())continue;
            snapshots.add(new QueueSnapshot(at,new SavedChunkTicks.Queues(b,f)));
        }
        return java.util.List.copyOf(snapshots);
    }
    boolean periodicTerrainWork(long time)throws IOException{
        check();return level.periodicTerrainWork()||!periodicSnapshots(time).isEmpty();
    }
    java.util.Optional<TicketedStockChunks.PeriodicTerrain> stagePeriodicTerrain(long time,int remainingRows,long remainingBytes)throws IOException{
        check();
        return hooks instanceof LiveSimulationHooks live&&live.groupsPeriodicQueueRegion()?
                live.stagePeriodicTerrain(periodicSnapshots(time),time,remainingRows,remainingBytes):java.util.Optional.empty();
    }
    void checkpoint(long gameTime,boolean ordinaryPeriodic)throws IOException{
        check();
        if(ordinaryPeriodic&&hooks instanceof LiveSimulationHooks live&&live.groupsPeriodicQueueRegion()){
            var snapshots=new java.util.ArrayList<QueueSnapshot>();
            for(var at:List.copyOf(registered)){
                var b=blocks.save(at,gameTime).orElseThrow();var f=fluids.save(at,gameTime).orElseThrow();
                var pos=new calcite.world.ChunkPos(at.x(),at.z());
                var previous=level.full(pos).orElseThrow(()->new IOException("checkpoint tick column is no longer held")).ticks();
                if(b.isEmpty()&&f.isEmpty()&&previous.blocks().isEmpty()&&previous.fluids().isEmpty())continue;
                snapshots.add(new QueueSnapshot(at,new SavedChunkTicks.Queues(b,f)));
            }
            live.checkpointQueueRegions(snapshots,gameTime);
            level.checkpointInhabited(gameTime);
            return;
        }
        checkpoint(gameTime);
    }
    /** Persist live scheduled work at the checkpoint time without releasing its containers. */
    void checkpoint(long gameTime)throws IOException {
        check();
        for(var at:List.copyOf(registered)){
            var b=blocks.save(at,gameTime).orElseThrow();
            var f=fluids.save(at,gameTime).orElseThrow();
            var pos=new calcite.world.ChunkPos(at.x(),at.z());
            var previous=level.full(pos).orElseThrow(()->new IOException("checkpoint tick column is no longer held")).ticks();
            if(b.isEmpty()&&f.isEmpty()&&previous.blocks().isEmpty()&&previous.fluids().isEmpty())continue;
            hooks.save(at,new SavedChunkTicks.Queues(b,f),gameTime);
        }
        level.checkpointInhabited(gameTime);
    }
    private void release(ChunkPos at,long gameTime)throws IOException{
        var b=blocks.save(at,gameTime).orElseThrow();
        var f=fluids.save(at,gameTime).orElseThrow();
        hooks.save(at,new SavedChunkTicks.Queues(b,f),gameTime);
        blocks.unload(at,gameTime);fluids.unload(at,gameTime);registered.remove(at);
        if(registered.isEmpty()){
            blocks.shrinkIdle();fluids.shrinkIdle();
        }
        level.unpin(new calcite.world.ChunkPos(at.x(),at.z()));
        hooks.released(at);
    }
    private void check(){if(Thread.currentThread()!=owner||closed)throw new IllegalStateException("simulation owner scope");}
    boolean canDrainHandedFault(){check();return pendingTurn==null||!pendingTurn.busy;}
    void discardHandedFault(){
        check();if(!canDrainHandedFault())throw new IllegalStateException("fault during busy simulation part");
        if(pendingTurn!=null){pendingTurn.work=null;pendingTurn=null;}
        // No release()/save() from a possibly fault-mutated timer queue.
        if(calcite.world.WorldChunk.stockTickBitsReferenceEnabled())clearStockTickOwners();
        registered.clear();regionalWeatherPlan.clear(level);level.unbindScheduledWake(scheduledWake);closed=true;
    }
    @Override public void close()throws IOException{
        check();
        if(pendingTurn!=null){
            if(pendingTurn.busy)throw new IllegalStateException("cannot close an executing simulation part");
            pendingTurn.work=null;
            pendingTurn=null;
        }
        Exception failure=null;
        long time=gameTime();
        for(var at:List.copyOf(registered))try{release(at,time);}catch(IOException|RuntimeException error){
            if(failure==null)failure=error;else if(failure!=error)failure.addSuppressed(error);
        }
        if(calcite.world.WorldChunk.stockTickBitsReferenceEnabled())clearStockTickOwners();
        regionalWeatherPlan.clear(level);
        level.unbindScheduledWake(scheduledWake);
        closed=true;
        if(failure instanceof IOException io)throw io;
        if(failure instanceof RuntimeException runtime)throw runtime;
    }
}
