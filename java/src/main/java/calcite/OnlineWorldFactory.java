package calcite;

import calcite.world.VerifiedVanillaBundle;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.runtime.LiveFluidWorld;
import calcite.runtime.LiveSimulationHooks;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TicketedStockLevel;
import calcite.runtime.TicketedStockWorld;
import calcite.runtime.StockCraftingRecipes;
import calcite.runtime.StockWeatherCycle;
import calcite.runtime.StockLevelRandom;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayLevelInfoPackets;
import calcite.world.CarverAssets;
import calcite.world.LiveChunkEditor;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStart.StockClockSave.OrdinaryOwner;
import calcite.world.StockWorldGeneration;
import calcite.world.SurfaceAssets;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.random.RandomGenerator;

/** Opens the stock generators and simulation on the cohort's world-owner thread. */
final class OnlineWorldFactory implements PreparedCohortService.TicketedWorldFactory {
    private final SurfaceAssets surfaces;
    private final CarverAssets carvers;
    private final StockWorldGeneration.Structures structures;
    private final Path facts;
    private final calcite.world.StockFluidFacts fluidFacts;
    private final MovementShapeCatalog shapes = MovementShapeCatalog.builtin();
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();
    private final SavedChunkTicks ticks;
    private final StockCraftingRecipes crafting;
    private final calcite.runtime.StockAdvancementCatalog advancements;
    private final calcite.runtime.StockBlockLoot blockLoot;
    private final calcite.runtime.StockSpawnSettings spawnSettings;
    private final calcite.world.EnvironmentOracle spawnEnvironment;
    private final PinnedVanillaRegistrySnapshot stockWorldStateRegistry;
    private final boolean stockPaintingGeometryMatchesWire;
    private final calcite.runtime.StockMiningTools miningTools;
    private final BiConsumer<String, LiveChunkEditor.Edit> publish;
    private final calcite.runtime.LiveBlockPublications publications;
    private final java.util.function.BooleanSupplier runsNormally;
    private final boolean broadcastConsoleToOps;
    private final java.util.function.ToLongFunction<String> levelSeeds;
    private calcite.runtime.ReplayInputTape replaySeeds;
    private boolean runtimeSeedsIssued;
    private boolean reserveGenerationCpu;
    private boolean ordinaryEntityCheckpoints;
    void ordinaryEntityCheckpoints(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("entity checkpoint policy after world open");
        ordinaryEntityCheckpoints=enabled;
    }
    private boolean ordinaryPregenCadence;
    void ordinaryPregenCadence(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("pregen checkpoint policy after world open");
        ordinaryPregenCadence=enabled;
    }
    private boolean ordinaryClosingTicketOrder;
    void ordinaryClosingTicketOrder(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("closing ticket policy after world open");
        ordinaryClosingTicketOrder=enabled;
    }
    private boolean ordinaryInitialScoreCheckpoint;
    void ordinaryInitialScoreCheckpoint(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("initial scoreboard policy after world open");
        ordinaryInitialScoreCheckpoint=enabled;
    }
    private boolean ordinaryPlainBossCheckpoints;
    void ordinaryPlainBossCheckpoints(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("plaintext boss policy after world open");
        ordinaryPlainBossCheckpoints=enabled;
    }
    private boolean ordinaryRaidCheckpoints;
    void ordinaryRaidCheckpoints(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("empty raids policy after world open");
        ordinaryRaidCheckpoints=enabled;
    }
    private boolean ordinaryTraderCheckpoints;
    void ordinaryTraderCheckpoints(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("wandering trader policy after world open");
        ordinaryTraderCheckpoints=enabled;
    }
    private calcite.runtime.PlayerChunkView.Rate stockChunkRate=calcite.config.StockChunkSendSettings.load(new calcite.config.OrderedProperties());
    private calcite.config.StockSchedulingSettings scheduling=calcite.config.StockSchedulingSettings.here(new calcite.config.OrderedProperties(),false);

    void stockChunkRate(calcite.runtime.PlayerChunkView.Rate rate){
        if(runtimeSeedsIssued)throw new IllegalStateException("stock chunk sender after world open");
        stockChunkRate=Objects.requireNonNull(rate);
    }

    void stockScheduling(calcite.config.StockSchedulingSettings settings){
        if(runtimeSeedsIssued)throw new IllegalStateException("stock scheduling after world open");
        scheduling=Objects.requireNonNull(settings);
    }

    OnlineWorldFactory(Path assets,PinnedVanillaRegistrySnapshot wireRegistry,calcite.runtime.LiveBlockPublications publications,
                       BiConsumer<String,LiveChunkEditor.Edit> publish,
                       java.util.function.BooleanSupplier runsNormally,boolean broadcastConsoleToOps)throws IOException {
        this(assets, wireRegistry, publications, publish, runsNormally, broadcastConsoleToOps, false);
    }

    Map<String,String> pluginLanguage() { return spawnEnvironment.language(); }

    OnlineWorldFactory(Path assets,PinnedVanillaRegistrySnapshot wireRegistry,calcite.runtime.LiveBlockPublications publications,
                       BiConsumer<String,LiveChunkEditor.Edit> publish,
                       java.util.function.BooleanSupplier runsNormally,boolean broadcastConsoleToOps,boolean loadLanguage)throws IOException {
        this(assets,wireRegistry,publications,publish,runsNormally,broadcastConsoleToOps,loadLanguage,entropySeeds());
    }

    // Explicit injection is used by the source witness. Normal startup uses fresh
    // independent eight-byte entropy for each realm, not the generation seed.
    OnlineWorldFactory(Path assets,PinnedVanillaRegistrySnapshot wireRegistry,calcite.runtime.LiveBlockPublications publications,
                       BiConsumer<String,LiveChunkEditor.Edit> publish,
                       java.util.function.BooleanSupplier runsNormally,boolean broadcastConsoleToOps,boolean loadLanguage,
                       java.util.function.ToLongFunction<String> levelSeeds)throws IOException {
        this(assets,wireRegistry,publications,publish,runsNormally,broadcastConsoleToOps,loadLanguage,
                levelSeeds,VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")));
    }

    OnlineWorldFactory(Path assets,PinnedVanillaRegistrySnapshot wireRegistry,calcite.runtime.LiveBlockPublications publications,
                       BiConsumer<String,LiveChunkEditor.Edit> publish,
                       java.util.function.BooleanSupplier runsNormally,boolean broadcastConsoleToOps,boolean loadLanguage,
                       VerifiedVanillaBundle bundle)throws IOException {
        this(assets,wireRegistry,publications,publish,runsNormally,broadcastConsoleToOps,loadLanguage,entropySeeds(),bundle);
    }

    private OnlineWorldFactory(Path assets,PinnedVanillaRegistrySnapshot wireRegistry,calcite.runtime.LiveBlockPublications publications,
                       BiConsumer<String,LiveChunkEditor.Edit> publish,
                       java.util.function.BooleanSupplier runsNormally,boolean broadcastConsoleToOps,boolean loadLanguage,
                       java.util.function.ToLongFunction<String> levelSeeds,VerifiedVanillaBundle bundle)throws IOException {
        this.levelSeeds=java.util.Objects.requireNonNull(levelSeeds);
        stockWorldStateRegistry=wireRegistry;
        this.publish=publish;
        this.publications=java.util.Objects.requireNonNull(publications);
        this.runsNormally=java.util.Objects.requireNonNull(runsNormally);
        this.broadcastConsoleToOps=broadcastConsoleToOps;
        surfaces = SurfaceAssets.open(assets.resolve("surface.json.gz"));
        carvers = CarverAssets.open(assets.resolve("carvers.json.gz"));
        facts = assets.resolve("features.gz");
        fluidFacts = calcite.world.StockFluidFacts.open(facts);
        var catalogs=StockBootCatalogs.read(assets,bundle,wireRegistry,loadLanguage);
        crafting=catalogs.crafting();advancements=catalogs.advancements();blockLoot=catalogs.loot();
        spawnSettings=catalogs.spawn();spawnEnvironment=catalogs.environment();
        stockPaintingGeometryMatchesWire=catalogs.paintingGeometryMatches();miningTools=catalogs.mining();
        structures=catalogs.structures();
        ticks = SavedChunkTicks.stockOwner();
    }

    /** Only true ordinary owner receipt and vanilla data select the new
     * constructor reservation lane. The existing recording/replay and
     * non-stock paths are not re-seeded. */
    static void bindResidentConstructors(TicketedStockWorld.MultiDimension world,SavedWorldStart save,
            java.util.function.IntSupplier ids,long ownerMillis,boolean ordinary)throws IOException {
        if(ordinary&&save.dataPacks().enabled().equals(List.of("vanilla"))&&!save.dataPacks().hasWorldChanges())
            world.bindItems(save,ids,ownerMillis);
        else world.bindItems(save,ids);
    }

    /** Bind the existing owner recording before any world opens. Replay takes runtime seeds
     * from this tape, not from the saved generation seed or new system entropy. */
    private String selectedFunctionHold;
    private boolean recoverFunctionFaults;
    void recoverFunctionFaults(boolean enabled){recoverFunctionFaults=enabled;}
    void holdFailedFunction(String selection){selectedFunctionHold=selection;}

    void withReplaySeeds(calcite.runtime.ReplayInputTape tape){
        if(replaySeeds!=null||runtimeSeedsIssued||tape==null)throw new IllegalStateException("invalid level seed tape binding");
        replaySeeds=tape;
    }
    void reserveGenerationCpu(boolean enabled){
        if(runtimeSeedsIssued)throw new IllegalStateException("generation CPU room after world open");
        reserveGenerationCpu=enabled;
    }
    private static java.util.function.ToLongFunction<String> entropySeeds(){
        var entropy=new java.security.SecureRandom();
        return dimension->{
            byte[] bytes=new byte[Long.BYTES];
            entropy.nextBytes(bytes);
            return java.nio.ByteBuffer.wrap(bytes).getLong();
        };
    }

    private record StartupReads(SavedWorldStart owner,Map<String,StockWorldGeneration> generators,
            calcite.pack.ServerFunctions functions) {}
    private StartupReads startupReads;
    private java.util.function.Consumer<TicketedStockWorld.MultiDimension.BootProjection> bootObserver;
    boolean canPrepareBootBeforeFirst(SavedWorldStart save){
        return replaySeeds==null&&selectedFunctionHold==null&&save.canBeginStockBootConstruction();
    }
    void observeBootConstruction(java.util.function.Consumer<TicketedStockWorld.MultiDimension.BootProjection> observer){
        if(bootObserver!=null||runtimeSeedsIssued)throw new IllegalStateException("boot observer already bound");
        bootObserver=Objects.requireNonNull(observer);
    }
    /** Native D2670: actually perform dependency-independent decode and generator
     * selection while the accepted first level writer may still be on disk.
     * The later clock/storage owner must pass the ordinary first-save fence;
     * these factory inputs convey no file write permission. */
    void prepareStartupReads(SavedWorldStart save)throws IOException{
        if(!save.metadata().initialized())return;
        if(startupReads!=null){
            if(startupReads.owner()!=save)throw new IOException("startup read plan belongs to another save");
            return;
        }
        save.prepareStockStartupMetadataReads();
        var generators=save.prepareStockGenerations(surfaces,carvers,facts,structures);
        startupReads=new StartupReads(save,generators,calcite.pack.ServerFunctions.load(save.dataPacks()));
    }

    @Override public PreparedCohortService.TicketedWorld open(SavedWorldStart save) throws IOException {
        return open(save,null);
    }
    @Override public PreparedCohortService.TicketedWorld open(SavedWorldStart save,
            java.util.concurrent.ExecutorService storage)throws IOException {
        final var metadataLane=replaySeeds==null?storage:null;
        final boolean ordinaryScheduling=replaySeeds==null&&save.dataPacks().enabled().equals(List.of("vanilla"))&&!save.dataPacks().hasWorldChanges();
        final int workerCount=ordinaryScheduling?scheduling.generatorWorkers():Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()));
        save.bindSavedStructureAssets(structures.assets());
        save.initializeStockSpawn(surfaces,carvers,facts,structures,ticks);
        prepareStartupReads(save);
        var reads=java.util.Objects.requireNonNull(startupReads,"initialized stock startup read plan");
        startupReads=null;
        try(var boot=save.beginStockBootConstruction(replaySeeds==null&&selectedFunctionHold==null)){
        var clockSave = save.prepareStockClockSave();
        var rules = save.stockGameRules();
        var functions = save.prepareFunctionHolds(reads.functions(),selectedFunctionHold,replaySeeds!=null);
        var scheduleSave = save.prepareStockFunctionSchedule();
        var sequenceSave=save.prepareStockRandomSequences();
        final boolean ordinaryRetry=boot==null&&metadataLane!=null&&replaySeeds==null&&sequenceSave.enableOrdinaryPeriodicRetry();
        var stopwatchSave=save.prepareStockStopwatches();
        var selectedLoot=save.dataPacks().hasWorldChanges()
                ?blockLoot.withSelectedStorageBlockLoot(save.dataPacks(),save.commandStorageReader(),save.scoreReader()):blockLoot;
        var liveLoot=selectedLoot.withSequences(sequenceSave::values);
        var schedule = scheduleSave.events();
        var functionRunner = new java.util.concurrent.atomic.AtomicReference<PreparedCohortService.TicketedWorld.FunctionRunner>();
        java.util.function.Consumer<calcite.world.SavedScheduledFunctions.Callback> runFunction = callback -> {
            var runner=java.util.Objects.requireNonNull(functionRunner.get(),"function runner is not bound");
            try { runner.run(callback); }
            catch(IOException failure){throw new UncheckedIOException(failure);}
        };
        clockSave.bindRules(rules);
        var weatherStart=save.stockWeatherStart();
        var levelRandoms=new java.util.LinkedHashMap<String,RandomGenerator>();
        boolean reportToOps=broadcastConsoleToOps&&save.commandFeedback();
        var specs = new ArrayList<TicketedStockWorld.Spec>();
        runtimeSeedsIssued=true;
        for (var realm : save.realms()) {
            String dimension = realm.name();
            long runtimeSeed=replaySeeds==null?levelSeeds.applyAsLong(dimension)
                    :replaySeeds.levelSeed(dimension,()->levelSeeds.applyAsLong(dimension));
            RandomGenerator levelRandom=new StockLevelRandom(runtimeSeed);
            levelRandoms.put(dimension,levelRandom);
            var generation = Objects.requireNonNull(reads.generators().get(dimension),"stock startup generator");
            specs.add(new TicketedStockWorld.Spec(generation, ticks, owner -> {
                // Effects with no client transport remain local until an audience is bound.
                var soundSeeds=publications.soundSeeds(dimension);
                var effects = new LiveFluidWorld.Effects() {
                    public void destroyWithDrops(BlockPos pos, int limit) {
                        // Live displacement reserves drops and replaces the block together.
                    }
                    public boolean displace(BlockPos pos,int state,int limit) {
                        return owner.displaceFluid(pos,state,liveLoot);
                    }
                    public void event(BlockPos pos, int id, int data) { publications.levelEvent(dimension,pos,id,data); }
                    public void eventFrom(BlockPos pos,int id,int data,int except){publications.levelEventFrom(dimension,pos,id,data,except);}
                    public void sound(BlockPos pos, String id) { sound(pos,id,1,1); }
                    public void sound(BlockPos pos,String id,float volume,float pitch) {
                        publications.sound(dimension,pos,id,volume,pitch,soundSeeds.getAsLong());
                    }
                    public void stockSound(BlockPos pos,String id,float volume,float pitch) {
                        publications.stockBlockSound(dimension,pos,id,volume,pitch,soundSeeds.getAsLong());
                    }
                    public void stockSound(BlockPos pos,String id,float volume,float pitch,int except){
                        publications.stockBlockSound(dimension,pos,id,volume,pitch,soundSeeds.getAsLong(),except);
                    }
                    public boolean stockPlayerCategorySoundBound(){return true;}
                    public void stockPlayerCategorySound(BlockPos pos,String id,float volume,float pitch){
                        publications.stockPlayerCategorySound(dimension,pos,id,volume,pitch,soundSeeds.getAsLong());
                    }
                    public void blockChanged(BlockPos pos) {
                        owner.liveHooks().ifPresent(live -> {
                            var state=live.world().state(pos);
                            if(state.isPresent())publications.blockChanged(dimension,pos,state.getAsInt());
                        });
                    }
                };
                var live = new LiveSimulationHooks(owner, generation.sky(), shapes, fluidFacts, ticks,
                        blocksId -> ticksBlockId(blocksId), id -> id == 1 || id == 2 ? id : 0,
                        1, 2, realm.type().equals("minecraft:the_nether"),
                        !realm.type().equals("minecraft:the_nether"), false, levelRandom, effects,
                        edit -> publish.accept(dimension, edit));
                live.bindShulkerFeedback(publications,dimension,levelRandom,soundSeeds);
                if(replaySeeds==null&&save.dataPacks().enabled().equals(List.of("vanilla"))){
                    live.bindSavedVibrations(publications,dimension);
                    live.bindSavedJukeboxes(spawnEnvironment,publications,dimension);
                }
                live.bindStations(crafting.stations());
                if(replaySeeds==null&&save.dataPacks().enabled().equals(List.of("vanilla"))&&!save.dataPacks().hasWorldChanges()){
                    live.bindCrafterRecipes(crafting);live.bindOrdinaryHopperRows();
                    if(realm.type().equals(dimension)&&(dimension.equals("minecraft:overworld")||
                            dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        live.enableStockFluidSourceRules();
                    live.bindStockTrialSpawners(publications,dimension,owner::stockTrialSpawning);
                    if(fluidFacts.stockBeaconFactsReady()&&realm.type().equals(dimension)
                            &&(dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        live.bindStockBeacons(fluidFacts,publications,dimension);
                    if(fluidFacts.stockConduitFactsReady()&&levelRandom instanceof StockLevelRandom&&realm.type().equals(dimension)
                            &&(dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        live.bindStockConduits(fluidFacts,publications,dimension);
                    if(levelRandom instanceof StockLevelRandom&&realm.type().equals(dimension)
                            &&(dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        live.bindStockHiveTimers(publications,dimension);
                    if(realm.type().equals(dimension)&&
                            (dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        live.bindStockGatewayTimers(publications,dimension);
                    live.bindStockTrialDispensing(liveLoot,()->owner.generationSeed(dimension).orElseThrow(
                            ()->new IllegalStateException("ordinary stock trial dimension seed missing")));
                }
                if(replaySeeds==null&&save.dataPacks().enabled().equals(List.of("vanilla")))
                    live.bindCookedCampfirePublications(publications,dimension);
                if(save.dataPacks().enabled().equals(List.of("vanilla"))&&!save.dataPacks().hasWorldChanges()){
                    live.bindStockCompost();live.bindStockFlowerPots();live.bindStockCakeCandles();
                    if(replaySeeds==null&&realm.type().equals(dimension)
                            &&(dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        {live.bindStockScaffolding();live.bindStockCampfireSignal();live.bindStockShelfChains();live.bindStockPlainRails();live.bindStockDrySulfur();live.bindStockSulfurSpikes();live.bindStockPointedGrowth();live.bindStockPortalShape();live.bindStockStatueWeathering();}
                    if(realm.type().equals(dimension)&&
                            (dimension.equals("minecraft:overworld")||dimension.equals("minecraft:the_nether")||dimension.equals("minecraft:the_end")))
                        {live.bindStockSaplingGrowth();live.bindStockMatureSaplings(fluidFacts.liveTreePlanner());}
                }
                live.bindNaturalLeafDecay(owner,liveLoot);
                live.bindNaturalMelting(owner,liveLoot,realm.type().equals("minecraft:the_nether"));
                if(replaySeeds==null&&save.dataPacks().enabled().equals(List.of("vanilla"))&&!save.dataPacks().hasWorldChanges()
                        &&dimension.equals("minecraft:overworld")&&realm.type().equals(dimension)){
                    live.bindStockColdIcicles();live.bindStockDryLeafPostQueue();
                }
                live.bindEyeblossomFeedback(publications,dimension);
                return live;
            }, 2, 2, workerCount, 8,
                    runsNormally, time -> schedule.runDue(time,runFunction)));
        }
        var weather=new StockWeatherCycle(weatherStart,levelRandoms);
        var world = new TicketedStockWorld.MultiDimension(save, List.copyOf(specs));
        final boolean deferredSequences;
        try{
            if(ordinaryScheduling)for(var spec:specs){
                var level=world.level(spec.dimension());
                level.bindPlayerLoads(scheduling.playerLoads());
                level.bindChunkSendRate(stockChunkRate);
            }
            if(boot!=null){
                if(bootObserver!=null)bootObserver.accept(world.bootProjection());
                boot.finish();world.finishBootProjection();
            }
            deferredSequences=boot==null?ordinaryRetry:metadataLane!=null&&replaySeeds==null&&sequenceSave.enableOrdinaryPeriodicRetry();
            if(deferredSequences){save.enableOrdinaryAncillaryRetry(scheduleSave,stopwatchSave);clockSave.enableOrdinaryLevelRetry();}
        }catch(IOException|RuntimeException|Error failure){
            try{world.close();}catch(IOException|RuntimeException close){failure.addSuppressed(close);}
            throw failure;
        }
        var generationCpuRoom=calcite.runtime.GenerationCpuRoom.linux(reserveGenerationCpu&&replaySeeds==null
                &&save.dataPacks().enabled().equals(List.of("vanilla"))&&!save.dataPacks().hasWorldChanges());
        try{
            if(generationCpuRoom!=null)for(var spec:specs)
                world.level(spec.dimension()).bindGenerationCpuRoom(generationCpuRoom);
        }catch(RuntimeException failure){
            generationCpuRoom.stop();
            try{world.close();}catch(IOException|RuntimeException close){failure.addSuppressed(close);}
            throw failure;
        }
        if(replaySeeds!=null&&(replaySeeds.mode()==calcite.runtime.ReplayInputTape.Mode.RECORD||replaySeeds.stockAuditReplay())&&replaySeeds.stockViewAudit())
            world.bindStockReadyCapture(replaySeeds);
        world.bindRules(rules);
        world.bindRandomTicks(levelRandoms);
        try{
            world.restoreSavedTickets(save);if(replaySeeds==null)world.restoreStockPregen(ordinaryPregenCadence&&ordinaryScheduling&&!recoverFunctionFaults&&selectedFunctionHold==null);
            if(ordinaryTraderCheckpoints&&ordinaryScheduling&&!recoverFunctionFaults&&selectedFunctionHold==null)
                // Native level_random_seed(base,trader_id) or the same
                // independent eight-byte entropy provider as each realm.
                save.prepareOrdinaryWanderingTrader(levelSeeds.applyAsLong("minecraft:wandering_trader"))
                        .ifPresent(world::bindOrdinaryWanderingTrader);
            if(ordinaryRaidCheckpoints&&ordinaryScheduling&&!recoverFunctionFaults&&selectedFunctionHold==null)
                world.restoreOrdinaryEmptyRaids();
            if(ordinaryPlainBossCheckpoints&&ordinaryScheduling&&!recoverFunctionFaults&&selectedFunctionHold==null)
                world.restoreOrdinaryPlainBossData();
            if(ordinaryInitialScoreCheckpoint&&ordinaryScheduling&&!recoverFunctionFaults&&selectedFunctionHold==null)
                world.restoreOrdinaryInitialScoreboard();
            if(ordinaryClosingTicketOrder&&ordinaryScheduling&&!recoverFunctionFaults&&selectedFunctionHold==null)
                world.bindOrdinaryClosingTicketOrder();
        }catch(IOException|RuntimeException failure){
            if(generationCpuRoom!=null)generationCpuRoom.stop();
            try{world.close();}catch(IOException|RuntimeException close){failure.addSuppressed(close);}
            throw failure;
        }
        return new PreparedCohortService.TicketedWorld() {
            private calcite.runtime.StockStateNotices stateNotices,guestStateNotices;
            private boolean noticesWanted(){return stateNotices!=null||guestStateNotices!=null;}
            @Override public void guestStockStateNotices(boolean enabled){
                if(!stockSelectorOwner||!enabled)guestStateNotices=null;
                else if(guestStateNotices==null)guestStateNotices=new calcite.runtime.StockStateNotices();
            }
            @Override public List<calcite.plugin.PluginEvent> drainGuestStockStateNotices(){
                return guestStateNotices==null?List.of():guestStateNotices.drain();
            }
            @Override public int stockWorldStateTypeId(String dimensionType){
                return stockSelectorOwner&&stockWorldStateRegistry.verifiedExport()?
                    stockWorldStateRegistry.networkId("minecraft:dimension_type",dimensionType).orElse(-1):-1;
            }
            @Override public void stockStateNotices(boolean enabled){
                if(!stockSelectorOwner||!enabled)stateNotices=null;
                else if(stateNotices==null)stateNotices=new calcite.runtime.StockStateNotices();
            }
            @Override public List<calcite.plugin.PluginEvent> drainStockStateNotices(){
                return stateNotices==null?List.of():stateNotices.drain();
            }
            private Map<String,calcite.runtime.StockStateNotices.Row> noticeRows(){
                if(!noticesWanted())return Map.of();
                var rows=new java.util.LinkedHashMap<String,calcite.runtime.StockStateNotices.Row>();
                var banks=weather.snapshot();
                for(var realm:save.realms()){
                    String name=realm.name();
                    var clock=commandClock(name);
                    var wet=banks.overrides().getOrDefault(name,banks.shared());
                    int rain=weatherStart.weathered().contains(name)?(wet.raining()?1:0)|(wet.thundering()?2:0):0;
                    var border=world.border(name);
                    rows.put(name,new calcite.runtime.StockStateNotices.Row(clock.map(calcite.world.SavedWorldClocks.Clock::totalTicks).orElse(0L),
                            rain,world.difficulty(name).orElseThrow().difficulty().ordinal(),border.pvp(rules.flag("pvp")),
                            border.spawning(rules.flag("spawn_mobs")),clock.isPresent()&&!clock.get().paused()&&rules.flag("advance_time")));
                }
                return rows;
            }
            private void noteRows(Map<String,calcite.runtime.StockStateNotices.Row> before,int cause,int mask){
                if(!noticesWanted())return;
                var after=noticeRows();
                if(stateNotices!=null)stateNotices.changed(before,after,cause,mask);
                if(guestStateNotices!=null)guestStateNotices.changed(before,after,cause,mask);
            }
            private record StateRealm(String type,String defaultClock,boolean fixedTime){}
            private volatile Map<String,StateRealm> stateRealms;
            private StateRealm stateRealm(String dimension){
                if(!stockSelectorOwner||dimension==null)return null;
                var known=stateRealms;
                if(known==null){
                    var rows=new java.util.HashMap<String,StateRealm>();
                    // Ordinary selected packs/stock dimensions only. No new owner discovery.
                    for(var realm:save.realms()){
                        String type=realm.type();
                        if(!List.of("minecraft:overworld","minecraft:overworld_caves","minecraft:the_nether","minecraft:the_end").contains(type))
                            continue;
                        rows.put(realm.name(),new StateRealm(type,save.stockDefaultClock(realm.name()).orElse(null),
                                type.equals("minecraft:the_nether")||type.equals("minecraft:the_end")));
                    }
                    if(!rows.containsKey(dimension))return null;
                    world.clocks(); // only the live owner may publish these descriptors
                    known=Map.copyOf(rows);stateRealms=known;
                }
                return known.get(dimension);
            }
            @Override public Optional<calcite.plugin.StockWorldState> readStockWorldState(String dimension){
                var realm=stateRealm(dimension);if(realm==null)return Optional.empty();
                // Native world_row uses exactly one effective bank for time and
                // the environmental peek, even where the world has no default clock.
                calcite.world.SavedWorldClocks.Clock clock=null;long overworld=0;
                for(var c:world.clocks().effective(dimension).clocks()){
                    if(c.name().equals(realm.defaultClock()))clock=c;
                    if(c.name().equals("minecraft:overworld"))overworld=c.totalTicks();
                }
                long time=clock==null?0:clock.totalTicks();
                int dayLength=clock!=null&&clock.name().equals("minecraft:overworld")?24000:0;
                var wet=weather.current(dimension).orElse(null);
                var levels=weather.levels(dimension).orElse(null);
                var settings=rules.snapshot().values();
                int flags=0;
                if(wet!=null)flags=4|(wet.raining()?1:0)|(wet.thundering()?2:0);
                if(clock!=null)flags|=8|(!clock.paused()&&settings.get("advance_time")!=0?32:0);
                if(realm.fixedTime())flags|=16;
                if(world.pluginDifficulty(dimension).orElseThrow().hardcore())flags|=64;
                var border=world.border(dimension);
                if(border.pvp(settings.get("pvp")!=0))flags|=128;
                if(border.spawning(settings.get("spawn_mobs")!=0))flags|=256;
                int moon=spawnEnvironment.moonPhase(realm.type(),overworld,
                        levels==null?0:levels.rainLevel(),levels==null?0:levels.thunderLevel());
                return Optional.of(new calcite.plugin.StockWorldState(time,dayLength==0?0:Math.floorDiv(time,dayLength),realm.type(),dayLength,
                        moon,world.difficulty(dimension).orElseThrow().difficulty().ordinal(),flags));
            }
            @Override public Optional<String> readStockWorldGameRule(String dimension,String rule){
                // Same existing world/feature checks as a world row, but a shared
                // game rule reads its already-published text, not another moon/clock
                // and weather evaluation. The two local flags still use their owner.
                if(stateRealm(dimension)==null)return Optional.empty();
                // Verify the exact existing dimension/thread/closed owner even for
                // a shared rule. The immutable text cache is not a retired world.
                var border=world.border(dimension);
                if(rule==null)return Optional.empty();
                String name=rule.startsWith("minecraft:")?rule.substring(10):rule.startsWith(":")?rule.substring(1):rule;
                if(!rules.known(name))return Optional.empty();
                if(name.equals("pvp"))return Optional.of(Boolean.toString(border.pvp(rules.flag(name))));
                if(name.equals("spawn_mobs"))return Optional.of(Boolean.toString(border.spawning(rules.flag(name))));
                return Optional.ofNullable(rules.shownSnapshot().get(name));
            }
            @Override public void commitPluginWorldStateChange(PluginWorldStateMutation mutation)throws IOException{
                var before=noticeRows();mutation.apply();noteRows(before,3,0x3f);
            }
            private boolean functionRecoveryDrained,handedFunctionFault,handedFaultBegun;
            @Override public Optional<calcite.runtime.StockFunctionCommands.FunctionSite> functionRecovery(Throwable failure){
                if(!recoverFunctionFaults||replaySeeds!=null)return Optional.empty();
                var site=calcite.runtime.StockFunctionCommands.recoverableSite(failure).filter(at->
                        functions.matches(at.id(),at.sourceSha256())&&!functions.resolve(at.id()).map(fs->functions.held(fs.getFirst())).orElse(true));
                handedFunctionFault=site.isPresent()&&save.canDrainHandedFunctionFault()&&world.canDrainHandedFunctionFault();
                return site;
            }
            @Override public void beginRecoveredFunction()throws IOException{
                if(!handedFunctionFault)return;
                if(!recoverFunctionFaults||!world.canDrainHandedFunctionFault())
                    throw new IOException("handed function fault owner changed");
                handedFaultBegun=true;world.freezeHandedFunctionFault();
                if(!save.canDrainHandedFunctionFault())throw new IOException("handed function fault lease changed");
            }
            @Override public void closeRecoveredFunction()throws IOException{
                if(!handedFunctionFault){close();return;}
                if(!handedFaultBegun)throw new IOException("handed function fault owner was not frozen");
                if(generationCpuRoom!=null)generationCpuRoom.stop();
                // The native crash keeper asks only writers which were already
                // handed immutable work. No new clock/scheduled/entity/POI/
                // region capture and no generic clean-world checkpoint here.
                Exception failure=save.canDrainHandedFunctionFault()?null:new IOException("handed function fault lease changed");
                try{metadataCheckpoint.drain();}catch(IOException|RuntimeException refused){
                    if(failure==null)failure=refused;else if(failure!=refused)failure.addSuppressed(refused);
                }
                try{world.drainHandedFunctionFault();}catch(IOException|RuntimeException refused){
                    if(failure==null)failure=refused;else if(failure!=refused)failure.addSuppressed(refused);
                }
                if(failure instanceof IOException io)throw io;
                if(failure instanceof RuntimeException runtime)throw runtime;
                functionRecoveryDrained=true;
            }
            @Override public void persistFunctionRecovery(calcite.runtime.StockFunctionCommands.FunctionSite site)throws IOException{
                if(!functionRecoveryDrained||!recoverFunctionFaults)throw new IOException("recovering function before real world close");
                save.persistRecoveredFunction(functions,site);
            }
            private boolean postReload=true;
            @Override public Optional<calcite.world.SavedRandomSequences> randomSequences(){return Optional.of(sequenceSave.values());}
            @Override public Optional<SavedWorldStart.StockStopwatchSave> stopwatches(){return Optional.of(stopwatchSave);}
            @Override public Optional<java.util.function.LongSupplier> pluginSoundRandom(String dimension){
                var random=levelRandoms.get(dimension);return random==null?Optional.empty():Optional.of(random::nextLong);
            }
            @Override public Optional<RandomGenerator> commandLootRandom(String dimension){
                return Optional.ofNullable(levelRandoms.get(dimension));
            }
            @Override public java.util.OptionalInt commandRandom(String dimension,int bound){
                var random=levelRandoms.get(dimension);
                return random==null?java.util.OptionalInt.empty():java.util.OptionalInt.of(random.nextInt(bound));
            }
            public void bindFunctionRunner(FunctionRunner runner) {
                if(!functionRunner.compareAndSet(null,java.util.Objects.requireNonNull(runner)))
                    throw new IllegalStateException("function runner already bound");
            }
            public java.util.Optional<calcite.world.SavedScheduledFunctions> scheduledFunctions() {
                return java.util.Optional.of(schedule);
            }
            public long gameTime() { return world.gameTime(); }
            @Override public java.util.OptionalLong authoritativeGameTime(){
                return stockSelectorOwner?world.authoritativeGameTime():java.util.OptionalLong.empty();
            }
            @Override public void handedMillis(long now)throws IOException{
                stopwatchSave.handedMillis(now);world.handedConstructorMillis(now);
            }
            public java.util.Optional<calcite.pack.ServerFunctions> functions() { return java.util.Optional.of(functions); }
            private final StockMetadataCheckpoint metadataCheckpoint=new StockMetadataCheckpoint();
            @Override public List<PreparedCohortService.DimensionShutdownWait> shutdownWaits(){return world.shutdownWaits();}
            public TicketedStockLevel level() { return world.level(); }
            @Override public calcite.runtime.RegionScheduler.Placement regionPlacement(){
                return stockSelectorOwner?world.regionPlacement():calcite.runtime.RegionScheduler.Placement.empty();
            }
            @Override public void publishRegionCut(calcite.runtime.RegionLayout.Snapshot layout){
                if(stockSelectorOwner&&scheduling.parallelRegions())world.publishRegionCut(layout);
            }
            @Override public void completeResidentHomes(calcite.runtime.RegionLayout.Snapshot layout){
                if(stockSelectorOwner&&scheduling.parallelRegions())world.completeResidentHomes(layout);
            }
            @Override public void publishWeatherWorkCut(calcite.runtime.RegionLayout.Snapshot layout,long tick){
                if(stockSelectorOwner&&scheduling.parallelRegions())world.publishWeatherWorkCut(layout,tick);
            }
            public calcite.world.StockGameRules stockGameRules(){return rules;}
            public boolean setGameRule(String name,int value){return setGameRuleCause(name,value,0);}
            @Override public boolean stockClientStateScreens(){return stockSelectorOwner;}
            @Override public boolean setClientGameRule(String name,int value){
                return stockSelectorOwner&&setGameRuleCause(name,value,4);
            }
            private boolean setGameRuleCause(String name,int value,int cause){
                var before=noticeRows();
                String previous=!noticesWanted()?null:rules.shown(name);
                boolean changed=cause==4?world.setClientGameRule(name,value):world.setGameRule(name,value);
                if(changed&&noticesWanted()){
                    if(stateNotices!=null)stateNotices.rule(name,previous,rules.shown(name),cause);
                    if(guestStateNotices!=null)guestStateNotices.rule(name,previous,rules.shown(name),cause);
                    noteRows(before,cause,0x38);
                }
                return changed;
            }
            public List<calcite.runtime.StockGameRuleCommands.ClientChange> drainClientRuleUpdates(){
                return world.drainClientRuleUpdates();
            }
            public TicketedStockLevel level(String dimension) { return world.level(dimension); }
            @Override public Map<String,TicketedStockLevel> trustedChunkSessionLevels(){
                if(!stockSelectorOwner)return Map.of();
                var bound=new java.util.LinkedHashMap<String,TicketedStockLevel>();
                for(var realm:save.realms()){
                    String name=realm.name();
                    if(name.equals("minecraft:overworld")||name.equals("minecraft:the_nether")
                            ||name.equals("minecraft:the_end"))bound.put(name,world.level(name));
                }
                return Map.copyOf(bound);
            }
            @Override public Optional<TicketedStockLevel> locateLevel(String dimension){
                return dimension.equals("minecraft:the_nether")&&levelRandoms.containsKey(dimension)
                        ?Optional.of(world.level(dimension)):Optional.empty();
            }
            public java.util.OptionalLong generationSeed(String dimension) { return world.generationSeed(dimension); }
            public calcite.world.PreparedWorldBorder border(String dimension) { return world.border(dimension); }
            public PlayLevelInfoPackets.Time time(PinnedVanillaRegistrySnapshot registry, String dimension,
                    PlayLevelInfoPackets.Time fallback) throws IOException { return world.time(registry, dimension, fallback); }
            public java.util.Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension) {
                return save.stockDefaultClock(dimension).flatMap(name->commandClock(dimension,name,false));
            }
            public java.util.Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension,String name,boolean global){
                return world.commandClock(dimension,name,global);
            }
            public boolean stockTimeMarkersAvailable(){return world.stockTimeMarkersAvailable();}
            public List<String> shownTimeMarkers(String clock){return world.shownTimeMarkers(clock);}
            public MarkerMove moveTimeMarker(String clock,String marker){
                var before=noticeRows();var result=world.moveTimeMarker(clock,marker);
                noteRows(before,0,1);return result;
            }
            public List<String> stockTimelineNames(){return world.stockTimelineNames();}
            public Optional<TimelineReading> stockTimeline(String name){return world.stockTimeline(name);}
            public ClockChange changeClock(String name,boolean add,int amount) {
                var before=noticeRows();var result=world.changeClock(name,add,amount);
                noteRows(before,0,1);return result;
            }
            @Override public boolean stockNaturalRegeneration(boolean saved){
                return stockSelectorOwner?rules.flag("natural_health_regeneration"):saved;
            }
            @Override public boolean stockBlockDrops(boolean saved){
                return stockSelectorOwner?rules.flag("block_drops"):saved;
            }
            @Override public Optional<Boolean> stockKeepInventory(){
                return stockSelectorOwner?Optional.of(rules.flag("keep_inventory")):Optional.empty();
            }
            @Override public int stockEnvironmentalDamageRules(int savedMask){
                if(!stockSelectorOwner)return savedMask;
                var values=rules.snapshot().values();
                return (values.get("drowning_damage")!=0?1:0)|
                        (values.get("fire_damage")!=0?2:0)|(values.get("fall_damage")!=0?4:0);
            }
            @Override public java.util.OptionalInt stockSleepingPercentage(String dimension){
                return stockSelectorOwner&&"minecraft:overworld".equals(dimension)&&world.stockTimeMarkersAvailable()
                        &&save.stockDefaultClock(dimension).filter("minecraft:overworld"::equals).isPresent()
                        &&!world.clocks().overrides().containsKey(dimension)
                        ?java.util.OptionalInt.of(rules.value("players_sleeping_percentage")):java.util.OptionalInt.empty();
            }
            @Override public boolean skipNight(String dimension){
                var before=noticeRows();
                boolean result=stockSelectorOwner&&"minecraft:overworld".equals(dimension)&&world.stockSleepWake(dimension);
                noteRows(before,1,1);return result;
            }
            @Override public void sleepWeather(String dimension){
                if(stockSelectorOwner&&"minecraft:overworld".equals(dimension)&&world.stockTimeMarkersAvailable()
                        &&save.stockDefaultClock(dimension).filter("minecraft:overworld"::equals).isPresent()
                        &&!world.clocks().overrides().containsKey(dimension))
                    {
                        var before=noticeRows();
                        weather.resetSharedAfterSleep(dimension,rules.flag("advance_weather"));
                        noteRows(before,1,2);
                    }
            }
            public boolean pauseClock(String name,boolean paused) {
                var before=noticeRows();boolean result=world.pauseClock(name,paused);
                noteRows(before,0,0x20);return result;
            }
            public boolean rateClock(String name,float rate) {
                return world.rateClock(name,rate);
            }
            public java.util.Optional<byte[]> periodicTime(long serverTick)throws IOException {
                return world.periodicTime(serverTick);
            }
            public java.util.Map<String,byte[]> drainClockUpdates(PinnedVanillaRegistrySnapshot registry)throws IOException {
                return world.drainClockUpdates(registry);
            }
            public java.util.Map<String,List<byte[]>> drainBorderUpdates()throws IOException {
                return world.drainBorderUpdates();
            }
            public java.util.Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty() {
                return world.difficulty();
            }
            public java.util.Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(String dimension) {
                return world.difficulty(dimension);
            }
            public java.util.Optional<PluginClock> pluginClock(String dimension){return world.pluginClock(dimension);}
            public java.util.Map<String,List<byte[]>> drainPluginClocks(PinnedVanillaRegistrySnapshot registry)throws IOException{
                return world.drainPluginClocks(registry);
            }
            public java.util.Optional<DifficultyPolicy> pluginDifficulty(String dimension) { return world.pluginDifficulty(dimension); }
            public java.util.Map<String,List<byte[]>> drainDimensionDifficulties() { return world.drainDimensionDifficulties(); }
            public boolean changeDifficulty(calcite.wire.PlayJoinPackets.Difficulty value) {
                var before=noticeRows();boolean result=world.changeDifficulty(value);
                noteRows(before,0,4);return result;
            }
            @Override public boolean changeClientDifficulty(calcite.wire.PlayJoinPackets.Difficulty value){
                if(!stockSelectorOwner)return false;
                var before=noticeRows();boolean accepted=world.changeClientDifficulty(value);
                if(accepted)noteRows(before,4,4);
                return accepted;
            }
            public java.util.Optional<byte[]> drainDifficultyUpdate(){return world.drainDifficultyUpdate();}
            public java.util.Optional<LiveSimulationHooks> liveHooks(String dimension) { return world.liveHooks(dimension); }
            public void bindEntityIds(java.util.function.IntSupplier ids)throws IOException {
                world.bindItems(save,ids);finishEntityBinding();
            }
            @Override public void bindEntityIds(java.util.function.IntSupplier ids,long ownerMillis)throws IOException {
                bindResidentConstructors(world,save,ids,ownerMillis,replaySeeds==null);finishEntityBinding();
            }
            @Override public boolean stockPlayerRandomOwner(){return world.stockPlayerRandomOwner();}
            @Override public java.util.OptionalLong stockPlayerRespawnSeed(){return world.stockPlayerRespawnSeed();}
            private void finishEntityBinding(){
                if(stockSelectorOwner)world.bindStockChickenGiftLoot(liveLoot);
                world.bindSheepColors(crafting);
                world.spawnSettings(spawnSettings);
                if(replaySeeds==null){
                    world.bindTimeMarkers(save,spawnEnvironment);
                    if(stockPaintingGeometryMatchesWire)world.bindStockPaintings(save,spawnEnvironment);
                }
                world.spawnSky(save,spawnEnvironment,weather,spawnSettings);
            }
            public void bindPlayerPushUp(java.util.function.BiConsumer<String,BlockPos> pushUp) {
                world.bindPlayerPushUp(pushUp);
            }
            public java.util.Optional<calcite.runtime.LiveItemEntities> liveItems(String dimension) { return world.liveItems(dimension); }
            private final boolean stockSelectorOwner=replaySeeds==null&&save.dataPacks().enabled().equals(List.of("vanilla"))
                    &&!save.dataPacks().hasWorldChanges();
            @Override public boolean stockTemplateAvailable(){return stockSelectorOwner&&save.stockTemplateOverridesAbsent();}
            @Override public Optional<calcite.world.StockTemplatePlacement.Plan> stockTemplatePlan(String id,BlockPos position,int rotation,int mirror,float integrity,int seed)throws IOException{
                return stockTemplateAvailable()?calcite.world.StockTemplatePlacement.plan(structures.templates(),facts,id,position,rotation,mirror,integrity,seed):Optional.empty();
            }
            @Override public void bindStockBreedingRecipient(java.util.function.Predicate<java.util.UUID> recipient){
                if(stockSelectorOwner)world.bindStockBreedingRecipient(recipient);
            }
            @Override public void bindStockMobTeamConversions(calcite.runtime.StockScoreboardCommands board){
                if(stockSelectorOwner){
                    world.bindStockMobTeamConversions(board);
                    world.bindStockSlimeDeathLoot(liveLoot);
                }
            }
            @Override public List<byte[]> drainStockMobTeamChanges(){return world.drainStockMobTeamChanges();}
            @Override public void arrowVibrationPlayers(java.util.Set<java.util.UUID> online){
                if(stockSelectorOwner)world.productionArrowVibrationPlayers(online);
            }
            @Override public java.util.OptionalLong selectorItemCount(){
                return stockSelectorOwner?world.selectorItemCount():java.util.OptionalLong.empty();
            }
            @Override public java.util.OptionalLong selectorPigCount(List<String> tags){
                return stockSelectorOwner?world.selectorPigCount(tags):java.util.OptionalLong.empty();
            }
            @Override public java.util.OptionalLong selectorLivingCount(String family,List<String> tags){
                return stockSelectorOwner?world.selectorLivingCount(family,tags):java.util.OptionalLong.empty();
            }
            public void flushItemTransfers(String dimension)throws IOException {world.flushItemTransfers(dimension);}
            public java.util.Optional<StockCraftingRecipes> crafting() { return java.util.Optional.of(crafting); }
            public java.util.Optional<calcite.runtime.StockAdvancementCatalog> advancements(){return java.util.Optional.of(advancements);}
            public java.util.Optional<calcite.runtime.StockBlockLoot> blockLoot() {return java.util.Optional.of(liveLoot);}
            public java.util.Optional<calcite.runtime.StockMiningTools> miningTools() {return java.util.Optional.of(miningTools);}
            public void settleBeforeGlobalPhase() {world.settleBeforeGlobalPhase();}
            @Override public List<String> localStockPregen(String command)throws IOException{return world.localStockPregen(command);}
            @Override public boolean stockPregenPending(){return world.stockPregenPending();}
            public boolean generationCpuRoomBound(){return generationCpuRoom!=null;}
            public void generationCpuRoomTicks(boolean active){
                if(generationCpuRoom!=null)generationCpuRoom.ticking(active);
            }
            private final java.util.ArrayList<PluginWorldStateMutation> pendingPluginWeather=new java.util.ArrayList<>();
            @Override public boolean pluginWeatherSupported(String dimension){return stockSelectorOwner&&weather.supports(dimension);}
            @Override public void applyPluginWeather(String dimension,int kind,int ticks)throws IOException{
                if(!pluginWeatherSupported(dimension)||kind<0||kind>2||ticks<=0)throw new IllegalArgumentException("invalid weather");
                var before=noticeRows();
                clockSave.authorizeWeatherOverride(dimension);
                weather.pluginWeather(dimension,calcite.runtime.StockWeatherCommands.Kind.values()[kind],ticks);
                noteRows(before,3,2);
            }
            @Override public void deferPluginWeatherChanges(PluginWorldStateMutation mutation){pendingPluginWeather.add(mutation);}
            @Override public void bindPluginWeatherChoice(calcite.runtime.StockWeatherCycle.Choice choice){
                if(stockSelectorOwner)weather.bindChoice(choice);
            }
            @Override public void flushPluginWeather()throws IOException{
                if(pendingPluginWeather.isEmpty())return;
                var pending=List.copyOf(pendingPluginWeather);pendingPluginWeather.clear();
                for(var p:pending)p.apply();
            }
            @Override public calcite.runtime.StockWeatherCommands.Kind sharedWeatherKind(calcite.runtime.StockWeatherCommands.Kind fallback){
                return weather.sharedKind();
            }
            public void changeWeather(String dimension,calcite.runtime.StockWeatherCommands.Kind kind,java.util.OptionalInt duration) {
                var before=noticeRows();weather.changeWeather(dimension,kind,duration);
                noteRows(before,0,2);
            }
            public java.util.Optional<calcite.world.PreparedOverworldEnvironment.Levels> weatherLevels(String dimension) {
                return weather.levels(dimension);
            }
            public java.util.Map<String,List<byte[]>> drainWeatherUpdates(){return weather.drain();}
            public void tick() throws IOException {
                pollStockCheckpoint();
                try {
                    if(runsNormally.getAsBoolean()) {
                        if(postReload) {
                            postReload=false;
                            runFunction.accept(new calcite.world.SavedScheduledFunctions.Callback(
                                    calcite.world.SavedScheduledFunctions.Kind.FUNCTION_TAG,"minecraft:load"));
                        }
                        runFunction.accept(new calcite.world.SavedScheduledFunctions.Callback(
                                calcite.world.SavedScheduledFunctions.Kind.FUNCTION_TAG,"minecraft:tick"));
                    }
                    world.tickSettled((dimension,normal)->{
                        if(dimension.equals("minecraft:overworld"))
                            save.rescueTick(world.gameTime()+(normal?1:0));
                        weather.advanceWeather(rules.flag("advance_weather"));
                        var before=noticeRows();
                        weather.advance(dimension,normal);
                        noteRows(before,2,2);
                    });
                } catch(UncheckedIOException failure){throw failure.getCause();}
            }
            @Override public Optional<StorageLensItemCut> storageLensItemCut(boolean first){
                return replaySeeds==null&&save.dataPacks().stockCommandEntityLensOnly()?world.storageLensItemCut(first):Optional.empty();
            }
            @Override public java.util.OptionalLong selectorStockCount(String family,List<String> tags){
                return stockSelectorOwner?world.selectorStockCount(family,tags):java.util.OptionalLong.empty();
            }
            @Override public Optional<List<calcite.runtime.StockResidentActor>> residentCommandActors(List<calcite.runtime.StockResidentPick> picked,boolean withData){
                return stockSelectorOwner?world.commandActors(picked,withData):Optional.empty();
            }
            @Override public Optional<List<calcite.runtime.StockResidentPick>> selectorLivingPicks(String dimension,String family,List<String> tags,
                    calcite.runtime.StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard){
                return stockSelectorOwner?world.selectorLivingPicks(dimension,family,tags,area,scoreboard):Optional.empty();
            }
            @Override public java.util.OptionalLong selectorScoredResident(String family,String dimension,List<String> tags,calcite.runtime.StockResidentSelectorArea area,java.util.function.Predicate<java.util.UUID> scoreboard)throws IOException{
                if(!stockSelectorOwner)return java.util.OptionalLong.empty();
                if(family.startsWith("#")){
                    var members=calcite.runtime.StockProjectileTypeTags.members(stockWorldStateRegistry,family.substring(1));
                    return members.isEmpty()?java.util.OptionalLong.empty():world.selectorProjectileTypes(dimension,members,tags,area,scoreboard);
                }
                return world.selectorScoredResident(dimension,family,tags,area,scoreboard);
            }
            @Override public java.util.OptionalLong selectorProjectileTag(String id,String dimension,List<String> tags,calcite.runtime.StockResidentSelectorArea area)throws IOException{
                if(!stockSelectorOwner)return java.util.OptionalLong.empty();
                var members=calcite.runtime.StockProjectileTypeTags.members(stockWorldStateRegistry,id);
                return members.isEmpty()?java.util.OptionalLong.empty():world.selectorProjectileTypes(dimension,members,tags,area);
            }
            @Override public java.util.OptionalLong selectorResidentArea(String dimension,String family,List<String> tags,calcite.runtime.StockResidentSelectorArea area){
                return stockSelectorOwner?world.selectorResidentArea(dimension,family,tags,area):java.util.OptionalLong.empty();
            }
            public boolean sprintReportToOperators() {return reportToOps;}
            public void bringAutosaveForward(int interval) {metadataCheckpoint.bringForward(interval);}
            /** A direct overlapping holder read may have collected (and refused)
             * the family before this global checkpoint poll; an empty collector
             * is not proof that the exact selected receipt was accepted. */
            private void acceptCollectedStockCheckpoint(StockMetadataCheckpoint.OrdinaryGeneration generation)throws IOException{
                if(generation!=null&&!metadataCheckpoint.ownersAccepted(generation,metadataLane))
                    throw new IOException("ordinary "+generation.owner()+" checkpoint generation "+generation.ordinal()+" was not accepted");
            }
            private void pollStockCheckpoint()throws IOException{
                var generation=metadataCheckpoint.waitingGeneration();
                try{if(save.collectStockSavedDataCheckpoint(false)&&world.collectOrdinaryEntityCheckpoint(false)&&save.collectStockPoiCheckpoint(false)&&world.collectOrdinaryTerrainCheckpoint(false))acceptCollectedStockCheckpoint(generation);}
                catch(IOException|RuntimeException|Error failure){metadataCheckpoint.ownersRefused(generation,failure);throw failure;}
                metadataCheckpoint.poll();
            }
            private void drainStockCheckpoint()throws IOException{
                var generation=metadataCheckpoint.waitingGeneration();
                try{save.collectStockSavedDataCheckpoint(true);world.collectOrdinaryEntityCheckpoint(true);save.collectStockPoiCheckpoint(true);world.collectOrdinaryTerrainCheckpoint(true);acceptCollectedStockCheckpoint(generation);}
                catch(IOException|RuntimeException|Error failure){metadataCheckpoint.ownersRefused(generation,failure);throw failure;}
                metadataCheckpoint.drain();
            }
            public boolean completedTick(int nextAutosaveInterval)throws IOException {
                return completedTick(nextAutosaveInterval,null);
            }
            @Override public boolean completedTick(int nextAutosaveInterval,PreparedCohortService.StockAutosaveCut beforeAutosave)throws IOException {
                return completedStockTick(nextAutosaveInterval,beforeAutosave,null).due();
            }
            @Override public PreparedCohortService.StockAutosaveResult completedStockTick(int nextAutosaveInterval,
                    PreparedCohortService.StockAutosaveCut beforeAutosave,PreparedCohortService.StockPlayerAutosaveCut players)throws IOException {
                pollStockCheckpoint();
                long nowNanos=deferredSequences?System.nanoTime():0;
                if(deferredSequences){save.retryOrdinaryFixedDue(nowNanos,false);scheduleSave.retryDue(nowNanos);sequenceSave.retryDue(nowNanos);stopwatchSave.retryDue(nowNanos);}
                boolean due=metadataCheckpoint.due(nextAutosaveInterval);boolean playersSaved=false;
                if(due){
                    if(beforeAutosave!=null)beforeAutosave.beforeSave();
                    boolean ordinary=stockSelectorOwner&&!recoverFunctionFaults&&selectedFunctionHold==null;
                    boolean deferred=ordinary&&ordinaryEntityCheckpoints;
                    if(players!=null&&beforeAutosave==null&&ordinary&&deferredSequences&&save.journaledOrdinaryQueueCheckpoint()){
                        drainStockCheckpoint();
                        var snapshots=players.capture();
                        if(snapshots!=null&&!snapshots.isEmpty()){
                            boolean spatialIdle=world.ordinaryPlayerMixedIdle();
                            if(world.ordinaryMixedUnselectedIdle()&&(!spatialIdle||save.ordinaryRosterAncillaryWork(scheduleSave,sequenceSave,stopwatchSave)))
                            try(var roster=save.beginOrdinaryMixedRoster(snapshots,metadataLane)){
                                if(roster!=null&&world.ordinaryMixedMetadataIdle(roster)){
                                    var entities=world.captureOrdinaryMixedEntities(roster);
                                    var terrain=entities==null?null:world.captureOrdinaryMixedTerrain(roster);
                                    if(entities!=null&&terrain!=null)playersSaved=save.checkpointOrdinaryMixedRosterWorld(roster,clockSave,
                                            world.gameTime(),world.clocks(),Instant.now().toEpochMilli(),world.difficulty().orElseThrow().difficulty(),
                                            weather.snapshot(),save.borderSettings(),scheduleSave,sequenceSave,stopwatchSave,nowNanos,entities,terrain);
                                }
                            }
                            if(!playersSaved&&spatialIdle)playersSaved=save.checkpointOrdinaryPlayersAndLevel(snapshots,metadataLane,
                                    clockSave,world.gameTime(),world.clocks(),Instant.now().toEpochMilli(),world.difficulty().orElseThrow().difficulty(),
                                    weather.snapshot(),save.borderSettings(),scheduleSave,sequenceSave,stopwatchSave);
                        }
                    }
                    if(!playersSaved)checkpointStock(nowNanos,deferred,ordinary&&(ordinaryEntityCheckpoints||save.journaledOrdinaryQueueCheckpoint()));
                    world.checkpointNativeStockPregenAutosave();
                }else if(deferredSequences)metadataCheckpoint.retryLevelDue(clockSave,nowNanos,metadataLane);
                return new PreparedCohortService.StockAutosaveResult(due,playersSaved);
            }
            @Override public void checkpointLocalWorld()throws IOException{
                if(replaySeeds!=null)throw new IOException("local checkpoint unavailable with recording");
                if(deferredSequences){
                    drainStockCheckpoint();metadataCheckpoint.forceLevelRetry(clockSave,metadataLane);save.retryOrdinaryFixedDue(System.nanoTime(),true);
                    scheduleSave.forcePending();sequenceSave.checkpoint();stopwatchSave.forcePending();
                }
                checkpointStock(deferredSequences?System.nanoTime():0,false,false);
                drainStockCheckpoint();
            }
            private void checkpointStock(long nowNanos,boolean deferredEntities,boolean ordinaryPeriodicQueues)throws IOException {
                    drainStockCheckpoint(); // no overlapping metadata bases
                    if(deferredSequences&&ordinaryPeriodicQueues&&world.ordinaryMixedMetadataIdle()){
                        var entityCuts=world.captureOrdinaryMixedEntities();
                        var terrainCuts=entityCuts==null?null:world.captureOrdinaryMixedTerrain();
                        if(entityCuts!=null&&terrainCuts!=null&&save.checkpointOrdinaryLevelAndAncillary(clockSave,world.gameTime(),world.clocks(),
                                Instant.now().toEpochMilli(),world.difficulty().orElseThrow().difficulty(),weather.snapshot(),
                                save.borderSettings(),scheduleSave,sequenceSave,stopwatchSave,nowNanos,entityCuts,terrainCuts))return;
                    }
                    world.checkpointOrdinaryWanderingTrader();
                    boolean savedDataHanded=deferredEntities&&!deferredSequences&&!world.hasOrdinaryEntityCheckpointWork()
                            &&save.beginStockSavedDataCheckpoint(scheduleSave,sequenceSave,stopwatchSave,metadataLane);
                    if(!savedDataHanded){
                        if(deferredSequences){
                            if(!ordinaryPeriodicQueues||!save.checkpointOrdinaryAncillaryReady(scheduleSave,sequenceSave,stopwatchSave,nowNanos)){
                                scheduleSave.checkpointPeriodic(nowNanos);sequenceSave.checkpointPeriodic(nowNanos);stopwatchSave.checkpointPeriodic(nowNanos);
                            }
                        }else{
                            scheduleSave.checkpoint();sequenceSave.checkpoint();stopwatchSave.checkpoint();
                        }
                    }
                    world.checkpointOrdinaryInitialScoreboard();
                    world.checkpointOrdinaryPlainBossData();
                    world.checkpointOrdinaryEmptyRaids();
                    boolean terrainHanded=deferredEntities&&!savedDataHanded&&world.beginOrdinaryTerrainCheckpoint(metadataLane);
                    if(!terrainHanded)world.checkpointChunks(ordinaryPeriodicQueues);
                    boolean entityHanded=deferredEntities&&!savedDataHanded&&!terrainHanded&&world.beginOrdinaryEntityCheckpoint(metadataLane);
                    if(!entityHanded)world.checkpointEntities();
                    if(!savedDataHanded)save.checkpointStockMapFrames();
                    world.checkpointTickets();
                    boolean poisHanded=deferredEntities&&!savedDataHanded&&!entityHanded&&!terrainHanded
                            &&save.beginStockPoiCheckpoint(metadataLane);
                    if(!poisHanded)save.checkpointStockPois();
                    var checkpoint=clockSave.stageCheckpoint(world.gameTime(),world.clocks(),Instant.now().toEpochMilli(),
                            world.difficulty().orElseThrow().difficulty(),weather.snapshot(),save.borderSettings());
                    var selected=savedDataHanded?OrdinaryOwner.SAVED_DATA:terrainHanded?OrdinaryOwner.TERRAIN:
                            entityHanded?OrdinaryOwner.ENTITY:poisHanded?OrdinaryOwner.POI:null;
                    if(selected!=null)metadataCheckpoint.waitForOwners(checkpoint,selected);
                    else metadataCheckpoint.publish(checkpoint,metadataLane);
            }
            public void close() throws IOException {
                if(generationCpuRoom!=null)generationCpuRoom.stop();
                long time = world.gameTime();
                var clocks = world.clocks();
                var difficulty=world.difficulty().orElseThrow().difficulty();
                var finalWeather=weather.snapshot();
                var finalBorders=save.borderSettings();
                try(world){drainStockCheckpoint();if(deferredSequences){metadataCheckpoint.forceLevelRetry(clockSave,metadataLane);save.retryOrdinaryFixedDue(System.nanoTime(),true);}
                    world.checkpointOrdinaryWanderingTrader();world.checkpointOrdinaryInitialScoreboard();world.checkpointOrdinaryPlainBossData();world.checkpointOrdinaryEmptyRaids();save.checkpointStockPois();save.checkpointStockMapFrames();}
                // A previously admitted halo read can discover a repair while the
                // generator is draining. Fence the remaining POI plans only after
                // every dimension's workers and resident/chunk stores have stopped.
                save.checkpointStockPois();
                scheduleSave.checkpoint();
                sequenceSave.checkpoint();
                stopwatchSave.checkpoint();
                clockSave.flush(time, clocks, Instant.now().toEpochMilli(),difficulty,finalWeather,finalBorders);
                functionRecoveryDrained=true;
            }
        };
        }
    }

    private int ticksBlockId(String name) {
        try { return registry.blockStates().decode(new StringTag(name)); }
        catch (IllegalArgumentException unknown) { return -1; }
    }
}
