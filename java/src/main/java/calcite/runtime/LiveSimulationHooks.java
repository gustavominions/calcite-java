package calcite.runtime;

import calcite.world.SavedWorldStart;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.world.LiveChunkEditor;
import calcite.world.SavedChunkTicks;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Connect scheduled block and fluid work to a live ticketed dimension. */
public final class LiveSimulationHooks implements TicketedStockSimulation.Hooks {
    private final TicketedStockLevel level;
    private final TicketedStockWorld dimensionOwner;
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final LiveBlockUpdates blocks;
    private final LiveFluidCurrents currents;
    private final LiveRandomBlockTicks randomBlocks;
    private LiveStockDripstone stockDripstone;
    private final LiveEyeblossoms eyeblossoms;
    private final LiveDriedGhast driedGhast;
    private final LiveTurtleEggs turtleEggs;
    private final LiveSnifferEggs snifferEggs;
    private final SavedChunkTicks codec;
    private final LiveBlockUpdates.BlockIds ids;
    private final IntUnaryOperator fluidFamily;
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();
    private LiveStockStations stations;
    private LiveStockTrialSpawners trialSpawners;
    private LiveStockBeacons stockBeacons;
    private LiveStockConduits stockConduits;
    private LiveStockHiveTimers stockHiveTimers;
    private LiveStockGatewayTimers stockGatewayTimers;
    private LiveDaylightDetectors daylight;
    private final LiveCatalystCursors catalysts;
    private final LiveSavedVibrations vibrations;
    void bindDaylight(IntSupplier darkness,java.util.function.DoubleSupplier sunAngle){
        if(world.hasSky()){
            daylight=new LiveDaylightDetectors(level,world,blocks,darkness,sunAngle);
            blocks.daylight(daylight);
        }
    }
    private LivePrecipitation precipitation;
    private java.util.function.LongSupplier stockLevelSoundSeeds;
    private java.util.function.Consumer<StockPlayerTravel.Step> stockPlayerStep;
    java.util.function.Consumer<StockPlayerTravel.Step> stockPlayerStep(){return stockPlayerStep;}
    LiveFluidCurrents stockPlayerCurrents(){return currents;}
    private StockPlayerBubbleColumn.Surface bubbleSurface;
    private StockLevelRandom surfaceRandom;
    private LiveBlockPublications surfacePublications;
    private String surfaceDimension;
    StockPlayerBubbleColumn.Surface stockPlayerSurfaceBubbles(){
        if(surfaceRandom==null)return null;
        if(bubbleSurface==null){
            var simulation=dimensionOwner.simulation();
            if(simulation==null)return null;
            bubbleSurface=new StockPlayerBubbleColumn.Surface(simulation,surfaceRandom,surfacePublications,surfaceDimension,stockLevelSoundSeeds);
        }
        return bubbleSurface.ready(level)?bubbleSurface:null;
    }
    java.util.function.LongSupplier stockLevelSoundSeeds(){return stockLevelSoundSeeds;}
    private Consumer<calcite.game.Vec3> honeySound=at->{};
    void itemHoneySound(calcite.game.Vec3 at){honeySound.accept(at);}
    private Consumer<calcite.game.Vec3> rocketHoneySound=at->{};
    private java.util.function.BiConsumer<calcite.game.Vec3,Float> ordinaryArrowSound=(at,pitch)->{};
    boolean ordinaryArrowSoundBound(){return stockLevelSoundSeeds!=null;}
    void ordinaryArrowSound(calcite.game.Vec3 at,float pitch){ordinaryArrowSound.accept(at,pitch);}
    void rocketHoneySound(calcite.game.Vec3 at){rocketHoneySound.accept(at);}
    private Consumer<ResidentIdleAmbient.Sound> residentIdleAmbient=sound->{};
    void residentIdleAmbient(ResidentIdleAmbient.Sound sound){residentIdleAmbient.accept(sound);}
    private Consumer<FixedFramePresentation.LoadSound> fixedFrameLoadSound=sound->{};
    void fixedFrameLoadSound(FixedFramePresentation.LoadSound sound){fixedFrameLoadSound.accept(sound);}

    public LiveSimulationHooks(TicketedStockWorld dimension, boolean sky, MovementShapeCatalog shapes,
            calcite.world.StockFluidFacts fluidFacts,
            SavedChunkTicks codec, LiveBlockUpdates.BlockIds ids, IntUnaryOperator fluidFamily,
            int water, int lava, boolean fastLava, boolean waterSources, boolean lavaSources,
            RandomGenerator random, LiveFluidWorld.Effects effects, Consumer<LiveChunkEditor.Edit> published) {
        this.level = dimension.level();this.dimensionOwner=dimension;
        this.codec = Objects.requireNonNull(codec); this.ids = Objects.requireNonNull(ids);
        this.fluidFamily = Objects.requireNonNull(fluidFamily);
        Objects.requireNonNull(published);
        dimension.level().onLightPublished(published);
        world = new LivePlayWorld(dimension, sky, edit -> publish(published, edit));
        fluids = new LiveFluidWorld(world, shapes, fluidFacts, effects, random, water, lava, fastLava, waterSources, lavaSources);
        level.bindMapFluidFacts(fluidFacts);
        currents = new LiveFluidCurrents(world, fluids);
        blocks = new LiveBlockUpdates(world, ids, fluids, 65536);
        catalysts=new LiveCatalystCursors(level,world,blocks,fluids);
        vibrations=new LiveSavedVibrations(level,world,blocks);
        world.lids.neighbors(blocks::lidChanged);
        randomBlocks = new LiveRandomBlockTicks(dimension.level(), world, fluids, sky);
        randomBlocks.copperWeatherDoors(blocks);
        eyeblossoms=new LiveEyeblossoms(level,world,fluids,blocks::blockKind);
        randomBlocks.eyeblossoms(eyeblossoms);blocks.eyeblossoms(eyeblossoms);
        driedGhast=new LiveDriedGhast(world,fluids,blocks::blockKind);
        randomBlocks.driedGhast(driedGhast);blocks.driedGhast(driedGhast);
        turtleEggs=new LiveTurtleEggs(world,fluids);randomBlocks.turtleEggs(turtleEggs);
        snifferEggs=new LiveSnifferEggs(world,fluids,blocks::blockKind);world.snifferEggs(snifferEggs);blocks.snifferEggs(snifferEggs);
    }
    private void publish(Consumer<LiveChunkEditor.Edit> published, LiveChunkEditor.Edit edit) {
        int flags = world.updateFlags();
        if ((flags & 2) != 0) published.accept(edit);
        blocks.changed(edit, flags);
        if(trialSpawners!=null)trialSpawners.changed(edit,world.previousState());
        if(stockBeacons!=null)stockBeacons.changed(edit,world.previousState());
        if(stockConduits!=null)stockConduits.changed(edit,world.previousState());
        if(stockGatewayTimers!=null)stockGatewayTimers.changed(edit,world.previousState());
    }
    public void bindShulkerFeedback(LiveBlockPublications out,String dimension,RandomGenerator random,java.util.function.LongSupplier seeds){
        stockLevelSoundSeeds=Objects.requireNonNull(seeds);
        world.lids.feedback(out,dimension,random,seeds);
        world.containers.feedback(out,dimension,random,seeds,blocks);
        blocks.notes.feedback(out,dimension,seeds);
        blocks.bells.feedback(out,dimension);
        honeySound=at->out.itemHoneySound(dimension,at,seeds.getAsLong());
        rocketHoneySound=at->out.rocketHoneySound(dimension,at,seeds.getAsLong());
        ordinaryArrowSound=(at,pitch)->out.ordinaryArrowSound(dimension,at,pitch,seeds.getAsLong());
        residentIdleAmbient=sound->out.residentIdleAmbient(dimension,sound,seeds.getAsLong());
        if(random instanceof StockLevelRandom stock&&fluids.random()==stock){
            surfaceRandom=stock;surfacePublications=out;surfaceDimension=dimension;
        }
        stockPlayerStep=step->out.stockPlayerTravelSound(dimension,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong(),step.includeSelf());
        fixedFrameLoadSound=sound->out.fixedFrameLoadSound(dimension,sound.at(),sound.glow(),seeds.getAsLong());
    }
    private LiveSavedJukeboxes jukeboxes;
    public void bindSavedJukeboxes(calcite.world.EnvironmentOracle environment,LiveBlockPublications output,String dimension){
        if(jukeboxes!=null)throw new IllegalStateException("jukebox metadata already bound");
        jukeboxes=new LiveSavedJukeboxes(level,world,blocks,environment,output,dimension,fluids.random());
        blocks.jukeboxes(jukeboxes);
    }
    /** Existing saved-event dispatcher for the exact private source-less
     * stone button release. The managed proof admits no receiver rows. */
    void bindManagedStoneButtonPosts(LiveBlockPublications out,String dimension,java.util.function.Consumer<BlockPos> accepted){
        vibrations.feedback((at,sensor,ticks)->out.vibration(dimension,at,sensor,ticks));
        blocks.stoneButtonVibrations(pos->{accepted.accept(pos);vibrations.stoneButtonReleased(pos);});
    }
    /** Private dry scheduled circuit power swings reuse the actual old-state
     * trapdoor candidate and new-state fence-gate dispatcher. */
    void bindManagedPoweredReceivers(LiveBlockPublications out,String dimension,
                                     java.util.function.BiConsumer<BlockPos,Boolean> gate,LiveBlockUpdates.PoweredSwingVibrations oldState){
        vibrations.feedback((at,sensor,ticks)->out.vibration(dimension,at,sensor,ticks));
        blocks.fenceGateVibrations((pos,opened)->{gate.accept(pos,opened);vibrations.fenceGatePowered(pos,opened);});
        blocks.trapdoorVibrations((pos,before,opened)->{
            oldState.prepare(pos,before,opened);
            if(vibrations.poweredTrapdoorCandidate(pos,before,opened)!=null)
                throw new IllegalStateException("private powered receiver acquired an unadmitted listener");
            return null;
        });
        blocks.doorVibrations((pos,before,opened)->{
            oldState.prepare(pos,before,opened);
            if(vibrations.poweredDoorCandidate(pos,before,opened)!=null)
                throw new IllegalStateException("private powered door acquired an unadmitted listener");
            return null;
        });
    }
    void bindManagedPlatePosts(LiveBlockPublications out,String dimension,java.util.function.Consumer<BlockPos> accepted){
        vibrations.feedback((at,sensor,ticks)->out.vibration(dimension,at,sensor,ticks));
        blocks.scheduledPlateRelease(pos->{accepted.accept(pos);vibrations.scheduledPlateReleased(pos);});
    }
    private boolean savedVibrationFeedback;
    public void bindSavedVibrations(LiveBlockPublications out,String dimension){
        savedVibrationFeedback=true;
        vibrations.feedback((at,sensor,ticks)->out.vibration(dimension,at,sensor,ticks));
        fluids.sourceCandleVibrations(vibrations::sourceCandleDoused);
        fluids.sourceCampfireVibrations(vibrations::sourceCampfireCandidate);
        fluids.frostedAgeVibrations(vibrations::frostedAgeCandidate);
        blocks.notes.poweredVibrations(vibrations::notePowered);
        blocks.bellVibrations(vibrations::bellPoweredCandidate);
        blocks.fenceGateVibrations(vibrations::fenceGatePowered);
        blocks.trapdoorVibrations(vibrations::poweredTrapdoorCandidate);
        blocks.doorVibrations(vibrations::poweredDoorCandidate);
        blocks.stoneButtonVibrations(vibrations::stoneButtonReleased);
        blocks.tripwireVibrations(vibrations::tripwireHookPower);
        blocks.emptyDispenserVibrations(vibrations::emptyDispenserFailed);
        blocks.axeStripEvents(vibrations::postStockAxeStrip);
        blocks.shearsBlockEvents(vibrations::postStockShearsBlock);
        blocks.copperToolEvents(vibrations::postStockCopperTool);
        blocks.soilToolEvents(vibrations::postStockSoilTool);
        blocks.cauldronUseEvents(vibrations::stockCauldronUsed);
        blocks.drippedCauldronVibrations(vibrations::drippedCauldronFilled);
        eyeblossoms.vibrations(vibrations::eyeblossomTurned);
        driedGhast.vibrations(vibrations::driedGhastChanged);
        turtleEggs.vibrations(vibrations::turtleEggCracked);
        snifferEggs.vibrations(vibrations::snifferEggPlaced);
        randomBlocks.berryGrowthVibrations(vibrations::berryGrown);
        randomBlocks.soilDirtVibrations(vibrations::soilDirtChanged);
        blocks.soilDirtVibrations(vibrations::soilDirtChanged);
        blocks.dripleafVibrations(vibrations::dripleafChanged);
        blocks.projectileDripleafVibrations(vibrations::projectileDripleafCandidate);
        stockDripstone=new LiveStockDripstone(world,fluids,blocks::blockKind);randomBlocks.stockDripstone(stockDripstone);
    }
    void arrowVibrationSources(LiveItemEntities items,java.util.Set<java.util.UUID> online){
        vibrations.arrowSources(items,online);
    }
    void productionArrowVibrationSources(LiveItemEntities items,java.util.Set<java.util.UUID> online){
        vibrations.productionArrowSources(items,online);
    }
    boolean ordinaryArrowLandBound(){return savedVibrationFeedback;}
    boolean stockSlimeReceiver(calcite.game.Vec3 origin){return vibrations.stockSlimeReceiver(origin);}
    void postStockElytraGlide(java.util.UUID player,calcite.game.Vec3 at){vibrations.postStockElytraGlide(player,at);}
    void postStockTotemUse(java.util.UUID player,calcite.game.Vec3 at,boolean careful){vibrations.postStockTotemUse(player,at,careful);}
    void postStockPlayerDamage(java.util.UUID player,calcite.game.Vec3 at){vibrations.postStockPlayerDamage(player,at);}
    void postStockBucketFluid(BlockPos at,boolean pickup,int state,java.util.UUID player){
        vibrations.postStockBucketFluid(at,pickup,state,player);
    }
    void postStockTimedUse(java.util.UUID player,calcite.game.Vec3 at,boolean instrument,boolean careful){
        vibrations.postStockTimedUse(player,at,instrument,careful);
    }
    void postResidentDamage(LiveItemPhysics.ResidentDamagePost event){vibrations.postResidentDamage(event);}
    void postBodyGround(LiveItemPhysics.GroundLanding event){vibrations.postBodyGround(event);}
    void postProjectileShoot(LiveItemPhysics.ProjectileShoot event){vibrations.postProjectileShoot(event);}
    void postItemBounce(LiveItemPhysics.ItemBounce event){vibrations.postItemBounce(event);}
    LiveSavedVibrations.Candidate prepareOrdinaryArrowLand(BlockPos at,java.util.UUID source,java.util.UUID owner,long time){
        return vibrations.prepareArrowLand(at,source,owner,time);
    }
    LiveSavedVibrations.Candidate prepareOrdinaryEntityLand(calcite.game.Vec3 at,java.util.UUID source,java.util.UUID owner,long time){
        return vibrations.prepareEntityProjectileLand(at,source,owner,time);
    }
    LiveItemEntities.OrderedProjectileLand prepareOrdinaryDamagingLand(calcite.game.Vec3 hit,calcite.game.Vec3 victim,java.util.UUID source,java.util.UUID owner,java.util.UUID damaged,long time){
        return vibrations.prepareDamagingFireballLand(hit,victim,source,owner,damaged,time);
    }
    boolean commitOrdinaryArrowLand(LiveSavedVibrations.Candidate candidate)throws IOException{
        return vibrations.commitArrowLand(candidate);
    }
    public LivePlayWorld world() { return world; }
    public void bindEyeblossomFeedback(LiveBlockPublications out,String dimension){
        eyeblossoms.feedback(update->out.particles(dimension,update));
    }
    void bindEyeblossomClock(IntSupplier intent){eyeblossoms.clock(intent);}
    void bindTurtleEggClock(java.util.function.DoubleSupplier chance){turtleEggs.clock(chance);}
    /** Bind the shared stock recipe catalog before the dimension starts ticking. */
    public void bindCrafterRecipes(StockCraftingRecipes recipes){blocks.crafters.bindRecipes(recipes);}
    public void bindOrdinaryHopperRows(){blocks.bindOrdinaryHopperRows();}
    public void bindStations(StockStationRecipes recipes) {
        if(stations!=null)throw new IllegalStateException("stations already bound");
        stations=new LiveStockStations(world,level,blocks,Objects.requireNonNull(recipes));
        blocks.bindStockHopperStations(recipes);
    }
    public void bindStockBeacons(calcite.world.StockFluidFacts facts,LiveBlockPublications out,String dimension){
        if(stockBeacons!=null||!facts.stockBeaconFactsReady())throw new IllegalStateException("stock beacon facts absent or already bound");
        stockBeacons=new LiveStockBeacons(world,level,facts,out,dimension);
    }
    public void bindStockGatewayTimers(LiveBlockPublications output,String dimension){
        if(stockGatewayTimers!=null)throw new IllegalStateException("stock gateway timer already bound");
        stockGatewayTimers=new LiveStockGatewayTimers(world,level,blocks::analogChanged,output,dimension);
    }
    void stockGatewayEvents(java.util.Set<BlockPos.ChunkPos> ticking){if(stockGatewayTimers!=null)stockGatewayTimers.runEvents(ticking);}
    public void bindStockHiveTimers(LiveBlockPublications output,String dimension){
        if(stockHiveTimers!=null||!(fluids.random() instanceof StockLevelRandom rng))throw new IllegalStateException("stock hive timer source");
        stockHiveTimers=new LiveStockHiveTimers(world,level,rng,output,dimension);
    }
    public void bindStockConduits(calcite.world.StockFluidFacts facts,LiveBlockPublications out,String dimension){
        if(stockConduits!=null||!facts.stockConduitFactsReady()||!(fluids.random() instanceof StockLevelRandom source))
            throw new IllegalStateException("stock conduit facts/source absent or already bound");
        stockConduits=new LiveStockConduits(world,level,facts,source,out,dimension);
    }
    /** Only the ordinary verified stock world factory selects this owner. */
    public void bindStockTrialSpawners(LiveBlockPublications out,String dimension,java.util.function.BooleanSupplier enabled){
        if(trialSpawners!=null)throw new IllegalStateException("trial spawners already bound");
        trialSpawners=new LiveStockTrialSpawners(world,level,blocks,fluids,enabled,out,dimension);
    }
    void bindStockTrialTrackedResidents(LiveItemEntities items){
        if(trialSpawners!=null)trialSpawners.tracked(uuid->items.trackedTrialZombie(uuid,level::entitiesListed));
    }
    void bindStockTrialDisplay(LiveItemEntities items){
        if(trialSpawners!=null){
            trialSpawners.display(items::stockTrialDisplayReady,items::reserveStockTrialDisplay);
            trialSpawners.rewardItems(items);
        }
    }
    /** Binding is only for the existing ordinary stock factory after the
     * verified named loot owner and dimension generation seed are captured. */
    public void bindStockTrialDispensing(StockBlockLoot loot,java.util.function.LongSupplier seed){
        Objects.requireNonNull(trialSpawners,"stock trial spawner not bound").dispensing(loot,seed);
    }
    public void bindCookedCampfirePublications(LiveBlockPublications output,String dimension){
        stations().cookedCampfireUpdate((pos,state,data)->output.cookedCampfire(dimension,pos,state,data));
    }
    public LiveStockStations stations() {
        return Objects.requireNonNull(stations,"station recipes are not bound");
    }
    /** Bound only by the authenticated ordinary stock-only world factory. */
    public void enableStockFluidSourceRules(){fluids.enableStockSourceRules();}
    void bindStockFluidSourceRules(calcite.world.StockGameRules rules){fluids.bindStockSourceRules(rules);}
    public void bindStockSaplingGrowth(){randomBlocks.bindStockSaplingGrowth();}
    public void bindStockMatureSaplings(calcite.world.StockLiveTreePlan planner){
        var owner=new LiveMatureSapling(world,blocks,planner);randomBlocks.bindStockMatureSaplings(owner);blocks.bindStockTreeMeal(owner);
    }
    public void bindStockPointedGrowth(){if(stockDripstone!=null)stockDripstone.bindPointedGrowth();}
    public void bindStockSulfurSpikes(){if(stockDripstone!=null)stockDripstone.bindSulfurSpikes();}
    public void bindStockColdIcicles(){if(stockDripstone!=null)stockDripstone.bindColdIcicles();}
    public void bindStockCompost(){blocks.bindStockCompost();}
    public void bindStockFlowerPots(){blocks.bindStockFlowerPots();}
    public void bindStockCakeCandles(){blocks.bindStockCakeCandles();}
    public void bindStockScaffolding(){blocks.bindStockScaffolding();}
    public void bindStockCampfireSignal(){blocks.bindStockCampfireSignal(stations());}
    public void bindStockShelfChains(){world.bindStockShelfChains();}
    public void bindStockPlainRails(){world.bindStockPlainRails();}
    public void bindStockDrySulfur(){blocks.bindStockDrySulfur();}
    public void bindStockStatueWeathering(){randomBlocks.bindStockStatueWeathering();}
    public void bindStockPortalShape(){blocks.bindStockPortalShape(level);}
    public LiveBlockUpdates blocks() { return blocks; }
    public calcite.game.FluidCurrents.Blocks currents() { return currents; }

    /** Bind the current weather, sky darkening and entity displacement for random block ticks. */
    private Consumer<BlockPos> soilPushUp;
    boolean residentSoilPushUp(BlockPos pos){
        if(soilPushUp==null)return false;
        soilPushUp.accept(pos);return true;
    }
    public void randomEnvironment(Predicate<BlockPos> rainingAt, IntSupplier skyDarken, Consumer<BlockPos> pushUp) {
        soilPushUp=Objects.requireNonNull(pushUp);
        randomBlocks.environment(rainingAt, skyDarken, pushUp);
        blocks.soilPushUp(pushUp);
    }

    void stockFarmlandRain(java.util.function.BiPredicate<BlockPos,NativeResidentChunkReads.Plan> rain){
        randomBlocks.stockFarmlandRain(rain);
    }

    public void bindNaturalLeafDecay(TicketedStockWorld owner,StockBlockLoot loot){
        randomBlocks.leafDecay((pos,before,next,random)->owner.decayLeaf(pos,before,next,loot,random));
        blocks.naturalPlantRemoval((pos,state,replacement,random)->owner.removeNaturalBlock(pos,state,replacement,loot,random));
    }

    /** The stock dimension type's water_evaporates attribute, independent of lava speed. */
    public void bindNaturalMelting(TicketedStockWorld owner,StockBlockLoot loot,boolean evaporates){
        var thermal=new LiveThermalMelt(level,world,evaporates,
                (pos,state,random)->owner.removeNaturalBlock(pos,state,0,loot,random),blocks::fluidPlaced);
        if(savedVibrationFeedback){
            thermal.iceVibrations(vibrations::thermalIceCandidate);
            thermal.snowReceipt((pos,state,random,after)->owner.removeNaturalSnow(pos,state,loot,random,after),vibrations::thermalSnowMelted);
        }
        randomBlocks.thermalMelt(thermal);
    }

    void bindPrecipitation(StockSpawnSettings climate,int sea,java.util.function.BooleanSupplier raining,IntSupplier maxSnow){
        precipitation=new LivePrecipitation(level,world,fluids,climate,sea,raining,maxSnow);
        precipitation.cauldronVibrations(vibrations::cauldronFilled);
    }
    void stockPrecipitationReads(){precipitation.stockReadReceipts();}
    @Override public void precipitate(int x,int z,RandomGenerator random)throws IOException {
        if(precipitation!=null)precipitation.tick(x,z,random);
    }

    public void randomTick(BlockPos pos, RandomGenerator random) { randomBlocks.tick(pos, random); }
    void vineSpread(java.util.function.BooleanSupplier enabled){randomBlocks.vineSpread(enabled);}

    @Override public void beginTick() throws IOException { world.flush(); }

    private LiveDryLeafPostQueue dryLeafPostQueue;
    /** Existing ordinary verified stock-only world, never managed or replay. */
    public void bindStockDryLeafPostQueue(){
        if(dryLeafPostQueue!=null)throw new IllegalStateException("leaf post queue already bound");
        dryLeafPostQueue=new LiveDryLeafPostQueue(level,world,blocks,codec);
    }
    void beforeDryLeafPostUnpack(BlockPos.ChunkPos chunk,long time,calcite.game.ScheduledBlockTicks blockTicks,
                                 calcite.game.ScheduledBlockTicks fluidTicks)throws IOException{
        if(dryLeafPostQueue!=null)dryLeafPostQueue.beforeUnpack(chunk,time,blockTicks,fluidTicks);
    }

    @Override public void beforeUnpack(BlockPos.ChunkPos chunk) {
        if(jukeboxes!=null)jukeboxes.admit(chunk);
        var full=level.full(new calcite.world.ChunkPos(chunk.x(),chunk.z()));
        if(full.isEmpty()||full.get().document()==null)return;
        var entities=full.get().document().tag().children().get("block_entities");
        if(entities instanceof calcite.wire.NbtCodec.ListTag list)
            for(var tag:list.elements())if(tag instanceof calcite.wire.NbtCodec.CompoundTag entity)
                blocks.resumeBlockEntity(entity);
    }

    @Override public void block(Owned owned) {
        var tick = owned.tick();
        var state = world.state(tick.position());
        if (state.isEmpty()) return;
        String text = registry.commandText(state.getAsInt());
        int bracket = text.indexOf('[');
        String name = bracket < 0 ? text : text.substring(0, bracket);
        if (ids.id(name) == tick.kind()) blocks.tick(tick.kind(), tick.position());
    }
    @Override public void fluid(Owned owned) {
        var tick = owned.tick();
        if (world.state(tick.position()).isEmpty()) return;
        int family = fluidFamily.applyAsInt(tick.kind());
        if (family != 0) calcite.game.FlowingFluid.tick(fluids, family, tick.position());
    }
    @Override public void blockEntities(java.util.Set<BlockPos.ChunkPos> columns) throws IOException {
        if(stations!=null)stations.tick(columns,daylight==null?null:daylight.begin(world.gameTime()),catalysts,vibrations,jukeboxes,blocks.bells,blocks.crafters,trialSpawners,stockBeacons,stockConduits,stockHiveTimers,stockGatewayTimers);
        else {
            blocks.bells.tick(columns);blocks.crafters.tick(columns);
            if(daylight!=null)daylight.tick(columns,world.gameTime());
            vibrations.tick(columns);
            catalysts.tick(columns);
            if(jukeboxes!=null)jukeboxes.tick(columns);
        }
    }
    boolean groupsPeriodicQueueRegion(){return world.stablePassiveSupport()&&level.groupsPeriodicQueueRegion();}
    boolean groupsMixedRosterTerrain(SavedWorldStart.MixedPlayerRoster roster){return world.stablePassiveSupport()&&level.groupsMixedRosterTerrain(roster);}
    java.util.Optional<TicketedStockChunks.PeriodicTerrain> stageMixedTerrain(java.util.List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,
            int remainingRows,long remainingBytes,SavedWorldStart.MixedPlayerRoster roster)throws IOException{
        return level.stageMixedTerrain(snapshots,time,codec,remainingRows,remainingBytes,blocks::unloadBlockEntities,roster);
    }
    java.util.Optional<TicketedStockChunks.PeriodicTerrain> stagePeriodicTerrain(java.util.List<TicketedStockSimulation.QueueSnapshot> snapshots,long time,
            int remainingRows,long remainingBytes)throws IOException{
        return level.stagePeriodicTerrain(snapshots,time,codec,remainingRows,remainingBytes,blocks::unloadBlockEntities);
    }
    void checkpointQueueRegions(java.util.List<TicketedStockSimulation.QueueSnapshot> snapshots,long time)throws IOException{
        if(!world.stablePassiveSupport())throw new IOException("periodic tick batch has pending live terrain publications");
        level.checkpointQueueRegions(snapshots,time,codec,blocks::unloadBlockEntities);
    }
    @Override public void save(BlockPos.ChunkPos chunk, SavedChunkTicks.Queues queues, long gameTime) throws IOException {
        world.saveTicks(chunk, queues, gameTime, codec);
        blocks.unloadBlockEntities(chunk);
    }
    @Override public void released(BlockPos.ChunkPos chunk){vibrations.unload(chunk);if(jukeboxes!=null)jukeboxes.unload(chunk);if(trialSpawners!=null)trialSpawners.unload(chunk);if(stockBeacons!=null)stockBeacons.unload(chunk);if(stockConduits!=null)stockConduits.unload(chunk);if(stockGatewayTimers!=null)stockGatewayTimers.unload(chunk);}
}
