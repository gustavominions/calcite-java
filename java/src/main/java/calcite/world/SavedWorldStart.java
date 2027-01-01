package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.runtime.TicketedStockChunks.SavedRead;

import calcite.game.*;
import calcite.pack.ServerDataPacks;
import calcite.pack.ServerBiomeBindings;
import calcite.pack.ServerDimensionTypes;
import calcite.pack.ServerRegistryEntries;
import calcite.runtime.BoundedPlayTranscript;
import calcite.runtime.JoinWirePrefix;
import calcite.runtime.PinnedJoinWire;
import calcite.runtime.PlayerPlacement;
import calcite.runtime.PlayPlayerStatus;
import calcite.runtime.PlaySavedRealmTransfer;
import calcite.runtime.PlayerChunkView;
import calcite.runtime.PlayRegistryResume;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedLocalService.ClockSavePermit;
import calcite.runtime.PreparedFreshRecipeBook;
import calcite.runtime.PreparedSavedRecipeBook;
import calcite.runtime.SavedPlayerPosition;
import calcite.runtime.SavedDistanceOwner;
import calcite.runtime.PlayerProgressFiles;
import calcite.runtime.PlayerStatisticsFiles;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.PushbackInputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.channels.NonReadableChannelException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.concurrent.atomic.AtomicReference;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * Bounded startup of an existing, current-version vanilla saved world. Call open/prepare on a
 * storage lane, then use the detached player's placement and metadata on the world coordinator.
 * Does not generate chunks, start a listener or implicitly write saves. Entity ownership is an explicit opt-in.
 */
public final class SavedWorldStart implements AutoCloseable {
    /** Minted only after all selected physical MCA before-images,
     * write preflights and permits have passed on the actual worker. */
    static final class QueueJournalReady implements StockWorldRescue.OrdinarySpatialReady {
        private final StockWorldRescue.OrdinarySpatialCapture source;
        private QueueJournalReady(StockWorldRescue.OrdinarySpatialCapture source){this.source=source;}
        public StockWorldRescue.OrdinarySpatialCapture source(){return source;}
    }
    private static final String OVERWORLD="minecraft:overworld", NETHER="minecraft:the_nether", END="minecraft:the_end";
    private static final int WORLD_EDGE=29_999_984, MAX_SEARCH_RADIUS=16, MAX_PREPARED_WIRE_BYTES=32<<20;
    private static final List<String> VANILLA_DIMS=List.of(OVERWORLD,NETHER,END);
    private static final byte[] LOCK_MARKER={(byte)0xe2,(byte)0x98,(byte)0x83};
    private final Path root;
    private SavedTemplateGeometry savedTemplateGeometry;
    private final FileChannel lockFile;
    private final FileLock lock;
    private volatile LevelData level;
    private final ServerDataPacks dataPacks;
    private volatile ServerBiomeBindings biomeBindings;
    private final ServerDimensionTypes dimensionTypes;
    private final CompoundTag rules;
    private final PlayerSaveFiles players;
    private final calcite.runtime.RegionCounters.Seeds playerEntitySeeds=new calcite.runtime.RegionCounters.Seeds(null,0);
    private final boolean poseContinuity,editableContinuity;
    private volatile boolean ticketedBootstrap;
    private boolean declaredRegistryPresent,ordinaryRegistryUsed;
    private DeclaredBlockStorage declaredBlockStorage;
    // Separate from the world I/O monitor: an occupied UUID can be refused even while a write blocks.
    private final Map<UUID,PlayerSession> playerSessions=new HashMap<>();
    // Same small reservation monitor, never the filesystem monitor. The lists
    // contain at most one resident checkpoint and one later departing family.
    private final Map<UUID,ArrayList<PendingPlayerSave>> pendingPlayerSaves=new HashMap<>();
    private long pendingPlayerSequence;
    // Reservation monitor: lease retirement must never strand an accepted write.
    private boolean closingPlayerWrites;
    private final Map<UUID,PendingReconnect> pendingReconnects=new HashMap<>();
    private final Set<UUID> failedPlayerMigrations=new HashSet<>();
    private final Set<UUID> failedPlayerSessions=new HashSet<>();
    private static final int MAX_PLAYER_SESSIONS=4096;
    private final List<Realm> realms;
    private final PlayJoinPackets.Difficulty difficulty;
    private final List<PinnedJoinWire.NamedClock> clocks;
    private final CompoundTag rawClocks;
    private final boolean advanceTime;
    private final Map<String,PreparedWorldBorder> borders;
    private MovementShapeCatalog movementShapes;
    private final int searchRadius;
    private final boolean reducedDebug, immediateRespawn, limitedCrafting, keepInventory;
    private volatile boolean closed;
    private ManagedProviderSaveQueue managedProviderQueue;
    private volatile SaveWriteUncertain uncertainSave;
    // Exact ordinary journal-before-terrain failure. The global world fence
    // remains in place; only previously queued independent player families
    // may drain against this same still-healthy rescue lease.
    private record IsolatedTerrainFailure(SaveWriteUncertain fence,StockWorldRescue journal,StockWorldRescue.TerrainBatchReceipt receipt) {}
    private IsolatedTerrainFailure isolatedTerrainFailure;
    private record LocalTerrainBefore(long through,OrdinaryTerrainBeforeImage image){}
    private record LocalTerrainFailure(SaveWriteUncertain fence,LocalTerrainBefore before){}
    private LocalTerrainFailure localTerrainFailure;

    private boolean coalesceOrdinaryRegionSync;
    enum OrdinaryRegionFencePhase { JOURNALED, WRITTEN, SYNCED }
    @FunctionalInterface interface OrdinaryRegionFenceWitness {
        void observe(OrdinaryRegionFencePhase phase,AnvilRegionFile held)throws IOException;
    }
    // Package-private witness for deterministic physical interrupted-save tests;
    // the normal running server neither installs nor exposes a callback.
    private OrdinaryRegionFenceWitness ordinaryRegionFenceWitness;

    private boolean initializingStockSpawn;
    private WorldTimeFiles.FreshChestSequenceSource initialChestSequenceSource;
    private VoidChunkFrontier voidFrontier;
    private final Set<String> stockStorageOpened=new HashSet<>();
    private final Map<StockRegionInbox.Region,TicketedStockChunks.Storage.RegionWrite> stagedStockRegions=new LinkedHashMap<>();
    private final Set<TicketedStockChunks.Storage.RegionSave> awaitingStockRegionResults=new HashSet<>();
    final StockRegionInbox stockRegionInbox=new StockRegionInbox(); // one world lease's internal I/O lane
    /** CAL-2257: a read-only coherent observation of this world's actual
     * accepted region I/O. Never acquire the world or inbox monitor. */
    public record RegionWaitCounts(int queuedWrites,int queuedReads,boolean writing,boolean reading){
        public int total(){return queuedWrites+queuedReads+(writing||reading?1:0);}
    }
    public RegionWaitCounts regionWaitCounts(){return stockRegionInbox.diagnostic();}
    public record DimensionRegionWait(String dimension,RegionWaitCounts counts){}
    public record RegionWaitDetails(RegionWaitCounts total,List<DimensionRegionWait> dimensions){
        public RegionWaitDetails{dimensions=List.copyOf(dimensions);}
    }
    public RegionWaitDetails regionWaitDetails(){return stockRegionInbox.diagnosticDetails();}
    private volatile long regionReceiptCut;
    private void publishRegionReceiptCut(){regionReceiptCut=stagedStockRegions.size()|((long)awaitingStockRegionResults.size()<<8);}
    public record RegionReceiptWait(int staged,int uncollectedResults){}
    public RegionReceiptWait regionReceiptWait(){
        long cut=regionReceiptCut;return new RegionReceiptWait((int)(cut&255),(int)(cut>>>8));
    }
    /** POI files are synchronously repaired by this actual lease owner,
     * not by separate POI threads. Expose the current remaining batch. */
    public record PoiWait(String dimension,int remaining){}
    private volatile PoiWait poiWait;
    public PoiWait poiWait(){return poiWait;}
    private <T> T ordinaryRegionRead(String dimension,ChunkPos at,StockRegionInbox.Read<T> operation)throws IOException {
        return ordinaryRegionRead(new StockRegionInbox.Region(dimension,at.regionX(),at.regionZ()),operation);
    }
    private <T> T ordinaryRegionRead(StockRegionInbox.ReadScope scope,StockRegionInbox.Read<T> operation)throws IOException {
        awaitTerrainScope(scope);
        // Nested operations already own the physical lock and cannot wait on the lane.
        if(Thread.holdsLock(this))return operation.run();
        var pending=stockRegionInbox.askWithin(scope,operation);
        return pending==null?operation.run():pending.await();
    }
    /** Clean refusal before journal/region writes; serial per-slot CAS can still save eligible members. */
    private static final class SupersededStockRegion extends IOException {
        SupersededStockRegion(String message){super(message);}
    }
    private record StockBootstrap(calcite.runtime.TicketedStockChunks.Generate generation,
            calcite.runtime.TicketedStockChunks.Storage storage, SavedChunkTicks ticks, boolean sky,
            java.util.function.LongSupplier time) {}
    private final Map<String,StockBootstrap> stockBootstraps=new HashMap<>();
    private final Map<String,ItemEntityAnvil> stockEntityStores=new HashMap<>();
    private final Map<String,LinkedHashMap<ChunkPos,StockPoiUpdates.Plan>> pendingStockPois=new LinkedHashMap<>();
    private StockClockSave stockClockSave;
    private calcite.runtime.StockMapScaling stockMapScaling;
    private StockMapStore stockMapStore;
    private StockCommandStorage stockCommandStorage;
    private StockScoreboardSave stockScoreboardSave;
    private StockInitialScoreboardSave ordinaryInitialScoreOwner;
    private StockRandomSequenceSave ordinaryRandomSequenceOwner;
    private StockFunctionSchedule ordinaryScheduleOwner;
    private StockStopwatchSave ordinaryStopwatchOwner;
    private StockWanderingTraderSave ordinaryTraderOwner;
    private StockPlainBossSave ordinaryPlainBossOwner;
    private final Map<String,StockEmptyRaidSave> ordinaryEmptyRaidOwners=new LinkedHashMap<>();
    private volatile StockWorldRescue rescue;
    private FirstLevelOwner firstLevel; // established before this world lease escapes open()
    private record RescueSetup(Path directory,String level,long maxBytes,ManagedRealmPartialChunks.JournalBinding managed) {
        RescueSetup(Path directory,String level,long maxBytes){this(directory,level,maxBytes,null);}
    }

    /** A save reached publication, so the disk may contain only some of its changes. */
    public static final class SaveWriteUncertain extends IOException {
        private static final long serialVersionUID=1L;
        public enum Part { TERRAIN, ENTITIES, POI, PLAYER, WORLD_TIME, CHUNK_TICKETS, MAP_DATA, COMMAND_STORAGE, SCOREBOARD, STOPWATCHES, TRADER_DATA, EMPTY_RAIDS, PLAIN_BOSS_DATA }
        private final Part part;

        private SaveWriteUncertain(Part part,Throwable cause){
            super(switch(part){
                case TERRAIN -> "terrain write may be partial; inspect the save before reopening";
                case ENTITIES -> "entity write may be partial; inspect the save before reopening";
                case POI -> "POI write may be partial; inspect the save before reopening";
                case PLAYER -> "player write may be partial and terrain may already be saved; inspect the save before reopening";
                case WORLD_TIME -> "world time write may be partial; inspect level.dat and world clocks before reopening";
                case CHUNK_TICKETS -> "chunk ticket write may be partial; inspect chunk_tickets.dat before reopening";
                case MAP_DATA -> "map index or map write may be partial; inspect or recover saved maps before reopening";
                case COMMAND_STORAGE -> "command storage write may be partial; inspect or recover saved data before reopening";
                case SCOREBOARD -> "scoreboard write may be partial; inspect or recover saved scoreboard before reopening";
                case STOPWATCHES -> "stopwatch write may be partial; inspect or recover saved stopwatches before reopening";
                case TRADER_DATA -> "wandering trader data write may be partial; inspect or recover the saved data before reopening";
                case EMPTY_RAIDS -> "empty raids data write may be partial; inspect or recover the dimension saved data before reopening";
                case PLAIN_BOSS_DATA -> "plaintext boss data write may be partial; inspect or recover the saved data before reopening";
            },cause);
            this.part=part;
        }
        public Part part(){return part;}
    }

    public record Realm(String name,String type,SavedChunkFeed.Dimension bounds,boolean ceiling,boolean flat,int seaLevel) {}
    public record Preflight(String spawnDimension,int dimensions,int spawnColumns,long preparedBytes) {}
    private record Column(SavedChunkFeed.LoadedChunk loaded,ChunkPacket packet) {
        WorldChunk terrain(){return loaded.world();}
    }
    private enum AnchorStage { FRESH, RAW_LEASE, LIVE, DRAINED, WRITTEN }
    private record AnchorLease(AnchorStage stage,WorldRespawn installed) {}
    private final AtomicReference<AnchorLease> netherAnchor=new AtomicReference<>(new AnchorLease(AnchorStage.FRESH,null));
    private record LoadedColumns(Map<ChunkPos,Column> columns,byte[] packetDigest,long wireBytes,OrdinaryOrbAnvil orb) {}

    /** Explicit startup effects: the exclusive session.lock is marked; no saved data is rewritten. */
    public static SavedWorldStart open(Path path)throws IOException {
        return open(path,false,false);
    }

    /** Explicit opt-in to serialized, verified player pose admission and writeback; still no listener. */
    public static SavedWorldStart openWithPlayerPoseContinuity(Path path)throws IOException {
        return open(path,true,false);
    }

    /**
     * Separate explicit declared-world startup. The trusted epoch is consumed
     * first, verified against the exact existing marker under the exclusive
     * session lock, and bound before exposing pose-capable world ownership.
     * No stock migrations, first-level writes, rescue/generation or ordinary
     * player admission are enabled. The original ordinary marker guard is
     * retained verbatim in every pre-existing open() route.
     */
    public static DeclaredStartup openDeclaredForStockPoseStartup(Path path,
            calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws IOException{
        var claimed=Objects.requireNonNull(epoch).claim();
        FileChannel channel=null;SavedWorldStart world=null;boolean accepted=false;
        try{
            Path root=Objects.requireNonNull(path).toAbsolutePath().normalize();
            for(Path p=root;p!=null;p=p.getParent())requireDirectory(p,false);
            OfflineWorldRecovery.requireFinishedCopy(root);
            var lockPath=root.resolve("session.lock");
            // A declared restart is a prepared initialized world, not a
            // new-world or missing-lock bootstrap. No lock file is created
            // while proving the identity of this epoch.
            requireRegularLock(lockPath);knownSingleLink(lockPath);
            channel=FileChannel.open(lockPath,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            FileLock held;
            try{held=channel.tryLock();}
            catch(OverlappingFileLockException conflict){throw new IOException("world session.lock is already held",conflict);}
            if(held==null)throw new IOException("world session.lock is already held");
            StorageProviderPin.requireAnvil(root);
            DeclaredBlockStorage.checkStartupEpoch(root,claimed);
            DeclaredCoupledIntent.refusePending(root);
            WorldMetadataMigration.open(root,true);
            world=new SavedWorldStart(root,channel,held,true,false,false);
            var storage=world.bindDeclaredBlockStorage(claimed,true);
            markExclusiveLock(lockPath,channel,false);
            var result=new DeclaredStartup(world,storage);accepted=true;return result;
        }catch(IOException|RuntimeException failed){
            if(world!=null){
                try{if(world.declaredBlockStorage!=null)world.declaredBlockStorage.close();world.close();}
                catch(IOException|RuntimeException close){failed.addSuppressed(close);}
            }
            if(channel!=null)try{channel.close();}catch(IOException close){failed.addSuppressed(close);}
            throw failed;
        }finally{if(!accepted)claimed.close();}
    }

    /** Only an entirely unpublished coupled intent can be aborted under
     * a new exact local epoch and exclusive lock. A torn or changed family
     * stays fenced, not guessed or silently rolled back. */
    public static void abortUnpublishedDeclaredSurvivalIntent(Path path,
            calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws IOException{
        resolveDeclaredSurvivalIntent(path,epoch,false,ignored->{});
    }
    /** Explicit local owner roll-forward, never an ordinary startup bypass. */
    public static void recoverDeclaredSurvivalIntent(Path path,
            calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws IOException{
        recoverDeclaredSurvivalIntent(path,epoch,ignored->{});
    }
    static void recoverDeclaredSurvivalIntent(Path path,calcite.plugin.CalciteV1Registry.BlockEpoch epoch,
            DeclaredCoupledIntent.RecoveryWitness witness)throws IOException{
        resolveDeclaredSurvivalIntent(path,epoch,true,witness);
    }
    private static void resolveDeclaredSurvivalIntent(Path path,calcite.plugin.CalciteV1Registry.BlockEpoch epoch,
            boolean rollForward,DeclaredCoupledIntent.RecoveryWitness witness)throws IOException{
        try(var claimed=Objects.requireNonNull(epoch).claim()){
            Path root=Objects.requireNonNull(path).toAbsolutePath().normalize();
            for(Path p=root;p!=null;p=p.getParent())requireDirectory(p,false);
            var lockPath=root.resolve("session.lock");requireRegularLock(lockPath);knownSingleLink(lockPath);
            try(var channel=FileChannel.open(lockPath,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                FileLock held;
                try{held=channel.tryLock();}
                catch(OverlappingFileLockException conflict){throw new IOException("world session.lock is already held",conflict);}
                if(held==null)throw new IOException("world session.lock is already held");
                try(held){
                    StorageProviderPin.requireAnvil(root);
                    var region=root;for(String part:List.of("dimensions","minecraft","overworld","region")){
                        region=region.resolve(part);requireDirectory(region,true);
                    }
                    var player=root;for(String part:List.of("players","data")){player=player.resolve(part);requireDirectory(player,true);}
                    if(rollForward){
                        WorldMetadataMigration.open(root,true);
                        var metadata=LevelDatFile.readCurrent(root);
                        var packs=ServerDataPacks.open(root,metadata.packs(),metadata.features());
                        if(!metadata.initialized()||metadata.features()!=LevelData.VANILLA_FEATURES||packs.hasWorldChanges()
                                ||!packs.enabled().equals(List.of("vanilla")))
                            throw new IOException("declared coupled recovery requires initialized pinned stock metadata");
                        DeclaredBlockStorage.rollForwardSurvival(root,region,player,claimed,metadata.gameType(),witness);
                    }else DeclaredBlockStorage.abortUnpublishedSurvival(root,region,player,claimed);
                }
            }
        }
    }

    /**
     * Owns the declared epoch from startup, including explicit local
     * current-version pose-source reservations. A source is a read-only
     * checkpoint candidate and cannot publish a player save or admit a
     * connection. Normal verified gameplay/close receipts remain required
     * before a future owner may commit a changed pose.
     */
    public static final class DeclaredStartup implements AutoCloseable {
        private final Thread owner=Thread.currentThread();
        private final SavedWorldStart world;
        private final DeclaredBlockStorage storage;
        private final Map<UUID,PoseSource> sources=new HashMap<>();
        private boolean closed;
        private DeclaredStartup(SavedWorldStart world,DeclaredBlockStorage storage){this.world=world;this.storage=storage;}
        private void active()throws IOException{
            if(Thread.currentThread()!=owner||closed)throw new IOException("declared startup owner retired or foreign");
            storage.checkStartupOwner();
        }
        public DeclaredBlockStorage storage()throws IOException{active();return storage;}
        public final class PoseSource implements AutoCloseable {
            private final UUID player;
            private final calcite.runtime.TicketedStockWorld.DeclaredTerrain terrain;
            private final SavedPlayerPosition pose;
            private DeclaredBlockStorage.TicketedColumn.PoseCut terrainCut;
            private PlayerSaveFiles.CheckpointSource before;
            private PlayerSaveFiles.PreparedCheckpoint candidate;
            private CompoundTag data;
            private LoginConfigurationSession.VerifiedPreparation preparation;
            private LoginConfigurationSession.VerifiedFinish admitted;
            private boolean released,committed;
            private PoseSource(UUID player,calcite.runtime.TicketedStockWorld.DeclaredTerrain terrain,
                    SavedPlayerPosition pose,DeclaredBlockStorage.TicketedColumn.PoseCut terrainCut,
                    PlayerSaveFiles.CheckpointSource before,PlayerSaveFiles.PreparedCheckpoint candidate,CompoundTag data){
                this.player=player;this.terrain=terrain;this.pose=pose;this.terrainCut=terrainCut;this.before=before;this.candidate=candidate;this.data=data;
            }
            public UUID player(){return player;}
            public SavedPlayerPosition pose(){return pose;}
            /** Same actual held physical terrain plus both exact player file
             * images, on the explicit early epoch's owner thread. */
            public void verify()throws IOException{
                active();if(released||committed||sources.get(player)!=this)throw new IOException("retired declared pose source");
                terrain.verifySavedPose(storage,pose,terrainCut);world.players.verifyCheckpoint(before);
            }
            /** Future normal admission must use the actual verifier-bound ACK,
             * not an externally constructed Result or a claimed UUID. This
             * check alone never admits or persists the player. */
            public void verifyFor(LoginConfigurationSession.VerifiedFinish finish)throws IOException{
                verify();Objects.requireNonNull(finish);
                if(!player.equals(finish.preparation().result().profile().id())||!player.equals(finish.result().profile().id())
                        ||finish.result().forwardedAddress().isPresent())
                    throw new IOException("declared pose source does not match verified direct peer");
            }
            public boolean usesTerrain(calcite.runtime.TicketedStockWorld.DeclaredTerrain owner){return terrain==owner;}
            public record StockPresentation(int selected,calcite.wire.PlayContainerPackets.ContentUpdate<calcite.wire.ScalarItemStacks.Stack> inventory){}
            /** Capture the saved ordinary inventory without exposing an edit
             * owner. Only an ordinary stationary Survival source is supported;
             * stateful effects, vehicles, flight and nonzero saved motion refuse. */
            public StockPresentation presentation()throws IOException{return presentation(false);}
            public StockPresentation presentation(boolean creativePlacement)throws IOException{
                verify();var f=data.children();
                int mode=integer(f.get("playerGameType"),world.level.gameType());
                if(mode!=(creativePlacement?1:0)||f.containsKey("RootVehicle")||f.containsKey("SleepingX")||f.containsKey("SleepingY")||f.containsKey("SleepingZ")
                        ||integer(f.get("PortalCooldown"),0)!=0)
                    throw new IOException("declared local pose session requires stationary survival");
                for(String name:List.of("active_effects","ActiveEffects"))
                    if(f.containsKey(name)&&(!(f.get(name) instanceof ListTag list)||!list.elements().isEmpty()))
                        throw new IOException("declared local pose effects unavailable");
                var motion=f.get("Motion");
                if(motion!=null&&(!(motion instanceof ListTag list)||list.elements().size()!=3||
                        list.elements().stream().anyMatch(v->{var n=BlockEntitySaveOracle.number(v);return n==null||n.doubleValue()!=0;})))
                    throw new IOException("declared local pose source has nonzero motion");
                if(f.get("abilities") instanceof CompoundTag abilities&&(flag(abilities.children().get("flying"),false)
                        ||!creativePlacement&&(flag(abilities.children().get("mayfly"),false)||flag(abilities.children().get("instabuild"),false))))
                    throw new IOException("declared local pose abilities unavailable");
                var health=BlockEntitySaveOracle.number(f.get("Health"));
                if(health!=null&&(!Double.isFinite(health.doubleValue())||health.doubleValue()<=0))
                    throw new IOException("declared local pose source not alive");
                int selected=integer(f.get("SelectedItemSlot"),0);
                if(selected<0||selected>8)throw new IOException("declared saved slot invalid");
                var inventory=world.players.stockInventory().restore(data);
                var slots=new ArrayList<calcite.wire.ScalarItemStacks.Stack>(46);
                for(int i=0;i<46;i++)slots.add(inventory.menuSlot(i));
                return new StockPresentation(selected,new calcite.wire.PlayContainerPackets.ContentUpdate<>(0,0,slots,null));
            }
            /** Actual ordinary selected-stack consumption on the existing
             * stock inventory owner, encoded against the exact saved
             * primary/backup. This is a provisional two-family candidate;
             * it never publishes or assigns a live player's inventory. */
            public PlayerSaveFiles.CoupledImages stageSurvivalConsumption(calcite.wire.ScalarItemStacks.Stack expected)throws IOException{
                verify();var saved=presentation(false);
                var inventory=new calcite.runtime.StockPlayInventoryOwner(data,saved.selected(),()->true);
                if(!inventory.consumeHeld(expected))throw new IOException("coupled selected stack changed");
                var next=world.players.stockInventory().write(data,inventory.inventory(),inventory.selected());
                return world.players.prepareCoupledImages(before,next);
            }
            public PlayerSaveFiles.CoupledImages stageSurvivalDirtBreak()throws IOException{
                verify();var saved=presentation(false);
                if(saved.inventory().slots().get(36+saved.selected())!=null)
                    throw new IOException("coupled dirt break requires the empty selected hand");
                return world.players.prepareCoupledDirtBreak(before,data,world.level.gameType());
            }
            public PlayerSaveFiles.CoupledImages stageSurvivalStoneBreak()throws IOException{
                verify();presentation(false);
                return world.players.prepareCoupledStoneBreak(before,data,world.level.gameType());
            }
            public PlayerSaveFiles.CoupledImages stageSurvivalDirtPickup()throws IOException{
                verify();presentation(false);
                return world.players.prepareCoupledDirtPickup(before,data,world.level.gameType());
            }
            public PlayerSaveFiles.CoupledImages stageSurvivalCobblePickup()throws IOException{
                verify();presentation(false);
                return world.players.prepareCoupledCobblePickup(before,data,world.level.gameType());
            }
            public int selectRecoveredCobble(LoginConfigurationSession.VerifiedFinish finish,byte[] packet,
                    calcite.game.AuthoritativeMovement.Snapshot motion)throws IOException{
                verifyAdmitted(finish);return PlayerSaveFiles.selectRecoveredCobble(data,packet,motion);
            }
            public PlayerSaveFiles.CoupledImages stageRecoveredCobblePlacement(int selected)throws IOException{
                verify();presentation(false);
                return world.players.prepareRecoveredCobblePlacement(before,data,selected,world.level.gameType());
            }
            public PlayerSaveFiles.CoupledImages stageSurvivalHarvestPickup(DeclaredStockHarvest family)throws IOException{
                verify();presentation(false);return world.players.prepareCoupledHarvestPickup(before,data,world.level.gameType(),family);
            }
            public int selectRecoveredHarvest(LoginConfigurationSession.VerifiedFinish finish,byte[] packet,
                    calcite.game.AuthoritativeMovement.Snapshot motion,DeclaredStockHarvest family)throws IOException{
                verifyAdmitted(finish);return PlayerSaveFiles.selectRecoveredHarvest(data,packet,motion,family);
            }
            public PlayerSaveFiles.CoupledImages stageRecoveredHarvestPlacement(int selected,DeclaredStockHarvest family)throws IOException{
                verify();presentation(false);return world.players.prepareRecoveredHarvestPlacement(before,data,selected,world.level.gameType(),family);
            }
            /** Actual direct verifier preparation and CONFIG ACK, each used
             * once, with this exact local UUID and retained physical sources. */
            public void bindVerifiedPreparation(LoginConfigurationSession.VerifiedPreparation proof)throws IOException{
                verify();Objects.requireNonNull(proof);
                if(preparation!=null||!player.equals(proof.result().profile().id())||proof.result().forwardedAddress().isPresent())
                    throw new IOException("foreign or repeated declared pose preparation");
                preparation=proof;
            }
            public void bindVerifiedFinish(LoginConfigurationSession.VerifiedFinish finish)throws IOException{
                verifyFor(finish);
                if(preparation==null||finish.preparation()!=preparation||admitted!=null)
                    throw new IOException("foreign or repeated declared pose finish");
                admitted=finish;
            }
            public void verifyAdmitted(LoginConfigurationSession.VerifiedFinish finish)throws IOException{
                if(finish==null||admitted!=finish)throw new IOException("declared pose is not the admitted local session");
                verifyFor(finish);
            }
            /** Rebind the otherwise immutable pose terrain cut only through
             * a successful actual creative ordinary action whose actor and
             * prior source were verified before physical publication. No
             * inventory consumption, arbitrary refresh or new permission. */
            public void acceptOrdinaryPlacement(calcite.runtime.TicketedStockWorld.DeclaredTerrain.PlacementReceipt receipt)throws IOException{
                active();
                if(released||committed||sources.get(player)!=this||admitted==null)
                    throw new IOException("declared placement lacks its admitted pose owner");
                world.players.verifyCheckpoint(before);
                terrainCut=Objects.requireNonNull(receipt).take(this,admitted);
                verifyAdmitted(admitted);
            }
            /** Rebase only from the same authenticated actor's exact
             * completed coupled terrain and selected-stock consumption. */
            public StockPresentation acceptSurvivalPlacement(calcite.runtime.TicketedStockWorld.DeclaredTerrain.PlacementReceipt receipt)throws IOException{
                active();
                var cut=Objects.requireNonNull(receipt).takeSurvival(this,admitted);var images=cut.inventory();
                if(released||committed||sources.get(player)!=this||admitted==null||!player.equals(images.player())
                        ||world.players.coupledPhase(images)!=PlayerSaveFiles.CoupledPhase.AFTER)
                    throw new IOException("declared Survival placement lacks exact admitted durable player pair");
                var next=world.players.captureCheckpoint(player);
                var nextData=next.current().orElseThrow(()->new IOException("coupled player primary missing"));
                var nextCandidate=PlayerSaveFiles.prepareCheckpoint(next.source(),nextData);
                if(!Arrays.equals(nextCandidate.bytes(),images.next()))throw new IOException("coupled player checkpoint differs");
                terrainCut=cut.terrain();
                before=next.source();data=nextData;candidate=nextCandidate;
                verifyAdmitted(admitted);return presentation(false);
            }
            /** Only the opaque actual actor's clean departing receipt can
             * publish. The exact player primary/backup and typed FULL are
             * revalidated before the ordinary durable checkpoint writer. */
            public void commitVerifiedDeparture(calcite.runtime.TicketedStockWorld.DeclaredTerrain.PoseDeparture departure)throws IOException{
                verifyAdmitted(admitted);
                var finalPose=Objects.requireNonNull(departure).take(this,admitted);
                terrain.verifyDeparturePose(this,finalPose);
                var next=PlayerSaveFiles.withPose(data,OVERWORLD,finalPose.position().orElseThrow(),finalPose.rotation().orElseThrow());
                var ready=PlayerSaveFiles.prepareCheckpoint(before,next);
                var writer=new PlayerSaveFiles(world.directory("players/data",true),Clock.systemUTC());
                boolean[] begun={false};
                try{
                    var published=writer.publishCheckpoint(ready,()->{verifyAdmitted(admitted);terrain.verifyDeparturePose(this,finalPose);begun[0]=true;});
                    writer.verifyCheckpoint(published);committed=true;
                }catch(IOException|RuntimeException failure){
                    if(begun[0]){
                        var fence=new SaveWriteUncertain(SaveWriteUncertain.Part.PLAYER,failure);world.uncertainSave=fence;throw fence;
                    }
                    if(failure instanceof IOException io)throw io;throw new IOException("declared local pose checkpoint refused",failure);
                }
            }
            public byte[] unchangedCheckpointCandidate()throws IOException{verify();return candidate.bytes();}
            @Override public void close(){
                if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign declared pose owner");
                if(released)return;
                if(sources.remove(player)!=this)throw new IllegalStateException("unknown declared pose source");
                released=true;
            }
        }
        /** Reserve an explicit trusted local existing pose source after its
         * real typed/stock FULL is owned. No new/old/corrupt player migration,
         * no unverified general PlayerSession, no save writer. */
        public PoseSource capturePoseSource(UUID approved,calcite.runtime.TicketedStockWorld.DeclaredTerrain terrain)throws IOException{
            active();Objects.requireNonNull(approved);Objects.requireNonNull(terrain);
            if(sources.size()>=32||sources.containsKey(approved))throw new IOException("declared pose source occupied");
            var capture=world.players.captureCheckpoint(approved);
            var data=capture.current().orElseThrow(()->new IOException("declared pose source requires an existing current player"));
            var pose=SavedPlayerPosition.read(data);
            var terrainCut=terrain.captureSavedPose(storage,pose);
            var candidate=PlayerSaveFiles.prepareCheckpoint(capture.source(),data);
            world.players.verifyCheckpoint(capture.source());
            var result=new PoseSource(approved,terrain,pose,terrainCut,capture.source(),candidate,data);
            sources.put(approved,result);return result;
        }
        @Override public void close()throws IOException{
            if(Thread.currentThread()!=owner)throw new IOException("foreign declared startup owner");
            if(closed)return;
            if(!sources.isEmpty())throw new IOException("declared pose sources must release before startup owner");
            storage.close();closed=true;world.close();
        }
    }

    /** Exclusive stock startup may initialize an unfinished world before admitting players. */
    public static SavedWorldStart openForStockStartup(Path path,Path journal,String journalLevel,long maxBytes)throws IOException {
        return open(path,true,false,false,journal==null?null:new RescueSetup(journal,journalLevel,maxBytes),true);
    }

    /** Current initialized ordinary cold service startup. The first writer
     * is queued explicitly after admission-independent startup validation;
     * private creation, migrations and other open routes keep their behavior. */
    public static SavedWorldStart openForReopenedStockStartup(Path path,Path journal,String journalLevel,long maxBytes,
            long lastPlayed)throws IOException {
        return open(path,true,false,false,journal==null?null:new RescueSetup(journal,journalLevel,maxBytes),true,true,lastPlayed);
    }

    private final class FirstLevelOwner {
        private final WorldTimeFiles.FirstLevelPlan plan;
        private final StockWorldRescue.Recovered recovered;
        private volatile java.util.concurrent.FutureTask<Void> task;
        private volatile boolean ready;
        private FirstLevelOwner(WorldTimeFiles.FirstLevelPlan plan,StockWorldRescue.Recovered recovered){
            this.plan=plan;this.recovered=recovered;
        }
        private void write()throws IOException{
            active(); // The enclosing close waits for this task before ending the lease.
            boolean[] begun={false};String namedLevel;
            try{namedLevel=plan.publish(()->begun[0]=true);level=plan.nextMetadata();}
            catch(IOException failed){
                if(begun[0]){
                    var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.WORLD_TIME,failed);
                    uncertainSave=uncertain;throw uncertain;
                }
                // Native failure fallback can continue on the exact prior
                // level. An ambiguous or partly published source is not a fallback.
                try{plan.verifyOriginal();namedLevel=plan.originalDigest();}
                catch(IOException changed){failed.addSuppressed(changed);throw failed;}
                System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.WARNING,
                        "Initial level.dat write refused; keeping the verified previous level",failed);
            }catch(RuntimeException failed){
                if(begun[0]){
                    var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.WORLD_TIME,failed);
                    uncertainSave=uncertain;throw uncertain;
                }
                throw failed;
            }
            // Journal identity comes from the physical image after the
            // successful first write (or exact old-image refusal).
            if(recovered!=null)rescue=recovered.start(namedLevel);
            ready=true;
        }
    }

    /** Actual first task of the ordinary service's serial storage lane. */
    public synchronized boolean enqueueStockFirstLevel(java.util.concurrent.ExecutorService lane)throws IOException{
        Objects.requireNonNull(lane);active();
        var first=firstLevel;
        if(first==null)return false;
        if(first.task!=null)throw new IOException("stock first level already handed off");
        var task=new java.util.concurrent.FutureTask<Void>(()->{first.write();return null;});
        first.task=task;
        try{lane.execute(task);}
        catch(java.util.concurrent.RejectedExecutionException refused){
            first.task=null;throw new IOException("stock first level storage lane refused",refused);
        }
        return true;
    }

    private void awaitStockFirstLevel()throws IOException{
        var first=firstLevel;
        if(first==null||first.ready)return;
        var task=first.task;
        if(task==null)throw new IOException("stock first level has not been handed to storage");
        try{task.get();}
        catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();throw new IOException("initial level save wait interrupted",interrupted);
        }catch(java.util.concurrent.ExecutionException failed){throw new IOException("initial level save failed",failed.getCause());}
    }

    /** A stop or failed later startup cannot close the file lease under the
     * first writer, even when the caller's wait is interrupted. */
    private IOException drainFirstLevel(){
        var first=firstLevel;
        if(first==null||first.task==null)return null;
        boolean interrupted=false;
        try{
            for(;;)try{first.task.get();return null;}
            catch(InterruptedException wait){interrupted=true;}
            catch(java.util.concurrent.ExecutionException failed){return new IOException("initial level save failed",failed.getCause());}
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }

    /** Permit validated entity and block-entity data when the ticketed world owns their activation. */
    public synchronized void enableTicketedBootstrap() {
        active();
        if(declaredRegistryPresent||declaredBlockStorage!=null||lock.isShared()||!poseContinuity||editableContinuity||ticketedBootstrap)
            throw new IllegalStateException("ticketed bootstrap requires a fresh exclusive player lease");
        ticketedBootstrap=true;
    }

    /** Bind the same generator and storage that own this dimension's ticketed frontier. */
    public synchronized void bindStockBootstrap(String dimension,calcite.runtime.TicketedStockChunks.Generate generation,
            calcite.runtime.TicketedStockChunks.Storage storage,SavedChunkTicks ticks,boolean sky,
            java.util.function.LongSupplier time) {
        active();
        if(!stockStorageOpened.contains(dimension)||stockBootstraps.containsKey(dimension))
            throw new IllegalStateException("stock bootstrap requires its open dimension storage");
        stockBootstraps.put(dimension,new StockBootstrap(Objects.requireNonNull(generation),Objects.requireNonNull(storage),
                Objects.requireNonNull(ticks),sky,Objects.requireNonNull(time)));
    }

    private void generateBootstrap(String dimension,ChunkPos at)throws IOException {
        var bootstrap=stockBootstraps.get(dimension);
        if(bootstrap==null)throw new IOException("missing required FULL Anvil chunk "+at);
        var cohort=bootstrap.generation().begin(at,bootstrap.storage().neighbors(at));
        while(cohort.advance()){}
        var columns=cohort.take().orElseThrow(()->new IOException("spawn generation did not complete"));
        var full=FreshStockLighting.finish(at,columns,bootstrap.sky(),bootstrap.ticks(),bootstrap.time().getAsLong());
        if(bootstrap.storage().publishForTicket(at,full,new java.util.concurrent.atomic.AtomicBoolean(true),
                unused->{},cohort.lateDecorations()).isEmpty())
            throw new IOException("spawn generation did not publish "+at);
    }

    /** Fixed-realm composition: admits separately owned saved realms, with no active transfer/respawn authorities. */
    public static SavedWorldStart openWithEditablePlayerContinuity(Path path)throws IOException{
        return open(path,true,true);
    }

    private static SavedWorldStart open(Path path,boolean poseContinuity,boolean editableContinuity)throws IOException {
        return open(path,poseContinuity,editableContinuity,false);
    }

    /** Recover and journal this world under the same exclusive session lease. */
    public static SavedWorldStart openWithRescueJournal(Path path,Path journalDirectory,String level,long maxBytes)throws IOException {
        return open(path,true,false,false,new RescueSetup(journalDirectory,level,maxBytes));
    }

    static SavedWorldStart openManagedJournal(Path path,Path journal,ManagedRealmPartialChunks.JournalBinding binding)throws IOException{
        String level=path.toAbsolutePath().normalize().getFileName().toString();
        return open(path,true,false,false,new RescueSetup(journal,level,16L<<20,binding));
    }

    /** Bounded native sync-chunk-writes=false prerequisite: only exact
     * existing inline journaled ordinary passes use one late held-file
     * fence before the definitive owner receipt. Unsupported direct paths
     * retain their existing per-write syncs. */
    public synchronized boolean coalesceJournaledOrdinaryRegionSync()throws IOException {
        active();
        if(lock.isShared()||rescue==null&&(firstLevel==null||firstLevel.recovered==null)
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())return false;
        if(uncertainSave!=null||rescueFailure()!=null)throw new IOException("ordinary region sync policy requires a healthy save owner");
        if(!stockStorageOpened.isEmpty()||!stagedStockRegions.isEmpty())
            throw new IOException("ordinary region sync policy must be chosen before stock owners open");
        coalesceOrdinaryRegionSync=true;return true;
    }

    /** The separate synchronous periodic queue lane uses the existing
     * explicit ordinary journal policy, not the no-rescue async lane. */
    public synchronized boolean journaledOrdinaryQueueCheckpoint(){
        return coalesceOrdinaryRegionSync&&rescue!=null;
    }

    synchronized void observeOrdinaryRegionFence(OrdinaryRegionFenceWitness witness)throws IOException {
        active();
        if(!coalesceOrdinaryRegionSync||!stockStorageOpened.isEmpty()||ordinaryRegionFenceWitness!=null)
            throw new IOException("ordinary region fence witness must precede a single coalesced stock owner");
        ordinaryRegionFenceWitness=Objects.requireNonNull(witness);
    }

    private void witnessOrdinaryRegionFence(OrdinaryRegionFencePhase phase,AnvilRegionFile held)throws IOException {
        if(ordinaryRegionFenceWitness!=null)ordinaryRegionFenceWitness.observe(phase,held);
    }

    /** Supply the current world game time at the tick boundary for journal ordering. */
    public synchronized void rescueTick(long gameTime) {
        active();
        if(rescue!=null)rescue.tick(gameTime);
    }

    private long capturedRescueTick(){return rescue==null?0:rescue.capturedTick();}

    /** Called only after the player storage lane and all stock dimension owners have drained successfully. */
    public synchronized boolean checkpointDrainedRescue()throws IOException {
        active();requireKnownSave();
        if(rescue==null)return false;
        if(ordinarySavedDataPending()!=null)return false;
        if((stockClockSave!=null&&stockClockSave.inFlight!=null)||stockMixedTerrain!=null||!stagedStockRegions.isEmpty()||!awaitingStockRegionResults.isEmpty())return false;
        synchronized(playerSessions){
            if(!playerSessions.isEmpty()||!pendingPlayerSaves.isEmpty()||!failedPlayerSessions.isEmpty()||!failedPlayerMigrations.isEmpty())return false;
        }
        return rescue.finishFullSave(lock);
    }

    synchronized void rescueFile(String key,byte[] bytes)throws IOException {
        awaitStockFirstLevel();
        if(rescue!=null)rescue.file(key,bytes);
    }

    private void rescueStages(List<WorldTimeFiles.Staged> stages)throws IOException {
        awaitStockFirstLevel();
        if(rescue!=null)rescue.files(stages);
    }

    private static SavedWorldStart open(Path path,boolean poseContinuity,boolean editableContinuity,boolean preflight)throws IOException {
        return open(path,poseContinuity,editableContinuity,preflight,null);
    }

    private static SavedWorldStart open(Path path,boolean poseContinuity,boolean editableContinuity,boolean preflight,
                                        RescueSetup setup)throws IOException {
        return open(path,poseContinuity,editableContinuity,preflight,setup,false);
    }

    private static SavedWorldStart open(Path path,boolean poseContinuity,boolean editableContinuity,boolean preflight,
                                        RescueSetup setup,boolean stockStartup)throws IOException {
        return open(path,poseContinuity,editableContinuity,preflight,setup,stockStartup,false,0);
    }

    private static SavedWorldStart open(Path path,boolean poseContinuity,boolean editableContinuity,boolean preflight,
                                        RescueSetup setup,boolean stockStartup,boolean reopenedFirstLevel,long lastPlayed)throws IOException {
        Path root=Objects.requireNonNull(path).toAbsolutePath().normalize();
        for(Path p=root;p!=null;p=p.getParent())requireDirectory(p,false);
        OfflineWorldRecovery.requireFinishedCopy(root);
        var lockPath=root.resolve("session.lock");
        FileChannel channel;
        boolean created=false;
        if(preflight){
            requireDirectory(root,true);
            try{
                if(!Files.readAttributes(lockPath,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                    throw new IOException("preflight requires a regular session.lock");
                channel=FileChannel.open(lockPath,StandardOpenOption.READ,NOFOLLOW_LINKS);
            }catch(NoSuchFileException missing){
                throw new IOException("preflight requires an existing session.lock; no files are created",missing);
            }
        }else{
            try{
                channel=FileChannel.open(lockPath,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
                created=true;
            }catch(FileAlreadyExistsException exists){
                requireRegularLock(lockPath);
                knownSingleLink(lockPath);
                // Read the marker through this same channel after obtaining the lock,
                // rather than examining an unowned name before acquiring the lease.
                try{
                    channel=FileChannel.open(lockPath,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
                }catch(AccessDeniedException cannotRead){
                    // A write-only lock file was usable before CAL-1820. It just needs
                    // the marker written as before if its existing bytes can't be read.
                    channel=FileChannel.open(lockPath,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
                }
            }
        }
        StockWorldRescue rescue=null;
        try {
            FileLock held;
            try { held=channel.tryLock(0,Long.MAX_VALUE,preflight); }
            catch(OverlappingFileLockException other) { throw new IOException("world session.lock is already held",other); }
            if(held==null)throw new IOException("world session.lock is already held");
            StorageProviderPin.requireAnvil(root);
            boolean declaredMarker=DeclaredBlockStorage.markerPresent(root);
            DeclaredCoupledIntent.refusePending(root);
            if(declaredMarker&&(poseContinuity||editableContinuity||preflight||setup!=null||stockStartup))
                throw new IOException("declared-block world requires its explicit frozen physical registry owner");
            if(!preflight)markExclusiveLock(lockPath,channel,created);
            boolean ordinaryStartup=stockStartup&&setup==null&&!preflight;
            if(ordinaryStartup&&Files.notExists(root.resolve("level.dat"),NOFOLLOW_LINKS)
                    &&Files.exists(root.resolve("level.dat_old"),NOFOLLOW_LINKS))
                return openOrdinaryPreviousLevel(root,channel,held,poseContinuity,editableContinuity,
                        WorldTimeFiles.Image.capture(root.resolve("level.dat")),false);
            // The rescue owner validates read-only current metadata under this lease
            // before publication, waiting only for temporarily held level inputs.
            StockWorldRescue.Recovered deferred=null;
            if(setup!=null){
                if(setup.managed()!=null)ManagedRealmPartialChunks.preflightJournal(root,setup.directory(),setup.managed());
                if(reopenedFirstLevel)deferred=StockWorldRescue.recover(root,setup.directory(),setup.level(),setup.maxBytes(),held);
                else rescue=StockWorldRescue.open(root,setup.directory(),setup.level(),setup.maxBytes(),held);
            }
            boolean currentBefore=false;
            if(ordinaryStartup){
                var primary=WorldTimeFiles.Image.capture(root.resolve("level.dat"));
                final NbtCodec.Named doc;
                try{doc=WorldTimeFiles.document(primary);}
                catch(IOException primaryFailure){
                    // Only the original physical root read can select
                    // fallback, before migration or any stage can publish.
                    if(primary.bytes()==null||!Files.exists(root.resolve("level.dat_old"),NOFOLLOW_LINKS)
                            ||!LevelDatFile.definitelyDamaged(primary.bytes()))throw primaryFailure;
                    return openOrdinaryPreviousLevel(root,channel,held,poseContinuity,editableContinuity,primary,true);
                }
                if(reopenedFirstLevel&&doc.tag() instanceof CompoundTag raw&&raw.children().get("Data") instanceof CompoundTag data)
                    currentBefore=LevelData.dataVersion(data)==MinecraftProtocol.DATA_VERSION;
                WorldMetadataMigration.openCaptured(root,primary,doc);
            }else{
                if(reopenedFirstLevel){
                    var raw=WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve("level.dat"))).tag();
                    if(raw instanceof CompoundTag doc&&doc.children().get("Data") instanceof CompoundTag data)
                        currentBefore=LevelData.dataVersion(data)==MinecraftProtocol.DATA_VERSION;
                }
                WorldMetadataMigration.open(root,preflight||declaredMarker);
            }
            var world=new SavedWorldStart(root,channel,held,poseContinuity,editableContinuity,stockStartup);
            if(reopenedFirstLevel&&currentBefore&&world.level.initialized()){
                world.firstLevel=world.new FirstLevelOwner(WorldTimeFiles.prepareFirstLevel(root,world.level,lastPlayed),deferred);
            }else if(deferred!=null)rescue=deferred.start();
            world.rescue=rescue;
            return world;
        } catch(IOException|RuntimeException failed) {
            if(rescue!=null)try{rescue.close();}catch(IOException close){failed.addSuppressed(close);}
            try { channel.close(); } catch(IOException close) { failed.addSuppressed(close); }
            throw failed;
        }
    }

    /** Native WorldFolder.load_level's ordinary stock fallback. Use exactly
     * the existing exclusive startup and durable copy-first publication.
     * The previous file remains a valid backup even across an interrupted
     * archive/restore; no provider or journal recovery enters this route. */
    private static SavedWorldStart openOrdinaryPreviousLevel(Path root,FileChannel channel,FileLock held,
            boolean poseContinuity,boolean editableContinuity,WorldTimeFiles.Image primary,boolean damaged)throws IOException{
        var previous=WorldTimeFiles.Image.capture(root.resolve("level.dat_old"));
        if((primary.bytes()!=null)!=damaged||previous.bytes()==null)throw new IOException("level backup cut changed");
        System.err.println("Warning: Failed to load world data from "+primary.path());
        System.err.println("Attempting to use fallback "+previous.path());
        var previousDocument=WorldTimeFiles.document(previous);
        var savedData=compound(compound(previousDocument.tag()).children().get("Data"));
        LevelData.requireCurrent(savedData);var saved=LevelData.parse(savedData);
        if(saved.packs().filter(p->!p.enabled().equals(List.of("vanilla"))).isPresent())
            throw new IOException("previous-only startup requires stock metadata");
        var settingsPath=root.resolve("data/minecraft/world_gen_settings.dat");
        requireDirectory(settingsPath.getParent().getParent(),true);
        requireDirectory(settingsPath.getParent(),true);
        // Never infer that an uninitialized backup of an already played
        // world is a fresh level. Native CAL-3119's exact pristine first
        // metadata-only cut is independent of the initialized fallback.
        var settings=saved.initialized()?WorldTimeFiles.Image.capture(settingsPath):
                StockWorldInitializer.pristinePreviousSettings(root,previousDocument,primary);
        var generator=readStartupGenerator(settingsPath,true);
        if(!StockWorldInitializer.stockInitialData(generator))
            throw new IOException("previous-only startup requires stock generation settings");
        var world=new SavedWorldStart(root,channel,held,poseContinuity,editableContinuity,true,saved);
        if(!world.level.equals(saved)||world.dataPacks.hasWorldChanges()||!world.dataPacks.enabled().equals(List.of("vanilla"))||!held.isValid())
            throw new IOException("previous-only startup owner changed");
        Path archive=null;
        if(damaged){
            String prefix="level.dat_corrupted_"+java.time.format.DateTimeFormatter.ofPattern(
                    "uuuu-MM-dd_HH-mm-ss",Locale.ROOT).format(java.time.LocalDateTime.now());
            archive=root.resolve(prefix);
            if(!Files.notExists(archive,NOFOLLOW_LINKS))archive=root.resolve(prefix+"_"+UUID.randomUUID());
        }
        if(!saved.initialized()&&!Objects.equals(settings.digest(),
                StockWorldInitializer.pristinePreviousSettings(root,previousDocument,primary).digest()))
            throw new IOException("previous-only first settings changed");
        settings.verify();primary.verify();previous.verify();
        WorldTimeFiles.publishPreviousLevel(primary,previous,archive);
        return world;
    }

    /** CAL-3119: finish an interrupted new-world settings-only cut under
     * exactly the same exclusive session marker/lease as a saved world. */
    static void completeStockSettingsOnly(Path root,WorldTimeFiles.Image prior,
            CompoundTag settings,LevelData uninitialized)throws IOException {
        completeStockSettingsOnly(root,prior,settings,uninitialized,(attempt,stage,raw)->{});
    }
    static void completeStockSettingsOnly(Path root,WorldTimeFiles.Image prior,CompoundTag settings,
            LevelData uninitialized,WorldTimeFiles.InitialStockWitness witness)throws IOException {
        if(uninitialized.initialized())throw new IllegalArgumentException("initialized first level");
        Path lockPath=root.resolve("session.lock");
        FileChannel channel;
        boolean created=false;
        try {
            channel=FileChannel.open(lockPath,StandardOpenOption.CREATE_NEW,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            created=true;
        } catch(FileAlreadyExistsException exists) {
            requireRegularLock(lockPath);knownSingleLink(lockPath);
            channel=FileChannel.open(lockPath,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
        }
        try(var leaseChannel=channel) {
            FileLock held;
            try { held=leaseChannel.tryLock(); }
            catch(OverlappingFileLockException other) { throw new IOException("world session.lock is already held",other); }
            if(held==null)throw new IOException("world session.lock is already held");
            try(held) {
                OfflineWorldRecovery.requireFinishedCopy(root);
                StorageProviderPin.requireAnvil(root);
                var actual=StockWorldInitializer.interruptedSettings(root);
                if(!Objects.equals(actual.digest(),prior.digest()))
                    throw new IOException("initial world settings changed before publication");
                if(!created&&!holdsLockMarker(leaseChannel))
                    throw new IOException("unknown interrupted world session.lock");
                markExclusiveLock(lockPath,leaseChannel,created);
                // Keep the actual selected generation and metadata under
                // this same lease during a proven prepublication reissue.
                // Unsupported physical identity retains the old writer.
                if(WorldTimeFiles.publishStockInitialMetadata(root,actual,settings,uninitialized,System.currentTimeMillis(),
                        ()->{if(!held.isValid()||!holdsLockMarker(leaseChannel))throw new IOException("first stock metadata lease changed");},
                        witness))return;
                final WorldTimeFiles.Image durable;
                try {
                    durable=WorldTimeFiles.writeSavedData(actual,settings,ignored->{});
                    // An unchanged image can skip the generic replacement. It
                    // still must be forced before a *new* level marker. Fence
                    // every existing ancestor name from the interrupted cut.
                    if(Objects.equals(durable.digest(),actual.digest())) {
                        durable.verifyWritable();
                        try(var f=FileChannel.open(durable.path(),StandardOpenOption.WRITE,NOFOLLOW_LINKS)){f.force(true);}
                    }
                    for(Path p=durable.path().getParent();p!=null;p=p.getParent()) {
                        RescueFilesystem.syncDirectory(p);
                        if(p.equals(root.getParent()))break;
                    }
                } catch(IOException failure) {
                    throw new IOException("Could not save data to world_gen_settings.dat",failure);
                }
                // Only now may the world exist. Keep the existing exclusive
                // lease until the real level publication and its fence finish.
                var after=StockWorldInitializer.interruptedSettings(root);
                if(!Objects.equals(after.digest(),durable.digest()))
                    throw new IOException("initial world settings changed after publication");
                LevelDatFile.saveCurrent(root,uninitialized,System.currentTimeMillis());
            }
        }
    }

    private static void requireRegularLock(Path path)throws IOException{
        if(!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
            throw new IOException("world session.lock is not a regular file");
    }

    private static void markExclusiveLock(Path path,FileChannel channel,boolean created)throws IOException{
        requireRegularLock(path);
        // Do not write through a preexisting path when its link count is unavailable.
        if(!knownSingleLink(path)&&!created)return;
        // CAL-1820: only an exact existing snowman needs neither a write nor force.
        // A longer file still has its first bytes marked, without truncating its tail.
        if(!created&&holdsLockMarker(channel))return;
        var bytes=ByteBuffer.wrap(LOCK_MARKER);
        while(bytes.hasRemaining())
            if(channel.write(bytes,bytes.position())==0)throw new IOException("could not mark world session.lock");
        channel.force(true);
    }

    private static boolean holdsLockMarker(FileChannel channel){
        try{
            if(channel.size()!=LOCK_MARKER.length)return false;
            var found=ByteBuffer.allocate(LOCK_MARKER.length);
            while(found.hasRemaining())if(channel.read(found,found.position())<=0)return false;
            return Arrays.equals(found.array(),LOCK_MARKER)&&channel.size()==LOCK_MARKER.length;
        }catch(IOException|NonReadableChannelException unreadable){return false;}
    }

    private static boolean knownSingleLink(Path path)throws IOException{
        try{
            if(!Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)))
                throw new IOException("world session.lock has more than one link");
            return true;
        }catch(UnsupportedOperationException|IllegalArgumentException unsupported){
            return false;
        }
    }

    private SavedWorldStart(Path root,FileChannel lockFile,FileLock lock,boolean poseContinuity,boolean editableContinuity,
                            boolean stockStartup)throws IOException {
        this(root,lockFile,lock,poseContinuity,editableContinuity,stockStartup,null);
    }

    private SavedWorldStart(Path root,FileChannel lockFile,FileLock lock,boolean poseContinuity,boolean editableContinuity,
                            boolean stockStartup,LevelData priorLevel)throws IOException {
        this.root=root;this.lockFile=lockFile;this.lock=lock;this.poseContinuity=poseContinuity;this.editableContinuity=editableContinuity;
        declaredRegistryPresent=DeclaredBlockStorage.markerPresent(root);
        level=priorLevel==null?LevelDatFile.readCurrent(root):priorLevel;
        if(!level.initialized()&&!stockStartup)throw new IOException("world is not initialized");
        if(level.features()!=LevelData.VANILLA_FEATURES)
            throw new IOException("unsupported enabled world features");
        dataPacks=ServerDataPacks.open(root,level.packs(),level.features());
        dimensionTypes=ServerDimensionTypes.load(dataPacks);
        var storage=directory("data/minecraft",true);
        realms=dimensionSettings(readStartupGenerator(storage.resolve("world_gen_settings.dat"),stockStartup),dimensionTypes,dataPacks);
        if(realm(level.spawn().dimension()).isEmpty())throw new IOException("saved world spawn dimension is not loaded");
        rules=readData(storage.resolve("game_rules.dat"),false,"game_rules");
        rawClocks=readData(storage.resolve("world_clocks.dat"),false,"world_clocks");
        advanceTime=flag(rule(rules,"advance_time"),true);
        clocks=readClocks(rawClocks,advanceTime);
        borders=readRealmBorders(storage);
        searchRadius=integer(rule(rules,"respawn_radius"),10);
        if(searchRadius<0)throw new IOException("invalid persisted respawn radius");
        reducedDebug=flag(rule(rules,"reduced_debug_info"),false);
        immediateRespawn=flag(rule(rules,"immediate_respawn"),false);
        limitedCrafting=flag(rule(rules,"limited_crafting"),false);
        keepInventory=flag(rule(rules,"keep_inventory"),false);
        difficulty=PlayJoinPackets.Difficulty.valueOf(level.difficulty().name().toUpperCase(Locale.ROOT));
        players=PlayerSaveFiles.readOnly(directory("players/data",false));
    }

    public LevelData metadata(){return level;}

    /** One world-wide map store shared by all crafting owners. */
    /** The world's existing ordinary stock inventory persistence and codec binding. */
    public calcite.runtime.PlayerInventoryStorage<calcite.wire.ScalarItemStacks.Stack> stockPlayerInventory(){
        active();return players.stockInventory();
    }

    enum OrdinaryMapFencePhase { JOURNALED, PUBLISHED }
    @FunctionalInterface interface OrdinaryMapFenceWitness {
        void observe(OrdinaryMapFencePhase phase,Path target)throws IOException;
    }
    private OrdinaryMapFenceWitness ordinaryMapFenceWitness;
    synchronized void observeOrdinaryMapFence(OrdinaryMapFenceWitness witness)throws IOException{
        active();
        if(!coalesceOrdinaryRegionSync||rescue==null||stockMapStore!=null||ordinaryMapFenceWitness!=null)
            throw new IOException("ordinary map witness must precede the actual owned map store");
        ordinaryMapFenceWitness=Objects.requireNonNull(witness);
    }
    private void witnessOrdinaryMapFence(OrdinaryMapFencePhase phase,Path target)throws IOException{
        if(ordinaryMapFenceWitness!=null)ordinaryMapFenceWitness.observe(phase,target);
    }

    public synchronized calcite.runtime.StockMapScaling stockMapScaling() {
        active();
        if(lock.isShared())throw new IllegalStateException("map storage requires an exclusive world lease");
        if(stockMapScaling==null){
            stockMapStore=new StockMapStore();
            stockMapScaling=new calcite.runtime.StockMapScaling(stockMapStore);
        }
        return stockMapScaling;
    }

    private final class StockMapStore implements calcite.runtime.StockMapScaling.Store {
            private final Map<Integer,Optional<calcite.runtime.StockMapScaling.MapData>> maps=new HashMap<>();
            private final Map<Integer,WorldTimeFiles.Image> frameSources=new HashMap<>();
            private final LinkedHashMap<Integer,calcite.runtime.StockMapScaling.MapData> dirtyFrames=new LinkedHashMap<>();
            private long acceptedMapGeneration;
            private int last=-1;
            private WorldTimeFiles.Image indexSource;
            private boolean resultSourceLent;
            private void requireReturnedMapSource(){
                if(resultSourceLent)throw new IllegalStateException("stock map result source is still lent");
            }
            @Override public <T> T withResultSource(int id,java.util.function.Function<calcite.runtime.StockMapScaling.MapData,T> derive){
                synchronized(SavedWorldStart.this){
                    active();requireReturnedMapSource();Objects.requireNonNull(derive);
                    var source=read(id);
                    if(source==null)return null;
                    var held=maps.remove(id);
                    if(held==null||held.orElse(null)!=source)throw new IllegalStateException("stock map result cache source changed");
                    resultSourceLent=true;
                    try{return derive.apply(source);}
                    finally{
                        // Hand back exactly the original row. Its physical
                        // source and existing dirty reference were never
                        // changed by borrowing, so neither can be retired.
                        resultSourceLent=false;
                        if(maps.putIfAbsent(id,held)!=null)throw new IllegalStateException("stock map source was replaced while lent");
                    }
                }
            }
            @Override public calcite.runtime.StockMapScaling.MapData read(int id) {
                synchronized(SavedWorldStart.this) {
                    active();requireReturnedMapSource();
                    if(id<0)return null;
                    var cached=maps.get(id);
                    if(cached!=null)return cached.orElse(null);
                    try {
                        Path path=directory("data/minecraft/maps",false).resolve(id+".dat");
                        var data=readData(path,false,"map_data");
                        var decoded=calcite.runtime.StockMapScaling.MapData.read(data);
                        maps.put(id,Optional.ofNullable(decoded));
                        return decoded;
                    } catch(IOException failure) {throw new java.io.UncheckedIOException(failure);}
                }
            }
            @Override public boolean frameWritable(int id,calcite.runtime.StockMapScaling.MapData before){
                synchronized(SavedWorldStart.this){
                    return before!=null&&before.replaceableFrameSource()&&mapWritable(id,before);
                }
            }
            @Override public boolean rasterWritable(int id,calcite.runtime.StockMapScaling.MapData before){
                synchronized(SavedWorldStart.this){
                    return before!=null&&before.dryRasterSource()&&mapWritable(id,before);
                }
            }
            private boolean mapWritable(int id,calcite.runtime.StockMapScaling.MapData before){
                    active();requireReturnedMapSource();
                    if(id<0||maps.getOrDefault(id,Optional.empty()).orElse(null)!=before)return false;
                    try{
                        requireKnownSave();
                        if(frameSources.containsKey(id))return true;
                        var path=directory("data/minecraft/maps",false).resolve(id+".dat");
                        var source=WorldTimeFiles.Image.capture(path);
                        if(source.bytes()==null)return false;
                        var root=(CompoundTag)WorldTimeFiles.document(source).tag();
                        // Do not rewrite a historical, partial, unknown or
                        // externally changed saved map. Only the actual
                        // canonical current-version map already cached.
                        if(SavedDataMigration.version(root)!=MinecraftProtocol.DATA_VERSION||
                                !before.packedData().equals(root.children().get("data")))return false;
                        source.verifyWritable();
                        frameSources.put(id,source);return true;
                    }catch(IOException invalid){return false;}
            }
            @Override public boolean replaceRaster(int id,calcite.runtime.StockMapScaling.MapData before,
                                                   calcite.runtime.StockMapScaling.MapData after){
                synchronized(SavedWorldStart.this){
                    return replaceRaster(id,before,after,java.util.List.of());
                }
            }
            @Override public boolean replaceRaster(int id,calcite.runtime.StockMapScaling.MapData before,
                    calcite.runtime.StockMapScaling.MapData after,java.util.Set<String> removed){
                synchronized(SavedWorldStart.this){
                    return rasterWritable(id,before)&&before.validDryRasterReplacement(after,removed)&&publishFrame(id,after);
                }
            }
            @Override public boolean replaceRaster(int id,calcite.runtime.StockMapScaling.MapData before,
                    calcite.runtime.StockMapScaling.MapData after,java.util.List<String> removed){
                synchronized(SavedWorldStart.this){
                    return rasterWritable(id,before)&&before.validDryRasterReplacement(after,removed)&&publishFrame(id,after);
                }
            }
            @Override public boolean replaceBanner(int id,calcite.runtime.StockMapScaling.MapData before,
                    calcite.runtime.StockMapScaling.MapData after,calcite.game.BlockPos at,int color,Tag name){
                synchronized(SavedWorldStart.this){
                    return after!=null&&before!=null&&before.literalBannerToggleSource()&&mapWritable(id,before)&&
                            after.equals(before.toggleLiteralBanner(at,color,name))&&publishFrame(id,after);
                }
            }
            @Override public boolean replaceFrame(int id,calcite.runtime.StockMapScaling.MapData before,
                                                  calcite.runtime.StockMapScaling.MapData after){
                synchronized(SavedWorldStart.this){
                    return frameWritable(id,before)&&before.validFrameReplacement(after)&&publishFrame(id,after);
                }
            }
            @Override public boolean insertFrame(int id,calcite.runtime.StockMapScaling.MapData before,
                                                calcite.runtime.StockMapScaling.MapData after,calcite.game.BlockPos at,int entity,int rotation){
                synchronized(SavedWorldStart.this){
                    return after!=null&&frameWritable(id,before)&&after.equals(before.insertFrame(at,entity,rotation))&&publishFrame(id,after);
                }
            }
            private boolean publishFrame(int id,calcite.runtime.StockMapScaling.MapData after){
                    try{
                        requireKnownSave();
                        var cut=stockSavedDataCheckpoint==null?null:stockSavedDataCheckpoint.mapCuts.get(id);
                        if(cut!=null)cut.verifyLive();
                        else frameSources.get(id).verifyWritable();
                    }catch(IOException invalid){return false;}
                    maps.put(id,Optional.of(after));dirtyFrames.put(id,after);
                    return true;
            }
            @Override public void checkpointFrames()throws IOException{
                synchronized(SavedWorldStart.this){
                    requireReturnedMapSource();
                    if(stockSavedDataCheckpoint!=null&&!stockSavedDataCheckpoint.mapCuts.isEmpty())
                        throw new IOException("stock map checkpoint still awaits owner acceptance");
                    if(dirtyFrames.isEmpty())return;
                    active();requireKnownSave();
                    while(!dirtyFrames.isEmpty()){
                        var group=captureOrdinaryGroup();
                        if(group!=null){publishOrdinaryGroup(group);continue;}
                        var it=dirtyFrames.entrySet().iterator();
                        var entry=it.next();int id=entry.getKey();var next=entry.getValue();
                        var publication=new SavePublication();
                        try{
                            var image=WorldTimeFiles.writeTicketData(frameSources.get(id),next.packedData(),
                                    ()->publication.part=SaveWriteUncertain.Part.MAP_DATA,stages->{
                                if(rescue!=null)publication.part=SaveWriteUncertain.Part.MAP_DATA;
                                rescueStages(stages);
                            });
                            frameSources.put(id,image);it.remove();acceptedMapGeneration++;
                        }catch(IOException|RuntimeException failure){
                            if(publication.part==null)throw failure;
                            var uncertain=new SaveWriteUncertain(publication.part,failure);
                            uncertainSave=uncertain;throw uncertain;
                        }
                    }
                }
            }
            private StockMapCheckpointCut.Group captureOrdinaryGroup()throws IOException{
                requireReturnedMapSource();
                var cuts=ordinaryJournaledMapPrefix();
                return cuts.size()<2?null:new StockMapCheckpointCut.Group(this,rescue,acceptedMapGeneration,capturedRescueTick(),cuts);
            }
            private void publishOrdinaryGroup(StockMapCheckpointCut.Group group)throws IOException{
                requireReturnedMapSource();
                if(!ordinaryGroupScope())throw new IOException("ordinary journaled map scope changed");
                requireMapGroup(group);
                var publication=new SavePublication();
                try{
                    var physical=group.publish(()->publication.part=SaveWriteUncertain.Part.MAP_DATA,images->{
                        rescue.ordinaryMapBatch(images);
                        witnessOrdinaryMapFence(OrdinaryMapFencePhase.JOURNALED,null);
                    },target->witnessOrdinaryMapFence(OrdinaryMapFencePhase.PUBLISHED,target));
                    requireMapGroup(group);
                    var files=group.accept(physical);
                    for(int i=0;i<files.size();i++){
                        var cut=group.rows().get(i).cut;frameSources.put(cut.id,files.get(i));
                        // An accepted older immutable image does not retire
                        // another map-data object installed since capture.
                        if(dirtyFrames.get(cut.id)==cut.data)dirtyFrames.remove(cut.id);
                    }
                    acceptedMapGeneration++;
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;throw uncertain;
                }
            }
            private void requireMapGroup(StockMapCheckpointCut.Group group)throws IOException{
                group.require(this,rescue,acceptedMapGeneration,capturedRescueTick());
                for(var row:group.rows()){
                    int id=row.cut.id;
                    if(frameSources.get(id)!=row.cut.source()||dirtyFrames.get(id)==null)
                        throw new IOException("ordinary map capture source changed");
                }
            }
            private boolean ordinaryGroupScope(){
                return rescue!=null&&coalesceOrdinaryRegionSync&&!editableContinuity&&!lock.isShared()
                        &&managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null
                        &&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges();
            }
            private boolean ordinaryMapPayload(calcite.runtime.StockMapScaling.MapData value){
                return value!=null&&(value.dryRasterSource()||value.replaceableFrameSource()||value.literalBannerToggleSource());
            }

            /** A bounded canonical existing dirty prefix, in its existing
             * owner order. Anything outside this exact physical map source
             * keeps the original scalar writer and new-map family. */
            private List<StockMapCheckpointCut> ordinaryJournaledMapPrefix(){
                if(dirtyFrames.size()<2||!ordinaryGroupScope())
                    return List.of();
                var cuts=new ArrayList<StockMapCheckpointCut>();
                try{
                    Path dir=directory("data/minecraft/maps",true);
                    var parents=StockMapCheckpointCut.Parents.capture(root,dir);
                    if(parents==null)return List.of();
                    for(var entry:dirtyFrames.entrySet()){
                        if(cuts.size()>=32)break;
                        int id=entry.getKey();var target=entry.getValue();var source=frameSources.get(id);
                        if(id<0||source==null||source.bytes()==null||source.bytes().length>120*1024
                                ||!source.path().equals(dir.resolve(id+".dat"))
                                ||maps.getOrDefault(id,Optional.empty()).orElse(null)!=target||!ordinaryMapPayload(target))break;
                        // Unknown extensions and noncanonical envelopes must
                        // keep the previous one-file owner without normalization.
                        var raw=WorldTimeFiles.document(source);
                        if(!raw.name().isEmpty()||!(raw.tag() instanceof CompoundTag envelope)
                                ||!envelope.children().keySet().equals(Set.of("DataVersion","data"))
                                ||SavedDataMigration.version(envelope)!=MinecraftProtocol.DATA_VERSION
                                ||!(envelope.children().get("data") instanceof CompoundTag data))break;
                        var prior=calcite.runtime.StockMapScaling.MapData.read(data);
                        if(!ordinaryMapPayload(prior)||!prior.packedData().equals(data)
                                ||NbtCodec.writeNamed(new NbtCodec.Named("",target.packedData())).length>120*1024)break;
                        var cut=StockMapCheckpointCut.capture(id,target,source,parents);
                        if(cut==null)break;
                        cut.verifySource();cuts.add(cut);
                    }
                }catch(IOException|IllegalArgumentException unavailable){/* retain the proved preceding prefix */}
                return List.copyOf(cuts);
            }

            @Override public int create(calcite.runtime.StockMapScaling.MapData data) {
                synchronized(SavedWorldStart.this) {
                    active();requireReturnedMapSource();
                    var publication=new SavePublication();
                    try {
                        requireKnownSave();
                        Path folder=ensureStockDirectory("data/minecraft/maps");
                        Path index=folder.resolve("last_id.dat");
                        if(indexSource==null) {
                            var image=WorldTimeFiles.Image.capture(index);
                            var saved=readData(index,false,"map_index").children().get("map");
                            int initial=mapIndexValue(saved);
                            if(initial< -1)throw new IOException("invalid map index");
                            image.verify();
                            last=initial;indexSource=image;
                        }else indexSource.verify();
                        int id=last;
                        Path target;
                        do {
                            if(id==Integer.MAX_VALUE)throw new IOException("map IDs exhausted");
                            target=folder.resolve((++id)+".dat");
                        } while(Files.exists(target,NOFOLLOW_LINKS));
                        var targetImage=WorldTimeFiles.Image.capture(target);
                        // Journal both images before the first rename, retaining the
                        // native index-first order. Do not expose a new item ID until
                        // both stock saved-data records have been published.
                        indexSource=WorldTimeFiles.writeMapFamily(indexSource,
                                new CompoundTag(Map.of("map",new IntTag(id))),targetImage,data.packedData(),
                                ()->publication.part=SaveWriteUncertain.Part.MAP_DATA,stages->{
                                    if(rescue!=null)publication.part=SaveWriteUncertain.Part.MAP_DATA;
                                    rescueStages(stages);
                                });
                        last=id;
                        maps.put(id,Optional.of(data));
                        return id;
                    } catch(IOException|RuntimeException failure) {
                        if(publication.part!=null){
                            var uncertain=new SaveWriteUncertain(publication.part,failure);
                            uncertainSave=uncertain;
                            throw new java.io.UncheckedIOException(uncertain);
                        }
                        if(failure instanceof IOException io)throw new java.io.UncheckedIOException(io);
                        throw (RuntimeException)failure;
                    }
                }
            }
        /** Seal only the actual previously authorized cached map rows. If
         * exact physical identity is unavailable keep the original sync route. */
        private LinkedHashMap<Integer,StockMapCheckpointCut> captureCheckpoint(){
            requireReturnedMapSource();
            var cuts=new LinkedHashMap<Integer,StockMapCheckpointCut>();
            if(dirtyFrames.isEmpty())return cuts;
            try{
                Path dir=directory("data/minecraft/maps",true);
                var parents=StockMapCheckpointCut.Parents.capture(root,dir);
                if(parents==null)return null;
                for(var entry:dirtyFrames.entrySet()){
                    int id=entry.getKey();
                    var source=frameSources.get(id);
                    if(id<0||source==null||source.bytes()==null||maps.getOrDefault(id,Optional.empty()).orElse(null)!=entry.getValue()
                            ||!source.path().equals(dir.resolve(id+".dat")))return null;
                    var cut=StockMapCheckpointCut.capture(id,entry.getValue(),source,parents);
                    if(cut==null)return null;
                    cuts.put(id,cut);
                }
                return cuts;
            }catch(IOException unavailable){return null;}
        }
        private void handed(LinkedHashMap<Integer,StockMapCheckpointCut> cuts){
            requireReturnedMapSource();
            if(!cuts.isEmpty())acceptedMapGeneration++;
            for(var cut:cuts.values())dirtyFrames.remove(cut.id);
        }
        private void accept(LinkedHashMap<Integer,StockMapCheckpointCut> cuts){
            requireReturnedMapSource();
            var retained=new LinkedHashMap<Integer,calcite.runtime.StockMapScaling.MapData>();
            for(var cut:cuts.values()){
                if(cut.saved!=null)frameSources.put(cut.id,cut.saved);
                var younger=dirtyFrames.get(cut.id);
                if(younger!=null||cut.saved==null)
                    retained.put(cut.id,younger!=null?younger:cut.data);
            }
            dirtyFrames.forEach(retained::putIfAbsent);
            dirtyFrames.clear();dirtyFrames.putAll(retained);
        }
    }
    /** Only an existing bounded synchronous ordinary journaled map prefix;
     * the async lane retains its separate worker-side encoding. */
    synchronized StockMapCheckpointCut.Group captureOrdinaryMapCheckpoint()throws IOException{
        active();requireKnownSave();
        return stockMapStore==null?null:stockMapStore.captureOrdinaryGroup();
    }
    synchronized void publishOrdinaryMapCheckpoint(StockMapCheckpointCut.Group cut)throws IOException{
        active();requireKnownSave();
        if(stockMapStore==null||cut==null)throw new IOException("ordinary map capture has no owner");
        stockMapStore.publishOrdinaryGroup(cut);
    }

    /** The actual world checkpoint writes dirty already-owned frame rows. */
    public synchronized void checkpointStockMapFrames()throws IOException{
        active();
        if(stockMapScaling!=null)stockMapScaling.checkpointFrames();
    }
    /** Native CommandStorage reads each namespace once within its owning world. */
    public synchronized StockCommandStorage stockCommandStorage(Path expectedWorld)throws IOException{
        active();
        requireUnfencedSave();
        if(lock.isShared()||!root.equals(expectedWorld.toAbsolutePath().normalize()))
            throw new IOException("command storage requires its exclusive world owner");
        if(stockCommandStorage==null)stockCommandStorage=new StockCommandStorage();
        return stockCommandStorage;
    }

    /** Read-only lens lent to the stock loot evaluator. The same exclusive
     * world/owner namespace cache is used; no storage mutation interface is
     * handed to the loot condition and no namespace is read at binding. */
    @FunctionalInterface public interface CommandStorageReader {
        CompoundTag read(String namespace,String path)throws IOException;
        /** Native namespace stamp; -1 for detached/unversioned readers.
         * A real reader must check its world lease even on a cache hit. */
        default long namespaceStamp(String namespace,String path)throws IOException{return -1;}
        /** Opaque owned immutable-image receipt, including the native stamp.
         * A staged held edit can publish a new image at that same stamp. */
        default Object namespaceVersion(String namespace,String path)throws IOException{return null;}
    }
    public synchronized CommandStorageReader commandStorageReader()throws IOException {
        var storage=stockCommandStorage(root);
        return new CommandStorageReader(){
            public CompoundTag read(String namespace,String path)throws IOException{return storage.read(namespace,path);}
            public long namespaceStamp(String namespace,String path)throws IOException{return storage.namespaceStamp(namespace,path);}
            public Object namespaceVersion(String namespace,String path)throws IOException{return storage.namespaceVersion(namespace,path);}
        };
    }

    public final class StockCommandStorage {
        private record Namespace(WorldTimeFiles.Image source,CompoundTag payload,CompoundTag contents,long stamp,Object version) {
            Namespace(WorldTimeFiles.Image source,CompoundTag payload,CompoundTag contents,long stamp){
                this(source,payload,contents,stamp,new Object());
            }
            Namespace stamped(long next){return new Namespace(source,payload,contents,next);}
        }
        private static final CompoundTag EMPTY=new CompoundTag(Map.of());
        private final Thread owner=Thread.currentThread();
        private final Map<String,Namespace> namespaces=new HashMap<>();
        private long stamps;
        private long namesAt=-1;
        private List<String> names=List.of();
        private StockCommandStorage(){}

        private void checkOwner()throws IOException{
            active();requireKnownSave();
            if(Thread.currentThread()!=owner||lock.isShared())
                throw new IOException("command storage requires its world owner");
        }
        private void check(String namespace,String path)throws IOException{
            checkOwner();
            if(!namespace.matches("[a-z0-9_.-]+")||namespace.equals(".")||namespace.equals("..")
                    ||!path.matches("[a-z0-9/_.-]+"))
                throw new IOException("invalid saved command storage ID");
        }

        private Namespace load(String namespace)throws IOException{
            var prior=namespaces.get(namespace);
            if(prior!=null)return prior;
            var file=directory("data/"+namespace,false).resolve("command_storage.dat");
            var image=WorldTimeFiles.Image.capture(file);
            CompoundTag payload=image.bytes()==null?EMPTY:readData(file,true,"command_storage");
            Tag raw=payload.children().get("contents");
            if(raw==null&&image.bytes()!=null)throw new IOException("saved command storage lacks contents");
            if(raw!=null&&!(raw instanceof CompoundTag))throw new IOException("invalid saved command storage contents");
            var contents=raw instanceof CompoundTag rows?rows:EMPTY;
            // Preserve unfamiliar or malformed files rather than saving a partial
            // interpretation of a namespace over its original data.
            for(var entry:contents.children().entrySet())
                if(!entry.getKey().matches("[a-z0-9/_.-]+")||!(entry.getValue() instanceof CompoundTag))
                    throw new IOException("unsupported saved command storage entry");
            image.verify();
            // Native read() stamps a present namespace, but not a missing
            // file that was merely looked for. Keep its absent-cache stamp 0.
            long stamp=image.bytes()==null?0:(stamps=Math.addExact(stamps,1));
            var found=new Namespace(image,payload,contents,stamp);
            namespaces.put(namespace,found);
            return found;
        }
        private CompoundTag value(Namespace state,String path){
            return state.contents().children().get(path) instanceof CompoundTag tag?tag:EMPTY;
        }
        public CompoundTag read(String namespace,String path)throws IOException{
            synchronized(SavedWorldStart.this){check(namespace,path);return value(load(namespace),path);}
        }
        private long namespaceStamp(String namespace,String path)throws IOException{
            synchronized(SavedWorldStart.this){check(namespace,path);return load(namespace).stamp();}
        }

        private Object namespaceVersion(String namespace,String path)throws IOException{
            synchronized(SavedWorldStart.this){check(namespace,path);return load(namespace).version();}
        }

        /** Native CommandStorage.keys: only namespaces read or made by this
         * owner so far. No namespace/file/directory discovery or mutation. */
        public List<String> completionKeys()throws IOException{
            synchronized(SavedWorldStart.this){
                checkOwner();
                if(stamps!=namesAt){
                    var next=new ArrayList<String>();
                    namespaces.forEach((namespace,state)->state.contents().children().keySet().forEach(path->next.add(namespace+":"+path)));
                    next.sort(String::compareTo);
                    names=List.copyOf(next);namesAt=stamps;
                }
                return names;
            }
        }

        /** One owned path-edit cut; the immutable before-image is never lent
         * as mutable data. Native change() bumps its held namespace even on
         * an unsuccessful or no-op attempt. The durable Java edit remains staged. */
        public final class Change {
            private final StockCommandStorage storage=StockCommandStorage.this;
            private final String namespace,path;
            private final Namespace before;
            private final boolean held;
            private boolean consumed;
            private Change(String namespace,String path,Namespace before,boolean held){
                this.namespace=namespace;this.path=path;this.before=before;this.held=held;
            }
            public CompoundTag before(){return value(before,path);}
        }
        public Change beginChange(String namespace,String path)throws IOException{
            synchronized(SavedWorldStart.this){
                check(namespace,path);var prior=load(namespace);
                boolean held=prior.contents().children().containsKey(path);
                if(held){prior=prior.stamped(stamps=Math.addExact(stamps,1));namespaces.put(namespace,prior);}
                return new Change(namespace,path,prior,held);
            }
        }
        public void finishChange(Change cut,CompoundTag value,int count,boolean always)throws IOException{
            synchronized(SavedWorldStart.this){
                check(cut.namespace,cut.path);
                if(cut.storage!=this||cut.consumed||namespaces.get(cut.namespace)!=cut.before||count<0)
                    throw new IOException("stale command storage change cut");
                cut.consumed=true;
                if(count==0&&!always)return;
                // Native held change increments once at begin; a missing
                // target calls set() only for a change or always=true.
                publish(cut.namespace,cut.path,value,cut.before,!cut.held);
            }
        }
        /** Native root set() at this existing physical owner. Even an identical
         * accepted value gets a local stamp; no new disk write is necessary. */
        public void write(String namespace,String path,CompoundTag value)throws IOException{
            synchronized(SavedWorldStart.this){check(namespace,path);publish(namespace,path,value,load(namespace),true);}
        }
        private void publish(String namespace,String path,CompoundTag value,Namespace prior,boolean stampOnAccept)throws IOException{
            // Calculate before publishing; a failed durable set never advances
            // its committed image or the new set stamp. A path-attempt stamp
            // already taken at begin remains conservative and invalidates loans.
            long stamp=stampOnAccept?Math.addExact(stamps,1):prior.stamp();
            var rows=new LinkedHashMap<>(prior.contents().children());
            if(value.children().isEmpty())rows.remove(path);
            else rows.put(path,value);
            var contents=new CompoundTag(rows);
            if(contents.equals(prior.contents())){
                if(stampOnAccept){stamps=stamp;namespaces.put(namespace,prior.stamped(stamp));}
                return;
            }
            var fields=new LinkedHashMap<>(prior.payload().children());
            fields.put("contents",contents);
            var next=new CompoundTag(fields);
            var publication=new SavePublication();
            try{
                var image=WorldTimeFiles.writeSavedData(prior.source(),next,stages->{
                    publication.part=SaveWriteUncertain.Part.COMMAND_STORAGE;
                    rescueStages(stages);
                });
                if(stampOnAccept)stamps=stamp;
                namespaces.put(namespace,new Namespace(image,next,contents,stamp));
                // A held path edit already took its native stamp at begin.
                // Do not reuse a key list observed on its staged before-image.
                namesAt=-1;
            }catch(IOException|RuntimeException failure){
                if(publication.part==null)throw failure;
                var uncertain=new SaveWriteUncertain(publication.part,failure);
                uncertainSave=uncertain;
                throw uncertain;
            }
        }
    }

    /** Native scoreboard save data belongs to the same exclusive world as its commands (CAL-164). */
    public synchronized StockScoreboardSave stockScoreboard()throws IOException{
        active();requireStartupReadableSave();
        if(lock.isShared())throw new IOException("scoreboard requires its exclusive world owner");
        if(stockScoreboardSave==null){
            var image=WorldTimeFiles.Image.capture(directory("data/minecraft",true).resolve("scoreboard.dat"));
            var data=image.bytes()==null?new CompoundTag(Map.of()):readData(image.path(),true,"scoreboard");
            image.verify();
            stockScoreboardSave=new StockScoreboardSave(image,data);
        }
        return stockScoreboardSave;
    }

    /** Read-only fixed-holder score lens on the real committed scoreboard.
     * Binding does not eagerly read the scoreboard file. */
    @FunctionalInterface public interface ScoreReader {
        java.util.OptionalInt score(String holder,String objective)throws IOException;
    }
    public synchronized ScoreReader scoreReader()throws IOException{
        active();requireUnfencedSave();
        if(lock.isShared())throw new IOException("scoreboard requires its exclusive world owner");
        Thread readerOwner=Thread.currentThread();
        return (holder,objective)->{
            if(Thread.currentThread()!=readerOwner)throw new IOException("scoreboard requires its world owner");
            return stockScoreboard().score(holder,objective);
        };
    }

    public final class StockScoreboardSave {
        private final Thread owner=Thread.currentThread();
        private WorldTimeFiles.Image image;
        private CompoundTag data;
        private CompoundTag indexedScores;
        private StockLentScoreIndex scores;
        private boolean initialClaimed,changedSinceLoad;
        private StockScoreboardSave(WorldTimeFiles.Image image,CompoundTag data){
            this.image=image;this.data=data;
        }
        private void check()throws IOException{
            active();requireUnfencedSave();
            if(lock.isShared()||Thread.currentThread()!=owner)
                throw new IOException("scoreboard requires its world owner");
        }
        public CompoundTag data()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireStartupReadableSave();
                if(lock.isShared()||Thread.currentThread()!=owner)throw new IOException("scoreboard requires its world owner");
                return data;
            }
        }
        private java.util.OptionalInt score(String holder,String objective)throws IOException{
            synchronized(SavedWorldStart.this){
                check();
                // Share unaffected immutable holder partitions after a real
                // committed image change; refused saves never replace the
                // image or index. Native region lending/stamps remain separate.
                if(indexedScores!=data){
                    scores=scores==null?StockLentScoreIndex.build(data):scores.refresh(indexedScores,data);
                    indexedScores=data;
                }
                return scores.score(holder,objective);
            }
        }
        public void checkpoint(CompoundTag before,CompoundTag next)throws IOException{
            synchronized(SavedWorldStart.this){
                check();
                if(fixedPending.containsKey(ordinaryInitialScoreOwner))
                    throw new IOException("initial scoreboard awaits exact physical checkpoint");
requireKnownSave();
                if(!data.equals(before))throw new IOException("scoreboard owner snapshot changed");
                if(next.equals(data))return;
                changedSinceLoad=true; // never overwrite younger actual committed edits
                var publication=new SavePublication();
                try{
                    image=WorldTimeFiles.writeSavedData(image,next,stages->{
                        publication.part=SaveWriteUncertain.Part.SCOREBOARD;
                        rescueStages(stages);
                    });
                    data=next;
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;
                    throw uncertain;
                }
            }
        }
    }

    /** The actual existing scoreboard owner may publish native first
     * saved ordering, without lending or changing the live command view. */
    public synchronized Optional<StockInitialScoreboardSave> prepareOrdinaryInitialScoreboard()throws IOException{
        active();requireKnownSave();
        if(!ordinaryEmptyTraderScope())return Optional.empty();
        var board=stockScoreboard();
        if(board.initialClaimed||board.changedSinceLoad)return Optional.empty();
        try{
            board.check();
            var source=WorldTimeFiles.OrdinaryInitialScoreSource.capture(root);
            if(source==null||!source.image().path().equals(board.image.path())
                    ||!Arrays.equals(source.image().bytes(),board.image.bytes()))return Optional.empty();
            var data=source.canonicalData();
            if(!data.equals(board.data))return Optional.empty();
            var packed=calcite.runtime.StockInitialScoreboardData.packed(data);
            // Restrict this cold-proof owner to a stable packed stream;
            // wrapping collision clusters with a different second load
            // remain on the prior existing scoreboard source path.
            if(!calcite.runtime.StockInitialScoreboardData.packed(packed).equals(packed))return Optional.empty();
            // Native fresh packs an absent file once; load compares
            // its normalized saved order against its live packed order.
            // A current already-packed source remains untouched.
            if(source.image().bytes()!=null&&packed.equals(data))return Optional.empty();
            source.verify();board.initialClaimed=true;
            ordinaryInitialScoreOwner=new StockInitialScoreboardSave(board,source,board.image,board.data,packed);
            return Optional.of(ordinaryInitialScoreOwner);
        }catch(IOException|IllegalArgumentException unsuitable){return Optional.empty();}
    }
    /** Exact cut of a particular already-owned fixed ordinary bank. It
     * neither claims a new live owner nor retires a dirty generation. The
     * accepted ordinal also invalidates a duplicate cut when publication
     * kept the same physical source (native saved-data no-op). */
    static final class OrdinaryFixedSave<S extends WorldTimeFiles.FixedOrdinarySource<S>> {
        private final Object owner;
        private final long ordinal,dirtyEpoch,tick;
        private final StockWorldRescue journal;
        private final WorldTimeFiles.FixedOrdinaryCapture<S> file;
        private OrdinaryFixedSave(Object owner,long ordinal,long dirtyEpoch,StockWorldRescue journal,long tick,WorldTimeFiles.FixedOrdinaryCapture<S> file){
            this.owner=owner;this.ordinal=ordinal;this.dirtyEpoch=dirtyEpoch;this.journal=journal;this.tick=tick;this.file=file;
        }
        Path target(){return file.target();}
        long tick(){return tick;}
        byte[] exact(){return file.exact();}
        boolean hasIntent(){return file.hasIntent();}
        private void require(Object current,long generation,S source)throws IOException{
            if(owner!=current||ordinal!=generation||file.source()!=source)
                throw new IOException("stale ordinary fixed saved data capture");
        }
        private void requireScalarJournal(StockWorldRescue current,long currentTick)throws IOException{
            if(journal!=current||tick!=currentTick)throw new IOException("ordinary fixed saved data scalar journal cut changed");
        }
        private S accepted(WorldTimeFiles.FixedOrdinaryReceipt<S> receipt)throws IOException{
            return file.accept(receipt);
        }
    }

    public final class StockInitialScoreboardSave{
        private final StockScoreboardSave board;
        private final WorldTimeFiles.OrdinaryInitialScoreSource source;
        private final WorldTimeFiles.Image beforeImage;
        private final CompoundTag beforeData,packed;
        private boolean disabled;
        private long acceptedOrdinal;
        private WorldTimeFiles.StagedWitness stagedWitness;
        private StockInitialScoreboardSave(StockScoreboardSave board,WorldTimeFiles.OrdinaryInitialScoreSource source,
                WorldTimeFiles.Image beforeImage,CompoundTag beforeData,CompoundTag packed){
            this.board=board;this.source=source;this.beforeImage=beforeImage;this.beforeData=beforeData;this.packed=packed;
        }
        void observeStage(WorldTimeFiles.StagedWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                if(disabled||stagedWitness!=null||!ordinaryEmptyTraderScope())throw new IOException("initial scoreboard witness is not owned");
                stagedWitness=Objects.requireNonNull(witness);
            }
        }
        public void disable(){synchronized(SavedWorldStart.this){disabled=true;}}
        private boolean current(){
            return !disabled&&ordinaryEmptyTraderScope()&&!board.changedSinceLoad&&board.data==beforeData&&board.image==beforeImage;
        }
        OrdinaryFixedSave<WorldTimeFiles.OrdinaryInitialScoreSource> captureCheckpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(!current())return null;
                board.check();
                return new OrdinaryFixedSave<>(this,acceptedOrdinal,0,rescue,capturedRescueTick(),WorldTimeFiles.captureOrdinaryInitialScoreData(source,packed));
            }
        }
        private void acceptCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryInitialScoreSource> cut,
                WorldTimeFiles.FixedOrdinaryReceipt<WorldTimeFiles.OrdinaryInitialScoreSource> receipt)throws IOException{
            if(!current())throw new IOException("initial scoreboard capture owner changed");
            cut.require(this,acceptedOrdinal,source);
            // Only physical row order (or absence) changes. The logical
            // command snapshot and its existing indexed view stay owned.
            board.image=cut.accepted(receipt).image();acceptedOrdinal++;disabled=true;
        }
        public boolean hasCheckpointWork(){synchronized(SavedWorldStart.this){return current();}}
        public void checkpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                if(fixedPending.containsKey(this)){active();requireKnownSave();return;}
                var cut=captureCheckpoint();
                if(cut==null){disabled=true;return;}
                publishCheckpoint(cut);
            }
        }
        void publishCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryInitialScoreSource> cut)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(cut==null||!(current()))throw new IOException("ordinary fixed saved data capture no longer owned");
                cut.require(this,acceptedOrdinal,source);cut.requireScalarJournal(rescue,capturedRescueTick());
                var publication=new SavePublication();
                try{
                    var receipt=cut.file.publish((witness,exact)->{
                        var stage=new WorldTimeFiles.Staged(witness.target(),witness.physical());
                        publication.part=SaveWriteUncertain.Part.SCOREBOARD;
                        if(rescue!=null)rescue.ordinaryInitialScoreboard(stage,exact);
                        if(stagedWitness!=null)stagedWitness.staged(List.of(stage));
                    });
                    acceptCheckpoint(cut,receipt);
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                }
            }
        }
    }

    public ServerDataPacks dataPacks(){return dataPacks;}
    public boolean stockTemplateOverridesAbsent(){return Files.notExists(root.resolve("generated"),java.nio.file.LinkOption.NOFOLLOW_LINKS);}
    /** The same registry view must be used for configuration, join and dimension transfers. */
    public synchronized PinnedVanillaRegistrySnapshot registry(PinnedVanillaRegistrySnapshot base)throws IOException {
        active();requireOrdinaryRegistry();ordinaryRegistryUsed=true;
        if(!dataPacks.hasWorldChanges()){
            if(!base.pristineVerifiedExport()){
                ServerRegistryEntries.validateDimensionHolders(base);
                ServerRegistryEntries.validateTimelineMarkers(base);
            }
            return base;
        }
        var bound=ServerRegistryEntries.bind(dataPacks,base,dimensionTypes);
        biomeBindings=new ServerBiomeBindings(bound,dataPacks);
        return bound;
    }

    private synchronized SavedChunkFeed chunkFeed(Path region, Realm realm,SavedChunkFeed.BlockEntityProjection projection)throws IOException {
        requireOrdinaryRegistry();ordinaryRegistryUsed=true;
        var vanilla=VanillaWorldRegistries.v26_4_1();
        var biomes=biomeBindings;
        if(biomes==null) {
            if(dataPacks.hasWorldChanges())throw new IOException("bind world registries before opening chunk storage");
            return SavedChunkFeed.vanilla(region,realm.bounds(),projection);
        }
        int plains=biomes.decode(new StringTag("minecraft:plains"));
        var properties=ChunkProperties.vanilla26_4_1().withBiomeRegistry(biomes.size(),plains);
        return new SavedChunkFeed(region,realm.bounds(),properties,vanilla.blockStates(),biomes,projection);
    }
    /** Seed from the same saved generation settings used to open the stock worlds. */
    public long commandSeed()throws IOException {
        active();
        return longValue(readData(directory("data/minecraft",true).resolve("world_gen_settings.dat"),true,"world_gen_settings")
                .children().get("seed"),true);
    }

    /** Bind an exact frozen descriptor epoch before any ordinary terrain,
     * player or registry admission. This is a physical cold owner, not a live
     * simulation or client-remapping capability. */
    public synchronized DeclaredBlockStorage openDeclaredBlockStorage(calcite.plugin.CalciteV1Registry.BlockEpoch epoch)throws IOException{
        checkDeclaredOwnership(false);
        var claimed=Objects.requireNonNull(epoch).claim();boolean accepted=false;
        try{var storage=bindDeclaredBlockStorage(claimed,false);accepted=true;return storage;}
        finally{if(!accepted){claimed.close();declaredRegistryPresent=DeclaredBlockStorage.markerPresent(root);}}
    }
    private void checkDeclaredOwnership(boolean early)throws IOException{
        active();requireUnfencedSave();
        if(!level.initialized()||lock.isShared()||poseContinuity!=early||editableContinuity||ticketedBootstrap||ordinaryRegistryUsed
                ||declaredBlockStorage!=null||!stockStorageOpened.isEmpty()||voidFrontier!=null||managedProviderQueue!=null||managedRuntime!=null
                ||rescue!=null||stockClockSave!=null||!playerSessions.isEmpty()||!pendingPlayerSaves.isEmpty()
                ||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla")))
            throw new IOException("declared-block storage requires the fresh exclusive explicit stock world");
    }
    private synchronized DeclaredBlockStorage bindDeclaredBlockStorage(calcite.plugin.CalciteV1Registry.BlockLease claimed,
            boolean early)throws IOException{
        checkDeclaredOwnership(early);
        var realm=realm(OVERWORLD).orElseThrow(()->new IOException("declared-block storage requires the stock Overworld"));
        if(!realm.type().equals(OVERWORLD))throw new IOException("unsupported declared-block dimension type");
        var region=directory(dimensionPath(OVERWORLD)+"/region",true);
        var storage=new DeclaredBlockStorage(this,claimed,root,region,realm.bounds());
        declaredBlockStorage=storage;declaredRegistryPresent=true;return storage;
    }
    synchronized void checkDeclaredStorage(DeclaredBlockStorage storage)throws IOException{
        active();requireUnfencedSave();
        if(declaredBlockStorage!=storage||!declaredRegistryPresent||lock.isShared())throw new IOException("foreign declared-block storage owner");
    }
    synchronized calcite.runtime.RegionCounters.Seeds declaredConstructorSeeds(DeclaredBlockStorage storage)throws IOException{
        checkDeclaredStorage(storage);return playerEntitySeeds;
    }
    synchronized SaveWriteUncertain declaredPickupUncertain(DeclaredBlockStorage storage,Throwable failure){
        if(declaredBlockStorage!=storage)throw new IllegalStateException("foreign declared pickup owner");
        var fence=new SaveWriteUncertain(SaveWriteUncertain.Part.ENTITIES,failure);uncertainSave=fence;return fence;
    }
    synchronized SaveWriteUncertain declaredTerrainUncertain(DeclaredBlockStorage storage,Throwable failure){
        if(declaredBlockStorage!=storage)throw new IllegalStateException("foreign declared-block storage owner");
        var fence=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure);uncertainSave=fence;return fence;
    }
    private void requireOrdinaryRegistry()throws IOException{
        if(declaredRegistryPresent||declaredBlockStorage!=null)throw new IOException("declared-block world is fenced from ordinary stock terrain and players");
    }
    /** Opt in to one owner-bound frontier on a locked, stock Void save; no listener or generation yet. */
    public synchronized VoidChunkFrontier openVoidFrontier(VoidChunkGeneration generation)throws IOException{
        active();
        requireKnownSave();
        if(lock.isShared()||editableContinuity||voidFrontier!=null||!stockStorageOpened.isEmpty())
            throw new IOException("Void frontier requires its own exclusive noneditable saved-world owner");
        if(!level.spawn().dimension().equals(OVERWORLD))
            throw new IOException("Void frontier requires an Overworld spawn");
        verifyVoidFrontierSettings(Objects.requireNonNull(generation));
        voidFrontier=new VoidChunkFrontier(this,generation);
        return voidFrontier;
    }

    /** Bind lightweight saved-start assets independently of noise and generation workers. */
    public synchronized void bindSavedStructureAssets(StructureAssets assets) throws IOException {
        active();
        if(savedTemplateGeometry!=null||!stockStorageOpened.isEmpty())
            throw new IOException("saved structure assets must be bound before opening chunk storage");
        savedTemplateGeometry=new SavedTemplateGeometry(Objects.requireNonNull(assets),dataPacks,root.resolve("generated"));
    }

    /** Read or publish precise local function holds before any simulation/storage owner opens.
     * Only an explicitly selected current source digest may create a hold. */
    public synchronized calcite.pack.ServerFunctions prepareFunctionHolds(calcite.pack.ServerFunctions catalog,
            String selected,boolean replay)throws IOException{
        active();
        boolean constructing=constructingStockBoot();
        if(constructing){
            requireBootConstructionRead();
            if(selected!=null||replay)throw new IOException("function hold mutation is unavailable during stock construction");
        }else requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty())
            throw new IOException("function holds need the exclusive cold save owner");
        if(!constructing)return StockFunctionHolds.open(root,catalog,selected,replay);
        var image=WorldTimeFiles.Image.capture(root.resolve(StockFunctionHolds.NAME));
        var loaded=StockFunctionHolds.open(root,catalog,null,false);
        image.verify();bootConstruction.remember(image);return loaded;
    }

    /** Only the existing supervised, exact function-fault owner may select
     * the no-rescue handed-write-only drain. This is a read-only lease gate;
     * no new storage, player, registry or recovery capability is conveyed. */
    /** The tick owner already holds a constructed stock world. Do not take
     * the saved-world I/O monitor here: an accepted metadata writer may own
     * it, and the fault must revoke new work before waiting for that writer.
     * Registry/provider bindings cannot change behind this live owner. The
     * short separate player reservation lock remains authoritative. */
    public boolean canDrainHandedFunctionFault(){
        active();
        synchronized(playerSessions){
            return rescue==null&&(firstLevel==null||firstLevel.ready)&&!lock.isShared()
                    &&!editableContinuity&&ticketedBootstrap&&managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null
                    &&!declaredRegistryPresent&&declaredBlockStorage==null&&voidFrontier==null
                    &&bootConstruction==null&&!bootConstructionFailed&&level.initialized()&&stockClockSave!=null
                    &&dataPacks.stockFunctionFaultSourcesOnly()&&uncertainSave==null&&playerSessions.isEmpty()&&pendingPlayerSaves.isEmpty()
                    &&pendingReconnects.isEmpty()&&failedPlayerSessions.isEmpty()&&failedPlayerMigrations.isEmpty();
        }
    }

    /** Invoked only after the actual stock owner and all storage workers drained without error.
     * The still-exclusive saved-world lease and exact matched catalog bound this late publication. */
    public synchronized void persistRecoveredFunction(calcite.pack.ServerFunctions catalog,
            calcite.runtime.StockFunctionCommands.FunctionSite site)throws IOException{
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||stockClockSave==null||stockClockSave.inFlight!=null
                ||!stagedStockRegions.isEmpty()||!awaitingStockRegionResults.isEmpty()
                ||!playerSessions.isEmpty()||!pendingPlayerSaves.isEmpty()||!failedPlayerSessions.isEmpty()
                ||!failedPlayerMigrations.isEmpty()||!catalog.matches(site.id(),site.sourceSha256()))
            throw new IOException("recovered function has no drained exact world lease");
        StockFunctionHolds.open(root,catalog,site.id()+"="+site.sourceSha256(),false);
    }

    /** Explicit cold provider read of one existing managed realm. The actual save lease remains held
     * until provider flush/close and final identity revalidation; no player, live chunk or Anvil owner. */
    public synchronized ManagedProviderRealm.Result readManagedProvider(String owner,String dimension,CompoundTag request,
            Path journal,calcite.plugin.PluginHost host,List<calcite.plugin.CalciteV1StorageWire.Key> keys)throws IOException{
        if(managedProviderQueue!=null)throw new IOException("managed provider is held by its queued save owner");
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||rescue!=null||stockClockSave!=null||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla")))
            throw new IOException("managed provider requires an idle exclusive stock save");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))throw new IOException("managed provider collides with published dimension");
        var folder=directory(dimensionPath(dimension),true);
        return ManagedProviderRealm.read(root,folder,dimension,request,journal,lock,host,keys);
    }

    /** Explicit cold batch of exact current provider records; the synced journal is owned until
     * a fresh provider reader confirms the durable revision/payload of every mutation. */
    public synchronized ManagedProviderRealm.Commit writeManagedProvider(String owner,String dimension,CompoundTag request,
            Path journal,calcite.plugin.PluginHost host,List<ManagedProviderRealm.Edit> edits)throws IOException{
        if(managedProviderQueue!=null)throw new IOException("managed provider is held by its queued save owner");
        return managedProviderMutation(owner,dimension,request,journal,host,edits,false);
    }
    public synchronized ManagedProviderRealm.Commit recoverManagedProvider(String owner,String dimension,CompoundTag request,
            Path journal,calcite.plugin.PluginHost host)throws IOException{
        if(managedProviderQueue!=null)throw new IOException("managed provider is held by its queued save owner");
        return managedProviderMutation(owner,dimension,request,journal,host,List.of(),true);
    }
    private ManagedProviderRealm.Commit managedProviderMutation(String owner,String dimension,CompoundTag request,
            Path journal,calcite.plugin.PluginHost host,List<ManagedProviderRealm.Edit> edits,boolean recovering)throws IOException{
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||rescue!=null||stockClockSave!=null||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla")))
            throw new IOException("managed provider requires an idle exclusive stock save");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))throw new IOException("managed provider collides with published dimension");
        var folder=directory(dimensionPath(dimension),true);
        return ManagedProviderRealm.write(root,folder,dimension,request,journal,lock,host,edits,metadata().time(),recovering);
    }

    /** One actual locally managed provider saving owner, with its own retry every second even
     * without callers. It must drain before this exclusive saved-world lease can be released. */
    public synchronized ManagedProviderSaveQueue openManagedProviderQueue(String owner,String dimension,CompoundTag request,
            Path journal,calcite.plugin.PluginHost host)throws IOException{
        if(managedProviderQueue!=null)throw new IOException("a managed provider save queue is already held");
        var folder=queuedProviderFolder(owner,dimension);
        var initial=ManagedProviderRealm.queueSource(root,folder,dimension,request,journal,lock,host,null,List.of());
        if(!host.hasTrustedLocalStorage(initial.stamp().provider()))throw new IOException("queued provider not enabled and trusted");
        var queue=new ManagedProviderSaveQueue(this,owner,dimension,request,journal,host,initial);
        managedProviderQueue=queue;queue.start();return queue;
    }
    private Path queuedProviderFolder(String owner,String dimension)throws IOException{
        active();requireKnownSave();
        if(lock.isShared()||poseContinuity||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||rescue!=null||stockClockSave!=null||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla")))
            throw new IOException("queued provider requires idle exclusive cold-world owner");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))throw new IOException("queued provider collides with published dimension");
        return directory(dimensionPath(dimension),true);
    }
    synchronized ManagedProviderRealm.QueueSource queuedProviderSource(ManagedProviderSaveQueue queue,List<calcite.plugin.CalciteV1StorageWire.Key> keys)throws IOException{
        if(managedProviderQueue!=queue)throw new IOException("queued provider lease ended");
        return ManagedProviderRealm.queueSource(root,queuedProviderFolder(queue.owner(),queue.dimension()),queue.dimension(),queue.request(),
                queue.journal(),lock,queue.host(),queue.stamp(),keys);
    }
    synchronized ManagedProviderRealm.QueueSource queuedGeneratedProviderSource(ManagedProviderSaveQueue queue,List<calcite.plugin.CalciteV1StorageWire.Key> keys)throws IOException{
        if(managedProviderQueue!=queue)throw new IOException("queued provider lease ended");
        return ManagedProviderRealm.queueSource(root,queuedProviderFolder(queue.owner(),queue.dimension()),queue.dimension(),queue.request(),
                queue.journal(),lock,queue.host(),queue.stamp(),keys,true);
    }
    /** Detached actual generation of the exact existing local pinned provider's stock
     * descriptor. No live dimension, provider registration or guest authority is added. */
    synchronized StockWorldGeneration queuedProviderGeneration(ManagedProviderSaveQueue queue,SurfaceAssets surfaces,
            CarverAssets carvers,Path facts,StockWorldGeneration.Structures assets)throws IOException{
        if(managedProviderQueue!=queue)throw new IOException("queued provider lease ended");
        queuedProviderFolder(queue.owner(),queue.dimension());
        var f=queue.request().children();String type=text(f.get("dimension_type")),generator=text(f.get("generator"));
        boolean normal="minecraft:overworld".equals(type)&&Set.of("minecraft:overworld","minecraft:normal","minecraft:noise").contains(generator);
        boolean end="minecraft:the_end".equals(type)&&"minecraft:end".equals(generator);
        if(!normal&&!end)throw new IOException("generated provider requires exact stock normal or End source");
        var base=realms.stream().filter(r->r.name().equals(type)&&r.type().equals(type)).findFirst().orElseThrow(()->new IOException("no verified stock provider dimension type"));
        var gen=readData(directory("data/minecraft",true).resolve("world_gen_settings.dat"),true,"world_gen_settings");
        if(flag(gen.children().getOrDefault("generate_structures",gen.children().get("generate_features")),true))
            throw new IOException("generated provider source requires existing structure-free stock settings");
        return ManagedAnvilRealm.generation(queue.dimension(),queue.request(),base.bounds(),false,surfaces,carvers,facts,assets);
    }
    synchronized ManagedProviderRealm.GeneratedAppend queuedGeneratedProviderAppend(ManagedProviderSaveQueue queue,List<ManagedProviderRealm.Edit> edits,boolean force)throws IOException{
        if(managedProviderQueue!=queue)throw new IOException("queued provider lease ended");
        return ManagedProviderRealm.appendGenerated(root,queuedProviderFolder(queue.owner(),queue.dimension()),queue.dimension(),queue.request(),
                queue.journal(),lock,queue.host(),edits,metadata().time(),queue.stamp(),force);
    }
    synchronized ManagedProviderRealm.Commit queuedProviderWrite(ManagedProviderSaveQueue queue,List<ManagedProviderRealm.Edit> edits,boolean recovery)throws IOException{
        if(managedProviderQueue!=queue)throw new IOException("queued provider lease ended");
        var folder=queuedProviderFolder(queue.owner(),queue.dimension());
        if(recovery)return ManagedProviderRealm.write(root,folder,queue.dimension(),queue.request(),queue.journal(),lock,queue.host(),edits,metadata().time(),true,queue.stamp());
        return ManagedProviderRealm.checkpoint(root,folder,queue.dimension(),queue.request(),queue.journal(),lock,queue.host(),edits,metadata().time(),queue.stamp(),queue.policy());
    }
    synchronized void releaseManagedProviderQueue(ManagedProviderSaveQueue queue){if(managedProviderQueue==queue)managedProviderQueue=null;}

    /** Select generation from the current saved settings for a later ticketed storage lease. */
    public synchronized StockWorldGeneration stockGeneration(String dimension,SurfaceAssets surfaces,
            CarverAssets carvers,Path featureFacts,StockWorldGeneration.Structures structures)throws IOException {
        active();requireKnownStartupRead();
        if(dataPacks.hasWorldChanges()&&(biomeBindings==null||!biomeBindings.stockMapping()))
            throw new IOException("stock generation requires the stock biome ID mapping");
        if(realms.stream().noneMatch(r->r.name().equals(dimension)))throw new IOException("unknown generation dimension");
        var settings=directory("data/minecraft",true).resolve("world_gen_settings.dat");
        var realm=realm(dimension).orElseThrow(()->new IOException("unknown generation dimension"));
        return StockWorldGeneration.open(readData(settings,true,"world_gen_settings"),dimension,surfaces,carvers,featureFacts,structures,
                realm.bounds());
    }

    /** Capture the configured generator catalogue in one exact saved-data
     * read. This is detached preparation only; every storage binding still
     * verifies its expected settings and the first save barrier. */
    public synchronized Map<String,StockWorldGeneration> prepareStockGenerations(SurfaceAssets surfaces,
            CarverAssets carvers,Path featureFacts,StockWorldGeneration.Structures structures)throws IOException{
        active();requireKnownStartupRead();
        if(dataPacks.hasWorldChanges()&&(biomeBindings==null||!biomeBindings.stockMapping()))
            throw new IOException("stock generation requires the stock biome ID mapping");
        var settings=readData(directory("data/minecraft",true).resolve("world_gen_settings.dat"),true,"world_gen_settings");
        // Region reads borrow this same configured immutable generation image,
        // before heavier per-realm generator construction can consume the overlap.
        prepareStockStartupRegionReads(settings);
        var prepared=new LinkedHashMap<String,StockWorldGeneration>();
        for(var realm:realms)prepared.put(realm.name(),StockWorldGeneration.open(settings,realm.name(),surfaces,
                carvers,featureFacts,structures,realm.bounds()));
        return Map.copyOf(prepared);
    }

    /** Native managed Anvil stage_new -> descriptor -> publish, only under
     * the exact exclusive cold stock save. The admitted generator is constructed
     * before any new directory appears; no dynamic guest capability is installed. */
    public synchronized ManagedRealmCreation.Result createManagedRealm(String owner,String dimension,
            CompoundTag request,Path assets)throws IOException{
        return createManagedRealm(owner,dimension,request,assets,null);
    }
    synchronized ManagedRealmCreation.Result createManagedRealm(String owner,String dimension,
            CompoundTag request,Path assets,ManagedRealmCreation.Cut cut)throws IOException{
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||stockClockSave!=null||rescue!=null||firstLevel!=null||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())
            throw new IOException("managed creation requires an idle exclusive stock world");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        ManagedRealmRollback.requireNoPending(root,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))throw new IOException("managed world collides with a published dimension");
        ManagedRealmCreation.validateDescriptor(request);
        String type=text(request.children().get("dimension_type"));
        var base=realms.stream().filter(r->r.name().equals(type)&&r.type().equals(type)).findFirst()
                .orElseThrow(()->new IOException("no verified stock dimension type "+type));
        var gen=readData(directory("data/minecraft",true).resolve("world_gen_settings.dat"),true,"world_gen_settings");
        boolean generates=flag(gen.children().getOrDefault("generate_structures",gen.children().get("generate_features")),true);
        StockWorldGeneration.Structures structures=null;
        if(generates){
            var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
            structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),bundle),
                    JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        }
        var generation=ManagedAnvilRealm.generation(dimension,request,base.bounds(),generates,
                SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),
                assets.resolve("features.gz"),structures);
        return ManagedRealmCreation.publish(root,dimension,request,generation,lock,cut);
    }

    /** Internal cold preparation of an existing, explicitly named plugin realm. Never registers it,
     * grants access, starts a worker, creates a directory or changes the session's saved settings. */
    synchronized ManagedAnvilRealm prepareManagedRealm(String owner,String dimension,
            CompoundTag request,SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures structures)throws IOException {
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())
            throw new IOException("managed realm preparation requires an idle stock save");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))
            throw new IOException("managed world collides with a published dimension");
        ManagedRealmRollback.requireNoPending(root,dimension);
        String prefix=dimensionPath(dimension);
        var folder=directory(prefix,true);
        var metadata=ManagedAnvilRealm.verify(root,folder,request);
        var type=text(metadata.children().get("dimension_type"));
        var base=realms.stream().filter(r->r.name().equals(type)&&r.type().equals(type)).findFirst()
                .orElseThrow(()->new IOException("no verified stock dimension type "+type));
        var global=directory("data/minecraft",true);
        var gen=readData(global.resolve("world_gen_settings.dat"),true,"world_gen_settings");
        boolean generates=flag(gen.children().getOrDefault("generate_structures",gen.children().get("generate_features")),true);
        var generator=ManagedAnvilRealm.generation(dimension,metadata,base.bounds(),generates,surfaces,carvers,facts,structures);
        var borderPath=directory(prefix+"/data/minecraft",false).resolve("world_border.dat");
        var border=readData(borderPath,false,"world_border");
        var local=border.children().get("calcite:world_settings");
        if(local!=null&&!(local instanceof CompoundTag))throw new IOException("invalid managed realm settings");
        var settings=local==null?new CompoundTag(Map.of()):(CompoundTag)local;
        return ManagedAnvilRealm.load(generator,base,settings,stockClockStart(),stockWeatherStart(),stockGameRules());
    }

    private volatile ManagedRuntimeLease managedRuntime;
    public synchronized boolean ownsManagedRuntime(ManagedRuntimeLease candidate){
        active();return candidate!=null&&candidate==managedRuntime;
    }
    private volatile ManagedPlayerSource managedPlayerSource;
    /** Exact independent existing player checkpoint under the same private
     * managed descriptor lease. No normal PlayerSession, no write authority,
     * no client admission or stock-world fallback. */
    public final class ManagedPlayerSource implements AutoCloseable {
        private final ManagedRuntimeLease realm;
        private final UUID player;
        private final SavedPlayerPosition pose;
        private final PlayerSaveFiles.CheckpointSource before;
        private final PlayerSaveFiles.PreparedCheckpoint unchanged;
        private final CompoundTag data;
        private boolean released,committed;
        private ManagedPlayerSource(ManagedRuntimeLease realm,UUID player,SavedPlayerPosition pose,
                PlayerSaveFiles.CheckpointSource before,PlayerSaveFiles.PreparedCheckpoint unchanged,CompoundTag data){
            this.realm=realm;this.player=player;this.pose=pose;this.before=before;this.unchanged=unchanged;this.data=data;
        }
        public UUID player(){return player;}
        public SavedPlayerPosition pose(){return pose;}
        public void verify()throws IOException{synchronized(SavedWorldStart.this){
            active();if(released||committed||managedPlayerSource!=this||managedRuntime!=realm||!playerSessions.isEmpty())throw new IOException("managed player source retired or foreign");
            realm.verifyQuery();players.verifyCheckpoint(before);
        }}
        public byte[] unchangedCheckpointCandidate()throws IOException{verify();return unchanged.bytes();}
        public record StockPresentation(int selected,calcite.wire.PlayContainerPackets.ContentUpdate<calcite.wire.ScalarItemStacks.Stack> inventory){}
        public StockPresentation presentation()throws IOException{
            verify();int selected=integer(data.children().get("SelectedItemSlot"),0);
            if(selected<0||selected>8)throw new IOException("managed local saved slot invalid");
            var inventory=players.stockInventory().restore(data);var slots=new ArrayList<calcite.wire.ScalarItemStacks.Stack>(46);
            for(int i=0;i<46;i++)slots.add(inventory.menuSlot(i));return new StockPresentation(selected,new calcite.wire.PlayContainerPackets.ContentUpdate<>(0,0,slots,null));
        }
        /** Actual clean departing local actor's opaque receipt may change only
         * the saved position and angles, retaining original game mode, stock,
         * effects and every other existing player field. */
        public void commitVerifiedDeparture(calcite.runtime.TicketedStockWorld.MultiDimension.ManagedHeadless.LocalContext.LocalPose.Departure departure)throws IOException{
            verify();var finalPose=Objects.requireNonNull(departure).take(this);
            if(!finalPose.dimension().orElse("").equals(realm.generator().dimension()))throw new IOException("managed departure realm differs");
            var next=PlayerSaveFiles.withPose(data,realm.generator().dimension(),finalPose.position().orElseThrow(),finalPose.rotation().orElseThrow());
            var prepared=PlayerSaveFiles.prepareCheckpoint(before,next);var writer=new PlayerSaveFiles(directory("players/data",true),Clock.systemUTC());boolean[] begun={false};
            try{
                var published=writer.publishCheckpoint(prepared,()->{verify();departure.verifyForPublish(this);begun[0]=true;});
                writer.verifyCheckpoint(published);committed=true;
            }catch(IOException|RuntimeException failure){
                if(begun[0]){synchronized(playerSessions){failedPlayerSessions.add(player);}realm.fence();var fence=new SaveWriteUncertain(SaveWriteUncertain.Part.PLAYER,failure);uncertainSave=fence;throw fence;}
                if(failure instanceof IOException io)throw io;throw new IOException("managed local departure checkpoint refused",failure);
            }
        }
        @Override public void close(){synchronized(SavedWorldStart.this){
            if(released)return;if(managedPlayerSource!=this)throw new IllegalStateException("managed player source no longer owned");released=true;managedPlayerSource=null;
        }}
    }
    public synchronized ManagedPlayerSource captureManagedPlayerSource(ManagedRuntimeLease realm,UUID approved)throws IOException{
        active();if(!poseContinuity||editableContinuity||managedRuntime!=realm||realm==null||!realm.adoptedOverworld()||managedPlayerSource!=null||!playerSessions.isEmpty()||!pendingPlayerSaves.isEmpty())
            throw new IOException("explicit private managed pose owner unavailable");
        Objects.requireNonNull(approved);realm.verifyQuery();var capture=players.captureCheckpoint(approved);
        var data=capture.current().orElseThrow(()->new IOException("managed local pose requires existing current player"));var f=data.children();var pose=SavedPlayerPosition.read(data);
        if(pose.diagnostic().isPresent()||!pose.dimension().orElse("").equals(realm.generator().dimension())||pose.position().isEmpty()||pose.rotation().isEmpty())
            throw new IOException("saved player does not belong to selected managed realm");
        if(integer(f.get("playerGameType"),level.gameType())!=0||f.containsKey("RootVehicle")||f.containsKey("SleepingX")||f.containsKey("SleepingY")||f.containsKey("SleepingZ")||integer(f.get("PortalCooldown"),0)!=0)
            throw new IOException("managed local pose requires stationary Survival source");
        for(String key:List.of("active_effects","ActiveEffects"))if(f.get(key)!=null&&(!(f.get(key) instanceof ListTag list)||!list.elements().isEmpty()))throw new IOException("managed local pose effects unavailable");
        if(f.get("Motion")!=null&&(!(f.get("Motion") instanceof ListTag motion)||motion.elements().size()!=3||motion.elements().stream().anyMatch(v->{var n=BlockEntitySaveOracle.number(v);return n==null||n.doubleValue()!=0;})))
            throw new IOException("managed local pose movement not stationary");
        if(f.get("abilities") instanceof CompoundTag abilities&&(flag(abilities.children().get("flying"),false)||flag(abilities.children().get("mayfly"),false)||flag(abilities.children().get("instabuild"),false)))throw new IOException("managed local pose flight/creative unsupported");
        var health=BlockEntitySaveOracle.number(f.get("Health"));if(health!=null&&(!Double.isFinite(health.doubleValue())||health.doubleValue()<=0))throw new IOException("managed local pose source not alive");
        var unchanged=PlayerSaveFiles.prepareCheckpoint(capture.source(),data);players.verifyCheckpoint(capture.source());
        var source=new ManagedPlayerSource(realm,approved,pose,capture.source(),unchanged,data);managedPlayerSource=source;return source;
    }
    /** Explicit private local managed runtime, not a public realm or player
     * registry entry. Exact checked stock End owners or one paused normal-noise
     * Overworld FULL with proven zero initial farm use their own journals. */
    public synchronized ManagedRuntimeLease openManagedRuntime(String owner,String dimension,CompoundTag request,
            Path assets,ChunkPos center,Path journal)throws IOException {
        return openManagedRuntime(owner,dimension,request,assets,center,journal,false);
    }
    public synchronized ManagedRuntimeLease openManagedRuntime(String owner,String dimension,CompoundTag request,
            Path assets,ChunkPos center,Path journal,boolean resident)throws IOException{
        return openManagedRuntime(owner,dimension,request,assets,center,journal,resident,null);
    }
    public synchronized ManagedRuntimeLease openManagedRuntime(String owner,String dimension,CompoundTag request,
            Path assets,ChunkPos center,Path journal,boolean resident,Set<ChunkPos> ordinaryCenters)throws IOException{
        return openManagedRuntime(owner,dimension,request,assets,center,journal,resident,ordinaryCenters,false);
    }
    /** Opt-in local, paused stock PREGEN including actual source-proved initial farm rows.
     * Does not admit resident ticks, players, foreign registries or plugin worlds. */
    public synchronized ManagedRuntimeLease openManagedFarmRuntime(String owner,String dimension,CompoundTag request,
            Path assets,ChunkPos center,Path journal)throws IOException{
        return openManagedRuntime(owner,dimension,request,assets,center,journal,false,null,true);
    }
    private ManagedRuntimeLease openManagedRuntime(String owner,String dimension,CompoundTag request,
            Path assets,ChunkPos center,Path journal,boolean resident,Set<ChunkPos> ordinaryCenters,boolean farm)throws IOException{
        active();requireKnownSave();
        if(managedRuntime!=null||managedProviderQueue!=null||lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()
                ||!playerSessions.isEmpty()||stockClockSave!=null||rescue!=null||firstLevel!=null
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())
            throw new IOException("private managed runtime requires an idle exclusive stock save");
        boolean end=new StringTag("minecraft:the_end").equals(request.children().get("dimension_type"))&&
                new StringTag("minecraft:end").equals(request.children().get("generator"));
        boolean noiseOverworld=new StringTag("minecraft:overworld").equals(request.children().get("dimension_type"))&&
                new StringTag("minecraft:overworld").equals(request.children().get("generator"));
        boolean pausedOverworld=!resident&&ordinaryCenters==null&&noiseOverworld;
        boolean adoptedOverworld=resident&&ordinaryCenters!=null&&noiseOverworld;
        if(!end&&!pausedOverworld&&!adoptedOverworld)throw new IOException("private managed runtime requires exact stock End or bounded noise Overworld");
        if(farm&&!pausedOverworld)throw new IOException("private initial farm requires paused stock noise Overworld");
        var bundle=pausedOverworld?VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")):null;
        // The actual stock feature owner may produce block entities even
        // without structures. Their raw terrain is preserved in PREGEN;
        // no block/entity ticking or separate sidecar is admitted here.
        var templates=pausedOverworld?new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle)):null;
        var prepared=prepareManagedRealm(owner,dimension,request,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),templates);
        if(flag(prepared.generation().settings().children().get("generate_structures"),true))
            throw new IOException("private managed runtime requires structure-free owner");
        boolean wet=false;
        if(adoptedOverworld){
            var rules=stockGameRules();var weather=prepared.weather().orElseThrow(()->new IOException("adopted Overworld weather source absent"));
            wet=weather.raining();
            if(rules.value("random_tick_speed")!=0||rules.flag("advance_weather")||rules.flag("mob_griefing")||rules.flag("mob_drops")||prepared.spawning()||weather.thundering())
                throw new IOException("adopted passive Overworld requires frozen nonthundering weather, random ticks off and native spawn/grief/drop off");
        }
        if(farm&&!prepared.spawning())throw new IOException("private initial farm requires native local spawning enabled");
        var emptyFarm=pausedOverworld?calcite.runtime.StockSpawnSettings.load(bundle):null;
        var folder=directory(dimensionPath(dimension),true);
        managedRuntime=ManagedRuntimeLease.open(root,folder,dimension,request,prepared.generation(),center,journal,lock,
                SavedChunkTicks.stockOwner(),resident,ordinaryCenters,emptyFarm,adoptedOverworld,wet,adoptedOverworld?assets.resolve("server-26.4.1.jar"):null,farm,()->{synchronized(SavedWorldStart.this){if(managedPlayerSource!=null)managedPlayerSource.close();managedRuntime=null;}});
        return managedRuntime;
    }

    /** Existing exact managed realm, cold sidecar-free level-34 pre-generation and resume.
     * Stock End or normal noise Overworld with an exact negative initial farm. */
    public synchronized ManagedRealmPartialChunks.Result managedChunk(String owner,String dimension,
            CompoundTag request,ChunkPos center,Path assets,boolean finish)throws IOException{
        return managedChunk(owner,dimension,request,center,assets,finish,null);
    }
    synchronized ManagedRealmPartialChunks.Result managedChunk(String owner,String dimension,
            CompoundTag request,ChunkPos center,Path assets,boolean finish,ManagedRealmPartialChunks.JournalCut witness)throws IOException{
        active();requireKnownSave();
        ManagedRuntimeLease.requireAbsent(root,dimension);
        if(stockClockSave!=null)throw new IOException("managed partial chunks require a new cold stock owner");
        boolean normal=ManagedRealmPartialChunks.normalNoise(request);
        if(!normal&&(!new StringTag("minecraft:the_end").equals(request.children().get("dimension_type"))
                ||!new StringTag("minecraft:end").equals(request.children().get("generator"))))
            throw new IOException("managed partial chunks require stock End or exact negative-farm normal noise");
        ManagedRealmPartialChunks.requireNegativeNoiseRoll(request,center);
        var bundle=normal?VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")):null;
        var templates=normal?new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle)):null;
        var prepared=prepareManagedRealm(owner,dimension,request,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),templates);
        if(flag(prepared.generation().settings().children().get("generate_structures"),true))throw new IOException("managed partial requires structure-free generation");
        var normalFarm=normal?calcite.runtime.StockSpawnSettings.load(bundle):null;
        var folder=directory(dimensionPath(dimension),true);
        var result=ManagedRealmPartialChunks.run(root,folder,dimension,request,prepared.generation(),center,metadata().time(),finish,rescue,witness,normalFarm);
        if(rescue!=null&&result.journalAppended()&&!checkpointDrainedRescue())throw new IOException("managed chunk journal retained: exact physical save not proven");
        return result;
    }

    /** Explicit cold local snapshot of one exact host-managed Anvil realm.
     * The source and any rescue journal stay in place. Never accepts a live owner,
     * provider pin, nested world, foreign namespace or pending native operation. */
    public synchronized ManagedRealmSnapshot.Result snapshotManagedRealm(String owner,String dimension,
            CompoundTag request)throws IOException {
        return snapshotManagedRealm(owner,dimension,request,null,null);
    }
    public synchronized ManagedRealmSnapshot.Result snapshotManagedRealmJournaled(String owner,String dimension,
            CompoundTag request,ChunkPos center,Path journal)throws IOException {
        return snapshotManagedRealm(owner,dimension,request,Objects.requireNonNull(center),Objects.requireNonNull(journal));
    }
    private ManagedRealmSnapshot.Result snapshotManagedRealm(String owner,String dimension,
            CompoundTag request,ChunkPos center,Path journal)throws IOException {
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||stockClockSave!=null||rescue!=null)
            throw new IOException("managed realm snapshot requires an idle cold stock save without an active journal writer");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))
            throw new IOException("managed world collides with a published dimension");
        ManagedRealmRollback.requireNoPending(root,dimension);
        ManagedRuntimeLease.requireAbsent(root,dimension);
        var folder=directory(dimensionPath(dimension),true);
        ManagedAnvilRealm.verify(root,folder,request);
        if(journal==null)return ManagedRealmSnapshot.write(root,folder,dimension,request);
        if(!new StringTag("minecraft:the_end").equals(request.children().get("dimension_type"))
                ||!new StringTag("minecraft:end").equals(request.children().get("generator")))
            throw new IOException("journaled snapshot requires exact managed End owner");
        ManagedRealmSnapshot.preflight(root,folder,request);
        var cut=ManagedRealmPartialChunks.flushForSnapshot(root,folder,dimension,request,journal,center,lock);
        return ManagedRealmSnapshot.write(root,folder,dimension,request,cut);
    }

    public synchronized ManagedRealmRollback.Result rollbackManagedRealm(String owner,String dimension,
            CompoundTag request,String snapshot,boolean resume)throws IOException {
        return rollbackManagedRealm(owner,dimension,request,snapshot,resume,null);
    }
    synchronized ManagedRealmRollback.Result rollbackManagedRealm(String owner,String dimension,
            CompoundTag request,String snapshot,boolean resume,ManagedRealmRollback.Cut witness)throws IOException{
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||stockClockSave!=null||rescue!=null||firstLevel!=null)
            throw new IOException("managed rollback requires an idle exclusive cold save");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))
            throw new IOException("managed world collides with a published dimension");
        String prefix=dimensionPath(dimension);
        var parent=directory(prefix.substring(0,prefix.lastIndexOf('/')),true);
        var folder=parent.resolve(prefix.substring(prefix.lastIndexOf('/')+1));
        return ManagedRealmRollback.run(root,folder,dimension,request,snapshot,resume,lock,witness);
    }

    public synchronized ManagedRealmLifecycle.Result managedRealmLifecycle(String owner,String dimension,
            CompoundTag request,String snapshot,boolean delete,boolean resume,ChunkPos center,Path journal)throws IOException{
        return managedRealmLifecycle(owner,dimension,request,snapshot,delete,resume,center,journal,null);
    }
    synchronized ManagedRealmLifecycle.Result managedRealmLifecycle(String owner,String dimension,
            CompoundTag request,String snapshot,boolean delete,boolean resume,ChunkPos center,Path journal,
            ManagedRealmLifecycle.Cut cut)throws IOException{
        active();requireKnownSave();
        if(lock.isShared()||editableContinuity||!stockStorageOpened.isEmpty()||!playerSessions.isEmpty()
                ||stockClockSave!=null||rescue!=null||firstLevel!=null)
            throw new IOException("managed lifecycle requires an idle exclusive cold save");
        ManagedAnvilRealm.checkIdentity(owner,dimension);
        if(realms.stream().anyMatch(r->r.name().equals(dimension)))throw new IOException("managed world collides with published dimension");
        if(journal!=null&&(!new StringTag("minecraft:the_end").equals(request.children().get("dimension_type"))
                ||!new StringTag("minecraft:end").equals(request.children().get("generator"))))
            throw new IOException("journaled lifecycle requires exact managed End owner");
        String prefix=dimensionPath(dimension);
        var parent=directory(prefix.substring(0,prefix.lastIndexOf('/')),true);
        return ManagedRealmLifecycle.run(root,parent.resolve(prefix.substring(prefix.lastIndexOf('/')+1)),dimension,
                request,snapshot,delete,resume,center,journal,lock,cut);
    }

    /** Run once before any stock world, clock owner, or player is installed. */
    public synchronized void initializeStockSpawn(SurfaceAssets surfaces,CarverAssets carvers,Path facts,
            StockWorldGeneration.Structures structures,SavedChunkTicks ticks)throws IOException {
        active();
        if(level.initialized())return;
        if(lock.isShared()||!poseContinuity||editableContinuity||stockClockSave!=null||!stockStorageOpened.isEmpty()
                ||!playerSessions.isEmpty()||initializingStockSpawn)
            throw new IOException("initial spawn requires a fresh exclusive stock startup");
        initializingStockSpawn=true;
        WorldTimeFiles.FreshChestSequenceSource freshSequence=null;
        try{
            // Only the actual uninitialized spawn owner enters here. The
            // optional source proof precedes all terrain and player ownership.
            freshSequence=WorldTimeFiles.FreshChestSequenceSource.capture(root,
                    StockWorldInitializer.pristineCurrentSequenceSettings(root));
        }catch(IOException|IllegalArgumentException unavailable){/* ordinary startup remains unchanged */}
        try {
            var settings=readData(directory("data/minecraft",true).resolve("world_gen_settings.dat"),true,"world_gen_settings");
            boolean bonusChest=flag(settings.children().get("bonus_chest"),false);
            if(settings.children().get("dimensions") instanceof CompoundTag dimensions
                    &&dimensions.children().get(OVERWORLD) instanceof CompoundTag stem
                    &&stem.children().get("generator") instanceof CompoundTag gen
                    &&gen.children().get("type") instanceof StringTag type
                    &&type.value().equals("minecraft:debug")) {
                // The debug generator has a distinct startup path and never places a bonus chest.
                var spawn=new LevelData.Spawn(OVERWORLD,new BlockPos(0,80,0),0,0);
                publishInitialSpawn(spawn,false);
                return;
            }
            var bonusFacts=bonusChest?FeatureFacts.open(facts):null;
            var realm=realm(OVERWORLD).orElseThrow(()->new IOException("initial spawn requires the Overworld"));
            var generator=stockGeneration(OVERWORLD,surfaces,carvers,facts,structures);
            var uniformSpawn=generator.uniformInitialSpawn();
            if (uniformSpawn.isPresent() && !bonusChest) {
                publishInitialSpawn(new LevelData.Spawn(OVERWORLD,uniformSpawn.orElseThrow(),0,0),false);
                return;
            }
            var storage=openStockChunkStorage(OVERWORLD,generator.settings(),ticks,FreshStockLighting::project);
            var permit=new java.util.concurrent.atomic.AtomicBoolean(true);
            var origin=generator.initialOrigin();
            StockInitialBonusChest.Load load=at->{
                var full=storage.load(at,permit,generator);
                if(full.isEmpty()) {
                    var cohort=generator.begin(at,storage.neighbors(at));
                    while(cohort.advance()){}
                    var columns=cohort.take().orElseThrow(()->new IOException("initial spawn generation did not complete"));
                    var generated=FreshStockLighting.finish(at,columns,generator.sky(),ticks,level.time());
                    full=storage.publishForTicket(at,generated,permit,unused->{},cohort.lateDecorations());
                }
                var document=full.orElseThrow(()->new IOException("initial spawn column unavailable")).document();
                return SavedChunkFeed.decodeStock(document,realm.bounds());
            };
            var spawn=uniformSpawn.isPresent()?uniformSpawn.orElseThrow():generator.initialSpawn(origin,at->load.at(at).world());
            boolean[] chestWriting={false};
            if(bonusChest) {
                try {
                    StockInitialBonusChest.place(spawn,bonusFacts,load,(at,before,after)->{
                        chestWriting[0]=true;
                        storage.save(at,before,after,permit);
                    },new java.util.Random());
                }catch(IOException|RuntimeException failure) {
                    if(chestWriting[0]) {
                        var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure);
                        uncertainSave=uncertain;
                        throw uncertain;
                    }
                    throw failure;
                }
            }
            publishInitialSpawn(new LevelData.Spawn(OVERWORLD,spawn,0,0),chestWriting[0]);
        }finally {
            stockStorageOpened.remove(OVERWORLD);
            initializingStockSpawn=false;
            if(level.initialized()&&uncertainSave==null)initialChestSequenceSource=freshSequence;
        }
    }

    private void publishInitialSpawn(LevelData.Spawn spawn,boolean chestWritten)throws IOException {
        var publication=new SavePublication();
        try {
            WorldTimeFiles.initializeSpawn(root,level,spawn,
                    ()->publication.part=SaveWriteUncertain.Part.WORLD_TIME,this::rescueStages);
            level=level.initializedAt(spawn);
        }catch(IOException|RuntimeException failure) {
            if(publication.part==null&&!chestWritten)throw failure;
            if(publication.part==null)publication.part=SaveWriteUncertain.Part.WORLD_TIME;
            var uncertain=new SaveWriteUncertain(publication.part,failure);
            uncertainSave=uncertain;
            throw uncertain;
        }
    }

    /** Read the dimension's saved ticket payload only under its existing exclusive storage lease. */
    public synchronized CompoundTag stockChunkTickets(String dimension)throws IOException {
        active();requireKnownSave();
        if(lock.isShared()||!stockStorageOpened.contains(dimension))throw new IOException("stock chunk tickets are not owned");
        var path=directory(dimensionPath(dimension)+"/data/minecraft",false).resolve("chunk_tickets.dat");
        return readData(path,false,"forced_chunks");
    }

    public record StockTicketInput(CompoundTag data,Optional<StockTicketSave> writable) {}
    private record StartupTicketRead(WorldTimeFiles.Image image,CompoundTag data){}
    private record StartupChunkRead(byte[] raw,ChunkNbtDocument document,
            SavedChunkFeed.LoadedChunk body,long bodyCharge){
        StartupChunkRead(byte[] raw,ChunkNbtDocument document){this(raw,document,null,0);}
    }
    private static final long STARTUP_BODY_BUDGET=32L<<20;
    private static final int STARTUP_BODY_COUNT=32;
    private int startupBodyCaptured,startupBodyReused,startupBodyDiscarded;
    private long startupBodyBytes;
    public record StartupBodyReadStats(int captured,int reused,int discarded,long retainedCharge){}
    public synchronized StartupBodyReadStats startupBodyReadStats(){
        return new StartupBodyReadStats(startupBodyCaptured,startupBodyReused,startupBodyDiscarded,startupBodyBytes);
    }
    /** Conservative charge for two palettes, their lookup/storage arrays, section
     * counters, bounded light layers and heightmaps. The physical NBT has its
     * separate existing 16 MiB receipt budget. */
    private static long startupBodyCharge(SavedChunkFeed.Dimension bounds){
        return 65536L+65536L*bounds.sections();
    }
    private boolean canDecodeStartupBody(ChunkNbtDocument doc,Realm realm){
        if(firstLevel.task==null||firstLevel.ready||firstLevel.recovered!=null||rescue!=null
                ||declaredRegistryPresent||editableContinuity||!LegacyProtoCompletion.emptyStructures(doc.tag().children().get("structures")))
            return false;
        var fields=doc.tag().children();
        var be=fields.get("block_entities");
        var flag=fields.get("isLightOn");
        // Only an exact ordinary stored, lit body; let every native recovery,
        // packed block entity, template or retrogen path keep its original lane.
        if(be!=null&&!(be instanceof ListTag rows&&rows.elements().isEmpty())
                ||!(flag instanceof ByteTag lit&&lit.value()==1)||fields.containsKey("below_zero_retrogen")
                ||fields.containsKey("blending_data")||fields.containsKey("UpgradeData")
                ||fields.containsKey("calcite:provider_biomes"))return false;
        return doc.canonicalStockSectionY(realm.bounds().minSection(),realm.bounds().sections())==doc;
    }
    private record StartupRealmRead(CompoundTag settings,Map<ChunkPos,StartupChunkRead> slots,
            Map<ChunkPos,StartupChunkRead> protos,Map<ChunkPos,StartupChunkRead> outerFulls){}
    private int startupOuterFullCaptured,startupOuterFullReused,startupOuterFullChanged,startupOuterFullDiscarded;
    private long startupOuterFullBytes;
    public record StartupOuterFullReadStats(int captured,int reused,int changed,int discarded,long retainedBytes){}
    public synchronized StartupOuterFullReadStats startupOuterFullReadStats(){
        return new StartupOuterFullReadStats(startupOuterFullCaptured,startupOuterFullReused,startupOuterFullChanged,
                startupOuterFullDiscarded,startupOuterFullBytes);
    }
    private int startupProtoCaptured,startupProtoReused,startupProtoChanged;
    private long startupProtoBytes;
    public record StartupProtoReadStats(int captured,int reused,int changed,long retainedBytes){}
    public synchronized StartupProtoReadStats startupProtoReadStats(){
        return new StartupProtoReadStats(startupProtoCaptured,startupProtoReused,startupProtoChanged,startupProtoBytes);
    }
    private static final Set<String> STARTUP_PROTO_STAGES=Set.of("structure_starts","structure_references","noise_biomes","biomes",
            "terrain","features","initialize_light","light","spawn");
    private static boolean ordinaryStartupProto(ChunkNbtDocument doc){
        var fields=doc.tag().children();
        if(fields.containsKey("retrogen")||fields.containsKey("below_zero_retrogen")||!(fields.get("structures") instanceof CompoundTag))return false;
        String status=doc.status().orElse("");
        if(status.startsWith("minecraft:"))status=status.substring(10);
        return STARTUP_PROTO_STAGES.contains(status);
    }
    private final Map<String,StartupTicketRead> startupTicketReads=new HashMap<>();
    private final Map<String,StartupRealmRead> startupRealmReads=new HashMap<>();
    private final Map<String,Map<ChunkPos,StartupSidecarRead<ItemEntityAnvil.Snapshot>>> startupEntityReads=new HashMap<>();
    private final Map<String,Map<ChunkPos,StartupSidecarRead<StockPoiUpdates.StartupPoi>>> startupPoiReads=new HashMap<>();
    private final StartupSidecarRead.Stats startupEntityStats=new StartupSidecarRead.Stats(),startupPoiStats=new StartupSidecarRead.Stats();
    public record StartupSidecarStats(int entityCaptured,int entityReused,int entityChanged,long entityBytes,
            int poiCaptured,int poiReused,int poiChanged,long poiBytes){}
    public StartupSidecarStats startupSidecarStats(){
        return new StartupSidecarStats(startupEntityStats.captured.get(),startupEntityStats.reused.get(),startupEntityStats.changed.get(),startupEntityStats.bytes.get(),
                startupPoiStats.captured.get(),startupPoiStats.reused.get(),startupPoiStats.changed.get(),startupPoiStats.bytes.get());
    }
    private boolean preparedStartupRegions;
    private int startupRegionCaptured,startupRegionReused,startupRegionChanged;
    private long startupRegionBytes;
    public record StartupRegionReadStats(int captured,int reused,int changed,long retainedBytes){}
    /** Diagnostic counts of actual physical captures and owner-consumed receipts. */
    public synchronized StartupRegionReadStats startupRegionReadStats(){
        return new StartupRegionReadStats(startupRegionCaptured,startupRegionReused,startupRegionChanged,startupRegionBytes);
    }
    /** D2670: current FULL reads for the actual persistent stock ticket demand.
     * The first level writer is the only outstanding writer. No storage adapter,
     * generation request, player or publication permit exists at this cut.
     * Retain bounded decoded input, never a speculative chunk packet or write. */
    private void prepareStockStartupRegionReads(CompoundTag settings)throws IOException{
        active();
        if(firstLevel==null||firstLevel.ready||preparedStartupRegions)return;
        requireOrdinaryRegistry();requireKnownStartupRead();
        if(lock.isShared()||editableContinuity||managedRuntime!=null||voidFrontier!=null||!stockStorageOpened.isEmpty()
                ||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla")))return;
        final long limit=16L<<20;
        final int maxReceipts=256,maxProbes=512,maxOuterFulls=64;
        var tickets=new HashMap<String,StartupTicketRead>();
        var reads=new HashMap<String,StartupRealmRead>();
        long total=0,terrainBytes=0,protoBytes=0,outerFullBytes=0;
        int count=0,protoCount=0,outerFullCount=0,probes=0,bodyCount=0;
        long bodyCharge=0;
        // Existing starts reader refuses protected generation or journal-owned startup.
        var protectedData=root.resolve("data/calcite");
        boolean starts=firstLevel.recovered==null&&(Files.notExists(protectedData,NOFOLLOW_LINKS)||
                Files.isDirectory(protectedData,NOFOLLOW_LINKS)&&Files.notExists(protectedData.resolve("worldgen_secret.dat"),NOFOLLOW_LINKS));
        var entityReads=new HashMap<String,Map<ChunkPos,StartupSidecarRead<ItemEntityAnvil.Snapshot>>>();
        var poiReads=new HashMap<String,Map<ChunkPos,StartupSidecarRead<StockPoiUpdates.StartupPoi>>>();
        for(var realm:realms){
            String dimension=realm.name();
            var ticketPath=directory(dimensionPath(dimension)+"/data/minecraft",false).resolve("chunk_tickets.dat");
            var image=WorldTimeFiles.Image.capture(ticketPath);
            var data=readData(ticketPath,false,"forced_chunks");
            if(image.bytes()==null){
                if(!data.children().isEmpty())throw new IOException("absent startup ticket source changed");
            }else{
                var envelope=(CompoundTag)WorldTimeFiles.document(image).tag();
                if(integer(envelope.children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION)continue;
                if(!data.equals(envelope.children().get("data")))throw new IOException("startup ticket source changed");
            }
            image.verify();tickets.put(dimension,new StartupTicketRead(image,data));
            var slots=new LinkedHashMap<ChunkPos,StartupChunkRead>();
            var protos=new LinkedHashMap<ChunkPos,StartupChunkRead>();
            var outerFulls=new LinkedHashMap<ChunkPos,StartupChunkRead>();
            var demand=calcite.runtime.TicketedStockWorld.startupReadDemand(data,starts);
            var folder=directory(dimensionPath(dimension)+"/region",false);
            var entityFolder=directory(dimensionPath(dimension)+"/entities",false);
            var poiFolder=directory(dimensionPath(dimension)+"/poi",false);
            var entitySlots=new LinkedHashMap<ChunkPos,StartupSidecarRead<ItemEntityAnvil.Snapshot>>();
            var poiSlots=new LinkedHashMap<ChunkPos,StartupSidecarRead<StockPoiUpdates.StartupPoi>>();
            // Only the real exclusive ordinary no-rescue startup cut: the
            // pending first-level writer cannot touch these physical folders,
            // and no active storage or player owner has been installed.
            final boolean retainReads;
            synchronized(playerSessions){
                retainReads=firstLevel.task!=null&&firstLevel.recovered==null&&rescue==null&&managedProviderQueue==null
                        &&managedPlayerSource==null&&playerSessions.isEmpty()&&pendingPlayerSaves.isEmpty()&&pendingReconnects.isEmpty();
            }
            try(var scope=new StartupRegionReads(retainReads)){
                for(var at:demand.reads()){
                    if(count+protoCount+outerFullCount>=maxReceipts||probes>=maxProbes||total>=limit||firstLevel.ready)break;
                    probes++;
                    // Capture only physical current NBT. Proto classification,
                    // promotion and all canonicalization remain in the actual owner.
                    try{
                        var raw=scope.terrain(folder,at).orElse(null);
                        if(raw==null||raw.length>limit-total)continue;
                        var doc=ChunkNbtDocument.read(raw);var tags=doc.tag().children();
                        if(!doc.position().equals(at)||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(tags.get("DataVersion"))||tags.containsKey("retrogen"))continue;
                        boolean full=doc.status().filter(v->v.equals("minecraft:full")||v.equals("full")).isPresent();
                        if(demand.full().contains(at)&&full){
                            // Decode the actual stock column privately while the
                            // first saver is still outstanding. No packet, owner,
                            // POI repair or write capability accompanies this body.
                            SavedChunkFeed.LoadedChunk body=null;
                            long charge=startupBodyCharge(realm.bounds());
                            if(starts&&bodyCount<STARTUP_BODY_COUNT&&charge<=STARTUP_BODY_BUDGET-bodyCharge&&canDecodeStartupBody(doc,realm)){
                                try{body=SavedChunkFeed.decodeStock(doc,realm.bounds());}
                                catch(IOException|IllegalArgumentException unsuitable){/* ordinary strict/recovery reader owns errors */}
                                if(body!=null&&firstLevel.ready)body=null;
                                if(body!=null){bodyCount++;bodyCharge+=charge;}
                            }
                            slots.put(at,new StartupChunkRead(raw,doc,body,body==null?0:charge));count++;total+=raw.length;terrainBytes+=raw.length;
                        }else if(starts&&full&&outerFullCount<maxOuterFulls&&!tags.containsKey("below_zero_retrogen")&&tags.get("structures") instanceof CompoundTag){
                            // An outer border/start query may still find a FULL
                            // record. Only its immutable physical read is overlapped;
                            // no entity/POI or FULL-admission receipt is issued.
                            outerFulls.put(at,new StartupChunkRead(raw,doc));outerFullCount++;total+=raw.length;outerFullBytes+=raw.length;
                        }else if(ordinaryStartupProto(doc)){
                            protos.put(at,new StartupChunkRead(raw,doc));protoCount++;total+=raw.length;protoBytes+=raw.length;
                        }
                    }catch(IOException|IllegalArgumentException unsuitable){/* ordinary reader will judge the physical slot */}
                    if(!slots.containsKey(at)||firstLevel.ready)continue;
                    // Independent current physical sidecars of this very same held FULL demand.
                    // Invalid/absent/historical/external input is judged only by its ordinary owner.
                    try{
                        var read=ItemEntityAnvil.captureStartup(entityFolder,at,limit-total,scope);
                        if(read!=null){entitySlots.put(at,read);total+=read.size();}
                    }catch(IOException|IllegalArgumentException unsuitable){/* ordinary entity read */}
                    if(firstLevel.ready)continue;
                    try{
                        var read=StockPoiUpdates.captureStartup(poiFolder,at,realm.bounds().minY()>>4,realm.bounds().sections(),limit-total,scope);
                        if(read!=null){poiSlots.put(at,read);total+=read.size();}
                    }catch(IOException|IllegalArgumentException unsuitable){/* ordinary POI read */}
                }
            }
            if(!slots.isEmpty()||!protos.isEmpty()||!outerFulls.isEmpty())
                reads.put(dimension,new StartupRealmRead(settings,Map.copyOf(slots),Map.copyOf(protos),Map.copyOf(outerFulls)));
            if(!entitySlots.isEmpty())entityReads.put(dimension,Map.copyOf(entitySlots));
            if(!poiSlots.isEmpty())poiReads.put(dimension,Map.copyOf(poiSlots));
        }
        for(var read:tickets.values())read.image().verify();
        startupTicketReads.putAll(tickets);startupRealmReads.putAll(reads);
        startupEntityReads.putAll(entityReads);startupPoiReads.putAll(poiReads);
        for(var byRealm:entityReads.values())for(var read:byRealm.values())startupEntityStats.capture(read);
        for(var byRealm:poiReads.values())for(var read:byRealm.values())startupPoiStats.capture(read);
        startupRegionCaptured=count;startupRegionBytes=terrainBytes;
        startupProtoCaptured=protoCount;startupProtoBytes=protoBytes;
        startupOuterFullCaptured=outerFullCount;startupOuterFullBytes=outerFullBytes;
        startupBodyCaptured=bodyCount;startupBodyBytes=bodyCharge;preparedStartupRegions=true;
    }

    /** Capture a current ticket file or the native new empty saved-data owner (CAL-709). */
    public synchronized StockTicketInput prepareStockChunkTickets(String dimension)throws IOException {
        active();requireKnownSave();
        if(lock.isShared()||!stockStorageOpened.contains(dimension))throw new IOException("stock chunk tickets are not owned");
        var early=startupTicketReads.get(dimension);
        if(early!=null){
            early.image().verify();startupTicketReads.remove(dimension);
            return new StockTicketInput(early.data(),Optional.of(new StockTicketSave(dimension,early.image(),early.data())));
        }
        var data=stockChunkTickets(dimension);
        var path=directory(dimensionPath(dimension)+"/data/minecraft",false).resolve("chunk_tickets.dat");
        var image=WorldTimeFiles.Image.capture(path);
        if(image.bytes()==null){
            if(!data.children().isEmpty())throw new IOException("absent stock ticket source changed");
            image.verify();
            return new StockTicketInput(data,Optional.of(new StockTicketSave(dimension,image,data)));
        }
        var envelope=(CompoundTag)WorldTimeFiles.document(image).tag();
        if(integer(envelope.children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION)
            return new StockTicketInput(data,Optional.empty());
        if(!data.equals(envelope.children().get("data")))throw new IOException("stock ticket source changed");
        image.verify();
        return new StockTicketInput(data,Optional.of(new StockTicketSave(dimension,image,data)));
    }

    // Existing native locally saved task descriptor only. Do not create it,
    // allow another path, or claim a journal recovery format not yet supported.
    private boolean stockPregenClaimed;
    private StartupSidecar<CompoundTag> startupPregenRead;
    private boolean ordinaryStockPregenSource(){
        return !lock.isShared()&&!editableContinuity&&rescue==null&&!coalesceOrdinaryRegionSync
                &&(firstLevel==null||firstLevel.recovered==null)&&managedRuntime==null
                &&!declaredRegistryPresent&&!dataPacks.hasWorldChanges()
                &&dataPacks.enabled().equals(List.of("vanilla"));
    }
    private StartupSidecar<CompoundTag> captureStockPregen()throws IOException{
        Path path=directory("data/calcite",false).resolve("pregen.dat");
        var image=WorldTimeFiles.Image.capture(path);
        CompoundTag payload;
        if(image.bytes()==null)payload=new CompoundTag(Map.of("tasks",new ListTag(10,List.of())));
        else {
            var named=WorldTimeFiles.document(image);
            if(!(named.tag() instanceof CompoundTag root)
                    ||integer(root.children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION
                    ||!(root.children().get("data") instanceof CompoundTag existing))
                throw new IOException("unsupported stock pregen descriptor");
            payload=existing;
        }
        image.verify();return new StartupSidecar<>(image,payload);
    }
    public synchronized Optional<StockPregenSave> stockPregenSave()throws IOException {
        active();requireKnownSave();
        if(!ordinaryStockPregenSource())return Optional.empty();
        if(stockPregenClaimed)throw new IOException("stock pregen descriptor already owned");
        // D2670 reads pregen_of while the first level saver runs. The
        // descriptor is only an immutable before-image until that saver
        // and the ordinary construction boundary have both settled.
        var read=startupPregenRead==null?captureStockPregen():startupPregenRead;
        read.image().verify();startupPregenRead=null;stockPregenClaimed=true;
        return Optional.of(new StockPregenSave(read.image(),read.value(),canonicalPregenEnvelope(read.image())));
    }
    // Only source images already in the native two-field root order enter
    // the exact periodic descriptor owner. Legacy and unknown envelopes
    // retain their preexisting scalar writer and no authority changes.
    private static boolean canonicalPregenEnvelope(WorldTimeFiles.Image image){
        if(image.bytes()==null)return true;
        try{
            var doc=WorldTimeFiles.document(image);
            if(!doc.name().isEmpty()||!(doc.tag() instanceof CompoundTag root)
                    ||!root.children().keySet().equals(Set.of("data","DataVersion"))
                    ||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(root.children().get("DataVersion")))return false;
            var fields=new HashMap<String,Tag>();fields.put("data",root.children().get("data"));fields.put("DataVersion",root.children().get("DataVersion"));
            if(!new ArrayList<>(fields.keySet()).equals(new ArrayList<>(root.children().keySet())))return false;
            byte[] raw=image.bytes();
            if(raw.length>=2&&(raw[0]&255)==31&&(raw[1]&255)==139)raw=AnvilCompression.GZIP.decompress(raw);
            return raw.length<=64*1024&&Arrays.equals(raw,NbtCodec.writeNamed(doc));
        }catch(IOException|RuntimeException invalid){return false;}
    }
    public final class StockPregenSave {
        private WorldTimeFiles.Image image;
        private CompoundTag payload;
        private final boolean canonicalEnvelope;
        private StockPregenSave(WorldTimeFiles.Image image,CompoundTag payload,boolean canonicalEnvelope){this.image=image;this.payload=payload;this.canonicalEnvelope=canonicalEnvelope;}
        public CompoundTag payload(){return payload;}
        public boolean canonicalNativeEnvelope(){return canonicalEnvelope;}
        public void checkpoint(CompoundTag next)throws IOException{checkpoint(next,false);}
        /** Same exclusive local descriptor, but the native saved_data
         * writer compares physical ordered bytes even for equal tags. */
        public void checkpointNative(CompoundTag next)throws IOException{checkpoint(next,true);}
        private void checkpoint(CompoundTag next,boolean exactNative)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(lock.isShared()||rescue!=null||coalesceOrdinaryRegionSync||!image.path().equals(directory("data/calcite",false).resolve("pregen.dat")))
                    throw new IOException("stock pregen descriptor owner changed");
                if(exactNative&&(!canonicalEnvelope||!next.children().keySet().equals(Set.of("tasks"))))
                    throw new IOException("unproved native pregen descriptor");
                if(!exactNative&&next.equals(payload))return;
                // Never manufacture an untouched empty descriptor.
                if(image.bytes()==null&&next.equals(payload)&&next.children().get("tasks") instanceof ListTag rows&&rows.elements().isEmpty())return;
                image.verify();
                if(image.bytes()==null)ensureStockDirectory("data/calcite");
                var publication=new SavePublication();
                try{image=WorldTimeFiles.writeTicketData(image,next,()->publication.part=SaveWriteUncertain.Part.CHUNK_TICKETS,ignored->{});payload=next;}
                catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                }
            }
        }
    }

    /** Checkpoint a validated ticket payload through the same world lease and original file. */
    public final class StockTicketSave {
        private final String dimension;
        private WorldTimeFiles.Image image;
        private CompoundTag payload;
        private StockTicketSave(String dimension,WorldTimeFiles.Image image,CompoundTag payload){
            this.dimension=dimension;this.image=image;this.payload=payload;
        }
        private WorldTimeFiles.StagedWitness closingWitness;
        void observeClosingStage(WorldTimeFiles.StagedWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                if(closingWitness!=null||!ordinaryEmptyTraderScope())throw new IOException("closing ticket witness is not owned");
                closingWitness=Objects.requireNonNull(witness);
            }
        }

        private WorldTimeFiles.OrdinaryClosingTicketSource prepareClosingSource(Map<Long,Long> timers,
                calcite.game.ChunkTickets.ClosingPersistentSnapshot snapshot){
            if(snapshot==null||!ordinaryEmptyTraderScope()||!stockStorageOpened.contains(dimension))return null;
            try{
                var old=StockClosingTicketData.rows(payload);
                var next=snapshot.packed();var packed=StockClosingTicketData.rows(next);
                // No newly created anchor/timer or forced change can
                // receive this order-only terminal owner. Existing
                // scalar behavior covers rows outside the proof.
                if(!old.forced().equals(packed.forced())||!packed.portals().equals(timers)
                        ||!old.portals().keySet().containsAll(packed.portals().keySet())
                        ||next.equals(stockPortalSnapshot(payload,timers)))return null;
                var source=WorldTimeFiles.OrdinaryClosingTicketSource.capture(root,dimension);
                if(source==null||!source.image().path().equals(image.path())
                        ||!Arrays.equals(source.image().bytes(),image.bytes())
                        ||!StockClosingTicketData.canonical(source.image()).equals(payload))return null;
                source.verify();return source;
            }catch(IOException|IllegalArgumentException unsuitable){return null;}
        }

        /** Existing healthy terminal publication only; the actual graph
         * supplied a detached deactivated table, not a writable ticket. */
        public void checkpointClosing(Map<Long,Long> timers,calcite.game.ChunkTickets.ClosingPersistentSnapshot snapshot)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                var source=prepareClosingSource(timers,snapshot);
                if(source==null){checkpoint(timers);return;}
                var next=snapshot.packed();var publication=new SavePublication();
                try{
                    var written=WorldTimeFiles.writeOrdinaryClosingTicketData(source,next,(stage,exact)->{
                        publication.part=SaveWriteUncertain.Part.CHUNK_TICKETS;
                        if(rescue!=null)rescue.ordinaryClosingTickets(dimension,stage,exact);
                        if(closingWitness!=null)closingWitness.staged(List.of(stage));
                    });
                    image=written.image();payload=next;
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                }
            }
        }

        public boolean pending(Map<Long,Long> timers)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                return image.bytes()==null||!stockPortalSnapshot(payload,timers).equals(payload);
            }
        }
        public void checkpoint(Map<Long,Long> timers)throws IOException {
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(lock.isShared()||!stockStorageOpened.contains(dimension))
                    throw new IOException("stock chunk tickets are not owned");
                String folder=dimensionPath(dimension)+"/data/minecraft";
                var path=directory(folder,false).resolve("chunk_tickets.dat");
                if(!image.path().equals(path))throw new IOException("stock ticket path changed");
                var next=stockPortalSnapshot(payload,timers);
                boolean missing=image.bytes()==null;
                if(!missing&&next.equals(payload))return;
                image.verify();
                if(missing)ensureStockDirectory(folder);
                else directory(folder,true);
                var publication=new SavePublication();
                try{
                    image=WorldTimeFiles.writeTicketData(image,next,()->publication.part=SaveWriteUncertain.Part.CHUNK_TICKETS,
                            SavedWorldStart.this::rescueStages);
                    payload=next;
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;
                    throw uncertain;
                }
            }
        }
    }

    // The stock runtime owns newly placed portal timers, but does not mutate forced
    // anchors or discard unrecognized fields of the current admitted source.
    private static CompoundTag stockPortalSnapshot(CompoundTag before,Map<Long,Long> timers)throws IOException {
        final int edge=29_999_984>>4;
        var remaining=new LinkedHashMap<Long,Long>();
        for(var entry:timers.entrySet()){
            if(entry.getKey()==null||entry.getValue()==null||entry.getValue()<0||entry.getValue()>300)
                throw new IOException("invalid saved portal counter");
            var at=ChunkPos.unpack(entry.getKey());
            if(Math.abs((long)at.x())>=edge||Math.abs((long)at.z())>=edge)
                throw new IOException("saved portal position is outside the world");
            remaining.put(entry.getKey(),entry.getValue());
        }
        Tag rawRows=before.children().get("tickets");
        if(rawRows!=null&&!(rawRows instanceof ListTag))throw new IOException("unsupported saved ticket record list");
        List<Tag> old=rawRows instanceof ListTag records?records.elements():List.of();
        var rows=new ArrayList<Tag>();
        var anchors=new HashSet<Long>();
        for(var member:old){
            if(!(member instanceof CompoundTag row)
                    ||!(row.children().get("type") instanceof StringTag type)
                    ||!(row.children().get("level") instanceof IntTag level)
                    ||!(row.children().get("chunk_pos") instanceof IntArrayTag pos))
                throw new IOException("unsupported saved ticket record");
            int[] at=pos.value();
            if(at.length!=2)throw new IOException("invalid saved ticket position");
            long key=new ChunkPos(at[0],at[1]).pack();
            if((type.value().equals("forced")||type.value().equals("minecraft:forced"))&&level.value()==31){
                anchors.add(key);rows.add(row);continue;
            }
            if(!(type.value().equals("portal")||type.value().equals("minecraft:portal"))||level.value()!=30)
                throw new IOException("unsupported saved ticket record");
            var fields=row.children();
            Tag raw=fields.get("ticks_left");
            long was=raw==null?0:longValue(raw,true);
            Long ticks=remaining.remove(key);
            if(ticks==null)continue;
            anchors.add(key);
            if(was==ticks){rows.add(row);continue;}
            var next=new LinkedHashMap<>(fields);
            if(ticks==0)next.remove("ticks_left");
            else next.put("ticks_left",new LongTag(ticks));
            rows.add(new CompoundTag(next));
        }
        // Fresh entries follow the native ticket table iteration order supplied
        // by the graph; older records retain their original relative order and fields.
        for(var entry:remaining.entrySet()){
            anchors.add(entry.getKey());var at=ChunkPos.unpack(entry.getKey());
            var row=new HashMap<String,Tag>();
            row.put("type",new StringTag("minecraft:portal"));
            row.put("level",new IntTag(30));
            if(entry.getValue()!=0)row.put("ticks_left",new LongTag(entry.getValue()));
            row.put("chunk_pos",new IntArrayTag(new int[]{at.x(),at.z()}));
            rows.add(new CompoundTag(row));
        }
        if(anchors.size()>256)throw new IOException("too many saved ticket anchors for this stock runtime");
        if(rows.equals(old))return before;
        var payload=new LinkedHashMap<>(before.children());
        if(rows.isEmpty())payload.remove("tickets");
        else payload.put("tickets",new ListTag(10,rows));
        return new CompoundTag(payload);
    }

    /** Current leased world's same single-owner constructor stream used
     * by Prepared.begin for its admitted player. Not the worldgen seed
     * or the independent level sound/weather streams. */
    public synchronized calcite.runtime.RegionCounters.Seeds stockConstructorSeeds()throws IOException {
        active();requireKnownSave();
        if(lock.isShared()||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())
            throw new IOException("stock constructor stream requires the exclusive vanilla world");
        return playerEntitySeeds;
    }
    /** Shared sidecar owner for an already opened exclusive stock dimension. */
    public synchronized ItemEntityAnvil stockEntityStorage(String dimension)throws IOException {
        active();requireKnownSave();
        if(lock.isShared()||!stockStorageOpened.contains(dimension))throw new IOException("stock entity storage is not owned");
        var store=stockEntityStores.get(dimension);
        if(store==null){
            String folder=dimensionPath(dimension)+"/entities";
            var journal=rescue;
            boolean ordinary=dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END);
            store=new ItemEntityAnvil(directory(folder,false),
                    journal==null?null:ordinary?journal.ordinaryEntityJournal(folder):records->journal.entities(folder,records),
                    coalesceOrdinaryRegionSync&&ordinary);
            var early=startupEntityReads.remove(dimension);
            if(early!=null)store.bindStartupReads(early,startupEntityStats);
            stockEntityStores.put(dimension,store);
        }
        return store;
    }

    private StockEntityCheckpoint stockEntityCheckpoint;
    private StockSavedDataCheckpoint stockSavedDataCheckpoint;
    private volatile StockPoiCheckpoint stockPoiCheckpoint;
    private volatile StockTerrainCheckpoint stockTerrainCheckpoint;
    private volatile MixedTerrainCut stockMixedTerrain;
    private Runnable stockTerrainCheckpointEncodeWitness;
    synchronized void observeStockTerrainCheckpointEncoding(Runnable witness)throws IOException{
        active();if(stockTerrainCheckpoint!=null||stockTerrainCheckpointEncodeWitness!=null)
            throw new IOException("periodic terrain encoding witness already active");
        stockTerrainCheckpointEncodeWitness=Objects.requireNonNull(witness);
    }
    private Runnable stockTerrainCheckpointWriteWitness;
    synchronized void observeStockTerrainCheckpointWrite(Runnable witness)throws IOException{
        active();if(stockTerrainCheckpoint!=null||stockTerrainCheckpointWriteWitness!=null)
            throw new IOException("periodic terrain witness already active");
        stockTerrainCheckpointWriteWitness=Objects.requireNonNull(witness);
    }
    private int portalPoiReaders;
    // Package-local physical test witness after the complete writable-file
    // compare and immediately before the actual sidecar payload publication.
    private Runnable stockEntityCheckpointWriteWitness;
    synchronized void observeStockEntityCheckpointWrite(Runnable observer)throws IOException{
        if(stockEntityCheckpoint!=null||stockEntityCheckpointWriteWitness!=null)
            throw new IOException("stock entity checkpoint witness already active");
        stockEntityCheckpointWriteWitness=Objects.requireNonNull(observer);
    }
    /** Existing ordinary stock lease only. Capturing an optional full
     * physical before-image is justified only while independent verified
     * player work is already queued, never on the normal save hot path. */
    private boolean hasAcceptedLocalPlayerFamily(){
        synchronized(playerSessions){
            for(var families:pendingPlayerSaves.values())for(var family:families)if(family.acceptedLocal)return true;
            return false;
        }
    }
    private LocalTerrainBefore captureLocalTerrainBefore(Path regionPath,
            List<TicketedStockChunks.Storage.SaveRequest> rows){
        if(rescue!=null||uncertainSave!=null||lock.isShared()||editableContinuity||!level.initialized()
                ||managedRuntime!=null||managedPlayerSource!=null||managedProviderQueue!=null||declaredRegistryPresent
                ||declaredBlockStorage!=null||voidFrontier!=null||!dataPacks.enabled().equals(List.of("vanilla"))
                ||dataPacks.hasWorldChanges())return null;
        long cut;
        synchronized(playerSessions){
            if(pendingPlayerSaves.values().stream().flatMap(List::stream).noneMatch(f->f.acceptedLocal))return null;
            cut=pendingPlayerSequence;
        }
        for(var request:rows)if(!OrdinaryTerrainBeforeImage.clockOnly(request.expected(),request.updated()))return null;
        try{
            var exact=OrdinaryTerrainBeforeImage.capture(regionPath);
            return exact==null?null:new LocalTerrainBefore(cut,exact);
        }catch(IOException unproven){return null;}
    }
    private void keepLocalPlayerDrain(SaveWriteUncertain fence,LocalTerrainBefore before){
        if(before==null)return;
        try{
            if(before.image().stillExact())localTerrainFailure=new LocalTerrainFailure(fence,before);
        }catch(IOException unreadable){fence.addSuppressed(unreadable);}
    }

    private boolean canQueueStockEntityCheckpoint(){
        synchronized(playerSessions){
            return rescue==null&&(firstLevel==null||firstLevel.ready)&&!lock.isShared()&&!editableContinuity
                    &&ticketedBootstrap&&managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null
                    &&!declaredRegistryPresent&&declaredBlockStorage==null&&voidFrontier==null&&bootConstruction==null
                    &&!bootConstructionFailed&&level.initialized()&&stockClockSave!=null&&stockClockSave.inFlight==null
                    &&stagedStockRegions.isEmpty()&&awaitingStockRegionResults.isEmpty()&&uncertainSave==null
                    &&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()
                    &&playerSessions.isEmpty()&&pendingPlayerSaves.isEmpty()&&pendingReconnects.isEmpty()
                    &&failedPlayerSessions.isEmpty()&&failedPlayerMigrations.isEmpty();
        }
    }
    /** Actual native Save.Data family: only a bound ordinary stock periodic
     * owner, under the existing no-peer/no-rescue lane admission. Each value
     * is captured by its live owner and remains private until the definitive
     * serial file receipt returns; the worker never touches mutable state. */
    public synchronized boolean beginStockSavedDataCheckpoint(StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave stopwatches,
            java.util.concurrent.ExecutorService lane)throws IOException{
        active();requireKnownSave();
        if(lane==null||stockSavedDataCheckpoint!=null||stockEntityCheckpoint!=null||stockPoiCheckpoint!=null||stockTerrainCheckpoint!=null||!canQueueStockEntityCheckpoint()
                ||ordinaryRandomSequenceOwner!=null||schedule.scope!=this||sequences.scope!=this||stopwatches.scope!=this)
            return false;
        stopwatches.check();
        var cuts=new ArrayList<SavedDataCut>(3);
        if(schedule.events.dirty())cuts.add(new SavedDataCut(SavedDataKind.SCHEDULE,schedule.image,schedule.events.packed()));
        if(sequences.accessed&&sequences.values.dirty())cuts.add(new SavedDataCut(SavedDataKind.RANDOM,sequences.image,sequences.values.packed()));
        if(stopwatches.watches.needsSave())cuts.add(new SavedDataCut(SavedDataKind.STOPWATCH,stopwatches.image,stopwatches.watches.packed()));
        var mapCuts=stockMapStore==null?new LinkedHashMap<Integer,StockMapCheckpointCut>():stockMapStore.captureCheckpoint();
        if(mapCuts==null||cuts.isEmpty()&&mapCuts.isEmpty())return false;
        // Each source is from its original level-owned current saved file.
        var dir=directory("data/minecraft",true);
        for(var cut:cuts)if(!cut.image.path().equals(dir.resolve(cut.kind.file)))
            throw new IOException("stock saved data checkpoint source changed");
        var receipt=new StockSavedDataCheckpoint(schedule,sequences,stopwatches,List.copyOf(cuts),mapCuts);
        stockSavedDataCheckpoint=receipt;
        try{lane.execute(receipt.task);}
        catch(java.util.concurrent.RejectedExecutionException refused){
            stockSavedDataCheckpoint=null;throw new IOException("stock saved data checkpoint lane refused",refused);
        }
        // A successful submission takes exactly this dirty generation. A
        // later live mutation independently sets dirty again; a clean
        // refusal below restores the unaccepted generation.
        for(var cut:cuts)switch(cut.kind){
            case SCHEDULE->schedule.events.checkpointed();
            case RANDOM->sequences.values.checkpointed();
            case STOPWATCH->stopwatches.watches.checkpointed();
        }
        if(stockMapStore!=null)stockMapStore.handed(mapCuts);
        return true;
    }

    private enum SavedDataKind {
        SCHEDULE("scheduled_events.dat",SaveWriteUncertain.Part.WORLD_TIME),
        RANDOM("random_sequences.dat",SaveWriteUncertain.Part.WORLD_TIME),
        STOPWATCH("stopwatches.dat",SaveWriteUncertain.Part.STOPWATCHES);
        final String file;final SaveWriteUncertain.Part part;
        SavedDataKind(String file,SaveWriteUncertain.Part part){this.file=file;this.part=part;}
    }
    private record SavedDataCut(SavedDataKind kind,WorldTimeFiles.Image image,CompoundTag data){}
    private final class StockSavedDataCheckpoint {
        private final Thread owner=Thread.currentThread();
        private final StockFunctionSchedule schedule;
        private final StockRandomSequenceSave sequences;
        private final StockStopwatchSave stopwatches;
        private final List<SavedDataCut> cuts;
        private final LinkedHashMap<Integer,StockMapCheckpointCut> mapCuts;
        private final EnumMap<SavedDataKind,WorldTimeFiles.Image> written=new EnumMap<>(SavedDataKind.class);
        private final java.util.concurrent.FutureTask<Void> task;
        private boolean accepted;
        private StockSavedDataCheckpoint(StockFunctionSchedule schedule,StockRandomSequenceSave sequences,
                StockStopwatchSave stopwatches,List<SavedDataCut> cuts,LinkedHashMap<Integer,StockMapCheckpointCut> mapCuts){
            this.schedule=schedule;this.sequences=sequences;this.stopwatches=stopwatches;this.cuts=cuts;this.mapCuts=mapCuts;
            task=new java.util.concurrent.FutureTask<>(()->{write();return null;});
        }
        private void checkReceipt()throws IOException{
            active();
            if(stockSavedDataCheckpoint!=this||rescue!=null||lock.isShared())
                throw new IOException("stock saved data checkpoint lease changed");
        }
        private void write()throws IOException{
            for(var cut:cuts){
                synchronized(SavedWorldStart.this){checkReceipt();requireKnownSave();}
                boolean[] publishing={false};
                try{
                    var saved=WorldTimeFiles.writeSavedData(cut.image,cut.data,staged->publishing[0]=true);
                    written.put(cut.kind,saved);
                }catch(IOException|RuntimeException failure){
                    if(publishing[0])throw fence(cut.kind.part,failure);
                    throw failure;
                }catch(Error fatal){
                    if(publishing[0])fence(cut.kind.part,fatal);
                    throw fatal;
                }
            }
            // Preserve the existing stock order: ancillary files before
            // already-owned dirty map rows, in their original dirty order.
            for(var cut:mapCuts.values()){
                synchronized(SavedWorldStart.this){checkReceipt();requireKnownSave();}
                try{cut.write();}
                catch(IOException|RuntimeException failure){
                    if(cut.publishing())throw fence(SaveWriteUncertain.Part.MAP_DATA,failure);
                    throw failure;
                }catch(Error fatal){
                    if(cut.publishing())fence(SaveWriteUncertain.Part.MAP_DATA,fatal);
                    throw fatal;
                }
            }
            synchronized(SavedWorldStart.this){checkReceipt();requireKnownSave();}
        }
        private SaveWriteUncertain fence(SaveWriteUncertain.Part part,Throwable failure){
            synchronized(SavedWorldStart.this){
                var uncertain=new SaveWriteUncertain(part,failure);
                if(uncertainSave==null)uncertainSave=uncertain;
                return uncertain;
            }
        }
        private void acceptResult(){
            // All immutable source images remain in this receipt.
            // Accept only completed writes, even if a later file refused.
            // The newer live dirty flags are not cleared here.
            for(var cut:cuts){
                var saved=written.get(cut.kind);
                switch(cut.kind){
                    case SCHEDULE->{if(saved!=null)schedule.image=saved;else schedule.events.checkpointRefused();}
                    case RANDOM->{if(saved!=null)sequences.image=saved;else sequences.values.checkpointRefused();}
                    case STOPWATCH->{if(saved!=null)stopwatches.image=saved;else stopwatches.watches.checkpointRefused();}
                }
            }
            if(!mapCuts.isEmpty())stockMapStore.accept(mapCuts);
        }
    }

    /** Only the live owner accepts a finished file family; completion alone
     * does not make dependent level.dat publication legal. Interruption
     * drains rather than releasing the exclusive world lease. */
    public boolean collectStockSavedDataCheckpoint(boolean wait)throws IOException{
        StockSavedDataCheckpoint receipt;
        synchronized(this){
            receipt=stockSavedDataCheckpoint;
            if(receipt==null)return true;
            receipt.checkReceipt();
            if(Thread.currentThread()!=receipt.owner)throw new IOException("foreign stock saved data checkpoint collector");
            if(!wait&&!receipt.task.isDone())return false;
        }
        if(Thread.holdsLock(this))throw new IOException("stock saved data collector holds world monitor");
        boolean interrupted=false,successful=false;
        try{
            for(;;)try{receipt.task.get();successful=true;return true;}
            catch(InterruptedException waiting){interrupted=true;}
            catch(java.util.concurrent.ExecutionException failure){
                var cause=failure.getCause();
                if(cause instanceof IOException e)throw e;
                if(cause instanceof RuntimeException e)throw e;
                if(cause instanceof Error e)throw e;
                throw new IOException("stock saved data checkpoint worker failed",cause);
            }
        }finally{
            try{synchronized(this){receipt.checkReceipt();receipt.acceptResult();receipt.accepted=successful;stockSavedDataCheckpoint=null;}}
            finally{if(interrupted)Thread.currentThread().interrupt();}
        }
    }

    /** The existing exclusive item owner lends one immutable periodic
     * sidecar snapshot. The physical writer, lease and exact source CAS are
     * unchanged; no guest/player/managed or recorded owner is admitted. */
    public synchronized Optional<StockEntityCheckpoint> beginStockEntityCheckpoint(String dimension,ItemEntityAnvil store,
            calcite.runtime.LiveItemEntities.EntityCheckpointImages images,int timestamp,
            java.util.concurrent.ExecutorService lane)throws IOException {
        active();requireKnownSave();
        if(lane==null||stockEntityCheckpoint!=null||stockSavedDataCheckpoint!=null||stockPoiCheckpoint!=null||stockTerrainCheckpoint!=null||!canQueueStockEntityCheckpoint()
                ||!(dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END))
                ||stockEntityStores.get(dimension)!=store||!images.claim(store))return Optional.empty();
        var old=images.before();var next=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        images.after().forEach((at,rows)->next.put(at,List.copyOf(rows)));
        var immutable=Map.copyOf(next);
        if(!store.existingCheckpoint(old,immutable))return Optional.empty();
        var receipt=new StockEntityCheckpoint(dimension,store,old,immutable,timestamp,stockEntityCheckpointWriteWitness);
        stockEntityCheckpoint=receipt;
        try{lane.execute(receipt.task);return Optional.of(receipt);}
        catch(java.util.concurrent.RejectedExecutionException refused){
            stockEntityCheckpoint=null;throw new IOException("stock entity checkpoint lane refused",refused);
        }
    }
    public final class StockEntityCheckpoint {
        private final Thread owner=Thread.currentThread();
        private final String dimension;
        private final ItemEntityAnvil store;
        private final java.util.concurrent.FutureTask<Map<ChunkPos,ItemEntityAnvil.Snapshot>> task;
        private boolean collected,successful,accepted;
        private StockEntityCheckpoint(String dimension,ItemEntityAnvil store,Map<ChunkPos,ItemEntityAnvil.Snapshot> before,
                Map<ChunkPos,List<CompoundTag>> after,int timestamp,Runnable witness){
            this.dimension=dimension;this.store=store;
            task=new java.util.concurrent.FutureTask<>(()->{
                synchronized(SavedWorldStart.this){requireReceipt();requireKnownSave();}
                boolean[] writing={false};
                try{
                    var result=store.writeExistingCheckpoint(before,after,timestamp,()->{writing[0]=true;if(witness!=null)witness.run();});
                    synchronized(SavedWorldStart.this){requireReceipt();requireKnownSave();}
                    return result;
                }catch(IOException|RuntimeException failure){
                    if(writing[0])throw fenceStockEntityWrite(failure);
                    throw failure;
                }catch(Error fatal){
                    if(writing[0])fenceStockEntityWrite(fatal);
                    throw fatal;
                }
            });
        }
        private void requireReceipt()throws IOException{
            active();
            if(stockEntityCheckpoint!=this||stockEntityStores.get(dimension)!=store||rescue!=null)
                throw new IOException("stock entity checkpoint lease changed");
        }
        public boolean done(){return task.isDone();}
        /** The tick owner alone may collect, never abandoning a handed
         * sidecar on interruption or exposing a prospective live baseline. */
        public Map<ChunkPos,ItemEntityAnvil.Snapshot> await()throws IOException{
            if(Thread.currentThread()!=owner||Thread.holdsLock(SavedWorldStart.this))
                throw new IOException("foreign stock entity checkpoint collector");
            synchronized(SavedWorldStart.this){
                requireReceipt();if(collected)throw new IOException("stock entity checkpoint already collected");
            }
            boolean interrupted=false;
            try{
                for(;;)try{var result=task.get();successful=true;return result;}
                catch(InterruptedException waiting){interrupted=true;}
                catch(java.util.concurrent.ExecutionException failure){
                    var cause=failure.getCause();
                    if(cause instanceof IOException e)throw e;
                    if(cause instanceof RuntimeException e)throw e;
                    if(cause instanceof Error e)throw e;
                    throw new IOException("stock entity checkpoint worker failed",cause);
                }
            }finally{
                collected=true;
                if(interrupted)Thread.currentThread().interrupt();
            }
        }
        /** A worker result alone cannot release the physical lease or make
         * its dependent metadata checkpoint publishable. Only the exact
         * tick-owner collector can retire this token after live acceptance. */
        public void finish(boolean ownsAllRows)throws IOException{
            if(Thread.currentThread()!=owner)throw new IOException("foreign stock entity checkpoint owner");
            synchronized(SavedWorldStart.this){
                requireReceipt();
                if(!collected||!task.isDone()||ownsAllRows&&!successful)
                    throw new IOException("stock entity checkpoint result not definitive");
                accepted=ownsAllRows;stockEntityCheckpoint=null;
            }
        }
    }

    /** Fence the lease after an entity publication has begun and failed. */
    public synchronized SaveWriteUncertain fenceStockEntityWrite(Throwable failure) {
        var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.ENTITIES,failure);
        uncertainSave=uncertain;
        return uncertain;
    }

    /** The earlier ordinary terrain cut must not overtake a pending
     * sidecar or map write which the old synchronous path ordered after it. */
    public synchronized boolean ordinaryTerrainSidecarsIdle(){
        return (stockMapStore==null||stockMapStore.dirtyFrames.isEmpty())
                &&pendingStockPois.values().stream().allMatch(Map::isEmpty);
    }

    /** The mixed checkpoint can select POI repairs, but map ownership is
     * not part of this cut. Keep the existing independent map phase idle. */
    public synchronized boolean ordinaryMixedMapsIdle(){
        return stockMapStore==null||stockMapStore.dirtyFrames.isEmpty();
    }

    private boolean canStageStockTerrain(){
        return stockTerrainCheckpoint==null&&stockMixedTerrain==null&&stockSavedDataCheckpoint==null&&stockEntityCheckpoint==null&&
                stockPoiCheckpoint==null&&canQueueStockEntityCheckpoint()&&stockRegionInbox.diagnostic().total()==0&&
                ordinaryTerrainSidecarsIdle();
    }

    private boolean canStageStockMixedTerrain(MixedPlayerRoster roster){
        synchronized(playerSessions){
            return rescue!=null&&coalesceOrdinaryRegionSync&&(firstLevel==null||firstLevel.ready)&&
                    !lock.isShared()&&!editableContinuity&&ticketedBootstrap&&managedRuntime==null&&managedPlayerSource==null&&
                    managedProviderQueue==null&&!declaredRegistryPresent&&declaredBlockStorage==null&&voidFrontier==null&&
                    bootConstruction==null&&!bootConstructionFailed&&level.initialized()&&stockClockSave!=null&&stockClockSave.inFlight==null&&
                    stockTerrainCheckpoint==null&&stockMixedTerrain==null&&stockSavedDataCheckpoint==null&&stockEntityCheckpoint==null&&stockPoiCheckpoint==null&&
                    stagedStockRegions.isEmpty()&&awaitingStockRegionResults.isEmpty()&&stockRegionInbox.diagnostic().total()==0&&
                    uncertainSave==null&&ordinarySavedDataPending()==null&&ordinaryMixedMapsIdle()&&
                    dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()&&
                    mixedRosterScope(roster);
        }
    }

    /** An immutable existing local dimension cut. Staging is not permission
     * to write; the world owner seals every selected dimension together. */
    private final class StockTerrainStage implements TicketedStockChunks.Storage.PeriodicReceipt{
        private final SavedWorldStart world=SavedWorldStart.this;
        private final Thread owner=Thread.currentThread();
        private final StockTerrainPeriodicCut.Source source;
        private final long heldBytes;
        private final StockTerrainPeriodicCut.Lease lease;
        private final Consumer<Set<TicketedStockChunks.Storage.SaveRequest>> transferSources;
        private final boolean namedMixed;
        private final MixedPlayerRoster roster;
        private StockTerrainCheckpoint checkpoint;
        private MixedTerrainCut mixedOwner;
        private boolean mixedAwaited;
        private TicketedStockChunks.Storage.PeriodicResult result;
        private boolean finished;
        private StockTerrainStage(StockTerrainPeriodicCut.Source source,long heldBytes,StockTerrainPeriodicCut.Lease lease,
                Consumer<Set<TicketedStockChunks.Storage.SaveRequest>> transferSources,boolean namedMixed,MixedPlayerRoster roster){
            this.source=source;this.heldBytes=heldBytes;this.lease=lease;this.transferSources=transferSources;this.namedMixed=namedMixed;this.roster=roster;
        }
        @Override public int rowCount(){return source.rows().size();}
        @Override public long heldBytes(){return heldBytes;}
        @Override public boolean done(){return namedMixed?result!=null:checkpoint!=null&&checkpoint.task.isDone();}
        @Override public TicketedStockChunks.Storage.PeriodicResult await()throws IOException{
            if(namedMixed){
                if(Thread.currentThread()!=owner||mixedOwner==null||result==null||mixedAwaited||finished)
                    throw new IOException("mixed terrain physical result not ready");
                mixedAwaited=true;return result;
            }
            if(Thread.currentThread()!=owner||Thread.holdsLock(SavedWorldStart.this))
                throw new IOException("foreign periodic terrain collector");
            synchronized(SavedWorldStart.this){
                active();if(checkpoint==null||stockTerrainCheckpoint!=checkpoint||result!=null)
                    throw new IOException("periodic terrain receipt changed");
            }
            var all=checkpoint.await();
            var local=new LinkedHashSet<TicketedStockChunks.Storage.SaveRequest>();
            for(var row:source.rows())if(all.accepted().contains(row.request()))local.add(row.request());
            result=new TicketedStockChunks.Storage.PeriodicResult(Set.copyOf(local),all.failure());
            return result;
        }
        @Override public void finish(boolean liveAccepted)throws IOException{
            if(Thread.currentThread()!=owner)throw new IOException("foreign periodic terrain owner");
            synchronized(SavedWorldStart.this){
                if(namedMixed){
                    if(mixedOwner==null||!mixedAwaited||result==null||finished)throw new IOException("mixed terrain receipt not definitive");
                    if(!liveAccepted&&!result.accepted().isEmpty())throw new IOException("mixed terrain lost physically accepted holder");
                    if(liveAccepted)transferSources.accept(result.accepted());
                    finished=true;return;
                }
                if(checkpoint==null||stockTerrainCheckpoint!=checkpoint||result==null||finished||!checkpoint.task.isDone())
                    throw new IOException("periodic terrain result not definitive");
                checkpoint.finish(this,liveAccepted);
            }
        }
    }

    private final class StockTerrainCheckpoint{
        private final StockTerrainPeriodicCut cut;
        private final Map<String,StockTerrainStage> stages;
        private final java.util.concurrent.FutureTask<Void> task;
        private int remaining;
        private boolean allLiveAccepted=true;
        private volatile SaveWriteUncertain fence;
        private TicketedStockChunks.Storage.PeriodicResult result;
        private boolean accepted;
        private StockTerrainCheckpoint(StockTerrainPeriodicCut cut,int timestamp,Map<String,StockTerrainStage> stages,
                Runnable encodingWitness,Runnable witness){
            this.cut=cut;this.stages=Map.copyOf(stages);remaining=stages.size();
            task=new java.util.concurrent.FutureTask<>(()->{
                cut.write(timestamp,dimension->{
                    if(stockTerrainCheckpoint!=this||closed||!lock.isValid()||lock.isShared()||rescue!=null||uncertainSave!=null)
                        throw new IOException("periodic terrain lease changed",uncertainSave);
                    var stage=this.stages.get(dimension);
                    if(stage==null)throw new IOException("unowned periodic terrain dimension");
                    stage.lease.verify();
                },failure->fence=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure),encodingWitness,witness);
                return null;
            });
        }
        private TicketedStockChunks.Storage.PeriodicResult await(){
            if(result!=null)return result;
            boolean interrupted=false;Throwable failure=null;
            try{
                for(;;)try{task.get();break;}
                catch(InterruptedException waiting){interrupted=true;}
                catch(java.util.concurrent.ExecutionException failed){failure=fence==null?failed.getCause():fence;break;}
                result=new TicketedStockChunks.Storage.PeriodicResult(cut.accepted(),failure);
                return result;
            }finally{if(interrupted)Thread.currentThread().interrupt();}
        }
        private void finish(StockTerrainStage stage,boolean liveAccepted){
            if(fence!=null&&uncertainSave==null)uncertainSave=fence;
            try{
                if(liveAccepted)stage.transferSources.accept(stage.result.accepted());
                else if(!stage.result.accepted().isEmpty()&&uncertainSave==null)
                    uncertainSave=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,new IOException("periodic terrain lost a live accepted holder"));
                allLiveAccepted&=liveAccepted;
            }catch(RuntimeException|Error lost){
                allLiveAccepted=false;
                if(uncertainSave==null)uncertainSave=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,lost);
                throw lost;
            }finally{
                stage.finished=true;
                if(--remaining==0){
                    accepted=allLiveAccepted&&result.failure()==null;
                    stockTerrainCheckpoint=null;
                }
            }
        }
    }

    /** One world-owned all-valid capture; never hand a prefix of selected
     * dimensions to the lane before the rest have passed admission. */
    public synchronized boolean beginStockTerrainCheckpoint(List<TicketedStockChunks.Storage.PeriodicReceipt> receipts,
            java.util.concurrent.ExecutorService lane)throws IOException{
        active();requireKnownSave();
        if(lane==null||receipts.isEmpty()||receipts.size()>3||!canStageStockTerrain())return false;
        var stages=new LinkedHashMap<String,StockTerrainStage>();int rows=0;long held=0;
        for(var receipt:receipts){
            if(!(receipt instanceof StockTerrainStage stage)||stage.namedMixed||stage.world!=this||stage.owner!=Thread.currentThread()||
                    stage.checkpoint!=null||stage.finished||stage.result!=null||stages.putIfAbsent(stage.source.dimension(),stage)!=null||
                    (rows+=stage.rowCount())>TicketedStockChunks.Storage.PERIODIC_ROW_LIMIT||
                    (held+=stage.heldBytes())>TicketedStockChunks.Storage.PERIODIC_HELD_LIMIT)return false;
            try{stage.lease.verify();}catch(IOException stale){return false;}
        }
        var cut=StockTerrainPeriodicCut.capture(root,stages.values().stream().map(stage->stage.source).toList());
        if(cut==null)return false;
        long now=Clock.systemUTC().instant().getEpochSecond();
        if(now<0||now>0xffff_ffffL)throw new IOException("invalid periodic terrain write timestamp");
        var checkpoint=new StockTerrainCheckpoint(cut,(int)now,stages,stockTerrainCheckpointEncodeWitness,stockTerrainCheckpointWriteWitness);
        synchronized(playerSessions){
            if(!canStageStockTerrain())return false;
            for(var stage:stages.values())try{stage.lease.verify();}catch(IOException stale){return false;}
            stockTerrainCheckpoint=checkpoint;
            for(var stage:stages.values())stage.checkpoint=checkpoint;
            try{lane.execute(checkpoint.task);return true;}
            catch(java.util.concurrent.RejectedExecutionException refused){
                for(var stage:stages.values())stage.checkpoint=null;
                stockTerrainCheckpoint=null;throw new IOException("periodic terrain lane refused",refused);
            }
        }
    }

    private void awaitTerrainScope(StockRegionInbox.ReadScope scope)throws IOException{
        var receipt=stockTerrainCheckpoint;
        if(receipt!=null){receipt.cut.awaitScope(scope);requireHealthySave();}
        var mixed=stockMixedTerrain;
        if(mixed!=null&&mixed.cut!=null){
            if(mixed.owner==Thread.currentThread()&&mixed.cut.pendingScope(scope))
                throw new IOException("mixed terrain region still held by synchronous owner");
            mixed.cut.awaitScope(scope);requireHealthySave();
        }
    }
    private void awaitTerrainRegion(String dimension,ChunkPos pos)throws IOException{
        awaitTerrainScope(new StockRegionInbox.Region(dimension,pos.regionX(),pos.regionZ()));
    }
    private void awaitTerrainAll()throws IOException{
        var receipt=stockTerrainCheckpoint;
        if(receipt!=null){receipt.cut.awaitAll();requireHealthySave();}
        var mixed=stockMixedTerrain;
        if(mixed!=null&&mixed.cut!=null){
            if(mixed.owner==Thread.currentThread()&&mixed.cut.pendingAll())
                throw new IOException("mixed terrain still held by synchronous owner");
            mixed.cut.awaitAll();requireHealthySave();
        }
    }

    /** Native POI-only ordinary periodic owner: no competing earlier
     * ancillary/entity receipt, no peers/rescue/provider, no active portal
     * physical reader. A refused capture keeps the original sync route. */
    public synchronized boolean beginStockPoiCheckpoint(java.util.concurrent.ExecutorService lane)throws IOException{
        active();requireKnownSave();
        if(lane==null||stockPoiCheckpoint!=null||stockTerrainCheckpoint!=null||stockSavedDataCheckpoint!=null||stockEntityCheckpoint!=null
                ||portalPoiReaders!=0||!canQueueStockEntityCheckpoint())return false;
        var sources=new ArrayList<StockPoiPeriodicCut.Source>();
        try{
            for(var entry:pendingStockPois.entrySet()){
                if(entry.getValue().isEmpty())continue;
                String dimension=entry.getKey();
                if(!Set.of(OVERWORLD,NETHER,END).contains(dimension))return false;
                Path dir=directory(dimensionPath(dimension)+"/poi",true);
                for(var row:entry.getValue().entrySet())if(!row.getKey().equals(row.getValue().pos()))return false;
                sources.add(new StockPoiPeriodicCut.Source(dimension,dir,List.copyOf(entry.getValue().values())));
            }
        }catch(IOException unavailable){return false;}
        var cut=StockPoiPeriodicCut.capture(root,sources);if(cut==null)return false;
        long timestamp=Clock.systemUTC().instant().getEpochSecond();
        if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid POI write timestamp");
        var receipt=new StockPoiCheckpoint(cut,(int)timestamp);
        stockPoiCheckpoint=receipt;
        try{lane.execute(receipt.task);return true;}
        catch(java.util.concurrent.RejectedExecutionException refused){
            stockPoiCheckpoint=null;throw new IOException("stock POI checkpoint lane refused",refused);
        }
    }

    private final class StockPoiCheckpoint {
        private final Thread owner=Thread.currentThread();
        private final StockPoiPeriodicCut cut;
        private final java.util.concurrent.FutureTask<Void> task;
        private volatile SaveWriteUncertain fence;
        private boolean accepted;
        private StockPoiCheckpoint(StockPoiPeriodicCut cut,int timestamp){
            this.cut=cut;
            task=new java.util.concurrent.FutureTask<>(()->{
                cut.write(timestamp,this::physicalLease,progress->poiWait=progress,
                        failure->fence=new SaveWriteUncertain(SaveWriteUncertain.Part.POI,failure));
                return null;
            });
        }
        /** Do not enter the world monitor from the physical worker: an
         * existing same-region read may hold that monitor while waiting. */
        private void physicalLease()throws IOException{
            if(stockPoiCheckpoint!=this||closed||!lock.isValid()||lock.isShared()||rescue!=null||uncertainSave!=null)
                throw new IOException("stock POI checkpoint lease changed",uncertainSave);
        }
        private void acceptResult(){
            for(var source:cut.sources()){
                var live=pendingStockPois.get(source.dimension());
                for(var plan:source.plans())if(cut.accepted(plan)&&live.get(plan.pos())==plan)live.remove(plan.pos());
            }
            if(fence!=null&&uncertainSave==null)uncertainSave=fence;
        }
    }

    public boolean collectStockPoiCheckpoint(boolean wait)throws IOException{
        StockPoiCheckpoint receipt;
        synchronized(this){
            receipt=stockPoiCheckpoint;if(receipt==null)return true;
            active();
            if(Thread.currentThread()!=receipt.owner)throw new IOException("foreign stock POI checkpoint collector");
            if(!wait&&!receipt.task.isDone())return false;
        }
        if(Thread.holdsLock(this))throw new IOException("stock POI collector holds world monitor");
        boolean interrupted=false,success=false;
        try{
            for(;;)try{receipt.task.get();success=true;return true;}
            catch(InterruptedException waiting){interrupted=true;}
            catch(java.util.concurrent.ExecutionException failure){
                if(receipt.fence!=null)throw receipt.fence;
                var cause=failure.getCause();
                if(cause instanceof IOException e)throw e;
                if(cause instanceof RuntimeException e)throw e;
                if(cause instanceof Error e)throw e;
                throw new IOException("stock POI checkpoint worker failed",cause);
            }
        }finally{
            try{synchronized(this){
                if(stockPoiCheckpoint!=receipt)throw new IOException("stock POI checkpoint receipt changed");
                receipt.acceptResult();receipt.accepted=success;stockPoiCheckpoint=null;
            }}finally{if(interrupted)Thread.currentThread().interrupt();}
        }
    }

    /** Same-region physical accesses keep their existing owner and wait for
     * the earlier cut's final header/body receipt, never reading a partial
     * MCA. The accepted earlier repair is no longer a before-image for a
     * later direct terrain edit, but its dirty-plan retirement still belongs
     * to the tick owner collector. */
    private void awaitPoiRegion(String dimension,ChunkPos pos)throws IOException{
        var receipt=stockPoiCheckpoint;
        if(receipt!=null){
            receipt.cut.awaitRegion(dimension,pos);
            requireHealthySave();
        }
    }
    private StockPoiUpdates.Plan currentPendingPoi(Map<ChunkPos,StockPoiUpdates.Plan> plans,ChunkPos pos){
        var plan=plans.get(pos);var receipt=stockPoiCheckpoint;
        return receipt!=null&&receipt.cut.accepted(plan)?null:plan;
    }

    /** Flush POI repairs and upgrades discovered while loading stock columns. */
    public synchronized void checkpointStockPois()throws IOException {
        active();requireKnownSave();
        if(stockPoiCheckpoint!=null||mixedPoiPublishing)throw new IOException("stock POI checkpoint still awaits owner acceptance");
        if(lock.isShared())throw new IOException("stock POI storage is not owned");
        long timestamp=Clock.systemUTC().instant().getEpochSecond();
        if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid POI write timestamp");
        try{
            for(var entry:pendingStockPois.entrySet()){
                var plans=entry.getValue();
                boolean ordinary=managedProviderQueue==null&&!editableContinuity
                        &&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()
                        &&(OVERWORLD.equals(entry.getKey())||NETHER.equals(entry.getKey())||END.equals(entry.getKey()));
                boolean journaled=ordinary&&rescue!=null&&coalesceOrdinaryRegionSync
                        &&stockStorageOpened.contains(entry.getKey())&&portalPoiReaders==0
                        &&stockTerrainCheckpoint==null&&stockSavedDataCheckpoint==null&&stockEntityCheckpoint==null;
                while(!plans.isEmpty()){
                    poiWait=new PoiWait(entry.getKey(),plans.size());
                    var publication=new SavePublication();
                    try{
                        Runnable begin=()->publication.part=SaveWriteUncertain.Part.POI;
                        String folder=dimensionPath(entry.getKey())+"/poi";
                        int accepted=journaled?StockJournaledPoiCut.checkpointPrefix(root,root.resolve(folder),folder,
                                plans.values().iterator(),(int)timestamp,rescue,begin,this::witnessOrdinaryRegionFence)
                                :ordinary&&rescue==null?StockPoiUpdates.checkpointPrefix(plans.values().iterator(),(int)timestamp,begin):0;
                        var it=plans.values().iterator();
                        if(accepted==0){it.next().write((int)timestamp,begin);it.remove();}
                        else for(int i=0;i<accepted;i++){it.next();it.remove();}
                    }catch(IOException|RuntimeException failure){
                        if(publication.part==null)throw failure;
                        var uncertain=new SaveWriteUncertain(publication.part,failure);
                        uncertainSave=uncertain;
                        throw uncertain;
                    }
                }
            }
        }finally{poiWait=null;}
    }

    /** Return a detached pending POI repair when one exists for an owned stock column. */
    public synchronized Optional<CompoundTag> pendingStockPoi(String dimension,ChunkPos pos)throws IOException {
        active();requireKnownSave();
        var plans=pendingStockPois.get(dimension);
        var plan=plans==null?null:plans.get(pos);
        return plan==null?Optional.empty():Optional.of(ChunkSidecarNbt.read(plan.after()));
    }

    private java.util.function.Predicate<ChunkPos> emptySpawnStep(CompoundTag settings,String dimension)throws IOException {
        var stem=compound(compound(settings.children().get("dimensions")).children().get(dimension));
        var generator=compound(stem.children().get("generator"));
        String kind=identifier(text(generator.children().get("type")));
        if(kind.equals("minecraft:flat"))return at->true;
        if(kind.equals("minecraft:debug"))return at->!DebugWorldGeneration.hasDisplayEntities(at);
        // Of the seven stock 26.4.1 noise settings only end.json sets disable_mob_generation.
        String path="worldgen/noise_settings/end.json";
        if(!kind.equals("minecraft:noise"))return at->false;
        String noise=identifier(text(generator.children().get("settings")));
        if(noise.equals("minecraft:end")){
            boolean end=dataPacks.includesStock("minecraft",path)&&dataPacks.resource("minecraft",path).isEmpty();
            return at->end;
        }
        String type=identifier(text(stem.children().get("type")));
        if(!(type.equals(OVERWORLD)&&noise.equals(OVERWORLD)||type.equals(NETHER)&&noise.equals("minecraft:nether"))
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())return at->false;
        long seed=longValue(settings.children().get("seed"),true);
        // Even nonempty creature lists cannot start a pack above the largest stock biome chance.
        return at->LegacyProtoCompletion.initialStockSpawnEmpty(seed,at);
    }

    // CAL-2966: report failed writes on the storage lane itself. A quiet level may
    // never have another generation completion to carry the diagnostic; the caller
    // still receives the original failure (or its existing durability fence).
    private static void logChunkSaveFailure(ChunkPos at,Throwable failure) {
        var logger=System.getLogger(SavedWorldStart.class.getName());
        logger.log(System.Logger.Level.ERROR,"Failed to store chunk ["+at.x()+", "+at.z()+"]: "+failure);
        logger.log(System.Logger.Level.ERROR,"Failed to save chunk "+at.x()+","+at.z(),failure);
    }

    /** Open an exclusive-lease storage adapter for an explicitly matched stock generator. */
    public synchronized calcite.runtime.TicketedStockChunks.Storage openStockChunkStorage(String dimension,
            CompoundTag expectedSettings,SavedChunkTicks ticks,SavedChunkFeed.BlockEntityProjection projection)throws IOException {
        active();boolean constructing=constructingStockBoot();
        if(constructing)requireBootConstructionRead();else requireKnownSave();
        if(managedProviderQueue!=null||lock.isShared()||editableContinuity||voidFrontier!=null||stockStorageOpened.contains(dimension))
            throw new IOException("stock chunk storage requires an exclusive unshared generation owner");
        var realm=realms.stream().filter(r->r.name().equals(dimension)).findFirst()
                .orElseThrow(()->new IOException("unknown generation dimension"));
        var settings=directory("data/minecraft",true).resolve("world_gen_settings.dat");
        if(constructing&&bootConstruction.generationSettings!=null){
            if(!bootConstruction.generationSettings.equals(expectedSettings))throw new IOException("stock construction generation settings differ");
        }else{
            var constructionImage=constructing?WorldTimeFiles.Image.capture(settings):null;
            if(!readData(settings,true,"world_gen_settings").equals(expectedSettings))throw new IOException("stock generation settings differ");
            if(constructionImage!=null){
                constructionImage.verify();bootConstruction.remember(constructionImage);
                bootConstruction.generationSettings=expectedSettings;
            }
        }
        var emptySpawn=emptySpawnStep(expectedSettings,dimension);
        var stem=compound(compound(expectedSettings.children().get("dimensions")).children().get(dimension));
        var generatorSettings=compound(stem.children().get("generator")).children();
        boolean noiseGenerator=identifier(text(generatorSettings.get("type"))).equals("minecraft:noise");
        boolean namedEnd=(rescue!=null||constructing&&firstLevel.recovered!=null)&&END.equals(dimension)&&END.equals(realm.type())&&noiseGenerator
                &&new StringTag("minecraft:end").equals(generatorSettings.get("settings"));
        // A terrain-stage save can carry empty starts/references with structures enabled.
        // Only the stock owner may prove the no-influence case before decoration.
        boolean savedNoise=noiseGenerator;
        boolean savedStructures=flag(expectedSettings.children().getOrDefault("generate_structures",expectedSettings.children().get("generate_features")),true);
        var folder=dimensionPath(dimension);
        Path region;
        if(constructing){
            region=directory(folder+"/region",false);bootConstruction.regionDirectories.add(folder+"/region");
        }else region=ensureStockDirectory(folder+"/region");
        var entities=directory(folder+"/entities",false);
        var poi=directory(folder+"/poi",false);
        var pendingPois=pendingStockPois.computeIfAbsent(dimension,unused->new LinkedHashMap<>());
        var feed=chunkFeed(region,realm,projection);
        java.util.Objects.requireNonNull(ticks);
        // Seed-protected worlds need the native keyed RNG to reconstruct a
        // monument with missing orientation. Don't read the saved secret or
        // substitute an unkeyed draw; preserve that start until it is supported.
        var protectedData=root.resolve("data/calcite");
        boolean unkeyed=Files.notExists(protectedData,NOFOLLOW_LINKS)
                ||Files.isDirectory(protectedData,NOFOLLOW_LINKS)
                &&Files.notExists(protectedData.resolve("worldgen_secret.dat"),NOFOLLOW_LINKS);
        var seedNumber=BlockEntitySaveOracle.number(expectedSettings.children().get("seed"));
        var monumentSeed=unkeyed&&seedNumber!=null&&!(seedNumber instanceof Float)&&!(seedNumber instanceof Double)
                ?OptionalLong.of(seedNumber.longValue()):OptionalLong.empty();
        var early=startupRealmReads.remove(dimension);
        if(early!=null&&!early.settings().equals(expectedSettings))throw new IOException("startup region generator proof changed");
        var earlyTickets=startupTicketReads.get(dimension);
        if(earlyTickets!=null)earlyTickets.image().verify();
        var earlyPois=startupPoiReads.remove(dimension);
        stockStorageOpened.add(dimension);
        return new calcite.runtime.TicketedStockChunks.Storage() {
            private Optional<byte[]> readTerrain(ChunkPos pos)throws IOException{
                awaitTerrainRegion(dimension,pos);
                return VoidChunkFrontier.read(region,pos);
            }
            private final Map<ChunkPos,StartupChunkRead> startupSlots=early==null?new HashMap<>():new HashMap<>(early.slots());
            private Map<ChunkPos,StartupChunkRead> startupProtos=early==null||early.protos().isEmpty()?null:new HashMap<>(early.protos());
            private Map<ChunkPos,StartupChunkRead> startupOuterFulls=early==null||early.outerFulls().isEmpty()?null:new HashMap<>(early.outerFulls());

            private StartupChunkRead retireStartupOuterFull(ChunkPos at){
                var prior=startupOuterFulls==null?null:startupOuterFulls.remove(at);
                if(prior!=null){
                    if(startupOuterFulls.isEmpty())startupOuterFulls=null;
                    startupOuterFullBytes-=prior.raw().length;
                }
                return prior;
            }

            /** D2670 exact outer FULL body solely for the actual existing
             * border/starts classification after its first-level fence. */
            private ChunkNbtDocument takeStartupOuterFull(ChunkPos at,byte[] physical){
                var prior=retireStartupOuterFull(at);
                if(prior==null)return null;
                if(Arrays.equals(physical,prior.raw())){startupOuterFullReused++;return prior.document();}
                startupOuterFullChanged++;return null;
            }

            /** Same actual raw record reread at the owning read cut. No early
             * receipt may hide a newer record or promote an unsupported proto. */
            private ChunkNbtDocument takeStartupProto(ChunkPos at,byte[] physical){
                var prior=startupProtos==null?null:startupProtos.remove(at);
                if(prior==null)return null;
                if(startupProtos.isEmpty())startupProtos=null;
                startupProtoBytes-=prior.raw().length;
                if(Arrays.equals(physical,prior.raw())){startupProtoReused++;return prior.document();}
                startupProtoChanged++;return null;
            }
            private boolean sameStartupProto(ChunkPos at,byte[] physical){
                var prior=startupProtos==null?null:startupProtos.get(at);
                return prior!=null&&Arrays.equals(physical,prior.raw());
            }
            private Map<ChunkPos,StartupSidecarRead<StockPoiUpdates.StartupPoi>> startupPoiSlots=earlyPois==null?null:new HashMap<>(earlyPois);
            // Only positions are retained in this index. Region files are reopened for the
            // detached generation snapshot, so live edits remain visible to later jobs.
            private final Map<ChunkPos,java.util.Set<ChunkPos>> oldAreas=new LinkedHashMap<>(16,.75f,true) {
                @Override protected boolean removeEldestEntry(Map.Entry<ChunkPos,java.util.Set<ChunkPos>> entry) {
                    return size()>128;
                }
            };
            /** Native saved_of owns one decoded current physical root. The
             * caller has just parsed these bytes for its actual saved look.
             * Keep older/future version normalization on the original path;
             * neither this document nor its raw source is cached across reads. */
            private ChunkNbtDocument generationInput(byte[] bytes,ChunkNbtDocument decoded,ChunkPos at)throws IOException {
                var doc=integer(decoded.tag().children().get("DataVersion"),-1)==ChunkNbtDocument.DATA_VERSION_26_4_1
                        ?decoded:normalizedInput(bytes,at);
                if(!doc.position().equals(at))throw new IOException("generation input position differs from its slot: "+at);
                return doc;
            }
            private ChunkNbtDocument normalizedInput(byte[] bytes,ChunkPos at)throws IOException {
                var doc=ChunkNbtDocument.read(bytes);
                int version=integer(doc.tag().children().get("DataVersion"),-1);
                if(version>ChunkNbtDocument.DATA_VERSION_26_4_1)
                    throw new IOException("future chunk version in generation neighborhood at "+at);
                if(version!=ChunkNbtDocument.DATA_VERSION_26_4_1) {
                    // This copy is used only as a generation input. The source region remains
                    // untouched, and a failed migration never admits a replacement.
                    try {
                        String generator=null;
                        if(expectedSettings.children().get("dimensions") instanceof CompoundTag dimensions
                                &&dimensions.children().get(dimension) instanceof CompoundTag stem
                                &&stem.children().get("generator") instanceof CompoundTag gen
                                &&gen.children().get("type") instanceof StringTag type)generator=type.value();
                        doc=doc.historicalChunkWithItemsThrough(ChunkNbtDocument.DATA_VERSION_26_4_1,dimension,generator).document();
                        var fields=new LinkedHashMap<>(doc.tag().children());
                        fields.put("DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1));
                        doc=doc.withTag(new CompoundTag(fields));
                    }catch(IllegalArgumentException|UnsupportedOperationException failure){
                        throw new IOException("cannot normalize generation input at "+at,failure);
                    }
                }
                return doc;
            }
            public SavedStructureIndex structureIndex(ChunkNbtDocument document) {
                return savedTemplateGeometry==null?document.stockStructures():savedTemplateGeometry.index(document);
            }
            @Override public boolean stockLocateUnkeyed()throws IOException{
                synchronized(SavedWorldStart.this){check();return unkeyed&&!dataPacks.hasWorldChanges();}
            }
            @Override public boolean proveHeldBlending(ChunkNbtDocument source)throws IOException{
                var at=source.position();
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        if(!dimension.equals(OVERWORLD)||!realm.type().equals(OVERWORLD)||!unkeyed||rescue!=null||
                                declaredRegistryPresent||declaredBlockStorage!=null||managedRuntime!=null||managedPlayerSource!=null||
                                managedProviderQueue!=null||!ticks.isStockOwner()||!feed.usesVanillaRegistries()||
                                !dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges()||
                                !LegacyTerrainBlender.heldPackedSource(source,realm.bounds())||sourceForPromotion.containsKey(source)||
                                normalizedForPoi.containsKey(source)||pendingEntities.containsKey(source)||pendingPois.containsKey(at))return false;
                        var now=readTerrain(at);
                        return now.isPresent()&&Arrays.equals(now.orElseThrow(),source.bytes());
                    }
                });
            }
            private boolean retainedSectionScope(StockWorldGeneration stock,ChunkPos at){
                return dimension.equals(OVERWORLD)&&realm.type().equals(OVERWORLD)&&unkeyed&&rescue==null&&
                        !savedStructures&&noiseGenerator&&expectedSettings.equals(stock.settings())&&
                        !lock.isShared()&&!editableContinuity&&!declaredRegistryPresent&&declaredBlockStorage==null&&
                        managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null&&
                        ticks.isStockOwner()&&feed.usesVanillaRegistries()&&
                        dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()&&!pendingPois.containsKey(at);
            }
            @Override public boolean proveRetainedSectionSource(StockWorldGeneration stock,
                    StockWorldGeneration.RetainedSource receipt)throws IOException{
                var at=receipt.retainedPosition();
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        return retainedSectionScope(stock,at)&&receipt.matchesPhysical(readTerrain(at).orElse(null));
                    }
                });
            }
            private StockRegionInbox.RegionSpan retainedStreamScope(StockWorldGeneration.RetainedStream stream){
                var center=stream.center();int limit=30_000_000>>4;
                return new StockRegionInbox.RegionSpan(dimension,Math.max(-limit,center.x()-16)>>5,
                        Math.min(limit-1,center.x()+16)>>5,Math.max(-limit,center.z()-16)>>5,Math.min(limit-1,center.z()+16)>>5);
            }
            /** The exact bounded retained READ set must be the entire
             * occupied terrain in the existing cold look radius. Presence
             * and each physical identity are observed under the span. */
            @Override public boolean proveRetainedStreamCut(StockWorldGeneration stock,
                    StockWorldGeneration.RetainedStream stream)throws IOException{
                return ordinaryRegionRead(retainedStreamScope(stream),()->{
                    synchronized(SavedWorldStart.this){check();return retainedStreamCutLocked(stock,stream);}
                });
            }
            private boolean retainedStreamCutLocked(StockWorldGeneration stock,
                    StockWorldGeneration.RetainedStream stream)throws IOException{
                var center=stream.center();var retained=stream.retainedPositions();
                int limit=30_000_000>>4;
                int x0=Math.max(-limit,center.x()-16),x1=Math.min(limit-1,center.x()+16);
                int z0=Math.max(-limit,center.z()-16),z1=Math.min(limit-1,center.z()+16);
                if(!stream.belongsTo(stock)||retained.isEmpty()||retained.size()>StockWorldGeneration.retainedSourceBound(center))return false;
                for(var at:retained)if(!retainedSectionScope(stock,at)||
                        at.x()<x0||at.x()>x1||at.z()<z0||at.z()>z1||center.equals(at))return false;
                var found=new HashSet<ChunkPos>();
                for(int rx=x0>>5;rx<=x1>>5;rx++)for(int rz=z0>>5;rz<=z1>>5;rz++){
                    awaitTerrainScope(new StockRegionInbox.Region(dimension,rx,rz));
                    try(var file=AnvilRegionFile.openReadOnly(region,rx,rz)){
                        if(!file.diagnostics().isEmpty())return false;
                        var presence=file.presenceWords();
                        for(int word=0;word<presence.length;word++)for(long bits=presence[word];bits!=0;bits&=bits-1){
                            int slot=(word<<6)+Long.numberOfTrailingZeros(bits);
                            int x=(rx<<5)+(slot&31),z=(rz<<5)+(slot>>>5);
                            if(x<x0||x>x1||z<z0||z>z1)continue;
                            var at=new ChunkPos(x,z);
                            if(!retained.contains(at)||!found.add(at)||!stream.matchesPhysical(at,file.read(at).orElse(null)))return false;
                        }
                    }catch(java.nio.file.NoSuchFileException absent){/* genuinely absent region */}
                }
                return found.equals(retained);
            }
            private boolean retainedCenterSidecarsAbsent(ChunkPos at)throws IOException{
                awaitPoiRegion(dimension,at);
                // The retained production route is an actually absent
                // ordinary center, not a sidecar reconstruction/merge.
                return currentPendingPoi(pendingPois,at)==null&&VoidChunkFrontier.read(poi,at).isEmpty()&&
                        VoidChunkFrontier.read(entities,at).isEmpty()&&
                        Files.notExists(poi.resolve(at.externalFilename()),NOFOLLOW_LINKS)&&
                        Files.notExists(entities.resolve(at.externalFilename()),NOFOLLOW_LINKS);
            }
            @Override public Optional<StockWorldGeneration.RetainedWorker> prepareRetainedForTicket(ChunkPos at,
                    StockWorldGeneration stock,List<ChunkNbtDocument> neighbors,
                    java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
                if(!permitted.get()||neighbors.isEmpty()||neighbors.size()>StockWorldGeneration.retainedSourceBound(at))return Optional.empty();
                synchronized(SavedWorldStart.this){
                    // Do not build the private retained dependency cursor
                    // for an already unsupported normal storage profile.
                    for(var input:neighbors)if(!retainedSectionScope(stock,input.position()))return Optional.empty();
                }
                StockWorldGeneration.RetainedWorker worker;
                try{worker=stock.beginRetainedStream(at,neighbors);}
                catch(UnsupportedOperationException unsupported){return Optional.empty();}
                var stream=worker.stream();
                return ordinaryRegionRead(retainedStreamScope(stream),()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        return permitted.get()&&retainedStreamCutLocked(stock,stream)&&retainedCenterSidecarsAbsent(at)&&permitted.get()
                                ?Optional.of(worker):Optional.empty();
                    }
                });
            }
            @Override public Optional<FreshStockLighting.Full> publishRetainedForTicket(ChunkPos at,
                    StockWorldGeneration stock,FreshStockLighting.Generated generated,java.util.concurrent.atomic.AtomicBoolean permitted,
                    java.util.function.Consumer<Boolean> origin,TicketedStockChunks.RetainedPublication proof)throws IOException{
                if(!permitted.get()||!proof.claim(stock,at,generated,permitted))return Optional.empty();
                var stream=proof.stream();
                awaitTerrainScope(retainedStreamScope(stream));awaitPoiRegion(dimension,at);
                synchronized(SavedWorldStart.this){
                    check();
                    // Recompare every retained source and exact center
                    // absence under the same lease as the existing publisher.
                    // Nothing is written by the admission/preflight itself.
                    if(!permitted.get()||!retainedStreamCutLocked(stock,stream)||!retainedCenterSidecarsAbsent(at)||!permitted.get())
                        return Optional.empty();
                    var won=new boolean[1];
                    var published=publishForTicket(at,generated,permitted,accepted->won[0]=accepted,List.of());
                    // A preexisting body is never the retained generation's
                    // accepted result, even if an external writer races the
                    // physical lease. Its next ordinary read owns that origin.
                    if(!won[0]||published.isEmpty())return Optional.empty();
                    origin.accept(true);return published;
                }
            }
            @Override public boolean proveDryUpgrade(ChunkPos center,List<ChunkNbtDocument> source,boolean chestCenter)throws IOException{
                var scope=new StockRegionInbox.RegionSpan(dimension,(center.x()-1)>>5,(center.x()+1)>>5,
                        (center.z()-1)>>5,(center.z()+1)>>5);
                return ordinaryRegionRead(scope,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        if(source.size()!=9||!unkeyed||rescue!=null||declaredRegistryPresent||declaredBlockStorage!=null||
                                managedProviderQueue!=null||chestCenter&&(managedRuntime!=null||managedPlayerSource!=null)||
                                !ticks.isStockOwner()||!feed.usesVanillaRegistries()||
                                !dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())return false;
                        var seen=new HashSet<ChunkPos>();
                        for(var doc:source){
                            var at=doc.position();
                            if(Math.abs((long)at.x()-center.x())>1||Math.abs((long)at.z()-center.z())>1||!seen.add(at)||
                                    !SavedDryUpgrade.source(doc,realm.bounds(),chestCenter&&at.equals(center))||sourceForPromotion.containsKey(doc)||
                                    normalizedForPoi.containsKey(doc)||pendingEntities.containsKey(doc)||pendingPois.containsKey(at))return false;
                            var now=readTerrain(at);
                            if(now.isEmpty()||!Arrays.equals(now.orElseThrow(),doc.bytes()))return false;
                        }
                        return true;
                    }
                });
            }
            @Override public boolean supportsStartsStage()throws IOException{
                synchronized(SavedWorldStart.this){check();return unkeyed&&!dataPacks.hasWorldChanges()&&rescue==null;}
            }
            @Override public TicketedStockChunks.StartsRead readStartsStage(ChunkPos at)throws IOException{
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();if(!unkeyed||dataPacks.hasWorldChanges()||rescue!=null)return TicketedStockChunks.StartsRead.Empty.REFUSED;
                        var raw=readTerrain(at);
                        var early=takeStartupProto(at,raw.orElse(null));
                        if(early==null)early=takeStartupOuterFull(at,raw.orElse(null));
                        if(raw.isEmpty())return TicketedStockChunks.StartsRead.Empty.MISSING;
                        var document=early==null?ChunkNbtDocument.read(raw.orElseThrow()):early;
                        var status=document.status().map(s->BlockEntitySaveOracle.parseId(s).id()).orElse("");
                        if(!document.position().equals(at)||integer(document.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION||
                                !Set.of("minecraft:structure_starts","minecraft:structure_references","minecraft:noise_biomes","minecraft:biomes",
                                        "minecraft:terrain","minecraft:features","minecraft:initialize_light","minecraft:light","minecraft:spawn","minecraft:full").contains(status)||
                                !(document.tag().children().get("structures") instanceof CompoundTag))
                            return TicketedStockChunks.StartsRead.Empty.REFUSED;
                        return new TicketedStockChunks.StartsRead.Loaded(canonicalStarts(document));
                    }
                });
            }
            @Override public Optional<TicketedStockChunks.StartsAcceptance> prepareStartsAcceptance(
                    ChunkPos at,ChunkNbtDocument document,boolean generated,java.util.concurrent.atomic.AtomicBoolean permit)throws IOException{
                awaitPoiRegion(dimension,at);
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();if(!unkeyed||dataPacks.hasWorldChanges()||rescue!=null||!permit.get())return Optional.empty();
                        byte[] terrain=readTerrain(at).orElse(null);
                        awaitPoiRegion(dimension,at);
                        byte[] priorPoi=VoidChunkFrontier.read(poi,at).orElse(null);
                        if(generated){
                            // Fresh native proto has no saved terrain consistency scan.
                            // Orphan POI sidecars need their actual live POI owner, not a guessed repair.
                            if(terrain!=null||priorPoi!=null)return Optional.empty();
                        }else{
                            if(terrain==null||!canonicalStarts(ChunkNbtDocument.read(terrain)).tag().equals(document.tag()))
                                return Optional.empty();
                        }
                        var previous=currentPendingPoi(pendingPois,at);
                        if(previous!=null&&!java.util.Arrays.equals(previous.before(),priorPoi))return Optional.empty();
                        if(generated&&previous!=null)return Optional.empty();
                        var plan=generated||previous!=null?Optional.<StockPoiUpdates.Plan>empty():
                                StockPoiUpdates.load(poi,at,realm.bounds().minY()>>4,realm.bounds().sections(),document.sections());
                        if(plan.isPresent()&&!java.util.Arrays.equals(plan.orElseThrow().before(),priorPoi))
                            return Optional.empty();
                        var used=new java.util.concurrent.atomic.AtomicBoolean();
                        return Optional.of(()->{
                            synchronized(SavedWorldStart.this){
                                check();awaitPoiRegion(dimension,at);
                                if(!used.compareAndSet(false,true))throw new IOException("consumed proto POI acceptance");
                                if(!permit.get()||!unkeyed||dataPacks.hasWorldChanges()||rescue!=null||
                                        currentPendingPoi(pendingPois,at)!=previous||
                                        !java.util.Arrays.equals(terrain,readTerrain(at).orElse(null))||
                                        !java.util.Arrays.equals(priorPoi,VoidChunkFrontier.read(poi,at).orElse(null)))
                                    return false;
                                // Same ordinary POI checkpoint owner as full-column loads.
                                // No physical write or mutable POI state occurs in the detached worker.
                                plan.ifPresent(repair->pendingPois.put(at,repair));return true;
                            }
                        });
                    }
                });
            }
            @Override public boolean parkStartsStage(ChunkPos at,ChunkNbtDocument document,java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
                awaitPoiRegion(dimension,at);
                synchronized(SavedWorldStart.this){
                    check();
                    if(!unkeyed||dataPacks.hasWorldChanges()||rescue!=null||!permitted.get())return false;
                    if(!document.position().equals(at)||!document.status().filter("minecraft:structure_starts"::equals).isPresent()||
                            integer(document.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION)
                        throw new IOException("invalid starts-only parked document");
                    awaitPoiRegion(dimension,at);
                    if(readTerrain(at).isPresent()||VoidChunkFrontier.read(poi,at).isPresent())return false;
                    byte[] encoded=AnvilCompression.DEFLATE.compress(document.bytes());boolean writing=false;
                    awaitTerrainRegion(dimension,at);
                    try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                        if(!file.diagnostics().isEmpty())throw new IOException("unsafe starts-only region");
                        // Never replace another owner's newer stage, even if the original scan missed it.
                        if(file.read(at).isPresent()||VoidChunkFrontier.read(poi,at).isPresent()||!permitted.get())return false;
                        file.checkEncodedReplacePreflight(at,encoded.length,AnvilCompression.DEFLATE);
                        if(!permitted.get())return false;
                        writing=true;file.writePreflightCompressed(at,encoded,AnvilCompression.DEFLATE,(int)(System.currentTimeMillis()/1000));
                    }catch(IOException|RuntimeException failure){
                        logChunkSaveFailure(at,failure);
                        if(writing){var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure);uncertainSave=uncertain;throw uncertain;}
                        throw failure;
                    }
                    regionWriteEpoch++;
                    return true;
                }
            }
            @Override public calcite.runtime.StockLocateStarts locateStarts(ChunkPos at)throws IOException {
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        var raw=readTerrain(at);
                        if(raw.isEmpty())return calcite.runtime.StockLocateStarts.unknown(at);
                        var document=ChunkNbtDocument.read(raw.orElseThrow());
                        // Native starts_scan applies a partial datafix. The full-chunk migration
                        // has different biome inputs, so this path does not stand in for it.
                        if(integer(document.tag().children().get("DataVersion"),-1)!=ChunkNbtDocument.DATA_VERSION_26_4_1
                                ||!document.position().equals(at))throw new IOException("unsupported locate scan input at "+at);
                        var rawStatus=document.tag().children().get("status");
                        var status=rawStatus instanceof StringTag t?BlockEntitySaveOracle.parseId(t.value()).id():null;
                        // has_references is strictly later than structure_starts. Even a saved
                        // start at that stage cannot yet answer native StructureCheck's disk look.
                        if(status==null||!java.util.Set.of("minecraft:structure_references","minecraft:noise_biomes","minecraft:biomes",
                                "minecraft:terrain","minecraft:features","minecraft:initialize_light","minecraft:light",
                                "minecraft:spawn","minecraft:full").contains(status)
                                ||!(document.tag().children().get("structures") instanceof CompoundTag structures))
                            return calcite.runtime.StockLocateStarts.stored(at,Optional.empty(),Optional.empty());
                        return calcite.runtime.StockLocateStarts.stored(at,Optional.of(structures),
                                SavedStructureIndex.rawStartNames(structures));
                    }
                });
            }
            public Optional<SavedStructureIndex> savedStarts(ChunkPos at)throws IOException {
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        var raw=readTerrain(at);
                        if(raw.isEmpty())return Optional.empty();
                        var document=normalizedInput(raw.orElseThrow(),at);
                        if(!LegacyProtoCompletion.hasSavedStarts(document))return Optional.empty();
                        // Loading starts does not promote the chunk or write its normalized tags.
                        try{return Optional.of(SavedStructureIndex.read(at,document.tag().children().get("structures"),false,savedTemplateGeometry));}
                        catch(IllegalArgumentException invalid){return Optional.empty();} // a duplicate start invalidates the read
                    }
                });
            }
            public java.util.List<ChunkNbtDocument> neighbors(ChunkPos center)throws IOException {
                return neighbors(center,false);
            }
            @Override public List<ChunkNbtDocument> neighborsForPlainRetrogenBorder(ChunkPos position)throws IOException{
                boolean active=false;
                synchronized(SavedWorldStart.this){
                    check();
                    var bytes=readTerrain(position);
                    if(bytes.isPresent()){
                        var doc=ChunkNbtDocument.read(bytes.orElseThrow());
                        active=doc.position().equals(position)&&resumableActivePlainRetrogen(doc);
                    }
                }
                return neighbors(position,false,false,active);
            }
            @Override public Optional<StockWorldGeneration.Cohort> resumeFinalizedPlainRetrogenBorder(
                    ChunkNbtDocument center,List<ChunkNbtDocument> physical,TicketedStockChunks.Generate generator,
                    java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
                if(!permitted.get()||!FreshStockDecoration.hasFinalizedPlainInput(center.position(),physical))return Optional.empty();
                synchronized(SavedWorldStart.this){
                    check();
                    if(!permitted.get()||!resumableActivePlainRetrogen(center))return Optional.empty();
                    if(!(generator instanceof StockWorldGeneration stock)||!dimension.equals(stock.dimension())
                            ||!expectedSettings.equals(stock.settings()))
                        throw new IOException("finalized plain retrogen requires its stock generation owner");
                    if(!Arrays.equals(center.bytes(),readTerrain(center.position()).orElse(null)))
                        throw new IOException("finalized plain retrogen physical source changed");
                    return Optional.of(stock.resumeFinalizedPlainRetrogen(center,physical));
                }
            }
            @Override public List<ChunkNbtDocument> neighborsForZeroStructureBorder(ChunkPos position)throws IOException{
                boolean activeZero;
                synchronized(SavedWorldStart.this){
                    check();
                    var bytes=readTerrain(position);
                    if(bytes.isEmpty())return List.of();
                    var doc=ChunkNbtDocument.read(bytes.orElseThrow());
                    if(!doc.position().equals(position)||!resumableZeroStructureRetrogen(doc))return List.of();
                    activeZero=LegacyProtoCompletion.activeEmptyStructureTerrainSource(doc,realm.bounds().minY(),realm.bounds().sections());
                }
                return neighbors(position,true,false,activeZero);
            }
            @Override public List<ChunkNbtDocument> neighborsForPositiveStructureBorder(ChunkPos position)throws IOException{
                boolean activeGap;
                synchronized(SavedWorldStart.this){
                    check();
                    var bytes=readTerrain(position);
                    if(bytes.isEmpty())return List.of();
                    var doc=ChunkNbtDocument.read(bytes.orElseThrow());
                    if(!doc.position().equals(position)||!resumablePositiveStructureBorder(doc))return List.of();
                    activeGap=LegacyProtoCompletion.structuredGapSource(doc,realm.bounds().minY(),realm.bounds().sections());
                }
                return neighbors(position,true,activeGap);
            }
            @Override public Optional<StockWorldGeneration.PositiveBorderResume> resumePositiveStructureBorder(
                    ChunkNbtDocument center,List<ChunkNbtDocument> physical,TicketedStockChunks.Generate generator,
                    java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
                synchronized(SavedWorldStart.this){
                    check();
                    if(!permitted.get()||!resumablePositiveStructureBorder(center)
                            ||!(generator instanceof StockWorldGeneration stock)||!dimension.equals(stock.dimension())
                            ||!expectedSettings.equals(stock.settings()))return Optional.empty();
                    if(!Arrays.equals(center.bytes(),readTerrain(center.position()).orElse(null)))
                        return Optional.empty();
                    return Optional.of(stock.resumePositiveStructureBorder(center,physical,realm.bounds(),savedTemplateGeometry));
                }
            }

            // The strict native reference proof uses the same physical
            // region span/lane; never generate or ticket missing slots.
            private java.util.List<ChunkNbtDocument> neighbors(ChunkPos center,boolean structureReceipt)throws IOException {
                return neighbors(center,structureReceipt,false);
            }
            private java.util.List<ChunkNbtDocument> neighbors(ChunkPos center,boolean structureReceipt,boolean activeGap)throws IOException {
                return neighbors(center,structureReceipt,activeGap,false);
            }
            private java.util.List<ChunkNbtDocument> neighbors(ChunkPos center,boolean structureReceipt,boolean activeGap,boolean exactOrdinaryFull)throws IOException {
                int radius=16,limit=30_000_000>>4;
                int x0=Math.max(-limit,center.x()-radius),x1=Math.min(limit-1,center.x()+radius);
                int z0=Math.max(-limit,center.z()-radius),z1=Math.min(limit-1,center.z()+radius);
                // A fresh generation worker asks for this entire saved input
                // cut. Near a seam the center region alone is insufficient:
                // old-area indexing and the terrain scan can open four MCA.
                // Out-of-world inputs keep the prior direct validation.
                if(center.x()<-limit||center.x()>=limit||center.z()<-limit||center.z()>=limit)
                    return readNeighbors(center,x0,x1,z0,z1,structureReceipt,activeGap,exactOrdinaryFull);
                var scope=new StockRegionInbox.RegionSpan(dimension,x0>>5,x1>>5,z0>>5,z1>>5);
                return ordinaryRegionRead(scope,()->readNeighbors(center,x0,x1,z0,z1,structureReceipt,activeGap,exactOrdinaryFull));
            }
            private java.util.List<ChunkNbtDocument> readNeighbors(ChunkPos center,int x0,int x1,int z0,int z1,boolean structureReceipt,boolean activeGap,boolean exactOrdinaryFull)throws IOException {
                return readNeighbors(center,x0,x1,z0,z1,structureReceipt,activeGap,exactOrdinaryFull,null);
            }
            private java.util.List<ChunkNbtDocument> readNeighbors(ChunkPos center,int x0,int x1,int z0,int z1,boolean structureReceipt,boolean activeGap,boolean exactOrdinaryFull,boolean[] fresh)throws IOException {
                synchronized(SavedWorldStart.this){
                    check();
                    var terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1));
                    if(structureReceipt){
                        var expanded=new HashSet<>(terrain);
                        for(int z=center.z()-8;z<=center.z()+8;z++)for(int x=center.x()-8;x<=center.x()+8;x++)
                            expanded.add(new ChunkPos(x,z));
                        terrain=expanded;
                    }
                    var found=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
                    for(int rx=x0>>5;rx<=x1>>5;rx++)for(int rz=z0>>5;rz<=z1>>5;rz++){
                        var regionKey=new ChunkPos(rx,rz);
                        var indexed=oldAreas.get(regionKey);
                        awaitTerrainScope(new StockRegionInbox.Region(dimension,rx,rz));
                        try(var file=AnvilRegionFile.openReadOnly(region,rx,rz)){
                            if(!file.diagnostics().isEmpty())throw new IOException("unsafe generation neighborhood region");
                            var discovered=indexed==null?new java.util.HashSet<ChunkPos>():null;
                            // Native Presence precedes the actual saved looks.
                            // Keep this file's header local to the same open
                            // and preserve the old x-outer, z-inner read order.
                            var presence=file.presenceWords();
                            var columns=new int[32];
                            for(int word=0;word<presence.length;word++)
                                for(long bits=presence[word];bits!=0;bits&=bits-1){
                                    int slot=(word<<6)+Long.numberOfTrailingZeros(bits);
                                    columns[slot&31]|=1<<(slot>>>5);
                                }
                            for(int lx=0;lx<32;lx++)for(int rows=columns[lx];rows!=0;rows&=rows-1){
                                int x=(rx<<5)+lx,z=(rz<<5)+Integer.numberOfTrailingZeros(rows);
                                var at=new ChunkPos(x,z);
                                boolean wanted=x>=x0&&x<=x1&&z>=z0&&z<=z1;
                                boolean needed= wanted&&(terrain.contains(at)||(indexed!=null&&indexed.contains(at)));
                                if(indexed!=null&&!needed)continue;
                                var raw=file.read(at);
                                if(raw.isEmpty())continue;
                                var doc=ChunkNbtDocument.read(raw.orElseThrow());
                                var fields=doc.tag().children();
                                // Finalized ordinary FULL in an active physical
                                // terrain cut must be current before datafixing.
                                // A start receipt still owns only its 17x17 cut;
                                // existing two-palette routes remain independent.
                                if((structureReceipt&&Math.abs((long)x-center.x())<=8&&Math.abs((long)z-center.z())<=8
                                        ||terrain.contains(at)&&(activeGap||exactOrdinaryFull&&LegacyProtoCompletion.finalizedFullWithoutNoise(doc)))
                                        &&integer(fields.get("DataVersion"),-1)!=ChunkNbtDocument.DATA_VERSION_26_4_1)
                                    throw new IOException((structureReceipt?"structure receipt":"finalized plain retrogen")+" requires current physical slot at "+at);
                                // Older layout may acquire blending_data during its detached fix.
                                boolean old=fields.containsKey("blending_data")
                                        ||integer(fields.get("DataVersion"),-1)!=ChunkNbtDocument.DATA_VERSION_26_4_1;
                                if(discovered!=null&&old)discovered.add(at);
                                if(wanted&&(terrain.contains(at)||old)){
                                    if(fresh!=null&&(old||at.equals(center)||!terrain.contains(at)
                                            ||!LegacyProtoCompletion.ordinaryStructuredFullDependency(doc,realm.bounds())
                                            ||!LegacyProtoCompletion.emptyStructures(fields.get("structures"))))fresh[0]=false;
                                    found.put(at,generationInput(raw.orElseThrow(),doc,at));
                                }
                            }
                            if(discovered!=null)oldAreas.put(regionKey,java.util.Set.copyOf(discovered));
                        }catch(java.nio.file.NoSuchFileException absent){
                            oldAreas.put(regionKey,java.util.Set.of());
                        }
                    }
                    if(fresh!=null&&found.size()!=terrain.size()-1)fresh[0]=false;
                    return java.util.List.copyOf(found.values());
                }
            }
            // Dropped tickets must not retain their documents while waiting for a POI edit.
            private final Map<ChunkNbtDocument,List<ChunkSectionNbt>> readForPoi=new WeakHashMap<>();
            private final Map<ChunkNbtDocument,ChunkNbtDocument> normalizedForPoi=new WeakHashMap<>();
            private final Map<ChunkNbtDocument,ChunkNbtDocument> sourceForPromotion=new WeakHashMap<>();
            record NamedTransfer(ItemEntityAnvil.Snapshot prior,List<CompoundTag> rows){}
            private final Map<ChunkNbtDocument,NamedTransfer> pendingEntities=new WeakHashMap<>();
            // A direct/proto/generated mutation may have side effects that
            // cross a region. Retain its conservative owner-wide epoch.
            // Ordinary disjoint region passes instead have exclusive keys.
            private volatile long regionWriteEpoch;
            private List<CompoundTag> named(ChunkNbtDocument doc){
                return namedEnd&&new IntTag(MinecraftProtocol.DATA_VERSION).equals(doc.tag().children().get("DataVersion"))
                        &&emptySpawn.test(doc.position())?SavedProtoCrystals.named(doc,realm.bounds().minY(),realm.bounds().maxY()):List.of();
            }
            private void check()throws IOException {
                active();requireKnownSave();
                if(!readData(settings,true,"world_gen_settings").equals(expectedSettings))throw new IOException("stock generation settings changed");
            }
            private boolean guardedRetrogenOwner(){
                return savedNoise&&OVERWORLD.equals(dimension)&&OVERWORLD.equals(realm.type())
                        &&new StringTag("minecraft:overworld").equals(generatorSettings.get("settings"))
                        &&feed.usesVanillaRegistries()&&!dataPacks.hasWorldChanges();
            }
            private boolean guardedReachedLegacyOwner(ChunkPos at){
                return unkeyed&&!savedStructures&&guardedRetrogenOwner()&&emptySpawn.test(at);
            }
            private boolean resumableGuardedPreTerrain(ChunkNbtDocument doc){
                return realm.bounds().hasSky()&&LegacyProtoCompletion.guardedPreTerrainInput(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&unkeyed&&!savedStructures&&guardedRetrogenOwner()
                        &&(!LegacyProtoCompletion.parkedNeedsSpawnProof(doc)||emptySpawn.test(doc.position()));
            }
            private boolean zeroStructureOwner(){
                return unkeyed&&savedStructures&&guardedRetrogenOwner()&&realm.bounds().hasSky();
            }
            private boolean zeroOrdinaryDecoration(ChunkNbtDocument doc){
                return zeroStructureOwner()&&emptySpawn.test(doc.position())
                        &&LegacyProtoCompletion.ordinaryDecoratedDependency(doc,realm.bounds().minY(),realm.bounds().sections());
            }
            private boolean resumablePositiveStructureBorder(ChunkNbtDocument doc){
                if(doc.tag().children().get("block_entities") instanceof ListTag packed&&!packed.elements().isEmpty())return false;
                return zeroStructureOwner()&&(!LegacyProtoCompletion.parkedNeedsSpawnProof(doc)||emptySpawn.test(doc.position()))
                        &&(LegacyProtoCompletion.structuredGapSource(doc,realm.bounds().minY(),realm.bounds().sections())
                        ||LegacyProtoCompletion.structuredDecoratedRetrogenSource(doc,realm.bounds().minY(),realm.bounds().sections())
                        ||LegacyProtoCompletion.structuredLitRetrogenSource(doc,realm.bounds())
                        ||emptySpawn.test(doc.position())&&(LegacyProtoCompletion.structuredReachedLightSource(doc,realm.bounds())
                            ||LegacyProtoCompletion.structuredReachedDecorationSource(doc,realm.bounds().minY(),realm.bounds().sections())));
            }
            private boolean resumableZeroStructureRetrogen(ChunkNbtDocument doc){
                return zeroStructureOwner()
                        &&!LegacyProtoCompletion.ordinaryDecoratedDependency(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&LegacyProtoCompletion.zeroStructureRetrogenSource(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&((LegacyProtoCompletion.guardedPreTerrainInput(doc,realm.bounds().minY(),realm.bounds().sections())
                        ||LegacyProtoCompletion.strictLegacyBorderInput(doc,realm.bounds().minY(),realm.bounds().sections())
                        ||LegacyProtoCompletion.parkedRetrogen(doc,realm.bounds().minY(),realm.bounds().sections()))
                        &&!LegacyProtoCompletion.parkedNeedsSpawnProof(doc)||emptySpawn.test(doc.position()));
            }
            private boolean resumableStrictLegacyBorder(ChunkNbtDocument doc){
                return realm.bounds().hasSky()&&LegacyProtoCompletion.strictLegacyBorderInput(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&unkeyed&&!savedStructures&&guardedRetrogenOwner();
            }
            private boolean resumableTerrain(ChunkNbtDocument doc){
                return savedNoise&&(LegacyProtoCompletion.terrain(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&emptySpawn.test(doc.position())||OVERWORLD.equals(realm.type())
                        &&LegacyProtoCompletion.parkedRetrogen(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&(!LegacyProtoCompletion.parkedNeedsSpawnProof(doc)
                        ||guardedRetrogenOwner()&&emptySpawn.test(doc.position()))
                        ||guardedReachedLegacyOwner(doc.position())
                        &&(LegacyProtoCompletion.reachedLegacyTerrain(doc,realm.bounds().minY(),realm.bounds().sections())
                        ||LegacyProtoCompletion.reachedLegacyDecoration(doc,realm.bounds().minY(),realm.bounds().sections())));
            }
            // This is the existing structure-disabled active owner, not a
            // general permission to normalize historical FULL inputs.
            private boolean resumableActivePlainRetrogen(ChunkNbtDocument doc){
                return unkeyed&&!savedStructures&&guardedRetrogenOwner()&&realm.bounds().hasSky()
                        &&LegacyProtoCompletion.activeEmptyStructureTerrainSource(doc,realm.bounds().minY(),realm.bounds().sections())
                        &&(resumableGuardedPreTerrain(doc)||resumableStrictLegacyBorder(doc)||resumableTerrain(doc));
            }
            // Only replace the previous ordinary unlit promotion when the
            // complete physical generator dependency closure is actually
            // available. Otherwise preserve the existing FULL/light fallback.
            private boolean completePlainFullHalo(ChunkPos center,List<ChunkNbtDocument> inputs){
                return completePlainFullHalo(center,inputs,false);
            }
            private boolean completePlainFullHalo(ChunkPos center,List<ChunkNbtDocument> inputs,boolean active){
                boolean finalized=active&&FreshStockDecoration.hasFinalizedPlainInput(center,inputs);
                var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(center,1));
                var byPosition=new HashMap<ChunkPos,ChunkNbtDocument>();
                for(var doc:inputs)if(byPosition.put(doc.position(),doc)!=null)return false;
                for(var pos:required)if(!pos.equals(center)){
                    var doc=byPosition.get(pos);
                    if(doc==null||!SavedTerrainColumns.full(doc)
                            ||!LegacyProtoCompletion.emptyStructures(doc.tag().children().get("structures"))
                            ||doc.tag().children().get("block_entities")!=null
                            &&!(doc.tag().children().get("block_entities") instanceof ListTag list&&list.elements().isEmpty()))return false;
                    if(finalized){
                        if(!LegacyProtoCompletion.ordinaryStructuredFullDependency(doc,realm.bounds()))return false;
                        continue;
                    }
                    var seen=new HashSet<Integer>();
                    for(var sec:doc.sections())if(sec.y()>=realm.bounds().minSection()&&sec.y()<realm.bounds().minSection()+realm.bounds().sections()){
                        if(!seen.add(sec.y())||!sec.tag().children().containsKey("block_states")
                                ||!sec.tag().children().containsKey("noise_biomes")||!sec.tag().children().containsKey("biomes"))return false;
                    }
                    if(seen.size()!=realm.bounds().sections())return false;
                }
                return true;
            }
            private boolean freshParkOwner(ChunkPos at,TicketedStockChunks.Generate generator){
                int limit=30_000_000>>4;
                return at.x()>=-limit+16&&at.x()<limit-16&&at.z()>=-limit+16&&at.z()<limit-16
                        &&unkeyed&&rescue==null&&!savedStructures&&managedRuntime==null&&managedPlayerSource==null
                        &&managedProviderQueue==null&&!declaredRegistryPresent&&declaredBlockStorage==null
                        &&guardedRetrogenOwner()&&ticks.isStockOwner()&&dataPacks.enabled().equals(List.of("vanilla"))
                        &&generator instanceof StockWorldGeneration stock&&dimension.equals(stock.dimension())
                        &&expectedSettings.equals(stock.settings())&&emptySpawn.test(at);
            }
            @Override public TicketedStockChunks.Storage.FreshBorderInputs freshBorderInputs(ChunkPos at,
                    TicketedStockChunks.Generate generator,java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
                if(!freshParkOwner(at,generator))return new TicketedStockChunks.Storage.FreshBorderInputs(neighbors(at),false);
                int x0=at.x()-16,x1=at.x()+16,z0=at.z()-16,z1=at.z()+16;
                var scope=new StockRegionInbox.RegionSpan(dimension,x0>>5,x1>>5,z0>>5,z1>>5);
                return ordinaryRegionRead(scope,()->{
                    // Read the same entire generation cut once. Proof is
                    // recorded against the raw physical version before any fix.
                    boolean[] exact={permitted.get()};
                    var docs=readNeighbors(at,x0,x1,z0,z1,false,false,false,exact);
                    return new TicketedStockChunks.Storage.FreshBorderInputs(docs,exact[0]);
                });
            }
            @Override public boolean parkFreshBorder(ChunkPos at,FreshStockDecoration.Column body,List<ChunkNbtDocument> inputs,
                    TicketedStockChunks.Generate generator,java.util.concurrent.atomic.AtomicBoolean permitted,long gameTime,TicketedStockChunks.FreshBorderPark proof)throws IOException{
                if(proof==null||!proof.claim(generator,at,body,inputs,permitted)||!freshParkOwner(at,generator)||!at.equals(body.terrain().position())||!body.entities().isEmpty()
                        ||!body.blockEntities().isEmpty()||!body.pois().isEmpty()||!LegacyProtoCompletion.emptyStructures(body.structures()))return false;
                awaitPoiRegion(dimension,at);
                int x0=at.x()-16,x1=at.x()+16,z0=at.z()-16,z1=at.z()+16;
                var scope=new StockRegionInbox.RegionSpan(dimension,x0>>5,x1>>5,z0>>5,z1>>5);
                return ordinaryRegionRead(scope,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        if(!permitted.get()||!freshParkOwner(at,generator)
                                ||stagedStockRegions.keySet().stream().anyMatch(r->r.dimension().equals(dimension))
                                ||currentPendingPoi(pendingPois,at)!=null
                                ||VoidChunkFrontier.read(region,at).isPresent()||VoidChunkFrontier.read(poi,at).isPresent()
                                ||VoidChunkFrontier.read(entities,at).isPresent()
                                ||!Files.notExists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                                ||!Files.notExists(poi.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                                ||!Files.notExists(entities.resolve(at.externalFilename()),NOFOLLOW_LINKS))return false;
                        // The old-area index is a generator hint, never an
                        // absence authority for a durable fresh partial save.
                        for(int rx=x0>>5;rx<=x1>>5;rx++)for(int rz=z0>>5;rz<=z1>>5;rz++)
                            oldAreas.remove(new ChunkPos(rx,rz));
                        boolean[] exact={true};
                        var now=readNeighbors(at,x0,x1,z0,z1,false,false,false,exact);
                        if(!exact[0]||now.size()!=inputs.size())return false;
                        for(int i=0;i<now.size();i++)if(!Arrays.equals(now.get(i).bytes(),inputs.get(i).bytes()))return false;
                        var parked=FreshStockLighting.parkOrdinaryInitializeLight(body,gameTime);
                        if(!LegacyProtoCompletion.readyToPromote(parked,true,false,realm.bounds()))return false;
                        var encoded=AnvilCompression.DEFLATE.compress(parked.bytes());
                        boolean writing=false;
                        try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
                            if(!file.diagnostics().isEmpty())throw new IOException("unsafe fresh parked region");
                            if(file.hasChunk(at)||!permitted.get())return false;
                            file.checkEncodedReplacePreflight(at,encoded.length,AnvilCompression.DEFLATE);
                            if(!permitted.get())return false;
                            writing=true;file.writePreflightCompressed(at,encoded,AnvilCompression.DEFLATE,(int)Clock.systemUTC().instant().getEpochSecond());
                        }catch(IOException|RuntimeException failure){
                            logChunkSaveFailure(at,failure);
                            if(writing){var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure);uncertainSave=uncertain;throw uncertain;}
                            throw failure;
                        }
                        regionWriteEpoch++;
                        return true;
                    }
                });
            }
            @Override public boolean parkResumedBorder(ChunkPos at,TicketedStockChunks.ResumedTerrain held,
                    TicketedStockChunks.Generate generator,java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException{
                awaitPoiRegion(dimension,at);
                synchronized(SavedWorldStart.this){
                    check();
                    awaitPoiRegion(dimension,at);
                    if(!permitted.get()||!unkeyed||rescue!=null||stagedStockRegions.keySet().stream().anyMatch(r->r.dimension().equals(dimension))||!guardedRetrogenOwner()
                            ||!(generator instanceof StockWorldGeneration stock)||!dimension.equals(stock.dimension())
                            ||!expectedSettings.equals(stock.settings())||currentPendingPoi(pendingPois,at)!=null)return false;
                    var original=held.document();var body=held.columns().get(at);
                    if(body==null||!original.position().equals(at))return false;
                    boolean zero=held.zeroStructureBorder(),positive=held.positiveReceipt()!=null;
                    if(positive){
                        var receipt=held.positiveReceipt();
                        // Cold already-decorated source needs no second physical
                        // park. A fresh positive gap may publish its own parked cut.
                        if(!receipt.gap()||!resumablePositiveStructureBorder(original)||!stock.acceptsPositiveBorder(receipt,original))
                            return false;
                    }else if(zero){
                        if(!resumableZeroStructureRetrogen(original))return false;
                    }else if(LegacyProtoCompletion.guardedPreTerrainInput(original,realm.bounds().minY(),realm.bounds().sections())
                            &&!resumableGuardedPreTerrain(original)
                            ||LegacyProtoCompletion.reachedLegacyTerrain(original,realm.bounds().minY(),realm.bounds().sections())
                            &&!guardedReachedLegacyOwner(at))return false;
                    if(held.strictLegacyBorder()&&!resumableStrictLegacyBorder(original))return false;
                    var parked=positive?LegacyProtoCompletion.parkStructuredGapAtInitializeLight(original,body,realm.bounds(),held.positiveReceipt().proof()):
                            LegacyProtoCompletion.parkAtInitializeLight(original,body,realm.bounds(),emptySpawn.test(at),held.strictLegacyBorder());
                    if(parked.isEmpty()||savedStructures&&!zero&&!positive&&!parked.orElseThrow().tag().children().containsKey("retrogen"))return false;
                    // No authority to update a neighboring proto, POI file or later source image.
                    boolean exactOrdinaryFull=zero&&LegacyProtoCompletion.activeEmptyStructureTerrainSource(original,realm.bounds().minY(),realm.bounds().sections())
                            ||!zero&&!positive&&resumableActivePlainRetrogen(original);
                    if(VoidChunkFrontier.read(poi,at).isPresent()||!held.matches(neighbors(at,zero||positive,positive,exactOrdinaryFull)))return false;
                    byte[] before=original.bytes(),encoded=AnvilCompression.DEFLATE.compress(parked.orElseThrow().bytes());
                    boolean writing=false;
                    awaitTerrainRegion(dimension,at);
                    try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
                        if(!file.diagnostics().isEmpty())throw new IOException("unsafe retrogen parked region");
                        if(!Arrays.equals(before,file.read(at).orElse(null))||!permitted.get())return false;
                        file.checkEncodedReplacePreflight(at,encoded.length,AnvilCompression.DEFLATE);
                        if(!permitted.get())return false;
                        writing=true;file.writePreflightCompressed(at,encoded,AnvilCompression.DEFLATE,(int)Clock.systemUTC().instant().getEpochSecond());
                    }catch(IOException|RuntimeException failure){
                        logChunkSaveFailure(at,failure);
                        if(writing){var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure);uncertainSave=uncertain;throw uncertain;}
                        throw failure;
                    }
                    regionWriteEpoch++;
                    return true;
                }
            }
            public Optional<TicketedStockChunks.BorderProbe> borderProbe(){
                return Optional.of(new TicketedStockChunks.BorderProbe(){
                    public boolean missing(ChunkPos at)throws IOException {return inspect(at)==TicketedStockChunks.BorderSlot.MISSING;}
                    public TicketedStockChunks.BorderInput inspect(ChunkPos at)throws IOException {
                        return ordinaryRegionRead(dimension,at,()->{
                            synchronized(SavedWorldStart.this){
                                check();
                                var bytes=readTerrain(at);
                                var early=takeStartupProto(at,bytes.orElse(null));
                                if(early==null)early=takeStartupOuterFull(at,bytes.orElse(null));
                                if(bytes.isEmpty())return TicketedStockChunks.BorderSlot.MISSING;
                                var doc=early==null?ChunkNbtDocument.read(bytes.orElseThrow()):early;
                                if(!doc.position().equals(at))throw new IOException("stock chunk position differs from its slot");
                                if(resumablePositiveStructureBorder(doc))return new TicketedStockChunks.TerrainInput(doc,false,false,true);
                                if(resumableZeroStructureRetrogen(doc))return new TicketedStockChunks.TerrainInput(doc,false,true);
                                if(resumableTerrain(doc)||resumableGuardedPreTerrain(doc))return new TicketedStockChunks.TerrainInput(doc);
                                if(resumableStrictLegacyBorder(doc)){
                                    try{if(completePlainFullHalo(at,neighbors(at,false,false,true),true))return new TicketedStockChunks.TerrainInput(doc,true);}
                                    catch(IOException|IllegalArgumentException unavailable){/* keep the prior occupied-slot fallback */}
                                }
                                // The level-34 holder still carries the exact
                                // physical source, not a normalized receipt.
                                var marked=canonicalExistingProtoMarks(doc);
                                if(!(marked.tag().children().containsKey("retrogen")&&guardedRetrogenOwner()&&LegacyProtoCompletion.litRetrogen(marked,realm.bounds()))
                                        &&!(LegacyProtoCompletion.reachedLegacyLight(marked,realm.bounds())&&guardedReachedLegacyOwner(at))
                                        &&!LegacyProtoCompletion.readyToPromote(marked,
                                        emptySpawn.test(at),!named(doc).isEmpty(),realm.bounds()))return TicketedStockChunks.BorderSlot.OCCUPIED;
                                return doc.status().filter(v->v.equals("spawn")||v.equals("minecraft:spawn")).isPresent()
                                        ?new TicketedStockChunks.SavedSpawn(doc):realm.flat()?new TicketedStockChunks.SavedFlatDecoration(doc)
                                        :new TicketedStockChunks.SavedDecoration(doc);
                            }
                        });
                    }
                });
            }
            private ChunkNbtDocument canonicalExistingProtoMarks(ChunkNbtDocument document) {
                return feed.usesVanillaRegistries()&&!dataPacks.hasWorldChanges()
                        ?SavedPostProcessing.canonicalExistingProto(document,realm.bounds()):document;
            }
            private ChunkNbtDocument canonicalStarts(ChunkNbtDocument document) {
                if(savedTemplateGeometry==null||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(document.tag().children().get("DataVersion")))
                    return document;
                // Existing duplicate-start detection runs on the source, before a
                // canonical result can hide anything from that check.
                document.stockStructures();
                return SavedTemplateStarts.reload(document,savedTemplateGeometry,monumentSeed);
            }
            private FreshStockLighting.Full readExistingFull(ChunkNbtDocument document)throws IOException {
                if(feed.usesVanillaRegistries()&&!dataPacks.hasWorldChanges())
                    document=StockLoadedBlockEntityFields.canonicalCurrent(document,realm.bounds());
                var packet=feed.fromDocumentForLighting(document);
                try{return new FreshStockLighting.Full(packet,ticks.read(document.position(),document.tag()),document);}
                catch(IllegalArgumentException malformed){
                    if(!feed.usesVanillaRegistries()||dataPacks.hasWorldChanges())throw malformed;
                    var recovered=ticks.recoverStockFull(document).orElseThrow(()->malformed);
                    var logger=System.getLogger(SavedWorldStart.class.getName());
                    for(var message:recovered.diagnostics())logger.log(System.Logger.Level.ERROR,message);
                    // The packet has no tick fields; the detached canonical
                    // document and its queues belong to the same receipt.
                    return new FreshStockLighting.Full(packet,recovered.queues(),recovered.document());
                }
            }
            private Optional<FreshStockLighting.Full> loaded(ChunkPos at)throws IOException {
                var raw=readTerrain(at);
                if(raw.isEmpty())return Optional.empty();
                return loaded(at,ChunkNbtDocument.read(raw.orElseThrow()),null,raw.orElseThrow());
            }
            /** Consume a detached startup body only after the same ordinary
             * physical reader, permit, and exact canonical source checks. */
            private Optional<FreshStockLighting.Full> loaded(ChunkPos at,ChunkNbtDocument original,
                    SavedChunkFeed.LoadedChunk prepared,byte[] physicalSource)throws IOException {
                if(!original.position().equals(at))throw new IOException("stock chunk position differs from its slot");
                // Rebuild supported template starts as the saved-start loader does,
                // without starting a generator or writing the read. Keep the exact
                // original record for the later owner save comparison.
                var document=canonicalStarts(original);
                // Interpret the native saved numeric light flag only on this
                // existing stock FULL read. Strict preview/generated/written
                // document decoders remain unchanged.
                if(feed.usesVanillaRegistries()&&!dataPacks.hasWorldChanges())
                    document=document.canonicalStockLightFlag()
                            .canonicalStockSectionY(realm.bounds().minSection(),realm.bounds().sections())
                            .canonicalStockUnlitLightTags(realm.bounds().minSection(),realm.bounds().sections());
                // A full column may still need lighting. The ticket owner admits it to the
                // light engine before making its packet sendable.
                FreshStockLighting.Full full=null;
                if(prepared!=null){
                    if(document==prepared.originalDocument()&&feed.usesVanillaRegistries()&&!dataPacks.hasWorldChanges()
                            &&StockLoadedBlockEntityFields.canonicalCurrent(document,realm.bounds())==document){
                        try{
                            // The ordinary caller's exact tick codec still
                            // owns its queues. No early recovery/diagnostics.
                            var queues=ticks.read(at,document.tag());
                            full=FreshStockLighting.preparedFull(prepared,queues,document,realm.bounds());
                        }catch(IllegalArgumentException unsuitable){/* original reader handles invalid source */}
                    }
                    if(full==null)startupBodyDiscarded++;else startupBodyReused++;
                }
                try{if(full==null)full=readExistingFull(document);}
                catch(IOException invalid){
                    if(!feed.usesVanillaRegistries()||dataPacks.hasWorldChanges())throw invalid;
                    StockPaletteRecovery.Result recovered;
                    try{
                        recovered=StockPaletteRecovery.recover(document,realm.bounds());
                        if(recovered.document()==document)throw invalid;
                        document=recovered.document();
                        full=readExistingFull(document);
                    }catch(IOException repair){
                        if(repair!=invalid)invalid.addSuppressed(repair);
                        throw invalid;
                    }
                    var logger=System.getLogger(SavedWorldStart.class.getName());
                    for(var message:recovered.diagnostics())logger.log(System.Logger.Level.ERROR,message);
                }
                // Keep the actual physical source bytes for the next ordinary
                // owner's CAS; recovery is a detached read, not an early rewrite.
                document=full.document();
                if(document!=original)sourceForPromotion.put(document,original);
                awaitPoiRegion(dimension,at);
                if(currentPendingPoi(pendingPois,at)==null){
                    var earlyPoi=startupPoiSlots==null?null:startupPoiSlots.remove(at);
                    if(earlyPoi!=null&&startupPoiSlots.isEmpty())startupPoiSlots=null;
                    var repair=StockPoiUpdates.load(poi,at,realm.bounds().minY()>>4,realm.bounds().sections(),document.sections(),
                            earlyPoi,startupPoiStats);
                    if(repair.isPresent()){
                        var plan=repair.orElseThrow();
                        // Only the original current FULL and its exact inline
                        // physical terrain source qualify for a later active
                        // roster repair. Normalized/proto/recovered rows keep
                        // the original scalar or peer-free path.
                        if(rescue!=null&&coalesceOrdinaryRegionSync&&document==original&&
                                plan.ordinaryCheckpoint()&&pendingPois.size()<64&&
                                original.status().filter(v->v.equals("full")||v.equals("minecraft:full")).isPresent()&&
                                integer(original.tag().children().get("DataVersion"),-1)==MinecraftProtocol.DATA_VERSION)
                            plan=plan.bindActiveTerrain(StockActivePoiTerrainCut.capture(root,region,at,physicalSource));
                        pendingPois.put(at,plan);
                    }
                }
                readForPoi.put(document,document.sections());
                return Optional.of(full);
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException {
                awaitPoiRegion(dimension,at);
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){check();return loaded(at);}
                });
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted)
                    throws IOException {
                awaitPoiRegion(dimension,at);
                synchronized(SavedWorldStart.this){
                    check();
                    var bytes=readTerrain(at);
                    if(bytes.isEmpty()||!permitted.get())return Optional.empty();
                    var original=ChunkNbtDocument.read(bytes.orElseThrow());
                    if(!original.position().equals(at))throw new IOException("stock chunk position differs from its slot");
                    if(original.status().filter(s->s.equals("minecraft:full")||s.equals("full")).isPresent())
                        return loaded(at);
                    long seed=longValue(expectedSettings.children().get("seed"),true);
                    var finished=LegacyBiomeRetrogen.finish(original,realm.bounds(),seed)
                            .orElseThrow(()->new IOException("saved chunk requires unsupported retrogen at "+at));
                    if(!permitted.get())return Optional.empty();
                    save(at,original,finished,permitted);
                    if(!permitted.get())return Optional.empty();
                    return loaded(at);
                }
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted,
                    TicketedStockChunks.Generate generator)throws IOException {
                return load(at,permitted,generator,(TicketedStockChunks.SavedBorder)null);
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted,
                    TicketedStockChunks.Generate generator,TicketedStockChunks.SavedSpawn held)throws IOException {
                return load(at,permitted,generator,(TicketedStockChunks.SavedBorder)held);
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted,
                    TicketedStockChunks.Generate generator,TicketedStockChunks.SavedBorder held)throws IOException {
                // Initial spawn preparation has no parallel ticket frontier.
                var read=readForTicket(at,permitted,generator,held);
                if(read instanceof SavedRead.Loaded loaded)return loaded.body();
                if(read instanceof SavedRead.Promote prepared)
                    return permitted.get()?prepared.finish().save(prepared.held().columns()):Optional.empty();
                var resume=(SavedRead.Resume)read;
                while(permitted.get()&&resume.cohort().advance()) {}
                if(!permitted.get())return Optional.empty();
                return resume.finish().save(resume.cohort().take().orElseThrow(
                        ()->new IOException("legacy protochunk generation did not complete")));
            }
            /** The actual ticket worker asks the region lane for an ordinary
             * current FULL or absent slot, not just the read-only convenience API.
             * A same-region earlier prospective save is resolved first. This
             * callback must never promote a proto or directly publish terrain;
             * older/retrogen/other stage reads still use their existing owner
             * and reread the physical source under that owner's lock. */
            private SavedRead.Loaded readOrdinaryTicketSlot(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted)
                    throws IOException {
                awaitPoiRegion(dimension,at);
                return ordinaryRegionRead(dimension,at,()->{
                    synchronized(SavedWorldStart.this){
                        check();
                        var bytes=readTerrain(at);
                        if(!permitted.get())return new SavedRead.Loaded(Optional.empty());
                        // A newly demanded FULL must use the ordinary physical
                        // decoder, never a formerly outer read-only receipt.
                        if(retireStartupOuterFull(at)!=null)startupOuterFullDiscarded++;
                        var receipt=startupSlots.remove(at);
                        if(receipt!=null){
                            startupRegionBytes-=receipt.raw().length;
                            startupBodyBytes-=receipt.bodyCharge();
                            if(bytes.isPresent()&&Arrays.equals(bytes.orElseThrow(),receipt.raw()))startupRegionReused++;
                            else {startupRegionChanged++;if(receipt.body()!=null)startupBodyDiscarded++;receipt=null;}
                        }
                        if(bytes.isEmpty()){
                            takeStartupProto(at,null);return new SavedRead.Loaded(Optional.empty());
                        }
                        // A matching known proto is not FULL. Leave its receipt for
                        // the real second (locked) proto read; do not consume it here.
                        if(sameStartupProto(at,bytes.orElseThrow()))return null;
                        // Exact physical compare in the real ordinary region read lane;
                        // any earlier publication or changed/withdrawn input is not reused.
                        var original=receipt==null?ChunkNbtDocument.read(bytes.orElseThrow()):receipt.document();
                        if(!original.position().equals(at))throw new IOException("stock chunk position differs from its slot");
                        var tags=original.tag().children();
                        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(tags.get("DataVersion"))
                                ||!original.status().filter(s->s.equals("full")||s.equals("minecraft:full")).isPresent()
                                ||tags.containsKey("retrogen"))
                            return null;
                        // A newly saved FULL supersedes any prepared proto.
                        takeStartupProto(at,bytes.orElseThrow());
                        // Current FULL is neither a decoration/terrain prefix
                        // nor a promotable saved stage. Keep the same canonical
                        // FULL decoder and exact raw source for later writes.
                        var body=loaded(at,original,receipt==null?null:receipt.body(),bytes.orElseThrow());
                        return new SavedRead.Loaded(permitted.get()?body:Optional.empty());
                    }
                });
            }
            public SavedRead readForTicket(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted,
                    TicketedStockChunks.Generate generator,TicketedStockChunks.SavedBorder held)throws IOException {
                return readForTicket(at,permitted,generator,held,true);
            }

            private SavedRead readForTicket(ChunkPos at,java.util.concurrent.atomic.AtomicBoolean permitted,
                    TicketedStockChunks.Generate generator,TicketedStockChunks.SavedBorder held,boolean tryZeroOrdinary)throws IOException {
                var ordinary=readOrdinaryTicketSlot(at,permitted);
                if(ordinary!=null)return ordinary;
                ChunkNbtDocument original,normalized;
                java.util.List<ChunkNbtDocument> neighborhood;
                boolean fromTerrain,guardedPreTerrain,strictLegacyHeld,zeroStructureRetrogen,ordinaryZero,activeZero,activePlain,exactPlain;
                synchronized(SavedWorldStart.this) {
                    check();
                    var bytes=readTerrain(at);
                    if(!permitted.get())return new SavedRead.Loaded(Optional.empty());
                    var early=takeStartupProto(at,bytes.orElse(null));
                    if(bytes.isEmpty())return new SavedRead.Loaded(Optional.empty());
                    boolean unchanged=held!=null&&java.util.Arrays.equals(held.document().bytes(),bytes.orElseThrow());
                    original=early!=null?early:unchanged?held.document():ChunkNbtDocument.read(bytes.orElseThrow());
                    if(!original.position().equals(at))throw new IOException("stock chunk position differs from its slot");
                    // The modern root layout can be compared with the original bytes at commit.
                    // Older nested Level layouts need a separate region migration.
                    int version=integer(original.tag().children().get("DataVersion"),-1);
                    if(version<2844)return new SavedRead.Loaded(load(at,permitted));
                    // This current proto is the immutable result of the actual
                    // second locked physical read above (or its exact existing
                    // before-image receipt). No second NBT parse of that cut.
                    var input=version==ChunkNbtDocument.DATA_VERSION_26_4_1?original:generationInput(bytes.orElseThrow(),original,at);
                    normalized=version==ChunkNbtDocument.DATA_VERSION_26_4_1?canonicalExistingProtoMarks(input):input;
                    var named=version==MinecraftProtocol.DATA_VERSION?named(normalized):List.<CompoundTag>of();
                    // A complete, ordinary stock Saved.Decorated body is a
                    // generator source, not an already-lit FULL promotion. The
                    // actual ordinary empty-mob/halo owner finishes it with
                    // its saved terrain and without replaying features.
                    List<ChunkNbtDocument> ordinaryInputs=null;
                    if(version==ChunkNbtDocument.DATA_VERSION_26_4_1&&generator instanceof StockWorldGeneration stock
                            &&dimension.equals(stock.dimension())&&expectedSettings.equals(stock.settings())&&guardedReachedLegacyOwner(at)
                            &&LegacyProtoCompletion.ordinaryDecoratedDependency(normalized,realm.bounds().minY(),realm.bounds().sections())){
                        try{
                            var inputs=neighbors(at);
                            if(completePlainFullHalo(at,inputs))ordinaryInputs=inputs;
                        }catch(IOException|IllegalArgumentException unavailable){/* retain the previous ordinary promotion's own storage checks */}
                    }
                    boolean ordinaryDecorated=ordinaryInputs!=null;
                    List<ChunkNbtDocument> ordinaryZeroInputs=null;
                    if(tryZeroOrdinary&&version==ChunkNbtDocument.DATA_VERSION_26_4_1&&generator instanceof StockWorldGeneration stock
                            &&dimension.equals(stock.dimension())&&expectedSettings.equals(stock.settings())&&zeroOrdinaryDecoration(normalized)){
                        try{
                            var inputs=neighbors(at,true);
                            if(completePlainFullHalo(at,inputs))ordinaryZeroInputs=inputs;
                        }catch(IOException|IllegalArgumentException unavailable){/* keep the previous ordinary promotion */}
                    }
                    ordinaryZero=ordinaryZeroInputs!=null;
                    var promotion=ordinaryDecorated||ordinaryZero?Optional.<ChunkNbtDocument>empty():LegacyProtoCompletion.promote(normalized,
                            version==ChunkNbtDocument.DATA_VERSION_26_4_1&&emptySpawn.test(at),!named.isEmpty(),realm.bounds());
                    if(promotion.isEmpty()&&(normalized.tag().children().containsKey("retrogen")
                            ||normalized.status().filter(s->s.equals("minecraft:light")||s.equals("light")).isPresent())&&guardedRetrogenOwner()){
                        var lit=normalized.tag().children().containsKey("retrogen")
                                ?LegacyProtoCompletion.promoteLitRetrogen(normalized,realm.bounds())
                                :LegacyProtoCompletion.promoteReachedLegacyLight(normalized,realm.bounds(),guardedReachedLegacyOwner(at));
                        if(lit.isPresent()){
                            if(!(generator instanceof StockWorldGeneration stock)
                                    ||!dimension.equals(stock.dimension())||!expectedSettings.equals(stock.settings()))
                                throw new IOException("saved lit retrogen or reached legacy light requires its stock generation owner");
                            promotion=lit;
                        }
                    }
                    boolean positiveOwner=promotion.isEmpty()&&zeroStructureOwner();
                    boolean reachedLight=positiveOwner&&LegacyProtoCompletion.structuredReachedLightSource(normalized,realm.bounds());
                    boolean reachedDecoration=positiveOwner&&LegacyProtoCompletion.structuredReachedDecorationSource(normalized,realm.bounds().minY(),realm.bounds().sections());
                    boolean positiveGap=positiveOwner
                            &&LegacyProtoCompletion.structuredGapSource(normalized,realm.bounds().minY(),realm.bounds().sections());
                    boolean positiveDecorated=positiveOwner
                            &&LegacyProtoCompletion.structuredDecoratedRetrogenSource(normalized,realm.bounds().minY(),realm.bounds().sections());
                    if((reachedLight||reachedDecoration||(positiveGap||positiveDecorated)
                            &&LegacyProtoCompletion.parkedNeedsSpawnProof(normalized))&&!emptySpawn.test(at))
                        throw new IOException("structured pre-SPAWN retrogen requires stock empty initial-mob proof");
                    if(positiveGap||reachedDecoration||positiveDecorated){
                        String kind=positiveGap?"structured village gap retrogen":"structured decorated retrogen";
                        if(!(generator instanceof StockWorldGeneration stock)
                                ||!dimension.equals(stock.dimension())||!expectedSettings.equals(stock.settings()))
                            throw new IOException(kind+" requires its stock generation owner");
                        if(!Arrays.equals(original.bytes(),normalized.bytes()))
                            throw new IOException(kind+" requires a canonical physical source");
                        var physical=neighbors(at,true,positiveGap);
                        var prior=held instanceof TicketedStockChunks.ResumedTerrain h&&h.positiveReceipt()!=null
                                &&!h.positiveReceipt().lit()&&h.positiveReceipt().gap()==positiveGap&&stock.acceptsPositiveBorder(h.positiveReceipt(),normalized)
                                &&h.matches(physical)?h:null;
                        var resume=prior==null?(positiveGap?stock.resumeStructuredGapRetrogen(normalized,physical,realm.bounds(),savedTemplateGeometry)
                                :stock.resumeStructuredDecoratedRetrogen(normalized,physical,realm.bounds(),savedTemplateGeometry)):null;
                        var proof=prior==null?resume.proof():prior.positiveReceipt().proof();
                        SavedRead.Finish finish=columns->{
                            if(!permitted.get())return Optional.empty();
                            var generated=FreshStockLighting.finish(at,columns,realm.bounds().hasSky(),ticks,0L);
                            var completed=positiveGap?LegacyProtoCompletion.mergeStructuredGap(normalized,generated,realm.bounds(),proof)
                                    :LegacyProtoCompletion.completeStructuredDecoration(normalized,generated,realm.bounds(),proof);
                            synchronized(SavedWorldStart.this){
                                if(!permitted.get())return Optional.empty();
                                var now=neighbors(at,true,positiveGap);
                                if(now.size()!=physical.size())throw new IOException(kind+" physical source changed");
                                for(int i=0;i<now.size();i++)if(!Arrays.equals(now.get(i).bytes(),physical.get(i).bytes()))
                                    throw new IOException(kind+" physical source changed");
                                if(!canonicalStarts(completed).tag().equals(completed.tag()))
                                    throw new IOException(kind+" would change its old starts");
                                readForPoi.put(original,normalized.sections());
                                normalizedForPoi.put(original,normalized);
                                save(at,original,completed,permitted);
                                return permitted.get()?loaded(at):Optional.empty();
                            }
                        };
                        return prior==null?new SavedRead.Resume(resume.cohort(),finish):new SavedRead.Promote(prior,finish);
                    }
                    boolean positiveLit=reachedLight||positiveOwner
                            &&LegacyProtoCompletion.structuredLitRetrogenSource(normalized,realm.bounds());
                    if(positiveLit){
                        // Native lit_as_saved retains all terrain/light/starts and
                        // skips the original mob step for an upgrading chunk,
                        // or that step is separately proved empty at its reached target.
                        // The same demanded FULL owner checks the known physical
                        // reference window; it never acquires generation tickets.
                        if(!(generator instanceof StockWorldGeneration stock)
                                ||!dimension.equals(stock.dimension())||!expectedSettings.equals(stock.settings()))
                            throw new IOException("structured lit retrogen requires its stock generation owner");
                        if(!Arrays.equals(original.bytes(),normalized.bytes()))
                            throw new IOException("structured lit retrogen requires a canonical physical source");
                        var physical=neighbors(at,true);
                        var prior=held instanceof TicketedStockChunks.SavedPositiveLit h&&h.receipt().lit()
                                &&stock.acceptsPositiveBorder(h.receipt(),normalized)&&h.matches(physical)?h:null;
                        var proof=prior==null?stock.proveStructuredLitRetrogen(normalized,physical,realm.bounds(),savedTemplateGeometry)
                                :prior.receipt().proof();
                        promotion=LegacyProtoCompletion.promoteStructuredLitRetrogen(normalized,realm.bounds(),proof);
                        if(promotion.isEmpty())throw new IOException("structured lit retrogen proof did not match its source");
                    }
                    if(promotion.isPresent()) {
                        var promoted=canonicalStarts(promotion.orElseThrow());
                        if(positiveLit&&!promoted.tag().equals(promotion.orElseThrow().tag()))
                            throw new IOException("structured lit retrogen would change its old starts");
                        NamedTransfer transfer=null;
                        if(!named.isEmpty()){
                            var prior=stockEntityStorage(dimension).read(at);
                            transfer=new NamedTransfer(prior,SavedProtoCrystals.append(prior,named));
                        }
                        if(!(promoted.tag().children().get("isLightOn") instanceof ByteTag light)||light.value()==0) {
                            var packet=feed.fromDocumentForLighting(promoted);
                            awaitPoiRegion(dimension,at);
                            var repair=StockPoiUpdates.load(poi,at,realm.bounds().minY()>>4,
                                    realm.bounds().sections(),normalized.sections());
                            repair.ifPresent(plan->pendingPois.put(at,plan));
                            readForPoi.put(promoted,normalized.sections());
                            normalizedForPoi.put(promoted,normalized);
                            sourceForPromotion.put(promoted,original);
                            if(transfer!=null)pendingEntities.put(promoted,transfer);
                            return new SavedRead.Loaded(Optional.of(new FreshStockLighting.Full(packet,ticks.read(at,promoted.tag()),promoted)));
                        }
                        readForPoi.put(original,normalized.sections());
                        normalizedForPoi.put(original,normalized);
                        if(transfer!=null)pendingEntities.put(original,transfer);
                        save(at,original,promoted,permitted);
                        return new SavedRead.Loaded(permitted.get()?loaded(at):Optional.empty());
                    }
                    fromTerrain=version==ChunkNbtDocument.DATA_VERSION_26_4_1&&(ordinaryDecorated||resumableTerrain(normalized));
                    guardedPreTerrain=version==ChunkNbtDocument.DATA_VERSION_26_4_1&&resumableGuardedPreTerrain(normalized);
                    zeroStructureRetrogen=version==ChunkNbtDocument.DATA_VERSION_26_4_1&&(ordinaryZero||resumableZeroStructureRetrogen(normalized));
                    activeZero=zeroStructureRetrogen&&LegacyProtoCompletion.activeEmptyStructureTerrainSource(normalized,realm.bounds().minY(),realm.bounds().sections());
                    exactPlain=version==ChunkNbtDocument.DATA_VERSION_26_4_1&&resumableActivePlainRetrogen(original)
                            &&Arrays.equals(original.bytes(),normalized.bytes());
                    if((zeroStructureRetrogen||guardedPreTerrain||fromTerrain&&(savedStructures||LegacyProtoCompletion.parkedRetrogen(normalized,realm.bounds().minY(),realm.bounds().sections())
                            ||LegacyProtoCompletion.reachedLegacyTerrain(normalized,realm.bounds().minY(),realm.bounds().sections())
                            ||LegacyProtoCompletion.reachedLegacyDecoration(normalized,realm.bounds().minY(),realm.bounds().sections())
                            ||ordinaryDecorated))
                            &&(!(generator instanceof StockWorldGeneration stock)
                            ||!dimension.equals(stock.dimension())||!expectedSettings.equals(stock.settings())))
                        throw new IOException("saved terrain requires its stock generation owner");
                    if(!fromTerrain&&!guardedPreTerrain&&!zeroStructureRetrogen&&!LegacyProtoCompletion.supported(normalized))return new SavedRead.Loaded(load(at,permitted));
                    neighborhood=ordinaryZero?ordinaryZeroInputs:ordinaryDecorated?ordinaryInputs:neighbors(at,zeroStructureRetrogen,false,activeZero||exactPlain);
                    activePlain=exactPlain&&FreshStockDecoration.hasFinalizedPlainInput(at,neighborhood);
                    if(activePlain&&(!(generator instanceof StockWorldGeneration stock)||!dimension.equals(stock.dimension())
                            ||!expectedSettings.equals(stock.settings())))
                        throw new IOException("finalized plain retrogen requires its stock generation owner");
                    var center=neighborhood.stream().filter(d->d.position().equals(at)).findFirst()
                            .orElseThrow(()->new IOException("legacy protochunk missing from its neighborhood"));
                    if(!java.util.Arrays.equals(normalized.bytes(),center.bytes()))
                        throw new IOException("legacy protochunk changed while reading its neighborhood");
                    strictLegacyHeld=held instanceof TicketedStockChunks.ResumedTerrain prior&&prior.strictLegacyBorder()
                            &&resumableStrictLegacyBorder(normalized)&&generator instanceof StockWorldGeneration stock
                            &&dimension.equals(stock.dimension())&&expectedSettings.equals(stock.settings())&&prior.matches(neighborhood);
                }
                if(!permitted.get())return new SavedRead.Loaded(Optional.empty());
                SavedRead.Finish finish=columns->{
                    if(!permitted.get())return Optional.empty();
                    var generated=FreshStockLighting.finish(at,columns,realm.bounds().hasSky(),ticks,0L);
                    var completed=LegacyProtoCompletion.merge(normalized,generated,realm.bounds(),guardedPreTerrain||zeroStructureRetrogen);
                    synchronized(SavedWorldStart.this) {
                        if(!permitted.get())return Optional.empty();
                        if(fromTerrain||guardedPreTerrain||strictLegacyHeld||zeroStructureRetrogen||activePlain){
                            var now=neighbors(at,zeroStructureRetrogen,false,activeZero||exactPlain);
                            if(now.size()!=neighborhood.size())throw new IOException("saved terrain neighborhood changed");
                            for(int i=0;i<now.size();i++)if(!Arrays.equals(now.get(i).bytes(),neighborhood.get(i).bytes()))
                                throw new IOException("saved terrain neighborhood changed");
                        }
                        readForPoi.put(original,normalized.sections());
                        normalizedForPoi.put(original,normalized);
                        save(at,original,completed,permitted);
                        if(!permitted.get())return Optional.empty();
                        return loaded(at);
                    }
                };
                if(held instanceof TicketedStockChunks.ResumedTerrain prior
                        &&(zeroStructureRetrogen?prior.zeroStructureBorder():!prior.zeroStructureBorder()&&(fromTerrain||guardedPreTerrain||strictLegacyHeld))
                        &&prior.matches(neighborhood))return new SavedRead.Promote(prior,finish);
                try{
                    return new SavedRead.Resume(zeroStructureRetrogen
                            ?((StockWorldGeneration)generator).resumeZeroStructureRetrogen(at,neighborhood)
                            :activePlain?((StockWorldGeneration)generator).resumeFinalizedPlainRetrogen(normalized,neighborhood)
                            :generator.resume(at,neighborhood),finish);
                }catch(IOException|UnsupportedOperationException|IllegalArgumentException unavailable){
                    // The ordinary marker-free source has always had its
                    // previous FULL/light fallback. Only the new complete
                    // zero-proof path is optional; a still-marked retrogen
                    // or reached old-blend source never takes this fallback.
                    if(ordinaryZero)return readForTicket(at,permitted,generator,held,false);
                    throw unavailable;
                }
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated generated,
                    java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException {
                return publishForTicket(at,generated,permitted,unused -> {});
            }
            public Optional<FreshStockLighting.Full> publishForTicket(ChunkPos at,FreshStockLighting.Generated generated,
                    java.util.concurrent.atomic.AtomicBoolean permitted,java.util.function.Consumer<Boolean> origin)throws IOException {
                return publishForTicket(at,generated,permitted,origin,List.of());
            }
            private record LateWrite(ChunkPos at,byte[] encoded) {}
            private Optional<List<LateWrite>> prepareLate(ChunkPos center,List<StockWorldGeneration.LateDecoration> late)throws IOException {
                var writes=new ArrayList<LateWrite>();
                var positions=new HashSet<ChunkPos>();
                for(var delta:late){
                    var before=delta.before();var after=delta.after();var at=before.position();
                    if(at.equals(center)||!positions.add(at)||!LegacyProtoCompletion.lateWritable(before,realm.bounds())
                            ||!LegacyProtoCompletion.lateWritable(after,realm.bounds())
                            ||!LateProtoDecoration.retainsMetadata(before,after))
                        throw new IOException("invalid late feature-stage border replacement: "+at);
                    if(before.tag().children().containsKey("retrogen")){
                        if(delta.marked()==null||!delta.marked().matches(center,delta,dimension,expectedSettings)
                                ||!unkeyed||savedStructures||!guardedRetrogenOwner()||rescue!=null
                                ||Math.abs((long)at.x()-center.x())>1||Math.abs((long)at.z()-center.z())>1)
                            throw new IOException("invalid marked late retrogen receipt: "+at);
                        for(String key:List.of("PostProcessing","block_ticks","fluid_ticks"))
                            if(!Objects.equals(before.tag().children().get(key),after.tag().children().get(key)))
                                throw new IOException("marked late retrogen altered pending work: "+at);
                        awaitPoiRegion(dimension,at);
                        if(currentPendingPoi(pendingPois,at)!=null||VoidChunkFrontier.read(poi,at).isPresent()||VoidChunkFrontier.read(entities,at).isPresent()
                                ||!Files.notExists(poi.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                                ||!Files.notExists(entities.resolve(at.externalFilename()),NOFOLLOW_LINKS))
                            return Optional.empty();
                    }else if(delta.marked()!=null)throw new IOException("marked late receipt for ordinary border: "+at);
                    var current=readTerrain(at);
                    if(current.isEmpty())return Optional.empty();
                    // A server-owned newer partial save's timestamps and stage survive
                    // late decoration. A full save or changed generation input wins:
                    // retry the center against its current neighborhood instead.
                    ChunkNbtDocument merged=after;
                    if(!Arrays.equals(before.bytes(),current.orElseThrow())){
                        var newest=LateProtoDecoration.overNewest(delta,ChunkNbtDocument.read(current.orElseThrow()),realm.bounds());
                        if(newest.isEmpty())return Optional.empty();
                        merged=newest.orElseThrow();
                    }
                    var encoded=AnvilCompression.DEFLATE.compress(merged.bytes());
                    awaitTerrainRegion(dimension,at);
                    try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                        if(!file.diagnostics().isEmpty())throw new IOException("unsafe late decoration region");
                        file.checkEncodedReplacePreflight(at,encoded.length,AnvilCompression.DEFLATE);
                    }catch(IOException|RuntimeException failure){
                        logChunkSaveFailure(at,failure);
                        throw failure;
                    }
                    writes.add(new LateWrite(at,encoded));
                }
                return Optional.of(List.copyOf(writes));
            }
            private void writeLate(List<LateWrite> writes,int timestamp)throws IOException {
                // No play updates: as in D2571 these partially generated chunks do not enter the rescue journal.
                for(var write:writes){
                    boolean writing=false;
                    awaitTerrainRegion(dimension,write.at());
                    try(var file=AnvilRegionFile.open(region,write.at().regionX(),write.at().regionZ(),false)){
                        file.checkEncodedReplacePreflight(write.at(),write.encoded().length,AnvilCompression.DEFLATE);
                        writing=true;
                        file.writePreflightCompressed(write.at(),write.encoded(),AnvilCompression.DEFLATE,timestamp);
                    }catch(IOException|RuntimeException failure){
                        logChunkSaveFailure(write.at(),failure);
                        if(writing)throw fenceVoidFrontier(failure);
                        throw failure;
                    }
                }
            }
            public Optional<FreshStockLighting.Full> publishForTicket(ChunkPos at,FreshStockLighting.Generated generated,
                    java.util.concurrent.atomic.AtomicBoolean permitted,java.util.function.Consumer<Boolean> origin,
                    List<StockWorldGeneration.LateDecoration> late)throws IOException {
                awaitPoiRegion(dimension,at);
                synchronized(SavedWorldStart.this){
                    check();
                    var existing=loaded(at);
                    if(existing.isPresent()){origin.accept(false);return existing;}
                    if(!permitted.get())return Optional.empty();
                    var document=generated.document();
                    if(!document.position().equals(at))throw new IOException("generated stock chunk position differs");
                    if(rescue!=null)RescueJournalPlan.terrainTime(at,document.tag().children());
                    awaitPoiRegion(dimension,at);
                    if(VoidChunkFrontier.read(poi,at).isPresent())
                        throw new IOException("missing terrain has an existing POI sidecar");
                    var entityStore=stockEntityStorage(dimension);
                    var priorEntities=entityStore.read(at);
                    if(priorEntities.digest().isEmpty()&&!Files.notExists(entities.resolve(at.externalFilename()),NOFOLLOW_LINKS))
                        throw new IOException("missing entity slot has an orphan external stream");
                    var generatedRows=generated.entities();
                    var mergedEntities=generatedRows.isEmpty()||priorEntities.digest().isEmpty()
                            ?generatedRows:prependGeneratedEntities(priorEntities,generatedRows);
                    var full=FreshStockLighting.publishedFull(generated,feed.fromDocument(document),ticks.read(at,document.tag()));
                    byte[] bytes=document.bytes();
                    long timestamp=Clock.systemUTC().instant().getEpochSecond();
                    if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid chunk write timestamp");
                    if(!permitted.get())return Optional.empty();
                    if(!late.isEmpty()){
                        var writes=prepareLate(at,late);
                        if(writes.isEmpty()||!permitted.get())return Optional.empty();
                        // Finish admitted border writes together under the lease, then publish the new center.
                        writeLate(writes.orElseThrow(),(int)timestamp);
                    }
                    var publication=new SavePublication();
                    awaitTerrainRegion(dimension,at);
                    try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true)){
                        if(!file.diagnostics().isEmpty()||file.hasChunk(at))throw new IOException("stock chunk slot is not empty");
                        if(!permitted.get())return Optional.empty();
                        // The existing entity sidecar belongs to this missing terrain slot too.
                        // D2579 orders newly generated rows first, then the prior saved rows.
                        // Keep the prior enclosing metadata and publish the exact merged frame.
                        byte[] terrainDeflate=AnvilCompression.DEFLATE.compress(bytes);
                        file.checkEncodedReplacePreflight(at,terrainDeflate.length,AnvilCompression.DEFLATE);
                        if(!generatedRows.isEmpty()){
                            entityStore.write(Map.of(at,priorEntities),Map.of(at,mergedEntities),(int)timestamp,
                                    ()->publication.part=SaveWriteUncertain.Part.ENTITIES,records->{
                                        if(!permitted.get())throw new InterruptedIOException("generated entity ticket withdrawn before publication");
                                        if(rescue!=null){
                                            publication.part=SaveWriteUncertain.Part.ENTITIES;
                                            rescue.finishProto(folder,at,document.tag(),terrainDeflate,records.get(at));
                                        }
                                    });
                            // Once the sidecar has been written, finish publishing terrain even if the ticket retires.
                        }else if(rescue!=null)rescue.generated(folder,at,document,bytes,List.of());
                        if(!generated.pois().isEmpty()){
                            var sidecar=new GeneratedPoiAnvil(poi);
                            if(!sidecar.initializeIfAbsent(at,realm.bounds().minY()>>4,realm.bounds().sections(),
                                    generated.pois(),(int)timestamp,()->publication.part=SaveWriteUncertain.Part.POI))
                                throw new IOException("generated POI slot is not empty");
                        }
                        publication.part=SaveWriteUncertain.Part.TERRAIN;
                        file.writePreflightCompressed(at,terrainDeflate,AnvilCompression.DEFLATE,(int)timestamp);
                    }catch(IOException|RuntimeException failure){
                        if(failure instanceof InterruptedIOException&&publication.part==null&&!permitted.get())
                            return Optional.empty();
                        logChunkSaveFailure(at,failure);
                        if(publication.part!=null){
                            var uncertain=new SaveWriteUncertain(publication.part,failure);
                            uncertainSave=uncertain;
                            throw uncertain;
                        }
                        throw failure;
                    }
                    regionWriteEpoch++;
                    origin.accept(true);
                    return Optional.of(full);
                }
            }
            // A normal FULL ordinary region pass cannot write a provider,
            // a pending entity transfer or POI data. The prior direct path is
            // the fallback whenever any member is outside this bound.
            private boolean plainOrdinary(TicketedStockChunks.Storage.SaveRequest request)throws IOException{
                return plainOrdinary(request,false);
            }
            private boolean plainOrdinary(TicketedStockChunks.Storage.SaveRequest request,boolean periodicQueues)throws IOException{
                var before=request.expected();var after=request.updated();
                if(sourceForPromotion.containsKey(before)||normalizedForPoi.containsKey(before)||pendingEntities.containsKey(before)
                        ||pendingPois.containsKey(request.position())
                        ||before.status().filter(v->v.equals("full")||v.equals("minecraft:full")).isEmpty()
                        ||integer(before.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION
                        ||integer(after.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION)return false;
                return periodicQueues?SavedWorldWritePlan.ordinaryQueueBody(before,after,ticks)
                        :SavedWorldWritePlan.ordinaryTerrainBody(before,after,realm.bounds());
            }

            @Override public boolean groupsPeriodicQueueRegion(){return groupsMixedRosterTerrain(null);}
            @Override public boolean groupsMixedRosterTerrain(MixedPlayerRoster roster){
                synchronized(playerSessions){
                    return (rescue==null||coalesceOrdinaryRegionSync)&&!lock.isShared()&&!editableContinuity&&ticketedBootstrap&&ticks.isStockOwner()&&level.initialized()
                            &&managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null
                            &&!declaredRegistryPresent&&declaredBlockStorage==null&&voidFrontier==null
                            &&mixedRosterScope(roster)
                            &&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()
                            &&(dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END));
                }
            }
            @Override public boolean savePeriodicQueueRegion(List<TicketedStockChunks.Storage.SaveRequest> requests)throws IOException{
                // Journaled periodic queue groups are synchronous receipts.
                // Do not expose the disjoint multi-run or async unjournaled lane.
                if(!groupsPeriodicQueueRegion()||Thread.holdsLock(SavedWorldStart.this))return false;
                var receipt=beginOrdinaryRegion(requests,true).orElse(null);
                return receipt!=null&&receipt.await();
            }
            /** Same private periodic admission/codec, but allow successive
             * disjoint actual region cuts to enter the existing native-style
             * inbox before awaiting their ordered durable receipts. */
            @Override public Optional<TicketedStockChunks.Storage.RegionSave> beginPeriodicQueueRegion(
                    List<TicketedStockChunks.Storage.SaveRequest> requests)throws IOException{
                if(rescue!=null||!groupsPeriodicQueueRegion()||Thread.holdsLock(SavedWorldStart.this))return Optional.empty();
                return beginOrdinaryRegion(requests,true);
            }

            @Override public Optional<TicketedStockChunks.Storage.PeriodicReceipt> stagePeriodicTerrain(
                    List<TicketedStockChunks.Storage.PeriodicSave> requests,int remainingRows,long remainingBytes)throws IOException{
                return stagePeriodicTerrain(requests,remainingRows,remainingBytes,false,null);
            }
            @Override public Optional<TicketedStockChunks.Storage.PeriodicReceipt> stageMixedTerrain(
                    List<TicketedStockChunks.Storage.PeriodicSave> requests,int remainingRows,long remainingBytes)throws IOException{
                return stagePeriodicTerrain(requests,remainingRows,remainingBytes,true,null);
            }
            @Override public Optional<TicketedStockChunks.Storage.PeriodicReceipt> stageMixedTerrain(
                    List<TicketedStockChunks.Storage.PeriodicSave> requests,int remainingRows,long remainingBytes,MixedPlayerRoster roster)throws IOException{
                return stagePeriodicTerrain(requests,remainingRows,remainingBytes,true,roster);
            }
            private Optional<TicketedStockChunks.Storage.PeriodicReceipt> stagePeriodicTerrain(
                    List<TicketedStockChunks.Storage.PeriodicSave> requests,int remainingRows,long remainingBytes,boolean mixed,MixedPlayerRoster roster)throws IOException{
                if(Thread.holdsLock(SavedWorldStart.this))return Optional.empty();
                synchronized(SavedWorldStart.this){
                    check();
                    if(requests.isEmpty()||requests.size()>remainingRows||
                            remainingRows>TicketedStockChunks.Storage.PERIODIC_ROW_LIMIT||remainingBytes<=0||
                            remainingBytes>TicketedStockChunks.Storage.PERIODIC_HELD_LIMIT||
                            !(mixed?canStageStockMixedTerrain(roster):canStageStockTerrain())||!groupsMixedRosterTerrain(roster))
                        return Optional.empty();
                    var rows=new ArrayList<StockTerrainPeriodicCut.Row>();long held=0;
                    for(var item:requests){
                        var request=item.request();
                        if(mixed&&!item.queues()||!request.permit().get()||!request.position().equals(request.expected().position())||
                                !request.position().equals(request.updated().position())||!plainOrdinary(request,item.queues())||
                                !item.queues()&&!OrdinaryTerrainBeforeImage.clockOnly(request.expected(),request.updated()))
                            return Optional.empty();
                        byte[] before=request.expected().bytes(),after=request.updated().bytes();
                        var row=new StockTerrainPeriodicCut.Row(request,before,after);
                        long reserved=mixed?StockTerrainPeriodicCut.reserveMixed(row):StockTerrainPeriodicCut.reserve(row);
                        if(reserved<0||(held+=reserved)>remainingBytes)return Optional.empty();
                        var verified=ChunkNbtDocument.read(after);
                        feed.fromDocument(verified);ticks.read(request.position(),verified.tag());
                        rows.add(row);
                    }
                    long epoch=regionWriteEpoch;
                    var stage=new StockTerrainStage(new StockTerrainPeriodicCut.Source(dimension,region,rows),held,()->{
                        if(epoch!=regionWriteEpoch||!groupsMixedRosterTerrain(roster))
                            throw new IOException("periodic terrain owner changed before physical write");
                    },accepted->{
                        for(var row:rows)if(accepted.contains(row.request())){
                            var request=row.request();var listed=readForPoi.remove(request.expected());
                            if(listed!=null)readForPoi.put(request.updated(),listed);
                        }
                    },mixed,roster);
                    return Optional.of(stage);
                }
            }

            @Override public boolean groupsOrdinaryRegion(){return true;}
            @Override public boolean groupsOrdinaryLightRegion(){return true;}
            @Override public boolean groupsOrdinaryTerrainRegion(){return true;}
            @Override public boolean pipelinesOrdinaryLightRegion(){return true;}
            @Override public boolean pipelinesOrdinaryInhabitedRegion(){return true;}

            private record OrdinaryRow(TicketedStockChunks.Storage.SaveRequest request,byte[] before,
                                       AnvilRegionFile.EncodedChunk encoded) {}

            @Override public Optional<TicketedStockChunks.Storage.RegionWrite> stageOrdinaryRegion(
                    List<TicketedStockChunks.Storage.SaveRequest> requests)throws IOException {
                return stageOrdinaryRegion(requests,false);
            }
            private Optional<TicketedStockChunks.Storage.RegionWrite> stageOrdinaryRegion(
                    List<TicketedStockChunks.Storage.SaveRequest> requests,boolean periodicQueues)throws IOException{
                synchronized(SavedWorldStart.this){
                    check();
                    if(periodicQueues&&!groupsPeriodicQueueRegion())return Optional.empty();
                    if(requests.size()<2||requests.size()>TicketedStockChunks.Storage.REGION_PASS_LIMIT)return Optional.empty();
                    var group=List.copyOf(requests);
                    var first=group.getFirst().position();
                    var key=new StockRegionInbox.Region(dimension,first.regionX(),first.regionZ());
                    if(stagedStockRegions.containsKey(key))
                        throw new IOException("stock region pass still awaiting publication");
                    if(stagedStockRegions.size()>=StockRegionInbox.WRITE_CAPACITY)
                        throw new IOException("stock region capture limit reached");
                    var positions=new HashSet<ChunkPos>();
                    var rows=new ArrayList<OrdinaryRow>(group.size());
                    long bytesHeld=0;
                    long savedTick=capturedRescueTick();
                    for(var request:group){
                        var at=request.position();
                        if(at.regionX()!=first.regionX()||at.regionZ()!=first.regionZ()
                                ||!positions.add(at)||!at.equals(request.expected().position())||!at.equals(request.updated().position()))
                            throw new IOException("stock region pass has duplicate or mismatched positions");
                        if(!request.permit().get())throw new IOException("stock region pass permit withdrawn");
                        if(!plainOrdinary(request,periodicQueues))return Optional.empty();
                        byte[] before=request.expected().bytes(),bytes=request.updated().bytes();
                        var verified=ChunkNbtDocument.read(bytes);
                        feed.fromDocument(verified);ticks.read(at,verified.tag());
                        if(rescue!=null){
                            // An unsupported group can still fall back to
                            // individual preflighted saves for healthy siblings.
                            try{RescueJournalPlan.terrainTime(at,verified.tag().children());}
                            catch(IOException unjournalable){return Optional.empty();}
                        }
                        byte[] packed=AnvilCompression.DEFLATE.compress(bytes);
                        // Existing ordinary inline slots only, with a bounded
                        // owner capture. External and larger passes keep direct save.
                        if((packed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256)
                            return Optional.empty();
                        bytesHeld+=before.length+(long)bytes.length+packed.length;
                        if(bytesHeld>(16L<<20))return Optional.empty();
                        rows.add(new OrdinaryRow(request,before,new AnvilRegionFile.EncodedChunk(at,packed)));
                    }
                    // Capture the actual stored source cut without any target
                    // creation or stage publication. The worker rechecks this.
                    awaitTerrainRegion(dimension,first);
                    try(var file=AnvilRegionFile.openReadOnly(region,first.regionX(),first.regionZ())){
                        if(!file.diagnostics().isEmpty())throw new IOException("unsafe stock region pass source");
                        for(var row:rows){
                            var at=row.request.position();
                            if(file.isExternal(at)||Files.exists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS))return Optional.empty();
                            if(!Arrays.equals(file.read(at).orElse(null),row.before))
                                return Optional.empty(); // let the regular saver report individual stale positions
                        }
                    }
                    var journal=rescue;long generation=journal==null?0:journal.captureTerrainGeneration();
                    long timestamp=Clock.systemUTC().instant().getEpochSecond();
                    if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid region pass write timestamp");
                    StockWorldRescue.OrdinarySpatialCapture queueCut=null;
                    if(periodicQueues&&journal!=null&&coalesceOrdinaryRegionSync){
                        // Keep the existing total staging bound, including the
                        // framed rescue bytes shared by this cut and its receipt.
                        long frameBytes=rows.stream().mapToLong(r->5L+r.encoded.packed().length).sum();
                        // Large already-admitted groups keep the original late
                        // framing on their worker rather than losing their batch.
                        if(bytesHeld+frameBytes<=(16L<<20)){
                            var images=rows.stream().map(r->new StockWorldRescue.TerrainImage(
                                    r.request.position(),r.request.updated().tag(),r.encoded.packed())).toList();
                            queueCut=journal.stageOrdinaryQueue(folder+"/region",images,savedTick,generation);
                        }
                    }
                    var staged=new OrdinaryRegionStage(first.regionX(),first.regionZ(),List.copyOf(rows),
                            regionWriteEpoch,journal,generation,savedTick,(int)timestamp,periodicQueues,queueCut);
                    stagedStockRegions.put(key,staged);publishRegionReceiptCut();
                    return Optional.of(staged);
                }
            }

            /** Live checkpoints submit a single captured region and wait
             * until its physical acceptance is definitive. The calling
             * thread may own live holders, never the worker. */
            @Override public boolean saveOrdinaryRegion(List<TicketedStockChunks.Storage.SaveRequest> requests)throws IOException{
                // A caller already holding the saved-world monitor cannot
                // hand a receipt to another thread requiring that monitor.
                // Keep the exact inline path for such nested storage calls.
                if(Thread.holdsLock(SavedWorldStart.this)){
                    // An inline save must not jump this dimension's earlier
                    // queued capture just because the requested region is disjoint.
                    if(stagedStockRegions.keySet().stream().anyMatch(r->r.dimension().equals(dimension)))
                        throw new IOException("stock region pass still awaiting publication");
                    try(var plan=stageOrdinaryRegion(requests).orElse(null)){
                        if(plan==null)return false;
                        plan.publish();return true;
                    }catch(SupersededStockRegion stale){return false;}
                }
                var pending=beginOrdinaryRegion(requests).orElse(null);
                return pending!=null&&pending.await();
            }

            @Override public Optional<TicketedStockChunks.Storage.RegionSave> beginOrdinaryRegion(
                    List<TicketedStockChunks.Storage.SaveRequest> requests)throws IOException{
                return beginOrdinaryRegion(requests,false);
            }
            private Optional<TicketedStockChunks.Storage.RegionSave> beginOrdinaryRegion(
                    List<TicketedStockChunks.Storage.SaveRequest> requests,boolean periodicQueues)throws IOException{
                if(Thread.holdsLock(SavedWorldStart.this))return Optional.empty();
                synchronized(SavedWorldStart.this){
                    var plan=stageOrdinaryRegion(requests,periodicQueues).orElse(null);
                    if(plan==null)return Optional.empty();
                    var captured=(OrdinaryRegionStage)plan;
                    var key=new StockRegionInbox.Region(dimension,captured.rx,captured.rz);
                    if(stagedStockRegions.get(key)!=captured)
                        throw new IllegalStateException("foreign stock region capture");
                    long bytes=captured.rows.stream().mapToLong(row->row.encoded.packed().length).sum();
                    var pending=stockRegionInbox.submit(key,bytes,plan);
                    var receipt=new TicketedStockChunks.Storage.RegionSave(){
                        public boolean done(){return pending.done();}
                        public boolean await()throws IOException{
                            if(Thread.holdsLock(SavedWorldStart.this)&&!pending.done())
                                throw new IOException("cannot wait for stock region under world monitor");
                            try{
                                boolean accepted;
                                try{pending.await();accepted=true;}
                                catch(SupersededStockRegion stale){accepted=false;}
                                synchronized(SavedWorldStart.this){
                                    active();
                                    if(!awaitingStockRegionResults.remove(this))
                                        throw new IOException("stock region result already retired");
                                    publishRegionReceiptCut();
                                }
                                return accepted;
                            }finally{
                                synchronized(SavedWorldStart.this){if(awaitingStockRegionResults.remove(this))publishRegionReceiptCut();}
                            }
                        }
                    };
                    // Even when the physical stage has finished, no rescue
                    // base can overtake a result not yet collected by its owner.
                    awaitingStockRegionResults.add(receipt);publishRegionReceiptCut();return Optional.of(receipt);
                }
            }

            private final class OrdinaryRegionStage implements TicketedStockChunks.Storage.RegionWrite {
                private final int rx,rz,timestamp;
                private final List<OrdinaryRow> rows;
                private final long epoch,generation,savedTick;
                private final StockWorldRescue journal;
                private final boolean periodicQueues;
                private final StockWorldRescue.OrdinarySpatialCapture queueCut;
                private boolean retired;
                private OrdinaryRegionStage(int rx,int rz,List<OrdinaryRow> rows,long epoch,
                        StockWorldRescue journal,long generation,long savedTick,int timestamp,boolean periodicQueues,StockWorldRescue.OrdinarySpatialCapture queueCut){
                    this.rx=rx;this.rz=rz;this.rows=rows;this.epoch=epoch;this.journal=journal;
                    this.generation=generation;this.savedTick=savedTick;this.timestamp=timestamp;this.periodicQueues=periodicQueues;this.queueCut=queueCut;
                }
                private void permits()throws IOException{
                    for(var row:rows)if(!row.request.permit().get())throw new IOException("stock region pass permit withdrawn");
                }

                @Override public void publish()throws IOException{
                    synchronized(SavedWorldStart.this){
                        var key=new StockRegionInbox.Region(dimension,rx,rz);
                        if(retired||stagedStockRegions.get(key)!=this)throw new IOException("stock region pass already retired");
                        boolean writing=false;
                        LocalTerrainBefore localBefore=null;
                        StockWorldRescue.TerrainBatchReceipt receipt=null;
                        try{
                            check();
                            if(epoch!=regionWriteEpoch||journal!=rescue||periodicQueues&&!groupsPeriodicQueueRegion()
                                    ||journal!=null&&journal.captureTerrainGeneration()!=generation)
                                throw new SupersededStockRegion("stock region pass superseded by a newer storage acceptance");
                            permits();
                            // Never recreate a disappeared region during preflight.
                            boolean singleFence=coalesceOrdinaryRegionSync&&journal!=null;
                            awaitTerrainScope(new StockRegionInbox.Region(dimension,rx,rz));
                            try(var file=singleFence?AnvilRegionFile.openExistingInlineDeferred(region,rx,rz)
                                    :AnvilRegionFile.openForReplay(region,rx,rz,false)){
                                if(!file.diagnostics().isEmpty())throw new IOException("unsafe stock region pass");
                                for(var row:rows){
                                    var at=row.request.position();
                                    if(!plainOrdinary(row.request,periodicQueues)||file.isExternal(at)
                                            ||Files.exists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS)
                                            ||!Arrays.equals(file.read(at).orElse(null),row.before))
                                        throw new SupersededStockRegion("stock region pass changed before acceptance: "+at);
                                    file.checkReplacePreflight(at);
                                    file.checkEncodedReplacePreflight(at,row.encoded.packed().length,AnvilCompression.DEFLATE);
                                }
                                permits();
                                if(journal==null&&hasAcceptedLocalPlayerFamily()&&(dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END)))
                                    localBefore=captureLocalTerrainBefore(region.resolve(rows.getFirst().request.position().regionFilename()),
                                            rows.stream().map(OrdinaryRow::request).toList());
                                if(journal!=null){
                                    if(periodicQueues&&singleFence){
                                        var source=queueCut;
                                        if(source==null){
                                            var images=rows.stream().map(r->new StockWorldRescue.TerrainImage(
                                                    r.request.position(),r.request.updated().tag(),r.encoded.packed())).toList();
                                            source=journal.stageOrdinaryQueue(folder+"/region",images,savedTick,generation);
                                        }
                                        var ready=new QueueJournalReady(source);
                                        writing=true;
                                        receipt=journal.appendOrdinarySpatial(ready).terrain(ready);
                                    }else{
                                        var images=rows.stream().map(row->new StockWorldRescue.TerrainImage(
                                                row.request.position(),row.request.updated().tag(),row.encoded.packed())).toList();
                                        receipt=journal.terrainBatch(folder+"/region",images,savedTick,generation);
                                    }
                                }
                                writing=true;
                                if(singleFence)witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.JOURNALED,file);
                                file.writePreflightBatch(rows.stream().map(OrdinaryRow::encoded).toList(),AnvilCompression.DEFLATE,timestamp);
                                if(singleFence){
                                    // The exact durable source is already in the journal.
                                    // Fence the original still-open descriptor once, never
                                    // reopen a name and mistake page cache readback for sync.
                                    witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.WRITTEN,file);
                                    file.force();
                                    witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.SYNCED,file);
                                }
                                permits();
                            }
                            // The exclusive region key and byte CAS cover
                            // this pass. Do not supersede other captured
                            // disjoint ordinary regions on the same lane.
                            for(var row:rows){
                                var expected=row.request.expected();var updated=row.request.updated();
                                var listed=readForPoi.remove(expected);
                                if(listed!=null)readForPoi.put(updated,listed);
                            }
                        }catch(IOException|RuntimeException failure){
                            if(writing){
                                logChunkSaveFailure(rows.getFirst().request.position(),failure);
                                var fenced=fenceVoidFrontier(failure);
                                // Only a complete returned journal receipt can
                                // attest the source for the separate isolated drain.
                                if(journal!=null&&journal==rescue&&journal.failure()==null&&receipt!=null)
                                    isolatedTerrainFailure=new IsolatedTerrainFailure(fenced,journal,receipt);
                                else if(journal==null)keepLocalPlayerDrain(fenced,localBefore);
                                throw fenced;
                            }
                            throw failure;
                        }finally{close();}
                    }
                }

                @Override public void close(){
                    synchronized(SavedWorldStart.this){
                        if(retired)return;
                        var key=new StockRegionInbox.Region(dimension,rx,rz);
                        if(stagedStockRegions.get(key)!=this)throw new IllegalStateException("foreign stock region pass");
                        retired=true;stagedStockRegions.remove(key);publishRegionReceiptCut();
                    }
                }
            }

            private record DirectRegion(AnvilRegionFile file,boolean finalFence){}
            /** The already-enabled journal policy also covers the ordinary
             * single-slot owner that cannot form a grouped region pass.
             * Inspect the actual held existing descriptor, never a guessed
             * inline slot or a new MCA. Unsupported bodies keep the prior
             * synchronous writer; a changed selected source fails closed. */
            private DirectRegion openDirectRegion(ChunkPos at,boolean candidate)throws IOException{
                awaitTerrainRegion(dimension,at);
                if(candidate){
                    var file=AnvilRegionFile.openExistingInlineDeferred(region,at.regionX(),at.regionZ());
                    boolean selected=false;
                    try{
                        if(!file.diagnostics().isEmpty())throw new IOException("unsafe stock save region");
                        selected=file.hasChunk(at)&&!file.isExternal(at)
                                &&Files.notExists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS);
                        if(selected)return new DirectRegion(file,true);
                    }finally{if(!selected)file.close();}
                }
                return new DirectRegion(AnvilRegionFile.open(region,at.regionX(),at.regionZ(),true),false);
            }

            /** Only the existing authenticated ordinary stock opener's
             * typed held chest/receiver cut. The generic scalar and
             * periodic-region admission gates are not broadened. */
            private boolean readyStockPendingChestColumnsScope(boolean sequence)throws IOException{
                check();
                return unkeyed&&(Files.notExists(protectedData,NOFOLLOW_LINKS)||
                        Files.isDirectory(protectedData,NOFOLLOW_LINKS)&&Files.notExists(protectedData.resolve("worldgen_secret.dat"),NOFOLLOW_LINKS))
                        &&coalesceOrdinaryRegionSync&&rescue!=null&&ticketedBootstrap&&
                        !lock.isShared()&&!editableContinuity&&level.initialized()&&ticks.isStockOwner()&&feed.usesVanillaRegistries()&&
                        (dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END))&&realm.type().equals(dimension)&&
                        managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null&&
                        !declaredRegistryPresent&&declaredBlockStorage==null&&voidFrontier==null&&
                        dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()&&
                        ordinarySavedDataPending()==null&&stockSavedDataCheckpoint==null&&stockTerrainCheckpoint==null&&
                        stockMixedTerrain==null&&stockEntityCheckpoint==null&&stockPoiCheckpoint==null&&
                        (stockClockSave==null||stockClockSave.inFlight==null)&&
                        stagedStockRegions.isEmpty()&&awaitingStockRegionResults.isEmpty()&&stockRegionInbox.diagnostic().total()==0&&
                        rescue.ordinaryOwedFamilies().isEmpty()&&rescue.ordinaryReadySavedData()&&
                        (!sequence||ordinaryRandomSequenceOwner!=null&&ordinaryRandomSequenceOwner.pending==null&&
                                (ordinaryRandomSequenceOwner.image.bytes()!=null||
                                ordinaryRandomSequenceOwner.fresh!=null&&ordinaryRandomSequenceOwner.fresh.ready(ordinaryRandomSequenceOwner.image)));
            }
            @Override public boolean stockPendingChestSequenceReady()throws IOException{
                synchronized(SavedWorldStart.this){return readyStockPendingChestColumnsScope(true);}
            }
            @Override public boolean stockPendingChestColumnsReady(boolean sequence)throws IOException{
                synchronized(SavedWorldStart.this){return readyStockPendingChestColumnsScope(sequence);}
            }
            @Override public boolean saveStockPendingChestSequence(TicketedStockChunks.Storage.SaveRequest request,
                    calcite.runtime.StockPendingChestSequenceCut cut)throws IOException{
                if(cut.sequence()==null)return false;
                return saveStockPendingChestColumns(List.of(request),cut);
            }
            private record ChestColumnImage(TicketedStockChunks.Storage.SaveRequest request,byte[] before,byte[] updated,byte[] packed){}
            @Override public boolean saveStockPendingChestColumns(List<TicketedStockChunks.Storage.SaveRequest> requests,
                    calcite.runtime.StockPendingChestSequenceCut cut)throws IOException{
                var preview=cut.sequence();boolean sequence=preview!=null;
                if(requests.isEmpty()||requests.size()>3||!sequence&&requests.size()<2)return false;
                var first=requests.getFirst().position();
                for(var request:requests){
                    var at=request.position();if(at.regionX()!=first.regionX()||at.regionZ()!=first.regionZ())return false;
                    awaitPoiRegion(dimension,at);
                }
                synchronized(SavedWorldStart.this){
                    if(!readyStockPendingChestColumnsScope(sequence)||!cut.matches(requests))return false;
                    var owner=ordinaryRandomSequenceOwner;
                    if(sequence&&(!preview.belongsTo(owner.values)||!owner.accessed||!preview.current()))return false;
                    var journal=rescue;long savedTick=capturedRescueTick(),generation=journal.captureTerrainGeneration();
                    var images=new ArrayList<ChestColumnImage>();long total=0;
                    for(var request:requests){
                        var at=request.position();var expected=request.expected();var updated=request.updated();
                        if(sourceForPromotion.containsKey(expected)||normalizedForPoi.containsKey(expected)||
                                pendingEntities.containsKey(expected)||pendingPois.containsKey(at)||
                                !expected.status().orElse("").equals("minecraft:full")||
                                integer(expected.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION||
                                integer(updated.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION)return false;
                        byte[] before=expected.bytes(),bytes=updated.bytes();
                        var verified=ChunkNbtDocument.read(bytes);feed.fromDocument(verified);ticks.read(at,verified.tag());
                        byte[] compressed=AnvilCompression.DEFLATE.compress(bytes);
                        if(compressed.length==0||(compressed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES>=256||
                                (total+=before.length+(long)bytes.length+compressed.length)>(16L<<20))return false;
                        images.add(new ChestColumnImage(request,before,bytes,compressed));
                    }
                    awaitTerrainRegion(dimension,first);
                    final List<StockPoiPeriodicCut.Identity> parents;final StockPoiPeriodicCut.Identity identity;
                    try{
                        parents=StockPoiPeriodicCut.parents(root,region);
                        identity=StockPoiPeriodicCut.Identity.capture(region.resolve(first.regionFilename()),false);
                    }catch(IOException unavailable){return false;}
                    if(parents==null||identity==null)return false;
                    long timestamp=Clock.systemUTC().instant().getEpochSecond();
                    if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid stock chest timestamp");
                    var publication=new SavePublication();
                    try(var terrain=AnvilRegionFile.openExistingInlineDeferred(region,first.regionX(),first.regionZ());
                        var rng=sequence?WorldTimeFiles.preparePendingChestSequence(root,owner.image,preview.expectedAfter(),owner.fresh,
                                owner.retryLease(journal),owner.reissueWitness):null){
                        if(sequence&&rng==null||!terrain.diagnostics().isEmpty())return false;
                        for(var parent:parents)parent.verify();identity.verify();
                        for(var row:images){
                            var at=row.request().position();
                            if(terrain.isExternal(at)||!Files.notExists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS)||
                                    !Arrays.equals(row.before(),terrain.read(at).orElse(null)))return false;
                            terrain.checkReplacePreflight(at);terrain.checkEncodedReplacePreflight(at,row.packed().length,AnvilCompression.DEFLATE);
                        }
                        if(rng!=null)rng.verify();
                        if(!cut.matches(requests)||rescue!=journal||sequence&&owner.image!=rng.source()||
                                !readyStockPendingChestColumnsScope(sequence))return false;
                        var terrainRows=images.stream().map(row->new StockWorldRescue.TerrainImage(
                                row.request().position(),row.request().updated().tag(),row.packed())).toList();
                        if(!journal.ordinaryPendingChestColumns(folder,terrainRows,rng,savedTick,generation,
                                ()->publication.part=SaveWriteUncertain.Part.TERRAIN))return false;
                        // One durable exact frame now owns recovery of the
                        // complete same-MCA group. Never a split fallback.
                        for(var parent:parents)parent.verify();identity.verify();if(rng!=null)rng.verify();
                        if(!cut.matches(requests))throw new IOException("stock chest source changed after append");
                        for(var row:images)if(!Arrays.equals(row.before(),terrain.read(row.request().position()).orElse(null)))
                            throw new IOException("stock chest receiver source changed after append");
                        witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.JOURNALED,terrain);
                        if(images.size()==1)terrain.writePreflightCompressed(first,images.getFirst().packed(),AnvilCompression.DEFLATE,(int)timestamp);
                        else terrain.writePreflightBatch(images.stream().map(row->new AnvilRegionFile.EncodedChunk(
                                row.request().position(),row.packed())).toList(),AnvilCompression.DEFLATE,(int)timestamp);
                        witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.WRITTEN,terrain);
                        terrain.force();for(var parent:parents)parent.verify();identity.verify();
                        witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.SYNCED,terrain);
                        WorldTimeFiles.Image saved=null;
                        if(rng!=null){publication.part=SaveWriteUncertain.Part.WORLD_TIME;saved=rng.publish();}
                        for(var parent:parents)parent.verify();identity.verify();
                        if(saved!=null)saved.verify();
                        if(sequence&&(saved==null||!preview.current()||!Arrays.equals(saved.bytes(),rng.intended())))
                            throw new IOException("stock chest sequence physical receipt changed");
                        for(var row:images)if(!row.request().permit().get()||
                                !Arrays.equals(row.updated(),terrain.read(row.request().position()).orElse(null)))
                            throw new IOException("stock chest receiver physical receipt changed");
                        if(sequence){preview.acceptPhysical();owner.image=saved;owner.fresh=null;}
                        for(var row:images){
                            var listed=readForPoi.remove(row.request().expected());
                            if(listed!=null)readForPoi.put(row.request().updated(),listed);
                        }
                        regionWriteEpoch++;return true;
                    }catch(IOException|RuntimeException failure){
                        if(publication.part==null)throw failure;
                        var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                    }catch(Error fatal){
                        if(publication.part!=null)uncertainSave=new SaveWriteUncertain(publication.part,fatal);throw fatal;
                    }
                }
            }

            public void save(ChunkPos at,ChunkNbtDocument expected,ChunkNbtDocument updated,
                             java.util.concurrent.atomic.AtomicBoolean permitted)throws IOException {
                awaitPoiRegion(dimension,at);
                synchronized(SavedWorldStart.this){
                    check();
                    Objects.requireNonNull(permitted);
                    if(!permitted.get())return;
                    if(!expected.position().equals(at)||!updated.position().equals(at)
                            ||integer(updated.tag().children().get("DataVersion"),-1)!=MinecraftProtocol.DATA_VERSION)
                        throw new IOException("stock save has a mismatched position or version");
                    // Validate the complete replacement through the same loaders used at admission.
                    byte[] bytes=updated.bytes();
                    var verified=ChunkNbtDocument.read(bytes);
                    feed.fromDocument(verified);
                    ticks.read(at,verified.tag());
                    if(rescue!=null)RescueJournalPlan.terrainTime(at,verified.tag().children());
                    byte[] before=sourceForPromotion.getOrDefault(expected,expected).bytes();
                    byte[] compressed=AnvilCompression.DEFLATE.compress(bytes);
                    long timestamp=Clock.systemUTC().instant().getEpochSecond();
                    if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid chunk write timestamp");
                    boolean writing=false;
                    LocalTerrainBefore localBefore=null;
                    boolean writingPoi=false;
                    var pair=new SavePublication();
                    var transfer=pendingEntities.get(expected);
                    try {
                        var path=region.resolve("r."+at.regionX()+"."+at.regionZ()+".mca");
                        if(!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                            throw new IOException("stock save region is not a regular file");
                        awaitPoiRegion(dimension,at);
                        // One currently admitted dry non-BE workstation edit
                        // may have an existing canonical POI addition as
                        // well as the ordinary terrain save. The native
                        // Save.Poi intent needs the same durable ready cut.
                        boolean workstationScope=coalesceOrdinaryRegionSync&&rescue!=null&&transfer==null
                                &&(dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END))
                                &&!lock.isShared()&&!editableContinuity&&level.initialized()&&ticks.isStockOwner()
                                &&feed.usesVanillaRegistries()&&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()
                                &&managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null
                                &&!declaredRegistryPresent&&declaredBlockStorage==null&&voidFrontier==null
                                &&!sourceForPromotion.containsKey(expected)&&!normalizedForPoi.containsKey(expected)&&!pendingPois.containsKey(at)
                                &&expected.status().filter(v->v.equals("full")||v.equals("minecraft:full")).isPresent()
                                &&integer(expected.tag().children().get("DataVersion"),-1)==MinecraftProtocol.DATA_VERSION;
                        var poiUpdate=StockPoiUpdates.prepare(poi,normalizedForPoi.getOrDefault(expected,expected),updated,realm.bounds().minY()>>4,
                                realm.bounds().sections(),readForPoi.getOrDefault(expected,List.of()),currentPendingPoi(pendingPois,at),workstationScope);
                        if(workstationScope&&poiUpdate.isPresent()&&poiUpdate.orElseThrow().ordinaryAddition()
                                &&SavedWorldWritePlan.ordinaryWorkstationAdditionBody(expected,updated,realm.bounds())){
                            awaitTerrainRegion(dimension,at);
                            var held=StockJournaledPoiAddition.open(root,region,poi,at,before,compressed,poiUpdate.orElseThrow());
                            if(held!=null){
                                try(held){
                                    if(!permitted.get())return;
                                    writing=true;
                                    held.journal(rescue,folder,updated.tag(),SavedWorldStart.this::witnessOrdinaryRegionFence);
                                    held.writeTerrain((int)timestamp,SavedWorldStart.this::witnessOrdinaryRegionFence);
                                    // The existing direct physical cut is
                                    // terrain first, its matching POI second.
                                    writingPoi=true;
                                    held.writePoi((int)timestamp,SavedWorldStart.this::witnessOrdinaryRegionFence);
                                    if(!permitted.get())throw new IOException("ordinary workstation save permit withdrawn during publication");
                                }
                                pendingPois.remove(at);
                                readForPoi.remove(expected);normalizedForPoi.remove(expected);
                                sourceForPromotion.remove(expected);pendingEntities.remove(expected);
                                regionWriteEpoch++;
                                return;
                            }
                        }
                        boolean candidate=coalesceOrdinaryRegionSync&&rescue!=null&&transfer==null&&poiUpdate.isEmpty()
                                &&(dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END))
                                &&(compressed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES<256
                                &&plainOrdinary(new TicketedStockChunks.Storage.SaveRequest(at,expected,updated,permitted));
                        var opened=openDirectRegion(at,candidate);
                        boolean finalFence=opened.finalFence();
                        try(var file=opened.file()){
                            if(!file.diagnostics().isEmpty())throw new IOException("unsafe stock save region");
                            file.checkReplacePreflight(at);
                            if(finalFence&&(file.isExternal(at)||!Files.notExists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS)))
                                throw new IOException("ordinary direct inline region source changed");
                            var current=file.read(at).orElseThrow(()->new IOException("stock save chunk disappeared"));
                            // Requiring an exact round trip also protects duplicate keys or other
                            // noncanonical input that the document representation cannot preserve.
                            if(!Arrays.equals(current,before))throw new IOException("stock save chunk changed after loading: "+at);
                            file.checkEncodedReplacePreflight(at,compressed.length,AnvilCompression.DEFLATE);
                            if(!permitted.get())return;
                            if(rescue==null&&hasAcceptedLocalPlayerFamily()&&transfer==null&&poiUpdate.isEmpty()
                                    &&(dimension.equals(OVERWORLD)||dimension.equals(NETHER)||dimension.equals(END))
                                    &&(compressed.length+5L+AnvilRegionFile.SECTOR_BYTES-1)/AnvilRegionFile.SECTOR_BYTES<256
                                    &&!file.isExternal(at)&&Files.notExists(region.resolve(at.externalFilename()),NOFOLLOW_LINKS)){
                                var request=new TicketedStockChunks.Storage.SaveRequest(at,expected,updated,permitted);
                                if(plainOrdinary(request))localBefore=captureLocalTerrainBefore(path,List.of(request));
                            }
                            if(transfer!=null){
                                if(!(updated.tag().children().get("LastUpdate") instanceof LongTag))
                                    throw new IOException("saved proto transfer requires a journalable LastUpdate");
                                stockEntityStorage(dimension).write(Map.of(at,transfer.prior()),Map.of(at,transfer.rows()),
                                        (int)timestamp,()->{},records->{
                                            if(!permitted.get())throw new IOException("saved entity transfer was withdrawn");
                                            pair.part=SaveWriteUncertain.Part.ENTITIES;
                                            rescue.finishProto(folder,at,updated.tag(),compressed,records.get(at));
                                        });
                            }else if(rescue!=null)rescue.terrain(folder+"/region",at,updated.tag(),bytes);
                            writing=true;
                            if(finalFence)witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.JOURNALED,file);
                            file.writePreflightCompressed(at,compressed,AnvilCompression.DEFLATE,(int)timestamp);
                            if(finalFence){
                                // The same ordinary native journal already
                                // holds the exact packed body. Force this
                                // still-open physical file before returning
                                // to the actual ticket/body publication.
                                witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.WRITTEN,file);
                                file.force();
                                witnessOrdinaryRegionFence(OrdinaryRegionFencePhase.SYNCED,file);
                                if(!permitted.get())throw new IOException("ordinary direct save permit withdrawn during publication");
                            }
                            if(poiUpdate.isPresent()){
                                writingPoi=true;
                                poiUpdate.orElseThrow().write((int)timestamp,()->{});
                                pendingPois.remove(at);
                            }
                            var listed=readForPoi.remove(expected);
                            normalizedForPoi.remove(expected);
                            sourceForPromotion.remove(expected);
                            pendingEntities.remove(expected);
                            if(listed!=null&&poiUpdate.isEmpty())readForPoi.put(updated,listed);
                            regionWriteEpoch++;
                        }
                    }catch(IOException|RuntimeException failure){
                        logChunkSaveFailure(at,failure);
                        if(writingPoi){
                            var fenced=new SaveWriteUncertain(SaveWriteUncertain.Part.POI,failure);
                            uncertainSave=fenced;
                            throw fenced;
                        }
                        if(writing){
                            var fenced=fenceVoidFrontier(failure);keepLocalPlayerDrain(fenced,localBefore);throw fenced;
                        }
                        if(pair.part!=null)throw fenceStockEntityWrite(failure);
                        throw failure;
                    }
                }
            }
        };
    }

    record VoidFrontierPaths(Path region,Path entities,Path poi) {}

    // Nonblocking lease check for the owner when it handles a detached readback or cached packet.
    boolean acceptsVoidFrontier(VoidChunkFrontier frontier){
        return !closed&&uncertainSave==null&&rescueFailure()==null&&lock.isValid()&&frontier==voidFrontier;
    }

    VoidFrontierPaths voidFrontierPaths(VoidChunkFrontier frontier,VoidChunkGeneration generation)throws IOException{
        active();
        requireKnownSave();
        if(frontier!=voidFrontier)throw new IOException("Void frontier belongs to a different save owner");
        verifyVoidFrontierSettings(generation);
        var folder=dimensionPath(OVERWORLD);
        return new VoidFrontierPaths(directory(folder+"/region",true),
                directory(folder+"/entities",false),directory(folder+"/poi",false));
    }

    private void verifyVoidFrontierSettings(VoidChunkGeneration generation)throws IOException{
        var storage=directory("data/minecraft",true);
        var saved=readData(storage.resolve("world_gen_settings.dat"),true,"world_gen_settings");
        if(!generation.matchesSettings(saved))
            throw new IOException("Void frontier requires the exact stock Void generator settings and seed");
    }

    SaveWriteUncertain fenceVoidFrontier(Throwable cause){
        var fenced=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,cause);
        uncertainSave=fenced;
        return fenced;
    }
    public List<Realm> realms(){return realms;}
    public Optional<String> stockDefaultClock(String dimension){
        var type=realm(dimension).orElseThrow(()->new IllegalArgumentException("unknown saved dimension")).type();
        return switch(type){
            case "minecraft:overworld","minecraft:overworld_caves" -> Optional.of(OVERWORLD);
            case "minecraft:the_end" -> Optional.of(END);
            default -> Optional.empty();
        };
    }
    public List<PinnedJoinWire.NamedClock> clocks(){return clocks;}
    public boolean mobGriefing()throws IOException {
        active();return flag(rule(rules,"mob_griefing"),true);
    }
    public boolean mobDrops()throws IOException {
        active();return flag(rule(rules,"mob_drops"),true);
    }

    public record StockWeatherStart(PreparedOverworldEnvironment.Weather shared,
            Map<String,PreparedOverworldEnvironment.Weather> overrides,Set<String> weathered,boolean advanceWeather) {
        public StockWeatherStart {
            overrides=Map.copyOf(overrides);
            weathered=Set.copyOf(weathered);
        }
        public PreparedOverworldEnvironment.Levels initialLevels(String dimension) {
            var weather=overrides.getOrDefault(dimension,shared);
            float rain=weathered.contains(dimension)&&weather.raining()?1F:0F;
            return new PreparedOverworldEnvironment.Levels(rain,0F,rain>0F&&weather.thundering()?1F:0F,0F);
        }
    }

    /** Read the weather bank from the same captured sources used by the stock save owner. */
    public synchronized StockWeatherStart stockWeatherStart()throws IOException {
        return prepareStockClockSave().weatherStart();
    }

    private StockWeatherStart readStockWeather(WorldTimeFiles.Image global,Map<String,WorldTimeFiles.Image> borders)throws IOException {
        var shared=SavedWorldWeather.load(global.bytes()==null?null:readData(global.path(),true,"weather"));
        var overrides=new HashMap<String,PreparedOverworldEnvironment.Weather>();
        var weathered=new HashSet<String>();
        for(var realm:realms) {
            if(realm.bounds().hasSky()&&!realm.ceiling()&&!realm.name().equals(END))weathered.add(realm.name());
            var image=borders.get(realm.name());
            if(image.bytes()==null)continue;
            var border=readData(image.path(),true,"world_border");
            if(border.children().get("calcite:world_settings") instanceof CompoundTag settings
                    &&settings.children().containsKey("weather"))
                overrides.put(realm.name(),SavedWorldWeather.load(settings.children().get("weather")));
        }
        return new StockWeatherStart(shared,overrides,weathered,flag(rule(rules,"advance_weather"),true));
    }

    public record StockClockStart(LevelData metadata,WorldClockBanks clocks,boolean advanceTime) {}

    /** Capture the shared and per-dimension clock banks under the exclusive world lease. */
    public synchronized StockClockStart stockClockStart()throws IOException {
        return prepareStockClockSave().start();
    }

    private record StartupClockRead(WorldTimeFiles.Image clocks,Map<String,WorldTimeFiles.Image> borders,
            WorldTimeFiles.Image weather,WorldTimeFiles.Image rules,WorldClockBanks banks,StockWeatherStart weatherStart){
        void verify()throws IOException{
            clocks.verify();weather.verify();rules.verify();
            for(var image:borders.values())image.verify();
        }
    }
    private record StartupSidecar<T>(WorldTimeFiles.Image image,T value){}
    private record StartupSequenceRead(WorldTimeFiles.Image image,WorldTimeFiles.Image generator,SavedRandomSequences value){}
    private StartupClockRead startupClockRead;
    private StartupSidecar<SavedScheduledFunctions> startupScheduleRead;
    private StartupSequenceRead startupSequenceRead;
    private StartupSidecar<SavedStopwatches> startupStopwatchRead;
    private volatile StockBootConstruction bootConstruction;
    private volatile boolean bootConstructionFailed;
    /** Explicit factory-owner-only construction phase. Ordinary mutations,
     * admission, workers and save publication remain behind requireKnownSave. */
    public synchronized boolean canBeginStockBootConstruction(){
        active();
        return firstLevel!=null&&!firstLevel.ready&&firstLevel.task!=null&&startupClockRead!=null
                &&startupScheduleRead!=null&&startupSequenceRead!=null&&startupStopwatchRead!=null&&bootConstruction==null
                &&stockClockSave==null&&stockStorageOpened.isEmpty()&&!lock.isShared()&&!editableContinuity&&managedRuntime==null
                &&!dataPacks.hasWorldChanges()&&dataPacks.enabled().equals(List.of("vanilla"));
    }
    public synchronized StockBootConstruction beginStockBootConstruction(boolean allowed)throws IOException{
        if(!allowed||!canBeginStockBootConstruction())return null;
        requireOrdinaryRegistry();requireKnownStartupRead();
        bootConstruction=new StockBootConstruction();return bootConstruction;
    }
    private boolean constructingStockBoot(){return bootConstruction!=null&&bootConstruction.owner==Thread.currentThread();}
    private void requireBootConstructionRead()throws IOException{
        if(!constructingStockBoot())throw new IOException("stock construction is not owned by this thread");
        active();requireOrdinaryRegistry();
        if(firstLevel.task.isDone())awaitStockFirstLevel();
        requireHealthySave();
        if(!level.initialized())throw new IOException("stock construction requires initialized metadata");
    }
    public final class StockBootConstruction implements AutoCloseable{
        private final Thread owner=Thread.currentThread();
        private final Map<Path,WorldTimeFiles.Image> readImages=new LinkedHashMap<>();
        private CompoundTag generationSettings;
        private final Set<String> regionDirectories=new LinkedHashSet<>();
        private StartupClockRead clocks;
        private boolean completed;
        private StockBootConstruction(){}
        private void remember(WorldTimeFiles.Image image)throws IOException{
            var previous=readImages.putIfAbsent(image.path(),image);
            if(previous!=null&&!Arrays.equals(previous.bytes(),image.bytes()))
                throw new IOException("stock construction source changed: "+image.path());
        }
        /** Bind actual post-save level/backup and all read proofs before any
         * ordinary owner can launch work or enter gameplay. */
        public void finish()throws IOException{
            synchronized(SavedWorldStart.this){
                requireBootConstructionRead();
                awaitStockFirstLevel();requireHealthySave();
                if(clocks==null||stockClockSave==null||stockClockSave.sources!=null)
                    throw new IOException("missing deferred stock clock owner");
                var sources=bindStartupClockSources(clocks);
                for(var image:readImages.values())image.verify();
                for(var ticket:startupTicketReads.values())ticket.image().verify();
                if(startupPregenRead!=null)startupPregenRead.image().verify();
                for(String relative:regionDirectories)ensureStockDirectory(relative);
                // The real clock writer receives the first saver's exact
                // current source, never a primary captured during publication.
                stockClockSave.start=new StockClockStart(level,clocks.banks(),advanceTime);
                stockClockSave.sources=sources;
                startupClockRead=null;completed=true;bootConstruction=null;
            }
        }
        @Override public void close(){
            synchronized(SavedWorldStart.this){
                if(Thread.currentThread()!=owner)throw new IllegalStateException("foreign stock construction close");
                if(completed)return;
                if(bootConstruction==this){bootConstructionFailed=true;bootConstruction=null;}
            }
        }
    }

    /** D2670 independent saved-data decode while the accepted first writer is outstanding.
     * Keep these objects private: no clock, RNG, schedule, or stopwatch write capability
     * escapes the world owner until its level/journal barrier succeeds. */
    public synchronized void prepareStockStartupMetadataReads()throws IOException{
        active();
        if(firstLevel==null||firstLevel.ready)return;
        requireOrdinaryRegistry();requireKnownStartupRead();
        if(startupClockRead!=null||stockClockSave!=null)return;
        if(lock.isShared()||editableContinuity||managedRuntime!=null||voidFrontier!=null)
            throw new IOException("first-level read plan requires ordinary exclusive stock startup");
        // Publish the whole read plan only when every physical image and decoder succeeds.
        // Native pregen_of precedes world_state_of. Its exact local file
        // is independent of this level.dat publication; deferred rescue
        // is excluded even before the live journal field is installed.
        var pregen=ordinaryStockPregenSource()?captureStockPregen():null;
        var clocks=captureStartupClockRead();
        var schedule=captureStartupSchedule();
        var sequence=captureStartupSequence(true);
        var watches=captureStartupStopwatches();
        clocks.verify();schedule.image().verify();sequence.image().verify();sequence.generator().verify();watches.image().verify();
        if(pregen!=null)pregen.image().verify();
        startupClockRead=clocks;startupScheduleRead=schedule;startupSequenceRead=sequence;startupStopwatchRead=watches;
        startupPregenRead=pregen;
    }
    private StartupClockRead captureStartupClockRead()throws IOException{
        var storage=directory("data/minecraft",true);
        var clockImage=WorldTimeFiles.Image.capture(storage.resolve("world_clocks.dat"));
        if(!rawClocks.equals(readData(clockImage.path(),false,"world_clocks")))
            throw new IOException("time save source changed since the world opened");
        var shared=SavedWorldClocks.load(clockImage.bytes()==null?Optional.empty():Optional.of(rawClocks));
        var borders=new HashMap<String,WorldTimeFiles.Image>();
        var overrides=new HashMap<String,SavedWorldClocks>();
        for(var realm:realms){
            var path=directory(dimensionPath(realm.name())+"/data/minecraft",false).resolve("world_border.dat");
            var image=WorldTimeFiles.Image.capture(path);
            borders.put(realm.name(),image);
            if(image.bytes()==null)continue;
            // Historical borders can be read in memory and left untouched.
            var border=readData(path,true,"world_border");
            if(border.children().get("calcite:world_settings") instanceof CompoundTag settings
                    &&settings.children().containsKey("clocks")){
                if(!(settings.children().get("clocks") instanceof CompoundTag bank))
                    throw new IOException("invalid saved clock override for "+realm.name());
                try{overrides.put(realm.name(),SavedWorldClocks.load(Optional.of(bank)));}
                catch(IllegalArgumentException invalid){throw new IOException("invalid saved clock override",invalid);}
            }
        }
        var weather=WorldTimeFiles.Image.capture(storage.resolve("weather.dat"));
        var ruleImage=WorldTimeFiles.Image.capture(storage.resolve("game_rules.dat"));
        if(!rules.equals(readData(ruleImage.path(),false,"game_rules")))
            throw new IOException("game rules source changed since the world opened");
        var weatherStart=readStockWeather(weather,borders);
        var read=new StartupClockRead(clockImage,Map.copyOf(borders),weather,ruleImage,new WorldClockBanks(shared,overrides),weatherStart);
        return read;
    }
    /** The caller retains this capability until its owner has stopped and drained cleanly. */
    public synchronized StockClockSave prepareStockClockSave()throws IOException {
        active();
        boolean constructing=constructingStockBoot();
        if(constructing)requireBootConstructionRead();else requireKnownSave();
        if(lock.isShared()||editableContinuity||voidFrontier!=null)
            throw new IOException("stock clock persistence requires an exclusive stock world owner");
        if(stockClockSave!=null)return stockClockSave;
        var read=startupClockRead==null?captureStartupClockRead():startupClockRead;
        if(constructing){
            read.verify();bootConstruction.clocks=read;
            stockClockSave=new StockClockSave(new StockClockStart(level,read.banks(),advanceTime),read.weatherStart(),null);
            return stockClockSave;
        }
        var sources=bindStartupClockSources(read);
        var start=new StockClockStart(level,read.banks(),advanceTime);
        stockClockSave=new StockClockSave(start,read.weatherStart(),sources);
        startupClockRead=null;
        return stockClockSave;
    }
    private WorldTimeFiles.StockSources bindStartupClockSources(StartupClockRead read)throws IOException{
        // The first writer has retired: bind its physical new (or verified old)
        // level and backup only now. Never capture a primary during the write.
        var levelImage=WorldTimeFiles.Image.capture(root.resolve("level.dat"));
        if(levelImage.bytes()==null)throw new NoSuchFileException(levelImage.path().toString());
        var global=new WorldTimeFiles.Sources(levelImage,WorldTimeFiles.Image.capture(root.resolve("level.dat_old")),read.clocks());
        boolean ordinary=!lock.isShared()&&!editableContinuity&&!declaredRegistryPresent&&rescue==null
                &&managedRuntime==null&&managedProviderQueue==null&&managedPlayerSource==null&&voidFrontier==null
                &&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges();
        var current=ordinary?LevelDatFile.readCurrentOrdinary(root):LevelDatFile.readCurrent(root);
        if(!level.equals(current))throw new IOException("time save source changed since the world opened");
        var sources=new WorldTimeFiles.StockSources(global,read.borders(),read.weather(),read.rules());
        sources.verify();return sources;
    }

    /** Publication of the stock owner's metadata snapshots and one final drained snapshot. */
    public final class StockClockSave {
        private StockClockStart start;
        private final Set<String> authorizedClocks=new HashSet<>();
        public void authorizeClockOverride(String dimension)throws IOException {
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(used||!sources.borders().containsKey(dimension)||stockDefaultClock(dimension).isEmpty())
                    throw new IOException("unknown, clockless or retired local clock owner");
                authorizedClocks.add(dimension);
            }
        }
        private final Set<String> authorizedWeather=new HashSet<>();
        public void authorizeWeatherOverride(String dimension)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(used||!sources.borders().containsKey(dimension)||!weatherStart.weathered().contains(dimension))
                    throw new IOException("unknown, weatherless or retired local weather owner");
                authorizedWeather.add(dimension);
            }
        }
        private final StockWeatherStart weatherStart;
        private WorldTimeFiles.StockSources sources;
        private String persistedDifficulty;
        private WorldClockBanks publishedClocks;
        private SavedWorldWeather.Banks publishedWeather;
        private Map<String,PreparedWorldBorder.Settings> publishedBorders;
        private boolean used;
        private Checkpoint inFlight;
        private StockGameRules liveRules;
        private StockGameRules.Snapshot publishedRules;
        private boolean levelRetryEnabled;
        private WorldTimeFiles.PendingLevel pendingLevel;
        private RescueJournalRotation.OrdinaryDebt pendingLevelDebt;
        private RescueJournalRotation.MetadataBase pendingLevelBase;
        private LevelSnapshot pendingLevelSnapshot;
        private long levelRetryAt;
        private int levelRetryDelay;
        private static final long[] LEVEL_RETRY_SECONDS={1,2,4,8,16,30};
        private WorldTimeFiles.Witness levelRetryWitness;
        private record LevelSnapshot(WorldClockBanks clocks,SavedWorldWeather.Banks weather,
                Map<String,PreparedWorldBorder.Settings> borders,StockGameRules.Snapshot rules,String difficulty){}
        private boolean ordinaryLevelRetryScope(){
            return ordinaryRandomSequenceOwner!=null&&rescue!=null&&!lock.isShared()&&
                    managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null&&declaredBlockStorage==null&&
                    !dataPacks.hasWorldChanges()&&dataPacks.enabled().equals(List.of("vanilla"));
        }
        public boolean enableOrdinaryLevelRetry()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(stockClockSave!=this||levelRetryEnabled)throw new IOException("ordinary level retry owner unavailable");
                if(!ordinaryLevelRetryScope())return false;
                levelRetryEnabled=true;return true;
            }
        }
        void observeLevelRetry(WorldTimeFiles.Witness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(!levelRetryEnabled||levelRetryWitness!=null||inFlight!=null)throw new IOException("ordinary level retry witness unavailable");
                levelRetryWitness=Objects.requireNonNull(witness);
            }
        }
        public boolean levelRetryDue(long now){
            synchronized(SavedWorldStart.this){return pendingLevel!=null&&inFlight==null&&now-levelRetryAt>=0;}
        }
        private SaveWriteUncertain fenceLevelRetry(Throwable failure){
            var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.WORLD_TIME,failure);
            if(uncertainSave==null)uncertainSave=uncertain;return uncertain;
        }
        private void acceptClockRuleSnapshot(LevelSnapshot snapshot){
            publishedClocks=snapshot.clocks;
            if(snapshot.rules!=null)publishedRules=snapshot.rules;
        }
        private void acceptLevelSnapshot(LevelSnapshot snapshot){
            acceptClockRuleSnapshot(snapshot);
            if(snapshot.weather!=null)publishedWeather=snapshot.weather;
            if(snapshot.borders!=null)publishedBorders=snapshot.borders;
            if(snapshot.difficulty!=null)persistedDifficulty=snapshot.difficulty;
            if(pendingLevel!=null)System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.INFO,"Ordinary level.dat save resumed");
            pendingLevel=null;pendingLevelDebt=null;pendingLevelBase=null;pendingLevelSnapshot=null;levelRetryDelay=0;
        }
        private void deferLevel(WorldTimeFiles.PendingLevel receipt,LevelSnapshot snapshot,long now,boolean attempted,
                RescueJournalRotation.MetadataBase base)throws IOException{
            deferLevel(receipt,snapshot,now,attempted,base,null);
        }
        private void deferLevel(WorldTimeFiles.PendingLevel receipt,LevelSnapshot snapshot,long now,boolean attempted,
                RescueJournalRotation.MetadataBase base,StockWorldRescue.MixedEpoch epoch)throws IOException{
            if(rescue==null||pendingLevel!=null&&pendingLevelBase!=base||epoch!=null&&base!=null)
                throw new IOException("pending level journal owner changed");
            pendingLevelDebt=epoch==null?rescue.retainLevelDebt(pendingLevelDebt,base,receipt.intended()):
                    rescue.retainMixedDebt(epoch,RescueJournalRotation.OrdinaryFile.LEVEL,pendingLevelDebt,receipt.intended());
            if(attempted){
                if(pendingLevel==null){
                    levelRetryDelay=0;
                    System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.WARNING,"Could not publish ordinary level.dat; keeping its exact durable journal: "+receipt.refusal());
                }else levelRetryDelay=Math.min(levelRetryDelay+1,LEVEL_RETRY_SECONDS.length-1);
                levelRetryAt=now+LEVEL_RETRY_SECONDS[levelRetryDelay]*1_000_000_000L;
            }
            sources=receipt.sources(sources);pendingLevel=receipt;pendingLevelBase=base;pendingLevelSnapshot=snapshot;
        }
        /** The existing serial metadata lane, not a new world/player owner. */
        public void retryPendingLevel(long now,boolean force)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(pendingLevel==null)return;
                if(!levelRetryEnabled||inFlight!=null||!ordinaryLevelRetryScope())
                    throw fenceLevelRetry(new IOException("pending ordinary level retry owner changed"));
                if(!force&&now-levelRetryAt<0)return;
                try{
                    pendingLevel.verify();
                    if(!rescue.verifyLevelDebt(pendingLevelDebt,pendingLevelBase,pendingLevel.intended()))throw new IOException("pending level journal changed");
                    var result=WorldTimeFiles.retryPendingLevel(pendingLevel,sources,levelRetryWitness==null?ignored->{}:levelRetryWitness);
                    if(result.pending()!=null)deferLevel(result.pending(),pendingLevelSnapshot,now,true,pendingLevelBase);
                    else{
                        if(pendingLevelBase!=null)rescue.endMetadataBase(pendingLevelBase);
                        rescue.acceptOrdinaryDebt(RescueJournalRotation.OrdinaryFile.LEVEL,pendingLevelDebt,result.saved().global().level());
                        sources=result.saved();acceptLevelSnapshot(pendingLevelSnapshot);
                    }
                }catch(IOException|RuntimeException failure){throw fenceLevelRetry(failure);}
                if(force&&pendingLevel!=null)throw new IOException("ordinary level.dat save still pending",pendingLevel.refusal());
            }
        }
        public boolean hasPendingLevel(){
            synchronized(SavedWorldStart.this){return pendingLevel!=null;}
        }
        public void bindRules(StockGameRules rules) {
            if(liveRules!=null)throw new IllegalStateException("game rules already bound");
            liveRules=java.util.Objects.requireNonNull(rules);
            publishedRules=rules.needsInitialSave()?null:rules.snapshot();
        }
        private StockClockSave(StockClockStart start,StockWeatherStart weatherStart,WorldTimeFiles.StockSources sources){
            this.start=start;this.weatherStart=weatherStart;this.sources=sources;
            this.persistedDifficulty=start.metadata().difficulty().name();
        }
        public StockClockStart start(){return start;}
        public StockWeatherStart weatherStart(){return weatherStart;}
        public void flush(long gameTime,WorldClockBanks clocks,long lastPlayed)throws IOException {
            flush(gameTime,clocks,lastPlayed,null);
        }
        public void flush(long gameTime,WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty)throws IOException {
            publish(gameTime,clocks,lastPlayed,difficulty,null,null,true);
        }
        public void checkpoint(long gameTime,WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty)throws IOException{
            publish(gameTime,clocks,lastPlayed,difficulty,null,null,false);
        }
        public void flush(long gameTime,WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty,
                          SavedWorldWeather.Banks weather,Map<String,PreparedWorldBorder.Settings> borders)throws IOException {
            publish(gameTime,clocks,lastPlayed,difficulty,weather,borders,true);
        }
        public void checkpoint(long gameTime,WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty,
                               SavedWorldWeather.Banks weather,Map<String,PreparedWorldBorder.Settings> borders)throws IOException {
            publish(gameTime,clocks,lastPlayed,difficulty,weather,borders,false);
        }
        /** Stage the actual stock owner's current immutable metadata family and
         * sync its journal witness before any target is published. A second
         * checkpoint cannot overtake this one, even while physical I/O waits. */
        public Checkpoint stageCheckpoint(long gameTime,WorldClockBanks clocks,long lastPlayed,
                PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,
                Map<String,PreparedWorldBorder.Settings> borders)throws IOException {
            return stage(gameTime,clocks,lastPlayed,difficulty,weather,borders,false);
        }

        /** Source-bound images with no private stage, append, publication
         * or in-flight reservation. The scalar save consumes this same cut. */
        final class MetadataCapture {
            private final StockClockSave owner=StockClockSave.this;
            private final WorldTimeFiles.StockSources original=sources;
            private final long ordinal=captureOrdinal;
            private final StockWorldRescue journal=rescue;
            private final WorldTimeFiles.PendingLevel previous=pendingLevel;
            private final RescueJournalRotation.MetadataBase previousBase=pendingLevelBase;
            private final StockGameRules ruleOwner=liveRules;
            private final boolean retry=levelRetryEnabled;
            private final Set<String> clockOwners=Set.copyOf(authorizedClocks),weatherOwners=Set.copyOf(authorizedWeather);
            private final long gameTime,savedTick;
            private final LevelSnapshot snapshot;
            private final WorldTimeFiles.StockCapture bytes;
            private MetadataCapture(long gameTime,long savedTick,LevelSnapshot snapshot,WorldTimeFiles.StockCapture bytes){
                this.gameTime=gameTime;this.savedTick=savedTick;this.snapshot=snapshot;this.bytes=bytes;
            }
            Map<Path,byte[]> exactImages(){return bytes.exactImages();}
            long savedTick(){return savedTick;}
        }
        private long captureOrdinal;
        private void requireStage(WorldClockBanks clocks,SavedWorldWeather.Banks weather,
                Map<String,PreparedWorldBorder.Settings> borders,boolean drained)throws IOException{
            active();requireKnownSave();
            if(managedRuntime!=null)throw new IOException("root level metadata cannot change during separate managed runtime journal");
            if(used||inFlight!=null||!stagedStockRegions.isEmpty()||!awaitingStockRegionResults.isEmpty())throw new IOException("stock clock save already used or awaiting publication");
            if(pendingLevel!=null){
                if(drained)throw new IOException("pending ordinary level must retry on the metadata lane before final drain");
                try{pendingLevel.verify();if(!ordinaryLevelRetryScope()||!rescue.verifyLevelDebt(pendingLevelDebt,pendingLevelBase,pendingLevel.intended()))throw new IOException("pending level source changed");}
                catch(IOException failure){throw fenceLevelRetry(failure);}
            }
            var ownedClocks=new HashSet<>(start.clocks().overrides().keySet());ownedClocks.addAll(authorizedClocks);
            if(!ownedClocks.equals(clocks.overrides().keySet()))
                throw new IOException("stock clock override ownership changed");
            if(weather!=null){
                var ownedWeather=new HashSet<>(weatherStart.overrides().keySet());ownedWeather.addAll(authorizedWeather);
                if(!ownedWeather.containsAll(weather.overrides().keySet())||!weather.overrides().keySet().containsAll(weatherStart.overrides().keySet()))
                    throw new IOException("stock weather override ownership changed");
            }
            if(borders!=null&&!sources.borders().keySet().equals(borders.keySet()))
                throw new IOException("stock border ownership changed");
        }
        private MetadataCapture captureMetadata(long gameTime,WorldClockBanks clocks,long lastPlayed,
                PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,
                Map<String,PreparedWorldBorder.Settings> borders,boolean drained)throws IOException{
            String changed=difficulty==null||difficulty.name().equalsIgnoreCase(persistedDifficulty)
                    ?null:difficulty.name().toLowerCase(Locale.ROOT);
            var capturedRules=liveRules==null?null:liveRules.snapshot();
            var capturedBorders=borders==null?null:Map.copyOf(borders);
            long savedTick=capturedRescueTick();
            var bytes=WorldTimeFiles.captureStock(sources,gameTime,clocks,publishedClocks,weather,publishedWeather,
                    capturedBorders,publishedBorders,capturedRules,publishedRules,lastPlayed,changed,Set.copyOf(authorizedWeather),levelRetryEnabled&&!drained&&ordinaryLevelRetryScope(),
                    levelRetryEnabled&&!drained&&ordinaryLevelRetryScope()&&pendingLevelBase==null);
            return new MetadataCapture(gameTime,savedTick,new LevelSnapshot(clocks,weather,capturedBorders,capturedRules,changed),bytes);
        }
        private void requireDeferredOwner()throws IOException{
            if(stockClockSave!=this||lock.isShared()||editableContinuity||managedPlayerSource!=null||managedProviderQueue!=null||declaredBlockStorage!=null
                    ||voidFrontier!=null||dataPacks.hasWorldChanges()||pendingLevel!=null||stockEntityCheckpoint!=null
                    ||stockSavedDataCheckpoint!=null||stockPoiCheckpoint!=null||stockTerrainCheckpoint!=null)
                throw new IOException("deferred metadata capture requires isolated ordinary metadata");
        }
        MetadataCapture captureCheckpoint(long gameTime,WorldClockBanks clocks,long lastPlayed,
                PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,
                Map<String,PreparedWorldBorder.Settings> borders)throws IOException{
            synchronized(SavedWorldStart.this){
                requireStage(clocks,weather,borders,false);
                requireDeferredOwner();
                var cut=captureMetadata(gameTime,clocks,lastPlayed,difficulty,weather,borders,false);
                cut.bytes.bindDeferred(root);
                return cut;
            }
        }
        Checkpoint stageCaptured(MetadataCapture cut)throws IOException{
            synchronized(SavedWorldStart.this){
                var snapshot=cut.snapshot;
                requireStage(snapshot.clocks,snapshot.weather,snapshot.borders,false);
                requireDeferredOwner();
                if(cut.owner!=this||cut.original!=sources||cut.ordinal!=captureOrdinal||
                        cut.journal!=rescue||cut.savedTick!=capturedRescueTick()||
                        cut.previous!=pendingLevel||cut.previousBase!=pendingLevelBase||cut.retry!=levelRetryEnabled||
                        cut.ruleOwner!=liveRules||
                        !cut.clockOwners.equals(authorizedClocks)||!cut.weatherOwners.equals(authorizedWeather))
                    throw new IOException("stale stock metadata capture");
                return sealCaptured(cut,false);
            }
        }
        private Checkpoint stage(long gameTime,WorldClockBanks clocks,long lastPlayed,
                PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,
                Map<String,PreparedWorldBorder.Settings> borders,boolean drained)throws IOException {
            synchronized(SavedWorldStart.this){
                requireStage(clocks,weather,borders,drained);
                if(drained)used=true;
                return sealCaptured(captureMetadata(gameTime,clocks,lastPlayed,difficulty,weather,borders,drained),drained);
            }
        }
        private Checkpoint sealCaptured(MetadataCapture cut,boolean drained)throws IOException{
            var plan=cut.bytes.prepare();
            var snapshot=cut.snapshot;
            var clocks=snapshot.clocks;var weather=snapshot.weather;var capturedBorders=snapshot.borders;
            var capturedRules=snapshot.rules;var changed=snapshot.difficulty;
            long gameTime=cut.gameTime,savedTick=cut.savedTick;
            final var predecessor=pendingLevel;boolean[] newestJournalAttempt={false};
            try{
                if(predecessor!=null){
                    if(!plan.levelRetryEligible()&&!plan.pendingClockRulesEligible())throw new IOException("pending ordinary level requires an exact level-only or named current clock/rule cut");
                    if(!plan.matchesPending(predecessor))throw fenceLevelRetry(new IOException("pending level pair source changed before newest capture"));
                }
                RescueJournalRotation.MetadataBase[] base={null};
                boolean[] namedClockRules={false};
                plan.seal(ignored->{
                    if(rescue!=null){
                        if(predecessor==null){
                            var images=plan.journalImages();
                            base[0]=rescue.metadataImages(images,savedTick,plan.levelRetryEligible());
                            if(plan.pendingClockRulesEligible()&&base[0]==null){
                                // The initial group was synced by the ordinary
                                // writer, so it too must prove the complete
                                // latest named journal before any retry custody.
                                newestJournalAttempt[0]=true;
                                // An unnamed source is the strict existing
                                // publication path, never a new pending cut.
                                namedClockRules[0]=rescue.verifyPendingClockRuleImages(images);
                            }
                        }else{
                            newestJournalAttempt[0]=true;base[0]=pendingLevelBase;
                            if(plan.pendingClockRulesEligible()){
                                if(base[0]!=null)throw new IOException("pending clock/rule cut cannot cross held base");
                                rescue.pendingClockRuleImages(predecessor.intended(),plan.journalImages(),savedTick);
                                namedClockRules[0]=true;
                            }else rescue.pendingLevelImage(base[0],predecessor.intended(),plan.levelImage(),savedTick);
                            pendingLevelDebt=rescue.retainLevelDebt(pendingLevelDebt,base[0],plan.levelImage());
                        }
                    }
                });
                var next=new Checkpoint(gameTime,plan,clocks,weather,capturedBorders,capturedRules,changed,rescue!=null,base[0],stockEntityCheckpoint,stockSavedDataCheckpoint,stockPoiCheckpoint,stockTerrainCheckpoint,predecessor,
                        levelRetryEnabled&&!drained&&rescue!=null&&(plan.levelRetryEligible()||namedClockRules[0])
                        &&(base[0]==null||base[0].canKeepLevel()));
                inFlight=next;captureOrdinal++;
                return next;
            }catch(IOException|RuntimeException failure){
                try{plan.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                if(newestJournalAttempt[0])throw fenceLevelRetry(failure);
                throw failure;
            }
        }

        /** The physical family already captured by this nonjournal ordinary cut. */
        public enum OrdinaryOwner { SAVED_DATA, TERRAIN, ENTITY, POI }

        public final class Checkpoint implements AutoCloseable {
            private final long capturedGameTime;
            private final WorldTimeFiles.StockPlan plan;
            private final WorldClockBanks clocks;
            private final SavedWorldWeather.Banks weather;
            private final Map<String,PreparedWorldBorder.Settings> borders;
            private final StockGameRules.Snapshot rules;
            private final String difficulty;
            private final boolean journaled;
            private final RescueJournalRotation.MetadataBase base;
            private final StockEntityCheckpoint entities;
            private final StockSavedDataCheckpoint savedData;
            private final StockPoiCheckpoint pois;
            private final StockTerrainCheckpoint terrain;
            private final WorldTimeFiles.PendingLevel predecessor;
            private final boolean mayDeferLevel;
            private StockWorldRescue.MixedEpoch mixedEpoch;
            private boolean retired;
            private Checkpoint(long capturedGameTime,WorldTimeFiles.StockPlan plan,WorldClockBanks clocks,SavedWorldWeather.Banks weather,
                    Map<String,PreparedWorldBorder.Settings> borders,StockGameRules.Snapshot rules,String difficulty,boolean journaled,
                    RescueJournalRotation.MetadataBase base,StockEntityCheckpoint entities,StockSavedDataCheckpoint savedData,StockPoiCheckpoint pois,StockTerrainCheckpoint terrain,
                    WorldTimeFiles.PendingLevel predecessor,boolean mayDeferLevel){
                this.capturedGameTime=capturedGameTime;this.plan=plan;this.clocks=clocks;this.weather=weather;this.borders=borders;this.rules=rules;
                this.difficulty=difficulty;this.journaled=journaled;this.base=base;this.entities=entities;this.savedData=savedData;this.pois=pois;this.terrain=terrain;
                this.predecessor=predecessor;this.mayDeferLevel=mayDeferLevel;
            }

            public long capturedGameTime(){return capturedGameTime;}
            public OrdinaryOwner ordinaryOwner(){
                if(journaled||(savedData==null?0:1)+(terrain==null?0:1)+(entities==null?0:1)+(pois==null?0:1)!=1)return null;
                return savedData!=null?OrdinaryOwner.SAVED_DATA:terrain!=null?OrdinaryOwner.TERRAIN:
                        entities!=null?OrdinaryOwner.ENTITY:OrdinaryOwner.POI;
            }
            /** Read the live collector's acceptance of this exact receipt, never a newer family. */
            public boolean ordinaryOwnerAccepted(){
                synchronized(SavedWorldStart.this){
                    return !retired&&inFlight==this&&ordinaryOwner()!=null&&
                            ((savedData!=null&&savedData.accepted)||(terrain!=null&&terrain.accepted)||
                             (entities!=null&&entities.accepted)||(pois!=null&&pois.accepted));
                }
            }
            public void publish()throws IOException{
                synchronized(SavedWorldStart.this){
                    if(retired||inFlight!=this)throw new IOException("stock clock checkpoint is stale or used");
                    if(entities!=null&&!entities.accepted)throw new IOException("stock clock checkpoint awaits accepted entity image");
                    if(savedData!=null&&!savedData.accepted)throw new IOException("stock clock checkpoint awaits accepted saved data");
                    if(pois!=null&&!pois.accepted)throw new IOException("stock clock checkpoint awaits accepted POI");
                    if(terrain!=null&&!terrain.accepted)throw new IOException("stock clock checkpoint awaits accepted terrain");
                    var publication=new SavePublication();var snapshot=new LevelSnapshot(clocks,weather,borders,rules,difficulty);
                    try{
                        WorldTimeFiles.PendingLevel deferred=null;boolean attempted=false;var now=System.nanoTime();
                        try(plan){
                            active();requireKnownSave();
                            if(predecessor!=null&&(pendingLevel!=predecessor||pendingLevelBase!=base||rescue==null||
                                    (plan.pendingClockRulesEligible()?base!=null:!rescue.verifyLevelDebt(pendingLevelDebt,base,plan.levelImage()))))
                                throw new IOException("newest pending level journal/owner changed");
                            if(plan.pendingClockRulesEligible()&&mayDeferLevel&&base==null&&(rescue==null||
                                    !(mixedEpoch==null?rescue.verifyPendingClockRuleImages(plan.journalImages()):rescue.verifyMixedClockRules(mixedEpoch,plan.journalImages()))))
                                throw new IOException("selected clock/rule metadata journal changed");
                            if(predecessor!=null&&now-levelRetryAt<0){
                                deferred=predecessor.newer(plan.levelImage());
                                if(plan.pendingClockRulesEligible())
                                    sources=plan.publishClockRulesWhilePending(deferred,()->publication.part=SaveWriteUncertain.Part.WORLD_TIME,ignored->{});
                            }else{
                                attempted=true;
                                try{
                                    sources=plan.publish(()->publication.part=SaveWriteUncertain.Part.WORLD_TIME,
                                            mayDeferLevel&&levelRetryWitness!=null?levelRetryWitness:ignored->{});
                                }catch(IOException refusal){
                                    if(!mayDeferLevel)throw refusal;
                                    deferred=plan.pendingAfterRefusal(refusal);
                                    if(plan.pendingClockRulesEligible())
                                        sources=plan.publishClockRulesWhilePending(deferred,()->publication.part=SaveWriteUncertain.Part.WORLD_TIME,ignored->{});
                                }
                                if(deferred==null&&base!=null)rescue.endMetadataBase(base);
                            }
                        }
                        // A retained proof is visible only after both exact
                        // owned stage resources have definitively retired.
                        if(deferred!=null){
                            deferLevel(deferred,snapshot,attempted?System.nanoTime():now,attempted,base,mixedEpoch);
                            if(plan.pendingClockRulesEligible())acceptClockRuleSnapshot(snapshot);
                        }else{
                            if(pendingLevelDebt!=null)rescue.acceptOrdinaryDebt(RescueJournalRotation.OrdinaryFile.LEVEL,
                                    pendingLevelDebt,sources.global().level());
                            acceptLevelSnapshot(snapshot);
                        }
                    }catch(IOException|RuntimeException failure){
                        if(!journaled&&publication.part==null)throw failure;
                        throw fence(failure);
                    }finally{retired=true;inFlight=null;}
                }
            }
            private SaveWriteUncertain fence(Throwable failure){
                var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.WORLD_TIME,failure);
                if(uncertainSave==null)uncertainSave=uncertain;
                return uncertain;
            }

            /** A sealed durable journal cannot be abandoned as if no save was
             * attempted. In-memory/no-journal cancellation has no live writes. */
            @Override public void close()throws IOException{
                synchronized(SavedWorldStart.this){
                    if(retired)return;
                    if(inFlight!=this)throw new IOException("stock clock checkpoint is not owned");
                    retired=true;inFlight=null;
                    if(journaled){
                        var failure=fence(new IOException("sealed stock metadata checkpoint abandoned"));
                        try{plan.close();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
                        throw failure;
                    }
                    plan.close();
                }
            }
        }

        private void publish(long gameTime,WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty,
                             SavedWorldWeather.Banks weather,Map<String,PreparedWorldBorder.Settings> borders,
                             boolean drained)throws IOException {
            // Existing synchronous route still holds the world monitor from
            // capture through publication; callers with a real handoff use
            // the distinct stage and publish operations.
            synchronized(SavedWorldStart.this){
                try(var receipt=stage(gameTime,clocks,lastPlayed,difficulty,weather,borders,drained)){receipt.publish();}
            }
        }
    }

    public StockGameRules stockGameRules()throws IOException {
        active();
        return new StockGameRules(rules,false);
    }

    private void requireNoStockSavedDataCheckpoint()throws IOException{
        if(stockSavedDataCheckpoint!=null)throw new IOException("stock saved data checkpoint still awaits owner acceptance");
    }
    synchronized List<RescueJournalRotation.OwedFamily> ordinaryOwedFamilies(){
        return rescue==null?List.of():rescue.ordinaryOwedFamilies();
    }
    private IOException ordinarySavedDataPending(){
        if(!fixedPending.isEmpty())return fixedPending.values().iterator().next().refusal;
        if(stockClockSave!=null&&stockClockSave.pendingLevel!=null)return stockClockSave.pendingLevel.refusal();
        if(ordinaryRandomSequenceOwner!=null&&ordinaryRandomSequenceOwner.pending!=null)return ordinaryRandomSequenceOwner.pending.refusal();
        if(ordinaryScheduleOwner!=null&&ordinaryScheduleOwner.retry!=null&&ordinaryScheduleOwner.retry.pending!=null)return ordinaryScheduleOwner.retry.pending.refusal();
        if(ordinaryStopwatchOwner!=null&&ordinaryStopwatchOwner.retry!=null&&ordinaryStopwatchOwner.retry.pending!=null)return ordinaryStopwatchOwner.retry.pending.refusal();
        return null;
    }

    /** Extend the same existing ordinary online saved-data owner, not a
     * general file/journal retry or a plugin/recording authority. */
    public synchronized void enableOrdinaryAncillaryRetry(StockFunctionSchedule schedule,StockStopwatchSave watches)throws IOException{
        active();requireKnownSave();
        if(ordinaryRandomSequenceOwner==null||rescue==null||lock.isShared()||dataPacks.hasWorldChanges()||
                !dataPacks.enabled().equals(List.of("vanilla"))||schedule.scope!=this||watches.scope!=this||
                watches.owner!=Thread.currentThread()||ordinaryScheduleOwner!=null||ordinaryStopwatchOwner!=null)
            throw new IOException("ordinary ancillary retry owner changed");
        ordinaryScheduleOwner=schedule;ordinaryStopwatchOwner=watches;
        schedule.retry=new OrdinarySavedDataRetry(WorldTimeFiles.RetrySavedKind.SCHEDULE,SaveWriteUncertain.Part.WORLD_TIME);
        watches.retry=new OrdinarySavedDataRetry(WorldTimeFiles.RetrySavedKind.STOPWATCHES,SaveWriteUncertain.Part.STOPWATCHES);
    }

    @FunctionalInterface private interface FixedCheck{void check()throws IOException;}
    @FunctionalInterface private interface FixedAccept<S extends WorldTimeFiles.FixedOrdinarySource<S>>{
        void accept(WorldTimeFiles.FixedOrdinaryReceipt<S> receipt)throws IOException;
    }
    private final Map<Object,FixedMixedRow<?>> fixedPending=new LinkedHashMap<>();
    private final class FixedMixedRow<S extends WorldTimeFiles.FixedOrdinarySource<S>> implements AutoCloseable{
        final OrdinaryFixedSave<S> cut;
        final RescueJournalRotation.OrdinaryFile family;
        final SaveWriteUncertain.Part part;
        final FixedCheck owner;
        final FixedAccept<S> accept;
        final WorldTimeFiles.StagedWitness witness;
        WorldTimeFiles.PreparedFixedOrdinary<S> stage;
        RescueJournalRotation.OrdinaryDebt debt;
        IOException refusal;
        long retryAt;int delay;
        FixedMixedRow(OrdinaryFixedSave<S> cut,SaveWriteUncertain.Part part,FixedCheck owner,FixedAccept<S> accept,
                WorldTimeFiles.StagedWitness witness)throws IOException{
            this.cut=cut;this.part=part;this.owner=owner;this.accept=accept;this.witness=witness;
            family=RescueJournalRotation.OrdinaryFile.fixed(root.relativize(cut.target()).toString().replace('\\','/'));
        }
        void prepare()throws IOException{
            owner.check();if(rescue!=cut.journal)throw new IOException("fixed mixed journal owner changed");
            stage=cut.file.prepare();
        }
        void publish(long now)throws IOException{
            owner.check();
            WorldTimeFiles.FixedOrdinaryReceipt<S> receipt;
            try{
                receipt=stage.publish((intent,exact)->{
                    if(witness!=null&&!intent.alreadyNamed())
                        witness.staged(List.of(new WorldTimeFiles.Staged(intent.target(),intent.physical())));
                });
            }catch(IOException refused){
                // Must still have exact original + exact private staged body.
                // A move/force ambiguity is fenced, not turned into a retry.
                stage.defer(refused);stage=null;
                debt=rescue.retainFixedDebt(family,debt,cut.exact());
                refusal=refused;fixedPending.put(cut.owner,this);
                if(delay<6)delay++;
                retryAt=now+Math.min(30L,1L<<Math.min(delay-1,5))*1_000_000_000L;
                return;
            }
            if(debt!=null)rescue.acceptOrdinaryDebt(family,debt,receipt.image());
            accept.accept(receipt);
            fixedPending.remove(cut.owner,this);
            debt=null;refusal=null;
        }
        void retry(long now,boolean force)throws IOException{
            if(!force&&now-retryAt<0)return;
            try{
                owner.check();
                if(rescue!=cut.journal||fixedPending.get(cut.owner)!=this)throw new IOException("fixed mixed debt owner changed");
                if(!rescue.verifyFixedDebt(family,debt,cut.exact()))return;
                prepare();
                try{publish(now);}finally{close();}
            }catch(IOException|RuntimeException failure){
                var uncertain=new SaveWriteUncertain(part,failure);uncertainSave=uncertain;throw uncertain;
            }
        }
        @Override public void close()throws IOException{if(stage!=null){stage.close();stage=null;}}
    }

    public synchronized void retryOrdinaryFixedDue(long now,boolean force)throws IOException{
        if(fixedPending.isEmpty())return;
        active();requireKnownSave();
        for(var row:List.copyOf(fixedPending.values()))row.retry(now,force);
        if(force&&!fixedPending.isEmpty())throw new IOException("ordinary fixed save still pending",fixedPending.values().iterator().next().refusal);
    }

    private final class FixedMixedCut implements AutoCloseable {
        final List<FixedMixedRow<?>> rows=new ArrayList<>(6);
        List<WorldTimeFiles.PreparedFixedOrdinary<?>> stages(){
            var out=new ArrayList<WorldTimeFiles.PreparedFixedOrdinary<?>>();
            for(var row:rows)out.add(row.stage);return out;
        }
        void prepare()throws IOException{for(var row:rows)row.prepare();}
        void publish(SavePublication publication,long now)throws IOException{
            for(var row:rows){publication.part=row.part;row.publish(now);}
        }
        @Override public void close()throws IOException{
            IOException failure=null;
            for(var row:rows)try{row.close();}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }

    private FixedMixedCut captureFixedMixed()throws IOException{
        var result=new FixedMixedCut();
        // Same admitted ordinary fixed banks; world idle admission has
        // already excluded peers, managed paths and every spatial family.
        for(var dimension:List.of(OVERWORLD,END,NETHER)){
            var raid=ordinaryEmptyRaidOwners.get(dimension);if(raid==null||!raid.hasCheckpointWork())continue;
            var cut=raid.captureCheckpoint();if(cut==null)return null;
            result.rows.add(new FixedMixedRow<>(cut,SaveWriteUncertain.Part.EMPTY_RAIDS,()->{
                if(raid.disabled||!ordinaryEmptyRaidScope(dimension))throw new IOException("mixed raids owner changed");
                cut.require(raid,raid.acceptedOrdinal,raid.source);
            },receipt->raid.acceptCheckpoint(cut,receipt),raid.stagedWitness));
        }
        var trader=ordinaryTraderOwner;
        if(trader!=null&&trader.hasCheckpointWork()){
            var cut=trader.captureCheckpoint();if(cut==null)return null;
            result.rows.add(new FixedMixedRow<>(cut,SaveWriteUncertain.Part.TRADER_DATA,()->{
                if(trader.disabled||!ordinaryEmptyTraderScope())throw new IOException("mixed trader owner changed");
                cut.require(trader,trader.acceptedOrdinal,trader.source);
            },receipt->trader.acceptCheckpoint(cut,receipt),trader.stagedWitness));
        }
        var score=ordinaryInitialScoreOwner;
        if(score!=null&&score.hasCheckpointWork()){
            var cut=score.captureCheckpoint();if(cut==null)return null;
            result.rows.add(new FixedMixedRow<>(cut,SaveWriteUncertain.Part.SCOREBOARD,()->{
                if(!score.current())throw new IOException("mixed initial scoreboard owner changed");
                score.board.check();cut.require(score,score.acceptedOrdinal,score.source);
            },receipt->score.acceptCheckpoint(cut,receipt),score.stagedWitness));
        }
        var boss=ordinaryPlainBossOwner;
        if(boss!=null&&boss.hasCheckpointWork()){
            var cut=boss.captureCheckpoint();if(cut==null)return null;
            result.rows.add(new FixedMixedRow<>(cut,SaveWriteUncertain.Part.PLAIN_BOSS_DATA,()->{
                if(boss.disabled||!ordinaryEmptyTraderScope())throw new IOException("mixed boss owner changed");
                cut.require(boss,boss.acceptedOrdinal,boss.source);
            },receipt->boss.acceptCheckpoint(cut,receipt),boss.stagedWitness));
        }
        return result;
    }

    private boolean mixedPoiPublishing;
    private final class MixedPoiCut implements AutoCloseable{
        final List<String> dimensions=new ArrayList<>(3);
        final List<StockJournaledPoiCut.Prepared> cuts=new ArrayList<>(3);
        final int timestamp;
        StockActivePoiTerrainCut terrainSources;
        MixedPoiCut(int timestamp){this.timestamp=timestamp;}
        List<StockJournaledPoiCut.Ready> ready(){return cuts.stream().map(StockJournaledPoiCut.Prepared::ready).toList();}
        boolean current(){
            for(var entry:pendingStockPois.entrySet()){
                if(entry.getValue().isEmpty())continue;
                int index=dimensions.indexOf(entry.getKey());
                if(index<0||entry.getValue().size()!=cuts.get(index).count())return false;
                for(var plan:cuts.get(index).plans())if(entry.getValue().get(plan.pos())!=plan)return false;
            }
            for(var dim:dimensions)if(pendingStockPois.get(dim)==null||pendingStockPois.get(dim).isEmpty())return false;
            if(portalPoiReaders!=0)return false;
            if(terrainSources!=null)try{terrainSources.verifyAll();}catch(IOException stale){return false;}
            return true;
        }
        void publish(List<StockWorldRescue.OrdinarySpatialReceipt> receipts)throws IOException{
            if(receipts.size()!=cuts.size()||mixedPoiPublishing)throw new IOException("mixed POI receipt ownership changed");
            mixedPoiPublishing=true;
            try{
                for(int index=0;index<cuts.size();index++){
                    var dimension=dimensions.get(index);
                    var plans=pendingStockPois.get(dimension);
                    poiWait=new PoiWait(dimension,plans.size());
                    cuts.get(index).publish(receipts.get(index),timestamp,SavedWorldStart.this::witnessOrdinaryRegionFence,
                            accepted->{
                                // A newer logical plan remains dirty, never
                                // acknowledged by an older physical receipt.
                                for(var plan:accepted)if(plans.get(plan.pos())==plan)plans.remove(plan.pos());
                            },terrainSources==null?null:terrainSources::verify);
                }
                close(); // verify/retire all held descriptors before metadata acceptance
            }finally{mixedPoiPublishing=false;poiWait=null;}
        }
        public void close()throws IOException{
            IOException failure=null;
            for(var cut:cuts)try{cut.close();}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(terrainSources!=null)try{terrainSources.close();}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }

    private MixedPoiCut captureMixedPoi()throws IOException{return captureMixedPoi(null);}
    private MixedPoiCut captureMixedPoi(MixedPlayerRoster roster)throws IOException{
        long timestamp=Clock.systemUTC().instant().getEpochSecond();
        if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid mixed POI timestamp");
        var result=new MixedPoiCut((int)timestamp);
        // No new POI writing authority. This route is only the existing
        // ordinary journaled repairs under the same exclusive owner.
        int count=0;long bytes=0;
        for(var entry:pendingStockPois.entrySet()){
            if(entry.getValue().isEmpty())continue;
            if(!Set.of(OVERWORLD,END,NETHER).contains(entry.getKey())||
                    !stockStorageOpened.contains(entry.getKey())||portalPoiReaders!=0||mixedPoiPublishing)return null;
            for(var plan:entry.getValue().values()){
                if(!plan.ordinaryCheckpoint()||plan.before()==null||plan.after()==null||
                        ++count>128||(bytes+=plan.before().length+(long)plan.after().length)>(8L<<20))return null; // raw + owned copies <= 16 MiB
            }
        }
        boolean retained=false;
        try{
            if(roster!=null){
                if(!roster.current(this))return null;
                var terrain=new LinkedHashMap<Path,List<StockPoiUpdates.Plan>>();
                for(var dim:List.of(OVERWORLD,END,NETHER)){
                    var plans=pendingStockPois.get(dim);if(plans==null||plans.isEmpty())continue;
                    terrain.put(root.resolve(dimensionPath(dim)+"/region"),List.copyOf(plans.values()));
                }
                result.terrainSources=StockActivePoiTerrainCut.prepare(terrain);
                if(result.terrainSources==null)return null;
            }
            for(var dim:List.of(OVERWORLD,END,NETHER)){
                var plans=pendingStockPois.get(dim);
                if(plans==null||plans.isEmpty())continue;
                String folder=dimensionPath(dim)+"/poi";
                final StockJournaledPoiCut.Prepared prepared;
                try{prepared=StockJournaledPoiCut.preparePrefix(root,root.resolve(folder),folder,
                        plans.values().iterator(),rescue,true);}
                catch(IOException refused){return null;}
                if(prepared==null)return null;
                result.dimensions.add(dim);result.cuts.add(prepared);
                // A single rejected suffix falls back before any append.
                // The scalar path still preserves its preceding prefix.
                if(prepared.count()!=plans.size()||result.terrainSources!=null&&
                        !result.terrainSources.disjoint(prepared.ready().identities()))return null;
            }
            retained=true;return result;
        }finally{if(!retained)result.close();}
    }

    /** Opaque physical result consumed once only by the actual live
     * owner which lent its captured before/after rows. */
    public static final class MixedEntityAccepted {
        private calcite.runtime.LiveItemEntities.MixedEntityImages owner;
        private final Map<ChunkPos,ItemEntityAnvil.Snapshot> saved;
        private MixedEntityAccepted(calcite.runtime.LiveItemEntities.MixedEntityImages owner,
                Map<ChunkPos,ItemEntityAnvil.Snapshot> saved){this.owner=owner;this.saved=saved;}
        public Map<ChunkPos,ItemEntityAnvil.Snapshot> consume(calcite.runtime.LiveItemEntities.MixedEntityImages expected)throws IOException{
            if(owner==null||owner!=expected)throw new IOException("foreign or reused mixed entity physical receipt");
            owner=null;return saved;
        }
    }
    private final class MixedEntityCut implements AutoCloseable{
        final calcite.runtime.TicketedStockWorld.MultiDimension.MixedEntitySelection selection;
        final List<calcite.runtime.LiveItemEntities.MixedEntityImages> images;
        final List<ItemEntityAnvil.PreparedMixed> prepared=new ArrayList<>(3);
        boolean begun,finished;
        MixedEntityCut(calcite.runtime.TicketedStockWorld.MultiDimension.MixedEntitySelection selection){
            this.selection=selection;images=selection.images();
        }
        boolean begin(){
            if(!selection.current(SavedWorldStart.this))return false;
            for(var image:images)if(!image.begin()){for(var earlier:images)earlier.refuse(null);return false;}
            begun=true;return true;
        }
        void publish(List<StockWorldRescue.OrdinaryEntityReceipt> receipts)throws IOException{
            if(!begun||finished||receipts.size()!=prepared.size())throw new IOException("mixed entity receipts changed");
            for(int i=0;i<prepared.size();i++){
                var stage=prepared.get(i);var image=images.get(i);
                var result=stage.publish(receipts.get(i),()->{if(stockEntityCheckpointWriteWitness!=null)stockEntityCheckpointWriteWitness.run();});
                image.accept(new MixedEntityAccepted(image,stage.accept(result)));
            }
            finished=true;
        }
        void refuse(Throwable failure){if(begun&&!finished){for(var image:images)image.refuse(failure);finished=true;}}
        @Override public void close()throws IOException{
            IOException failure=null;
            for(var stage:prepared)try{stage.close();}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }
    private MixedEntityCut captureMixedEntity(calcite.runtime.TicketedStockWorld.MultiDimension.MixedEntitySelection selection)throws IOException{
        if(selection==null||!selection.current(this)||selection.images().size()>3)return null;
        var selected=selection.images();
        var cut=new MixedEntityCut(selection);boolean retained=false;int count=0;long bytes=0;
        long timestamp=Clock.systemUTC().instant().getEpochSecond();
        if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid mixed entity timestamp");
        var dimensions=new HashSet<String>();
        try{
            for(var image:selected){
                var dim=image.dimension();var store=stockEntityStores.get(dim);
                if(!Set.of(OVERWORLD,END,NETHER).contains(dim)||!dimensions.add(dim)||
                        !stockStorageOpened.contains(dim)||store==null||!image.owns(store)||!image.current()||
                        (count+=image.before().size())>16)return null;
                final ItemEntityAnvil.PreparedMixed ready;
                try{ready=store.prepareMixed(store.capture(image.before(),image.after(),(int)timestamp),root);}
                catch(IOException refused){return null;}
                if(ready==null)return null;cut.prepared.add(ready);
                if((bytes+=ready.heldBytes())>(16L<<20))return null;
            }
            retained=true;return cut;
        }finally{if(!retained)cut.close();}
    }

    private final class MixedTerrainCut implements AutoCloseable{
        final calcite.runtime.TicketedStockWorld.MultiDimension.MixedTerrainSelection selection;
        final Map<String,StockTerrainStage> stages;
        final StockTerrainPeriodicCut cut;
        final StockTerrainPeriodicCut.PreparedMixed prepared;
        final int timestamp;
        final Thread owner=Thread.currentThread();
        boolean begun,finished;
        MixedTerrainCut(calcite.runtime.TicketedStockWorld.MultiDimension.MixedTerrainSelection selection,
                Map<String,StockTerrainStage> stages,StockTerrainPeriodicCut cut,StockTerrainPeriodicCut.PreparedMixed prepared,int timestamp){
            this.selection=selection;this.stages=stages;this.cut=cut;this.prepared=prepared;this.timestamp=timestamp;
        }
        List<StockTerrainPeriodicCut.MixedReady> ready(){return prepared==null?List.of():prepared.ready();}
        boolean begin(){
            if(stockMixedTerrain!=null||!selection.activate(SavedWorldStart.this))return false;
            for(var stage:stages.values())stage.mixedOwner=this;
            if(cut!=null)stockMixedTerrain=this;
            begun=true;return true;
        }
        void publish(List<StockWorldRescue.OrdinarySpatialReceipt> receipts)throws IOException{
            if(!begun||finished)throw new IOException("mixed terrain owner not activated");
            Throwable failure=null;
            try{if(prepared!=null)prepared.publish(receipts,timestamp,stockTerrainCheckpointWriteWitness,
                    SavedWorldStart.this::witnessOrdinaryRegionFence,
                    lost->uncertainSave=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,lost));}
            catch(IOException|RuntimeException|Error changed){failure=changed;}
            Set<TicketedStockChunks.Storage.SaveRequest> accepted=cut==null?Set.of():cut.accepted();
            for(var stage:stages.values()){
                var local=new LinkedHashSet<TicketedStockChunks.Storage.SaveRequest>();
                for(var row:stage.source.rows())if(accepted.contains(row.request()))local.add(row.request());
                stage.result=new TicketedStockChunks.Storage.PeriodicResult(Set.copyOf(local),failure);
            }
            try{selection.collect();}
            catch(IOException|RuntimeException|Error lost){if(failure==null)failure=lost;else if(failure!=lost)failure.addSuppressed(lost);}
            finally{finished=true;if(stockMixedTerrain==this)stockMixedTerrain=null;}
            if(failure instanceof IOException e)throw e;if(failure instanceof RuntimeException e)throw e;if(failure instanceof Error e)throw e;
        }
        void refuse(){
            if(begun&&!finished){
                try{selection.discard();for(var stage:stages.values())stage.mixedOwner=null;}
                finally{if(cut!=null)cut.releaseAll();if(stockMixedTerrain==this)stockMixedTerrain=null;finished=true;}
            }
        }
        @Override public void close()throws IOException{if(prepared!=null)prepared.close();}
    }
    private MixedTerrainCut captureMixedTerrain(calcite.runtime.TicketedStockWorld.MultiDimension.MixedTerrainSelection selection)throws IOException{
        if(selection==null||!selection.current(this))return null;
        var receipts=selection.receipts();var stages=new LinkedHashMap<String,StockTerrainStage>();
        if(receipts.isEmpty())return new MixedTerrainCut(selection,stages,null,null,0);
        if(receipts.size()>3||!canStageStockMixedTerrain(selection.roster()))return null;
        int rows=0;long bytes=0;
        for(var receipt:receipts){
            if(!(receipt instanceof StockTerrainStage stage)||!stage.namedMixed||stage.world!=this||stage.roster!=selection.roster()||
                    stage.owner!=Thread.currentThread()||stage.mixedOwner!=null||stage.result!=null||stage.finished||
                    stages.putIfAbsent(stage.source.dimension(),stage)!=null||
                    (rows+=stage.rowCount())>TicketedStockChunks.Storage.PERIODIC_ROW_LIMIT||
                    (bytes+=stage.heldBytes())>TicketedStockChunks.Storage.PERIODIC_HELD_LIMIT)return null;
            try{stage.lease.verify();}catch(IOException stale){return null;}
        }
        var cut=StockTerrainPeriodicCut.capture(root,stages.values().stream().map(stage->stage.source).toList());
        if(cut==null)return null;
        long timestamp=Clock.systemUTC().instant().getEpochSecond();
        if(timestamp<0||timestamp>0xffff_ffffL)throw new IOException("invalid mixed terrain timestamp");
        final StockTerrainPeriodicCut.PreparedMixed prepared;
        try{prepared=cut.prepareMixed(rescue,capturedRescueTick(),rescue.captureTerrainGeneration(),dimension->{
            var stage=stages.get(dimension);
            if(stage==null)throw new IOException("foreign mixed terrain dimension");
            stage.lease.verify();
        },stockTerrainCheckpointEncodeWitness);}
        catch(IOException refused){return null;}
        return prepared==null?null:new MixedTerrainCut(selection,stages,cut,prepared,(int)timestamp);
    }

    /** A synchronous tick-owner handoff: only the named ordinary peer-free
     * stock level plus the complete current set of selected ancillary rows.
     * Other deferred families and unnamed metadata bases keep the old path. */
    public synchronized boolean checkpointOrdinaryLevelAndAncillary(StockClockSave clock,long gameTime,
            WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,
            Map<String,PreparedWorldBorder.Settings> borders,StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches,long now,
            calcite.runtime.TicketedStockWorld.MultiDimension.MixedEntitySelection selectedEntities,
            calcite.runtime.TicketedStockWorld.MultiDimension.MixedTerrainSelection selectedTerrain)throws IOException{
        if(selectedEntities==null||!selectedEntities.forRoster(null)||selectedTerrain==null||selectedTerrain.roster()!=null||
                clock!=stockClockSave||!ordinaryAncillaryReadyScope(schedule,sequences,watches)||!clock.levelRetryEnabled
                ||!ordinaryMixedMapsIdle()||mixedPoiPublishing||stockRegionInbox.diagnostic().total()!=0||
                !rescue.ordinaryOwedFamilies().isEmpty())return false;
        var pois=captureMixedPoi();if(pois==null)return false;
        try(pois;var entities=captureMixedEntity(selectedEntities);var terrain=captureMixedTerrain(selectedTerrain)){
            if(entities==null||terrain==null)return false;
            var fixed=captureFixedMixed();if(fixed==null)return false;
            var ancillary=captureOrdinaryAncillaryReady(schedule,sequences,watches,fixed.rows.isEmpty()&&pois.cuts.isEmpty()&&entities.prepared.isEmpty()&&terrain.stages.isEmpty()?2:0);
            if(ancillary==null)return false;
            clock.requireStage(clocks,weather,borders,false);
            var metadata=clock.captureMetadata(gameTime,clocks,lastPlayed,difficulty,weather,borders,false);
            var publication=new SavePublication();
            try(fixed;var ready=new OrdinaryAncillaryReadyCut();var plan=metadata.bytes.prepare()){
                if(!plan.levelRetryEligible()&&!plan.pendingClockRulesEligible())return false;
                for(var file:ancillary.files)
                    if(!ready.add(WorldTimeFiles.OrdinaryReadySavedData.prepare(file.candidate())))return false;
                fixed.prepare();
                var images=plan.journalImages();var fixedStages=fixed.stages();
                var poiReady=pois.ready();
                var receiptBox=new StockWorldRescue.OrdinaryMixedReceipts[1];
                plan.seal(ignored->{
                    if(!pois.current())return; // original owner selection changed before append
                    receiptBox[0]=rescue.ordinaryMixedImages(images,ready.rows,fixedStages,poiReady,terrain.ready(),entities.prepared,metadata.savedTick,()->{
                        if(!entities.begin())return false;
                        if(!terrain.begin()){entities.refuse(null);return false;}
                        publication.part=SaveWriteUncertain.Part.WORLD_TIME;return true;
                    });
                });
                if(publication.part==null)return false; // no complete frame admitted; original scalar route
                var snapshot=metadata.snapshot;
                var receipt=clock.new Checkpoint(gameTime,plan,snapshot.clocks,snapshot.weather,snapshot.borders,snapshot.rules,
                        snapshot.difficulty,true,null,null,null,null,null,null,true);
                clock.inFlight=receipt;clock.captureOrdinal++;ancillary.consumed=true;
                try(receipt){
                    // The level receipt remains in flight (journal cannot
                    // retire) until every already-handed POI region is forced.
                    try{publication.part=SaveWriteUncertain.Part.POI;pois.publish(receiptBox[0].pois());}
                    catch(IOException|RuntimeException failure){
                        var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.POI,failure);
                        uncertainSave=uncertain;throw uncertain;
                    }
                    try{publication.part=SaveWriteUncertain.Part.TERRAIN;terrain.publish(receiptBox[0].terrain());}
                    catch(IOException|RuntimeException failure){
                        var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.TERRAIN,failure);
                        uncertainSave=uncertain;throw uncertain;
                    }
                    try{publication.part=SaveWriteUncertain.Part.ENTITIES;entities.publish(receiptBox[0].entities());}
                    catch(IOException|RuntimeException failure){
                        var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.ENTITIES,failure);
                        uncertainSave=uncertain;throw uncertain;
                    }
                    publication.part=SaveWriteUncertain.Part.WORLD_TIME;receipt.publish();
                }
                // Any known deferred level now has named custody; siblings
                // still use exactly the previous independent typed receipts.
                ancillary.acceptRows(ready,publication,now);
                fixed.publish(publication,now);
                return true;
            }catch(IOException|RuntimeException failure){
                if(publication.part!=null&&uncertainSave==null)uncertainSave=new SaveWriteUncertain(publication.part,failure);
                terrain.refuse();entities.refuse(publication.part==null?null:failure);
                if(publication.part==null)throw failure;
                throw uncertainSave;
            }catch(Error fatal){
                if(publication.part!=null&&uncertainSave==null)uncertainSave=new SaveWriteUncertain(publication.part,fatal);
                terrain.refuse();entities.refuse(publication.part==null?null:fatal);
                throw fatal;
            }
        }
    }

    /** A current saved player and the already-registered stock ticket
     * owner. No arbitrary player IDs or paths can construct this proof. */
    public record MixedRosterMember(int entity,String dimension,Vec3 position,boolean holds){}
    private boolean mixedRosterScope(MixedPlayerRoster roster){
        synchronized(playerSessions){
            return roster==null?playerSessions.isEmpty()&&pendingPlayerSaves.isEmpty()&&pendingReconnects.isEmpty()&&
                    failedPlayerSessions.isEmpty()&&failedPlayerMigrations.isEmpty():roster.current(this);
        }
    }
    public synchronized boolean ordinaryRosterAncillaryWork(StockFunctionSchedule schedule,StockRandomSequenceSave sequences,
            StockStopwatchSave watches){
        return ordinaryScheduleOwner==schedule&&ordinaryRandomSequenceOwner==sequences&&ordinaryStopwatchOwner==watches&&
                (schedule.events.dirty()||sequences.accessed&&sequences.values.dirty()||watches.watches.needsSave());
    }
    private boolean mixedFixedIdle(){
        // These fixed source owners are genuinely peer-free. Do not let
        // the selected active roster borrow their authority.
        return (ordinaryTraderOwner==null||!ordinaryTraderOwner.hasCheckpointWork())&&
                (ordinaryInitialScoreOwner==null||!ordinaryInitialScoreOwner.hasCheckpointWork())&&
                (ordinaryPlainBossOwner==null||!ordinaryPlainBossOwner.hasCheckpointWork())&&
                ordinaryEmptyRaidOwners.values().stream().noneMatch(StockEmptyRaidSave::hasCheckpointWork);
    }
    private boolean mixedRosterBase()throws IOException{
        active();requireKnownSave();
        return rescue!=null&&coalesceOrdinaryRegionSync&&ticketedBootstrap&&(firstLevel==null||firstLevel.ready)&&
                !lock.isShared()&&!editableContinuity&&level.initialized()&&bootConstruction==null&&!bootConstructionFailed&&
                managedRuntime==null&&managedPlayerSource==null&&managedProviderQueue==null&&!declaredRegistryPresent&&
                declaredBlockStorage==null&&voidFrontier==null&&dataPacks.enabled().equals(List.of("vanilla"))&&!dataPacks.hasWorldChanges()&&
                stockClockSave!=null&&stockClockSave.levelRetryEnabled&&stockClockSave.inFlight==null&&
                ordinarySavedDataPending()==null&&ordinaryMixedMapsIdle()&&mixedFixedIdle()&&!mixedPoiPublishing&&
                stockRegionInbox.diagnostic().total()==0&&stockMixedTerrain==null&&portalPoiReaders==0&&
                rescue.ordinaryOwedFamilies().isEmpty()&&rescue.ordinaryReadySavedData();
    }
    private OrdinaryPlayerSaveCut prepareMixedPlayer(PendingPlayerSave family,long tick)throws IOException{
        var owner=family.owner;var snapshot=family.checkpoint;var id=owner.verified.profile().id();
        if(snapshot.statistics!=null&&!Files.isDirectory(root.resolve("players/stats"),NOFOLLOW_LINKS)||
                snapshot.advancements!=null&&!Files.isDirectory(root.resolve("players/advancements"),NOFOLLOW_LINKS))return null;
        var writer=new PlayerSaveFiles(directory("players/data",true),Clock.systemUTC());
        var prior=owner.checkpointSource;
        if(prior==null){
            var original=writer.captureCheckpoint(id);
            if(!owner.prepared.original.map(PlayerSaveFiles.Loaded::data).equals(original.current()))return null;
            prior=original.source();
        }
        var stats=snapshot.statistics==null?null:new PlayerStatisticsFiles(root).prepareSnapshot(id,snapshot.statistics);
        var progress=snapshot.advancements==null?null:new PlayerProgressFiles(root).prepareAdvancementsSnapshot(id,snapshot.advancements);
        return OrdinaryPlayerSaveCut.capture(root,id,writer,prior,snapshot.data,stats,progress,tick,rescue,false);
    }
    private static <T> T awaitMixed(java.util.concurrent.CompletableFuture<T> future)throws IOException{
        boolean interrupted=false;
        try{
            for(;;)try{return future.get();}
            catch(InterruptedException wait){interrupted=true;}
            catch(java.util.concurrent.ExecutionException failed){
                var cause=failed.getCause();
                if(cause instanceof IOException e)throw e;if(cause instanceof RuntimeException e)throw e;
                if(cause instanceof Error e)throw e;throw new IOException("mixed roster storage lane failed",cause);
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
    /** The ordered player storage lane holds the actual prepared before
     * images until the tick owner has sealed and appended the common cut.
     * The same lane publishes those exact stages. The tick never waits
     * while holding the world monitor, and no later lane task overtakes it. */
    public final class MixedPlayerRoster implements AutoCloseable{
        private final Thread tickOwner=Thread.currentThread();
        private final long tick=capturedRescueTick();
        private final StockWorldRescue journal=rescue;
        private final List<PendingPlayerSave> families;
        private final List<OrdinaryPlayerSaveCut> cuts=new ArrayList<>();
        private final List<OrdinaryPlayerSaveCut.PreparedMixed> stages=new ArrayList<>();
        private final Set<PendingPlayerSave> accepted=new HashSet<>();
        private final java.util.concurrent.CompletableFuture<Boolean> ready=new java.util.concurrent.CompletableFuture<>();
        private final java.util.concurrent.CompletableFuture<List<StockWorldRescue.OrdinaryPlayerReceipt>> decision=new java.util.concurrent.CompletableFuture<>();
        private final java.util.concurrent.CompletableFuture<Void> finished=new java.util.concurrent.CompletableFuture<>();
        private boolean attempted,closed;
        private MixedPlayerRoster(List<PendingPlayerSave> families){this.families=List.copyOf(families);}
        public int size(){return families.size();}
        public List<MixedRosterMember> members(String dimension){
            if(Thread.currentThread()!=tickOwner)throw new IllegalStateException("foreign mixed roster reader");
            return families.stream().map(f->f.checkpoint.rosterMember).filter(m->m.dimension().equals(dimension)).toList();
        }
        public boolean current(SavedWorldStart expected){
            return expected==SavedWorldStart.this&&Thread.currentThread()==tickOwner&&!closed&&ready.getNow(false)&&currentLeases(true);
        }
        private boolean currentLeases(boolean writing){
            synchronized(playerSessions){
                if(closed||SavedWorldStart.this.closed||!lock.isValid()||lock.isShared()||closingPlayerWrites||uncertainSave!=null||
                        journal!=rescue||journal.failure()!=null||playerSessions.size()!=families.size()||pendingPlayerSaves.size()!=families.size()||
                        !pendingReconnects.isEmpty()||!failedPlayerSessions.isEmpty()||!failedPlayerMigrations.isEmpty())return false;
                for(var family:families){
                    var queued=pendingPlayerSaves.get(family.owner.verified.profile().id());
                    if(!currentMixedPlayer(family.owner,family.checkpoint,false)||family.tick!=tick||queued==null||
                            queued.size()!=1||queued.getFirst()!=family||family.writing!=writing)return false;
                }
                return true;
            }
        }
        private List<OrdinaryPlayerSaveCut.JournalReady> journalReady(){return stages.stream().map(OrdinaryPlayerSaveCut.PreparedMixed::ready).toList();}
        private void runLane(){
            Throwable failure=null;boolean complete=false;
            try{
                synchronized(SavedWorldStart.this){
                    if(!mixedRosterBase()||capturedRescueTick()!=tick||!currentLeases(false))return;
                    for(var family:families)beginPendingPlayer(family);
                    for(var family:families){
                        var cut=prepareMixedPlayer(family,tick);if(cut==null)return;
                        stages.add(cut.prepareMixed());cuts.add(cut);
                    }
                    complete=true;
                }
                ready.complete(true);
                var receipts=awaitMixed(decision);
                if(receipts==null)return; // refused before append, or caller fenced after attempt
                if(receipts.size()!=families.size()||!currentLeases(true))throw new IOException("mixed roster durable receipts/leases changed");
                for(int i=0;i<families.size();i++){
                    var family=families.get(i);
                    if(!currentLeases(true))throw new IOException("mixed roster player changed after append");
                    var result=stages.get(i).publish(receipts.get(i),()->{if(mixedPlayerPrimaryWitness!=null)mixedPlayerPrimaryWitness.begin();});
                    family.owner.checkpointSource=result.accept(cuts.get(i));accepted.add(family);
                }
            }catch(IOException refused){if(complete)failure=refused;}
            catch(RuntimeException|Error fatal){failure=fatal;}
            finally{
                for(var stage:stages)try{stage.close();}catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
                if(failure==null){ready.complete(false);finished.complete(null);}
                else{ready.completeExceptionally(failure);finished.completeExceptionally(failure);}
            }
        }
        private void publish(List<StockWorldRescue.OrdinaryPlayerReceipt> receipts)throws IOException{
            if(Thread.holdsLock(SavedWorldStart.this)||!attempted||!decision.complete(receipts))throw new IOException("mixed roster physical handoff unavailable");
            awaitMixed(finished);
        }
        @Override public void close()throws IOException{
            if(Thread.currentThread()!=tickOwner||Thread.holdsLock(SavedWorldStart.this))throw new IOException("foreign mixed roster closer");
            if(closed)return;
            decision.complete(null);
            try{awaitMixed(finished);}
            finally{
                synchronized(SavedWorldStart.this){
                    synchronized(playerSessions){
                        if(!attempted)rollbackMixedPlayers(families);
                        else for(var family:families){
                            if(!accepted.contains(family)){
                                family.owner.checkpointFailed=true;failedPlayerSessions.add(family.owner.verified.profile().id());
                            }
                            retirePendingPlayer(family);
                        }
                        closed=true;
                    }
                }
            }
        }
    }
    public MixedPlayerRoster beginOrdinaryMixedRoster(List<PlayerCheckpoint> snapshots,java.util.concurrent.ExecutorService lane)throws IOException{
        if(snapshots==null||snapshots.isEmpty()||snapshots.size()>16||lane==null||Thread.holdsLock(this))return null;
        final MixedPlayerRoster roster;
        synchronized(this){
            if(!mixedRosterBase())return null;
            var families=new ArrayList<PendingPlayerSave>(snapshots.size());
            synchronized(playerSessions){
                if(closingPlayerWrites||playerSessions.size()!=snapshots.size()||!pendingPlayerSaves.isEmpty()||
                        !pendingReconnects.isEmpty()||!failedPlayerSessions.isEmpty()||!failedPlayerMigrations.isEmpty())return null;
                var ids=new HashSet<UUID>();var entities=new HashSet<Integer>();
                for(var snapshot:snapshots){
                    if(snapshot.handed||snapshot.savedTick!=capturedRescueTick()||
                            !ids.add(snapshot.owner.verified.profile().id())||!entities.add(snapshot.rosterMember.entity())||
                            !Set.of(OVERWORLD,END,NETHER).contains(snapshot.rosterMember.dimension())||
                            !currentMixedPlayer(snapshot.owner,snapshot,true))return null;
                }
                try{for(var snapshot:snapshots)families.add(registerPendingPlayer(snapshot.owner,lane,snapshot,null,snapshot.statistics,snapshot.advancements));}
                catch(IOException|RuntimeException refused){rollbackMixedPlayers(families);throw refused;}
                roster=new MixedPlayerRoster(families);
            }
        }
        try{lane.execute(roster::runLane);}
        catch(java.util.concurrent.RejectedExecutionException refused){rollbackMixedPlayers(roster.families);throw refused;}
        boolean retained=false;
        try{if(!awaitMixed(roster.ready))return null;retained=true;return roster;}
        finally{if(!retained)roster.close();}
    }

    /** All genuine spatial owner descriptors remain on the tick thread.
     * Only held player-file stages move through the already ordered lane. */
    private final class RosterWorldCut implements AutoCloseable{
        final MixedPlayerRoster roster;final SavePublication publication=new SavePublication();
        MixedPoiCut pois;MixedEntityCut entities;MixedTerrainCut terrain;
        OrdinaryAncillaryCapture ancillary;OrdinaryAncillaryReadyCut ready;
        WorldTimeFiles.StockPlan plan;StockClockSave.Checkpoint levelReceipt;
        StockWorldRescue.OrdinaryMixedReceipts receipts;
        RosterWorldCut(MixedPlayerRoster roster){this.roster=roster;}
        boolean seal(StockClockSave clock,long gameTime,WorldClockBanks clocks,long lastPlayed,
                PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,Map<String,PreparedWorldBorder.Settings> borders,
                StockFunctionSchedule schedule,StockRandomSequenceSave sequences,StockStopwatchSave watches,
                calcite.runtime.TicketedStockWorld.MultiDimension.MixedEntitySelection selectedEntities,
                calcite.runtime.TicketedStockWorld.MultiDimension.MixedTerrainSelection selectedTerrain)throws IOException{
            synchronized(SavedWorldStart.this){
                if(!roster.current(SavedWorldStart.this)||roster.tick!=capturedRescueTick()||!mixedRosterBase()||
                        clock!=stockClockSave||!ordinaryAncillaryReadyScope(schedule,sequences,watches,roster)||
                        selectedEntities==null||!selectedEntities.forRoster(roster)||selectedTerrain==null||selectedTerrain.roster()!=roster)return false;
                pois=captureMixedPoi(roster);if(pois==null)return false;
                entities=captureMixedEntity(selectedEntities);if(entities==null)return false;
                terrain=captureMixedTerrain(selectedTerrain);if(terrain==null)return false;
                ancillary=captureOrdinaryAncillaryReady(schedule,sequences,watches,0,roster);
                if(ancillary==null||ancillary.files.isEmpty()&&pois.cuts.isEmpty()&&entities.prepared.isEmpty()&&terrain.stages.isEmpty())return false;
                clock.requireStage(clocks,weather,borders,false);
                var metadata=clock.captureMetadata(gameTime,clocks,lastPlayed,difficulty,weather,borders,false);
                ready=new OrdinaryAncillaryReadyCut();plan=metadata.bytes.prepare();
                if(!plan.levelRetryEligible()&&!plan.pendingClockRulesEligible())return false;
                for(var file:ancillary.files)if(!ready.add(WorldTimeFiles.OrdinaryReadySavedData.prepare(file.candidate())))return false;
                var images=plan.journalImages();var poiReady=pois.ready();var terrainReady=terrain.ready();
                // Read-only repair sources cannot alias any writable
                // sidecar. Same terrain region only for a distinct slot.
                if(pois.terrainSources!=null){
                    for(var entity:entities.prepared)if(!pois.terrainSources.disjoint(entity.identities()))return false;
                    for(var row:terrainReady)if(!pois.terrainSources.compatible(row))return false;
                }
                plan.seal(ignored->{
                    if(!roster.current(SavedWorldStart.this)||!pois.current()||!mixedFixedIdle())return;
                    receipts=rescue.ordinaryMixedImages(images,ready.rows,List.of(),poiReady,terrainReady,entities.prepared,roster.journalReady(),metadata.savedTick,()->{
                        if(!roster.current(SavedWorldStart.this)||!entities.begin())return false;
                        if(!terrain.begin()){entities.refuse(null);return false;}
                        publication.part=SaveWriteUncertain.Part.PLAYER;roster.attempted=true;return true;
                    });
                });
                if(publication.part==null)return false;
                if(receipts==null)throw new IOException("missing mixed player/world durable receipts");
                var snap=metadata.snapshot;
                levelReceipt=clock.new Checkpoint(gameTime,plan,snap.clocks,snap.weather,snap.borders,snap.rules,snap.difficulty,
                        true,null,null,null,null,null,null,true);
                levelReceipt.mixedEpoch=receipts.epoch();
                clock.inFlight=levelReceipt;clock.captureOrdinal++;ancillary.consumed=true;return true;
            }
        }
        void publish(long now)throws IOException{
            // Release the world monitor during the already ordered physical
            // player writes. In-flight level, pending player roster and
            // activated spatial receipts prevent pruning/other publication.
            roster.publish(receipts.players());
            synchronized(SavedWorldStart.this){
                if(!roster.current(SavedWorldStart.this))throw new IOException("mixed player roster changed before spatial receipts");
                var epoch=receipts.epoch();
                rescue.acceptMixedFamily(epoch,StockWorldRescue.MixedFamily.PLAYER);
                publication.part=SaveWriteUncertain.Part.POI;pois.publish(receipts.pois());
                rescue.acceptMixedFamily(epoch,StockWorldRescue.MixedFamily.POI);
                publication.part=SaveWriteUncertain.Part.TERRAIN;terrain.publish(receipts.terrain());
                rescue.acceptMixedFamily(epoch,StockWorldRescue.MixedFamily.TERRAIN);
                publication.part=SaveWriteUncertain.Part.ENTITIES;entities.publish(receipts.entities());
                rescue.acceptMixedFamily(epoch,StockWorldRescue.MixedFamily.ENTITIES);
                publication.part=SaveWriteUncertain.Part.WORLD_TIME;levelReceipt.publish();
                rescue.acceptMixedFamily(epoch,StockWorldRescue.MixedFamily.LEVEL);
                ancillary.acceptRows(ready,publication,now,epoch);
                rescue.acceptMixedFamily(epoch,StockWorldRescue.MixedFamily.ANCILLARY);
                publication.part=SaveWriteUncertain.Part.WORLD_TIME;
                rescue.finishMixedEpoch(epoch);
            }
        }
        void refuse(Throwable failure){
            synchronized(SavedWorldStart.this){
                if(publication.part!=null&&uncertainSave==null)uncertainSave=new SaveWriteUncertain(publication.part,failure);
                if(terrain!=null)terrain.refuse();
                if(entities!=null)entities.refuse(publication.part==null?null:failure);
            }
        }
        @Override public void close()throws IOException{
            synchronized(SavedWorldStart.this){
                IOException failure=null;
                for(AutoCloseable stage:new AutoCloseable[]{levelReceipt,plan,ready,terrain,entities,pois})if(stage!=null)
                    try{stage.close();}catch(Exception next){
                        var io=next instanceof IOException e?e:new IOException("mixed roster stage close failed",next);
                        if(failure==null)failure=io;else failure.addSuppressed(io);
                    }
                if(failure!=null){
                    if(publication.part!=null&&uncertainSave==null)uncertainSave=new SaveWriteUncertain(publication.part,failure);
                    throw failure;
                }
            }
        }
    }
    public boolean checkpointOrdinaryMixedRosterWorld(MixedPlayerRoster roster,StockClockSave clock,long gameTime,
            WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty,SavedWorldWeather.Banks weather,
            Map<String,PreparedWorldBorder.Settings> borders,StockFunctionSchedule schedule,StockRandomSequenceSave sequences,
            StockStopwatchSave watches,long now,calcite.runtime.TicketedStockWorld.MultiDimension.MixedEntitySelection selectedEntities,
            calcite.runtime.TicketedStockWorld.MultiDimension.MixedTerrainSelection selectedTerrain)throws IOException{
        if(roster==null||Thread.holdsLock(this))return false;
        try(var cut=new RosterWorldCut(roster)){
            try{
                if(!cut.seal(clock,gameTime,clocks,lastPlayed,difficulty,weather,borders,schedule,sequences,watches,selectedEntities,selectedTerrain))return false;
                cut.publish(now);return true;
            }catch(IOException|RuntimeException failure){
                cut.refuse(failure);if(cut.publication.part==null)throw failure;throw uncertainSave;
            }catch(Error fatal){cut.refuse(fatal);throw fatal;}
        }
    }

    /** Separate current-roster named local player cut. The peer-free
     * fixed/POI/terrain/entity/ancillary owners keep all their original
     * gates. This cut may be selected only with those owners idle. */
    private boolean ordinaryMixedPlayerScope(StockClockSave clock,StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches)throws IOException{
        active();requireKnownSave();
        if(!coalesceOrdinaryRegionSync||rescue==null||lock.isShared()||editableContinuity||!level.initialized()||
                managedRuntime!=null||managedPlayerSource!=null||managedProviderQueue!=null||declaredRegistryPresent||
                declaredBlockStorage!=null||voidFrontier!=null||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla"))||
                clock!=stockClockSave||!clock.levelRetryEnabled||clock.inFlight!=null||ordinarySavedDataPending()!=null||
                ordinaryScheduleOwner!=schedule||ordinaryRandomSequenceOwner!=sequences||ordinaryStopwatchOwner!=watches||
                schedule.events.dirty()||sequences.accessed&&sequences.values.dirty()||watches.watches.needsSave()||
                stockEntityCheckpoint!=null||stockTerrainCheckpoint!=null||stockMixedTerrain!=null||stockPoiCheckpoint!=null||
                stockSavedDataCheckpoint!=null||!stagedStockRegions.isEmpty()||!awaitingStockRegionResults.isEmpty()||
                stockRegionInbox.diagnostic().total()!=0||!ordinaryTerrainSidecarsIdle()||portalPoiReaders!=0||
                ordinaryTraderOwner!=null&&ordinaryTraderOwner.hasCheckpointWork()||
                ordinaryInitialScoreOwner!=null&&ordinaryInitialScoreOwner.hasCheckpointWork()||
                ordinaryPlainBossOwner!=null&&ordinaryPlainBossOwner.hasCheckpointWork()||
                ordinaryEmptyRaidOwners.values().stream().anyMatch(StockEmptyRaidSave::hasCheckpointWork))return false;
        return rescue.ordinaryReadySavedData();
    }
    private boolean currentMixedPlayer(PlayerSession session,PlayerCheckpoint snapshot,boolean tickOwner){
        return snapshot.owner==session&&playerSessions.get(session.verified.profile().id())==session&&
                session.phase.get()==PlayerSessionPhase.LIVE&&!session.editing&&!session.checkpointFailed&&
                session.prepared!=null&&session.orbSection==null&&session.coupledGuestPrimary==null&&
                (!tickOwner||session.prepared.coordinator.get()==Thread.currentThread())&&
                session.prepared.original.isPresent()&&session.prepared.original.orElseThrow().from()==PlayerSaveFiles.From.CURRENT;
    }
    private void rollbackMixedPlayers(List<PendingPlayerSave> families)throws IOException{
        synchronized(playerSessions){
            boolean stale=false;
            for(var family:families){
                var id=family.owner.verified.profile().id();
                var queued=pendingPlayerSaves.get(id);
                if(queued==null||!queued.contains(family)){stale=true;continue;}
                if(queued.size()!=1||!currentMixedPlayer(family.owner,family.checkpoint,false))stale=true;
                retirePendingPlayer(family);family.checkpoint.handed=false;
            }
            if(stale)throw new IOException("mixed player reservation changed before scalar fallback");
        }
    }

    private PlayerSaveFiles.CheckpointBegin mixedPlayerPrimaryWitness;
    synchronized void observeMixedPlayerPrimary(PlayerSaveFiles.CheckpointBegin witness)throws IOException{
        active();requireKnownSave();
        if(mixedPlayerPrimaryWitness!=null)throw new IOException("mixed player witness already bound");
        mixedPlayerPrimaryWitness=Objects.requireNonNull(witness);
    }

    public boolean checkpointOrdinaryPlayersAndLevel(List<PlayerCheckpoint> snapshots,java.util.concurrent.ExecutorService lane,
            StockClockSave clock,long gameTime,WorldClockBanks clocks,long lastPlayed,PlayJoinPackets.Difficulty difficulty,
            SavedWorldWeather.Banks weather,Map<String,PreparedWorldBorder.Settings> borders,StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches)throws IOException{
        if(snapshots==null||snapshots.isEmpty()||snapshots.size()>16||lane==null)return false;
        final StockClockSave.MetadataCapture metadata;
        final var families=new ArrayList<PendingPlayerSave>(snapshots.size());
        synchronized(this){
            if(!ordinaryMixedPlayerScope(clock,schedule,sequences,watches))return false;
            clock.requireStage(clocks,weather,borders,false);
            metadata=clock.captureMetadata(gameTime,clocks,lastPlayed,difficulty,weather,borders,false);
            try{metadata.bytes.bindDeferred(root);}catch(IOException unsupported){return false;}
            synchronized(playerSessions){
                if(closingPlayerWrites||!pendingPlayerSaves.isEmpty()||!pendingReconnects.isEmpty()||
                        !failedPlayerSessions.isEmpty()||!failedPlayerMigrations.isEmpty()||playerSessions.size()!=snapshots.size())return false;
                var ids=new HashSet<UUID>();
                for(var snapshot:snapshots){
                    var session=snapshot.owner;
                    if(snapshot.handed||!ids.add(session.verified.profile().id())||snapshot.savedTick!=metadata.savedTick||
                            !currentMixedPlayer(session,snapshot,true))return false;
                }
                try{for(var snapshot:snapshots)families.add(registerPendingPlayer(snapshot.owner,lane,snapshot,null,snapshot.statistics,snapshot.advancements));}
                catch(IOException|RuntimeException refused){rollbackMixedPlayers(families);throw refused;}
            }
        }
        // The normal serial writer, never the live player coordinator,
        // owns all exact primary pair stages and their physical receipts.
        var task=new java.util.concurrent.FutureTask<Boolean>(()->publishMixedPlayers(families,clock,metadata,schedule,sequences,watches));
        try{lane.execute(task);}catch(java.util.concurrent.RejectedExecutionException refused){rollbackMixedPlayers(families);throw refused;}
        boolean interrupted=false;
        try{
            for(;;)try{return task.get();}
            catch(InterruptedException waiting){interrupted=true;}
            catch(java.util.concurrent.ExecutionException failed){
                var cause=failed.getCause();if(cause instanceof IOException e)throw e;if(cause instanceof RuntimeException e)throw e;
                if(cause instanceof Error e)throw e;throw new IOException("mixed ordinary player writer failed",cause);
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }

    private boolean publishMixedPlayers(List<PendingPlayerSave> families,StockClockSave clock,
            StockClockSave.MetadataCapture metadata,StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches)throws IOException{
        synchronized(this){
            var cuts=new ArrayList<OrdinaryPlayerSaveCut>();
            var prepared=new ArrayList<OrdinaryPlayerSaveCut.PreparedMixed>();
            var accepted=new HashSet<PendingPlayerSave>();
            var publication=new SavePublication();
            try{
                if(!ordinaryMixedPlayerScope(clock,schedule,sequences,watches)||metadata.original!=clock.sources||
                        metadata.ordinal!=clock.captureOrdinal||metadata.journal!=rescue||metadata.savedTick!=capturedRescueTick())return false;
                synchronized(playerSessions){
                    if(playerSessions.size()!=families.size()||pendingPlayerSaves.size()!=families.size()||!pendingReconnects.isEmpty())return false;
                    for(var family:families){
                        var owner=family.owner;var queued=pendingPlayerSaves.get(owner.verified.profile().id());
                        if(!currentMixedPlayer(owner,family.checkpoint,false)||queued==null||queued.size()!=1||
                                queued.getFirst()!=family||family.writing||owner.prepared.coordinator.get()==Thread.currentThread())return false;
                    }
                    for(var family:families)beginPendingPlayer(family);
                }
                // Reuse exactly the existing stock checkpoint source and
                // progress plans. No folder creation in the mixed route.
                for(var family:families){
                    var owner=family.owner;var snapshot=family.checkpoint;var id=owner.verified.profile().id();
                    if(snapshot.statistics!=null&&!Files.isDirectory(root.resolve("players/stats"),NOFOLLOW_LINKS)||
                            snapshot.advancements!=null&&!Files.isDirectory(root.resolve("players/advancements"),NOFOLLOW_LINKS))return false;
                    try{
                        var cut=prepareMixedPlayer(family,metadata.savedTick);
                        if(cut==null)return false;
                        prepared.add(cut.prepareMixed());cuts.add(cut);
                    }catch(IOException refused){return false;}
                }
                try(var plan=metadata.bytes.prepare()){
                    if(!plan.levelRetryEligible()&&!plan.pendingClockRulesEligible())return false;
                    var receiptBox=new ArrayList<StockWorldRescue.OrdinaryPlayerReceipt>();
                    var nativeRows=plan.journalImages();
                    plan.seal(ignored->{
                        synchronized(playerSessions){
                            if(playerSessions.size()!=families.size()||pendingPlayerSaves.size()!=families.size()||
                                    !pendingReconnects.isEmpty()||!failedPlayerSessions.isEmpty()||!failedPlayerMigrations.isEmpty())return;
                            for(var family:families){
                                var queued=pendingPlayerSaves.get(family.owner.verified.profile().id());
                                if(!currentMixedPlayer(family.owner,family.checkpoint,false)||queued==null||queued.size()!=1||
                                        queued.getFirst()!=family||!family.writing)return;
                            }
                        }
                        var receipts=rescue.ordinaryMixedPlayers(prepared.stream().map(OrdinaryPlayerSaveCut.PreparedMixed::ready).toList(),
                                nativeRows,metadata.savedTick,()->publication.part=SaveWriteUncertain.Part.PLAYER);
                        if(receipts!=null)receiptBox.addAll(receipts);
                    });
                    if(publication.part==null)return false;
                    var snap=metadata.snapshot;
                    var receipt=clock.new Checkpoint(metadata.gameTime,plan,snap.clocks,snap.weather,snap.borders,snap.rules,snap.difficulty,
                            true,null,null,null,null,null,null,true);
                    clock.inFlight=receipt;clock.captureOrdinal++;
                    try(receipt){
                        try{
                            for(int i=0;i<families.size();i++){
                                var family=families.get(i);
                                synchronized(playerSessions){if(!currentMixedPlayer(family.owner,family.checkpoint,false))throw new IOException("mixed player current lease changed after append");}
                                var result=prepared.get(i).publish(receiptBox.get(i),()->{if(mixedPlayerPrimaryWitness!=null)mixedPlayerPrimaryWitness.begin();});
                                family.owner.checkpointSource=result.accept(cuts.get(i));accepted.add(family);
                            }
                        }catch(IOException|RuntimeException failure){
                            uncertainSave=new SaveWriteUncertain(SaveWriteUncertain.Part.PLAYER,failure);throw uncertainSave;
                        }catch(Error fatal){
                            uncertainSave=new SaveWriteUncertain(SaveWriteUncertain.Part.PLAYER,fatal);throw fatal;
                        }
                        publication.part=SaveWriteUncertain.Part.WORLD_TIME;receipt.publish();
                    }
                    return true;
                }
            }catch(IOException|RuntimeException failure){
                if(publication.part!=null&&uncertainSave==null)uncertainSave=new SaveWriteUncertain(publication.part,failure);
                if(uncertainSave!=null)throw uncertainSave;throw failure;
            }catch(Error fatal){
                if(publication.part!=null&&uncertainSave==null)uncertainSave=new SaveWriteUncertain(publication.part,fatal);
                throw fatal;
            }finally{
                IOException cleanup=null;
                for(var stage:prepared)try{stage.close();}catch(IOException failed){if(cleanup==null)cleanup=failed;else cleanup.addSuppressed(failed);}
                synchronized(playerSessions){
                    if(publication.part==null)rollbackMixedPlayers(families);
                    else for(var family:families){
                        if(!accepted.contains(family)){
                            family.owner.checkpointFailed=true;failedPlayerSessions.add(family.owner.verified.profile().id());
                        }
                        retirePendingPlayer(family);
                    }
                }
                if(cleanup!=null){
                    if(publication.part!=null)uncertainSave=new SaveWriteUncertain(SaveWriteUncertain.Part.PLAYER,cleanup);
                    throw cleanup;
                }
            }
        }
    }

    /** Existing ordinary online ready checkpoint. Group the complete
     * selected set of two or three dirty, changed existing canonical files
     * in the original order; scalar ownership remains the fallback for any
     * inadmissible selected row and any pending generation. */
    public synchronized boolean checkpointOrdinaryAncillaryReady(StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches,long now)throws IOException{
        var cut=captureOrdinaryAncillaryReady(schedule,sequences,watches);
        // Same monitor and no intervening call: capture has already checked
        // the complete scope. Do not scan the journal a second time.
        return cut!=null&&cut.consume(now);
    }

    private boolean ordinaryAncillaryReadyScope(StockFunctionSchedule schedule,StockRandomSequenceSave sequences,
            StockStopwatchSave watches)throws IOException{
        return ordinaryAncillaryReadyScope(schedule,sequences,watches,null);
    }
    private boolean ordinaryAncillaryReadyScope(StockFunctionSchedule schedule,StockRandomSequenceSave sequences,
            StockStopwatchSave watches,MixedPlayerRoster roster)throws IOException{
        active();requireKnownSave();requireNoStockSavedDataCheckpoint();
        if(!coalesceOrdinaryRegionSync||rescue==null||lock.isShared()||editableContinuity||!level.initialized()
                ||managedRuntime!=null||managedPlayerSource!=null||managedProviderQueue!=null
                ||declaredRegistryPresent||declaredBlockStorage!=null||voidFrontier!=null
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges()
                ||ordinaryScheduleOwner!=schedule||ordinaryRandomSequenceOwner!=sequences||ordinaryStopwatchOwner!=watches
                ||schedule.retry==null||watches.retry==null||ordinarySavedDataPending()!=null
                ||stockClockSave!=null&&stockClockSave.inFlight!=null
                ||stockEntityCheckpoint!=null||stockPoiCheckpoint!=null||stockTerrainCheckpoint!=null
                ||!stagedStockRegions.isEmpty()||!awaitingStockRegionResults.isEmpty())
            return false;
        synchronized(playerSessions){if(!mixedRosterScope(roster))return false;}
        watches.check();schedule.retry.checkOwner();watches.retry.checkOwner();
        return rescue.ordinaryReadySavedData();
    }

    /** Freeze actual existing changed rows without staging files, appending a
     * journal frame, or retiring any live generation. The source cut remains
     * in the existing admitted scope and must pass it again at publication. */
    synchronized OrdinaryAncillaryCapture captureOrdinaryAncillaryReady(StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches)throws IOException{
        return captureOrdinaryAncillaryReady(schedule,sequences,watches,2);
    }
    private OrdinaryAncillaryCapture captureOrdinaryAncillaryReady(StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches,int minimum)throws IOException{
        return captureOrdinaryAncillaryReady(schedule,sequences,watches,minimum,null);
    }
    private OrdinaryAncillaryCapture captureOrdinaryAncillaryReady(StockFunctionSchedule schedule,
            StockRandomSequenceSave sequences,StockStopwatchSave watches,int minimum,MixedPlayerRoster roster)throws IOException{
        active();requireKnownSave();requireNoStockSavedDataCheckpoint();
        if(schedule==null||sequences==null||watches==null||ordinaryScheduleOwner!=schedule||
                ordinaryRandomSequenceOwner!=sequences||ordinaryStopwatchOwner!=watches)return null;
        boolean scheduleDirty=schedule.events.dirty(),sequenceDirty=sequences.accessed&&sequences.values.dirty(),
                watchDirty=watches.watches.needsSave();
        if((scheduleDirty?1:0)+(sequenceDirty?1:0)+(watchDirty?1:0)<minimum||
                !ordinaryAncillaryReadyScope(schedule,sequences,watches,roster))return null;
        var journal=rescue;
        // Complete candidate selection before creating a private stage.
        // A clean unselected owner is not a row; a dirty selected no-op,
        // unsupported source or held file still refuses the entire group.
        var candidates=new ArrayList<WorldTimeFiles.OrdinaryReadySavedData.Candidate>(3);
        if(scheduleDirty){
            var candidate=WorldTimeFiles.OrdinaryReadySavedData.capture(WorldTimeFiles.RetrySavedKind.SCHEDULE,
                    root,schedule.image,schedule.events.packed(),schedule.retry.lease(journal),schedule.retry.witness);
            if(candidate==null)return null;candidates.add(candidate);
        }
        if(sequenceDirty){
            var candidate=WorldTimeFiles.OrdinaryReadySavedData.capture(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,
                    root,sequences.image,sequences.values.packed(),sequences.retryLease(journal),sequences.reissueWitness);
            if(candidate==null)return null;candidates.add(candidate);
        }
        if(watchDirty){
            var candidate=WorldTimeFiles.OrdinaryReadySavedData.capture(WorldTimeFiles.RetrySavedKind.STOPWATCHES,
                    root,watches.image,watches.watches.packed(),watches.retry.lease(journal),watches.retry.witness);
            if(candidate==null)return null;candidates.add(candidate);
        }
        return new OrdinaryAncillaryCapture(schedule,sequences,watches,journal,capturedRescueTick(),candidates);
    }

    private record AncillaryFile(WorldTimeFiles.OrdinaryReadySavedData.Candidate candidate,long dirtyEpoch,long ackEpoch){}
    final class OrdinaryAncillaryCapture {
        private final StockFunctionSchedule schedule;
        private final StockRandomSequenceSave sequences;
        private final StockStopwatchSave watches;
        private final StockWorldRescue journal;
        private final long tick;
        private final List<AncillaryFile> files;
        private boolean consumed;
        private OrdinaryAncillaryCapture(StockFunctionSchedule schedule,StockRandomSequenceSave sequences,
                StockStopwatchSave watches,StockWorldRescue journal,long tick,
                List<WorldTimeFiles.OrdinaryReadySavedData.Candidate> candidates){
            this.schedule=schedule;this.sequences=sequences;this.watches=watches;this.journal=journal;this.tick=tick;
            files=candidates.stream().map(c->new AncillaryFile(c,dirtyEpoch(c.kind()),ackEpoch(c.kind()))).toList();
        }
        List<String> keys(){return files.stream().map(f->f.candidate().kind().key()).toList();}
        List<byte[]> exact(){return files.stream().map(f->f.candidate().raw()).toList();}
        private long dirtyEpoch(WorldTimeFiles.RetrySavedKind kind){
            return switch(kind){case SCHEDULE->schedule.events.dirtyEpoch();case RANDOM_SEQUENCES->sequences.values.dirtyEpoch();
                case STOPWATCHES->watches.watches.dirtyEpoch();};
        }
        private long ackEpoch(WorldTimeFiles.RetrySavedKind kind){
            return switch(kind){case SCHEDULE->schedule.events.ackEpoch();case RANDOM_SEQUENCES->sequences.values.ackEpoch();
                case STOPWATCHES->watches.watches.ackEpoch();};
        }
        private WorldTimeFiles.Image image(WorldTimeFiles.RetrySavedKind kind){
            return switch(kind){case SCHEDULE->schedule.image;case RANDOM_SEQUENCES->sequences.image;case STOPWATCHES->watches.image;};
        }
        boolean publish(long now)throws IOException{
            synchronized(SavedWorldStart.this){
                if(consumed||journal!=rescue||tick!=capturedRescueTick()||!ordinaryAncillaryReadyScope(schedule,sequences,watches))
                    throw new IOException("stale ordinary ancillary capture");
                for(var f:files){
                    var c=f.candidate();
                    if(c.source()!=image(c.kind())||f.ackEpoch()!=ackEpoch(c.kind()))throw new IOException("ordinary ancillary source already accepted");
                }
                return consume(now);
            }
        }
        private boolean consume(long now)throws IOException{
            consumed=true;
            var publication=new SavePublication();
            try(var ready=new OrdinaryAncillaryReadyCut()){
                for(var f:files)
                    if(!ready.add(WorldTimeFiles.OrdinaryReadySavedData.prepare(f.candidate())))return false;
                for(var row:ready.rows)row.verify();
                // Failed append can already have committed. Do not proceed to
                // a scalar append or release the held source on uncertainty.
                publication.part=SaveWriteUncertain.Part.WORLD_TIME;
                journal.ordinaryReadySavedData(ready.rows);
                acceptRows(ready,publication,now);
                return true;
            }catch(IOException|RuntimeException failure){
                if(publication.part==null)throw failure;
                var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
            }
        }

        private void acceptRows(OrdinaryAncillaryReadyCut ready,SavePublication publication,long now)throws IOException{
            acceptRows(ready,publication,now,null);
        }
        private void acceptRows(OrdinaryAncillaryReadyCut ready,SavePublication publication,long now,StockWorldRescue.MixedEpoch epoch)throws IOException{
                for(int i=0;i<ready.rows.size();i++){
                    var row=ready.rows.get(i);var f=files.get(i);
                    if(f.candidate().kind()!=row.kind())throw new IOException("foreign ordinary ancillary prepared row");
                    publication.part=row.kind()==WorldTimeFiles.RetrySavedKind.STOPWATCHES?
                            SaveWriteUncertain.Part.STOPWATCHES:SaveWriteUncertain.Part.WORLD_TIME;
                    var result=row.publish().accept(f.candidate());var captured=row.captured();
                    // Same existing per-file accepted or known transient
                    // deferred receipt, including unchanged backoff clock and
                    // newer unhanded live dirty state. Independent rows continue.
                    switch(row.kind()){
                        case SCHEDULE->{
                            if(result.pending()!=null)schedule.retry.setPending(result.pending(),captured,now,f.dirtyEpoch(),epoch);
                            else{schedule.image=result.saved();if(f.dirtyEpoch()==dirtyEpoch(row.kind())&&captured.equals(schedule.events.packed()))schedule.events.checkpointed();}
                        }
                        case RANDOM_SEQUENCES->{
                            if(result.pending()!=null)sequences.setPending(result.pending(),captured,now,f.dirtyEpoch(),epoch);
                            else{sequences.image=result.saved();if(f.dirtyEpoch()==dirtyEpoch(row.kind())&&captured.equals(sequences.values.packed()))sequences.values.checkpointed();}
                        }
                        case STOPWATCHES->{
                            if(result.pending()!=null)watches.retry.setPending(result.pending(),captured,now,f.dirtyEpoch(),epoch);
                            else{watches.image=result.saved();if(f.dirtyEpoch()==dirtyEpoch(row.kind())&&captured.equals(watches.watches.packed()))watches.watches.checkpointed();}
                        }
                    }
                }
        }

    }

    private static final class OrdinaryAncillaryReadyCut implements AutoCloseable{
        private final ArrayList<WorldTimeFiles.OrdinaryReadySavedData> rows=new ArrayList<>(3);
        boolean add(WorldTimeFiles.OrdinaryReadySavedData row){if(row==null)return false;rows.add(row);return true;}
        @Override public void close()throws IOException{
            IOException failure=null;
            for(var row:rows)try{row.close();}
            catch(IOException next){if(failure==null)failure=next;else failure.addSuppressed(next);}
            if(failure!=null)throw failure;
        }
    }

    /** A fixed typed existing file, its exact already durable journal
     * image and latest snapshot handed by that same tick owner. Nothing
     * is retried on the strength of a filename or a checksum alone. */
    private final class OrdinarySavedDataRetry {
        private final Thread owner=Thread.currentThread();
        private final WorldTimeFiles.RetrySavedKind kind;
        private final SaveWriteUncertain.Part part;
        private WorldTimeFiles.PendingRandomSequence pending;
        private RescueJournalRotation.OrdinaryDebt debt;
        private CompoundTag latest;
        private long retryAt,latestEpoch;
        private long dirtyEpoch(){return kind==WorldTimeFiles.RetrySavedKind.SCHEDULE?
                ordinaryScheduleOwner.events.dirtyEpoch():ordinaryStopwatchOwner.watches.dirtyEpoch();}
        private int delay;
        private WorldTimeFiles.RandomSequenceReissueWitness witness;
        private static final long[] RETRY_SECONDS={1,2,4,8,16,30};
        OrdinarySavedDataRetry(WorldTimeFiles.RetrySavedKind kind,SaveWriteUncertain.Part part){this.kind=kind;this.part=part;}
        private void checkOwner()throws IOException{
            active();requireKnownSave();requireNoStockSavedDataCheckpoint();
            if(Thread.currentThread()!=owner||lock.isShared()||rescue==null||ordinaryRandomSequenceOwner==null||
                    (kind==WorldTimeFiles.RetrySavedKind.SCHEDULE?(ordinaryScheduleOwner==null||ordinaryScheduleOwner.retry!=this)
                            :(ordinaryStopwatchOwner==null||ordinaryStopwatchOwner.retry!=this)))
                throw new IOException("ordinary saved-data retry owner lost: "+kind.key());
        }
        private WorldTimeFiles.RandomSequenceLease lease(StockWorldRescue journal){
            return ()->{checkOwner();if(rescue!=journal)throw new IOException("ordinary saved-data rescue lease changed");};
        }
        private void setPending(WorldTimeFiles.PendingRandomSequence next,CompoundTag captured,long now,long epoch)throws IOException{
            setPending(next,captured,now,epoch,null);
        }
        private void setPending(WorldTimeFiles.PendingRandomSequence next,CompoundTag captured,long now,long epoch,StockWorldRescue.MixedEpoch mixed)throws IOException{
            debt=mixed==null?rescue.retainSavedDebt(kind,debt,next.intended()):
                    rescue.retainMixedDebt(mixed,RescueJournalRotation.OrdinaryFile.ancillary(kind),debt,next.intended());
            if(pending==null){
                delay=0;
                System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.WARNING,"Could not write "+kind.key()+"; keeping exact durable save for retry: "+next.refusal());
            }else delay=Math.min(delay+1,RETRY_SECONDS.length-1);
            pending=next;latest=captured;latestEpoch=epoch;retryAt=now+RETRY_SECONDS[delay]*1_000_000_000L;
        }
        private SaveWriteUncertain fence(Throwable failure){
            var uncertain=new SaveWriteUncertain(part,failure);uncertainSave=uncertain;return uncertain;
        }
        private WorldTimeFiles.Image retry(WorldTimeFiles.Image image,long now,
                java.util.function.Supplier<CompoundTag> live,Runnable accepted)throws IOException{
            checkOwner();
            try{
                var journal=rescue;var lease=lease(journal);lease.verify();
                if(!journal.verifySavedDebt(kind,debt,pending.intended()))return image;
                var captured=latest;long epoch=latestEpoch;
                var result=WorldTimeFiles.retryPendingRandomSequence(pending,captured,
                        (stage,raw)->{lease.verify();journal.ordinaryRetriableSavedData(kind,stage,raw);
                            debt=journal.retainSavedDebt(kind,debt,raw);},lease,witness);
                if(result.pending()!=null){
                    setPending(result.pending(),captured,now,epoch);return image;
                }
                journal.acceptOrdinaryDebt(RescueJournalRotation.OrdinaryFile.ancillary(kind),debt,result.saved());
                pending=null;debt=null;latest=null;delay=0;
                if(epoch==dirtyEpoch()&&captured.equals(live.get()))accepted.run();
                System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.INFO,"Ordinary saved-data save resumed: "+kind.key());
                return result.saved();
            }catch(IOException|RuntimeException failure){throw fence(failure);}
        }
        WorldTimeFiles.Image retryDue(WorldTimeFiles.Image image,long now,
                java.util.function.Supplier<CompoundTag> live,Runnable accepted)throws IOException{
            checkOwner();return pending!=null&&now-retryAt>=0?retry(image,now,live,accepted):image;
        }
        private void refreshPending()throws IOException{
            if(pending.captured(latest))return;
            try{
                var journal=rescue;var lease=lease(journal);lease.verify();
                if(!journal.verifySavedDebt(kind,debt,pending.intended()))return;
                var refreshed=WorldTimeFiles.refreshPendingSavedData(pending,latest,
                        (stage,raw)->{lease.verify();journal.ordinaryRetriableSavedData(kind,stage,raw);
                            debt=journal.retainSavedDebt(kind,debt,raw);},lease);
                if(!journal.verifySavedDebt(kind,debt,refreshed.intended()))
                    throw new IOException("newer exact pending saved-data journal receipt missing");
                pending=refreshed;
            }catch(IOException|RuntimeException failure){throw fence(failure);}
        }
        WorldTimeFiles.Image checkpoint(WorldTimeFiles.Image image,boolean dirty,boolean defer,long now,
                java.util.function.Supplier<CompoundTag> live,Runnable accepted)throws IOException{
            checkOwner();
            if(pending!=null){
                // Only a new actual checkpoint, not a mere backoff tick,
                // supersedes the immutable file snapshot. Journal the newer
                // file now even where its physical move is not due yet.
                latest=live.get();latestEpoch=dirtyEpoch();
                if(!defer||now-retryAt>=0)image=retry(image,now,live,accepted);
                else refreshPending();
                if(!defer&&pending!=null)throw new IOException("ordinary saved-data file still pending: "+kind.key(),pending.refusal());
                return image;
            }
            if(!dirty)return image;
            var captured=live.get();long epoch=dirtyEpoch();var publication=new SavePublication();
            try{
                var journal=rescue;var lease=lease(journal);
                var result=WorldTimeFiles.writeStockRetriableSavedData(kind,root,image,captured,
                        stages->{rescueStages(stages);publication.part=part;},
                        (stage,raw)->{lease.verify();journal.ordinaryRetriableSavedData(kind,stage,raw);publication.part=part;},
                        lease,witness,defer);
                if(result.pending()!=null){
                    setPending(result.pending(),captured,now,epoch);return image;
                }
                if(epoch==dirtyEpoch()&&captured.equals(live.get()))accepted.run();
                return result.saved();
            }catch(IOException|RuntimeException failure){
                if(publication.part==null)throw failure;throw fence(failure);
            }
        }
        WorldTimeFiles.Image forcePending(WorldTimeFiles.Image image,java.util.function.Supplier<CompoundTag> live,Runnable accepted)throws IOException{
            return pending==null?image:checkpoint(image,true,false,System.nanoTime(),live,accepted);
        }
        void observe(WorldTimeFiles.RandomSequenceReissueWitness observer)throws IOException{
            checkOwner();if(witness!=null)throw new IOException("ordinary saved-data retry witness already bound");witness=Objects.requireNonNull(observer);
        }
    }

    /** Own the scheduled-function file for the lifetime of the live world. */
    public synchronized StockFunctionSchedule prepareStockFunctionSchedule()throws IOException {
        active();requireNoStockSavedDataCheckpoint();boolean constructing=constructingStockBoot();
        if(constructing)requireBootConstructionRead();else requireKnownSave();
        if(ordinaryScheduleOwner!=null)throw new IOException("ordinary schedule retry already bound");
        var read=startupScheduleRead==null?captureStartupSchedule():startupScheduleRead;
        if(startupScheduleRead!=null)read.image().verify();startupScheduleRead=null;
        if(constructing)bootConstruction.remember(read.image());
        return new StockFunctionSchedule(read.image(),read.value());
    }
    private StartupSidecar<SavedScheduledFunctions> captureStartupSchedule()throws IOException{
        var path=directory("data/minecraft",true).resolve("scheduled_events.dat");
        var image=WorldTimeFiles.Image.capture(path);
        SavedScheduledFunctions events;
        try {
            events=SavedScheduledFunctions.load(image.bytes()==null?Optional.empty():
                    Optional.of(readData(path,true,"scheduled_events")));
        } catch(IllegalArgumentException invalid) {
            throw new IOException("invalid saved function schedule",invalid);
        }
        image.verify();
        return new StartupSidecar<>(image,events);
    }

    public final class StockFunctionSchedule {
        private final SavedWorldStart scope=SavedWorldStart.this;
        private WorldTimeFiles.Image image;
        private final SavedScheduledFunctions events;
        private OrdinarySavedDataRetry retry;
        private StockFunctionSchedule(WorldTimeFiles.Image image,SavedScheduledFunctions events) {
            this.image=image;this.events=events;
        }
        public SavedScheduledFunctions events(){return events;}
        void observeReissue(WorldTimeFiles.RandomSequenceReissueWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){if(retry==null)throw new IOException("ordinary schedule retry not bound");retry.observe(witness);}
        }
        public void retryDue(long now)throws IOException{
            synchronized(SavedWorldStart.this){if(retry==null)throw new IOException("ordinary schedule retry not bound");image=retry.retryDue(image,now,events::packed,events::checkpointed);}
        }
        public void checkpointPeriodic(long now)throws IOException{
            synchronized(SavedWorldStart.this){if(retry==null)throw new IOException("ordinary schedule retry not bound");image=retry.checkpoint(image,events.dirty(),true,now,events::packed,events::checkpointed);}
        }
        public void forcePending()throws IOException{
            synchronized(SavedWorldStart.this){if(retry!=null)image=retry.forcePending(image,events::packed,events::checkpointed);}
        }
        public void checkpoint()throws IOException {
            synchronized(SavedWorldStart.this) {
                active();requireKnownSave();requireNoStockSavedDataCheckpoint();
                if(retry!=null){image=retry.checkpoint(image,events.dirty(),false,System.nanoTime(),events::packed,events::checkpointed);return;}
                if(!events.dirty())return;
                var publication=new SavePublication();
                try {
                    image=WorldTimeFiles.writeSavedData(image,events.packed(),stages->{
                        rescueStages(stages);
                        publication.part=SaveWriteUncertain.Part.WORLD_TIME;
                    });
                    events.pack();
                } catch(IOException|RuntimeException failure) {
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;throw uncertain;
                }
            }
        }
    }

    /** Own the stock unkeyed random-sequence data alongside the other saved world data. */
    public synchronized StockRandomSequenceSave prepareStockRandomSequences()throws IOException {
        active();requireNoStockSavedDataCheckpoint();boolean constructing=constructingStockBoot();
        if(constructing)requireBootConstructionRead();else requireKnownSave();
        if(ordinaryRandomSequenceOwner!=null)throw new IOException("ordinary random sequence saver already owns this world");
        var read=startupSequenceRead==null?captureStartupSequence(false):startupSequenceRead;
        if(startupSequenceRead!=null){read.image().verify();read.generator().verify();}startupSequenceRead=null;
        if(constructing){bootConstruction.remember(read.image());bootConstruction.remember(read.generator());}
        var fresh=initialChestSequenceSource;
        initialChestSequenceSource=null; // one actual startup bank owner
        if(fresh!=null&&!fresh.ready(read.image()))fresh=null;
        return new StockRandomSequenceSave(read.image(),read.value(),fresh);
    }
    private StartupSequenceRead captureStartupSequence(boolean early)throws IOException{
        var path=directory("data/minecraft",true).resolve("random_sequences.dat");
        var image=WorldTimeFiles.Image.capture(path);
        var generator=early?WorldTimeFiles.Image.capture(directory("data/minecraft",true).resolve("world_gen_settings.dat")):null;
        try {
            var values=SavedRandomSequences.load(commandSeed(),image.bytes()==null?Optional.empty():
                    Optional.of(readData(path,true,"random_sequences")));
            image.verify();if(generator!=null)generator.verify();
            return new StartupSequenceRead(image,generator,values);
        } catch(IllegalArgumentException invalid) {
            throw new IOException("invalid saved random sequences",invalid);
        }
    }

    public final class StockRandomSequenceSave {
        private final SavedWorldStart scope=SavedWorldStart.this;
        private WorldTimeFiles.Image image;
        private final SavedRandomSequences values;
        private WorldTimeFiles.FreshChestSequenceSource fresh;
        private boolean accessed;
        private WorldTimeFiles.PendingRandomSequence pending;
        private RescueJournalRotation.OrdinaryDebt debt;
        // Native Owed.files contains the newest handed complete save, not
        // whatever the live random streams happen to contain at retry time.
        private CompoundTag pendingLatest;
        private long retryAt,pendingEpoch;
        private int retryDelay;
        private static final long[] RETRY_SECONDS={1,2,4,8,16,30};
        private WorldTimeFiles.RandomSequenceReissueWitness reissueWitness;
        void observeReissue(WorldTimeFiles.RandomSequenceReissueWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(reissueWitness!=null||lock.isShared())throw new IOException("random sequences witness is not owned");
                reissueWitness=Objects.requireNonNull(witness);
            }
        }
        private StockRandomSequenceSave(WorldTimeFiles.Image image,SavedRandomSequences values,WorldTimeFiles.FreshChestSequenceSource fresh){
            this.image=image;this.values=values;this.fresh=fresh;
        }
        public SavedRandomSequences values(){accessed=true;return values;}
        /** Only the ordinary online tick owner may enable the one-file
         * pending lane. Recorded/unowned and ordinary direct checkpoints
         * retain their previous immediate success/failure contract. */
        public boolean enableOrdinaryPeriodicRetry()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(rescue==null||lock.isShared()||dataPacks.hasWorldChanges()||!dataPacks.enabled().equals(List.of("vanilla")))return false;
                if(ordinaryRandomSequenceOwner!=null)throw new IOException("ordinary random sequence retry already bound");
                ordinaryRandomSequenceOwner=this;return true;
            }
        }
        public void retryDue(long nowNanos)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(ordinaryRandomSequenceOwner!=this)throw new IOException("ordinary random sequence retry not bound");
                if(pending!=null&&nowNanos-retryAt>=0)tryPending(nowNanos);
            }
        }
        public void checkpointPeriodic(long nowNanos)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(ordinaryRandomSequenceOwner!=this)throw new IOException("ordinary random sequence retry not bound");
                if(pending!=null){
                    pendingLatest=values.packed();pendingEpoch=values.dirtyEpoch();
                    if(nowNanos-retryAt>=0)tryPending(nowNanos);
                    else refreshPending();
                    return;
                }
                checkpointNew(true,nowNanos);
            }
        }
        public void checkpoint()throws IOException {
            synchronized(SavedWorldStart.this) {
                active();requireKnownSave();requireNoStockSavedDataCheckpoint();
                if(pending!=null){
                    pendingLatest=values.packed();pendingEpoch=values.dirtyEpoch();
                    tryPending(System.nanoTime());
                    if(pending!=null)throw new IOException("ordinary random sequences save still pending",pending.refusal());
                    return;
                }
                checkpointNew(false,0);
            }
        }
        private WorldTimeFiles.RandomSequenceLease retryLease(StockWorldRescue journal){
            return ()->{active();requireKnownSave();if(lock.isShared()||rescue!=journal)throw new IOException("random sequences rescue lease changed");};
        }
        private void setPending(WorldTimeFiles.PendingRandomSequence next,CompoundTag captured,long nowNanos,long epoch)throws IOException{
            setPending(next,captured,nowNanos,epoch,null);
        }
        private void setPending(WorldTimeFiles.PendingRandomSequence next,CompoundTag captured,long nowNanos,long epoch,StockWorldRescue.MixedEpoch mixed)throws IOException{
            debt=mixed==null?rescue.retainSavedDebt(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,debt,next.intended()):
                    rescue.retainMixedDebt(mixed,RescueJournalRotation.OrdinaryFile.RANDOM_SEQUENCES,debt,next.intended());
            if(pending==null){
                retryDelay=0;
                System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.WARNING,"Could not write ordinary random sequences; keeping exact durable save for retry: "+next.refusal());
            }else retryDelay=Math.min(retryDelay+1,RETRY_SECONDS.length-1);
            pending=next;pendingLatest=captured;pendingEpoch=epoch;retryAt=nowNanos+RETRY_SECONDS[retryDelay]*1_000_000_000L;
        }
        /** The next actual handoff must reach the durable journal even
         * where this previously admitted file remains in physical backoff. */
        private void refreshPending()throws IOException{
            if(pending.captured(pendingLatest))return;
            if(ordinaryRandomSequenceOwner!=this||rescue==null)throw new IOException("ordinary random sequence pending owner lost");
            try{
                var journal=rescue;var lease=retryLease(journal);lease.verify();
                if(!journal.verifySavedDebt(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,debt,pending.intended()))return; // held unnamed base: retain the handed cut
                var refreshed=WorldTimeFiles.refreshPendingStockRandomSequence(pending,pendingLatest,
                        (stage,raw)->{lease.verify();journal.randomSequenceFile(stage,raw);
                            debt=journal.retainSavedDebt(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,debt,raw);},lease);
                if(!journal.verifySavedDebt(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,debt,refreshed.intended()))
                    throw new IOException("newest exact RNG journal receipt missing");
                pending=refreshed;
            }catch(IOException|RuntimeException failure){
                var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.WORLD_TIME,failure);uncertainSave=uncertain;throw uncertain;
            }
        }
        private void tryPending(long nowNanos)throws IOException{
            if(ordinaryRandomSequenceOwner!=this||pending==null||pendingLatest==null||rescue==null)throw new IOException("ordinary random sequence pending owner lost");
            try{
                var journal=rescue;var lease=retryLease(journal);lease.verify();
                if(!journal.verifySavedDebt(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,debt,pending.intended()))return; // held base, no actual retry yet
                var captured=pendingLatest;long epoch=pendingEpoch;
                var result=WorldTimeFiles.retryPendingRandomSequence(pending,captured,
                        (stage,raw)->{lease.verify();journal.randomSequenceFile(stage,raw);
                            debt=journal.retainSavedDebt(WorldTimeFiles.RetrySavedKind.RANDOM_SEQUENCES,debt,raw);},lease,reissueWitness);
                if(result.pending()!=null){
                    setPending(result.pending(),captured,nowNanos,epoch);return;
                }
                journal.acceptOrdinaryDebt(RescueJournalRotation.OrdinaryFile.RANDOM_SEQUENCES,debt,result.saved());
                image=result.saved();pending=null;debt=null;pendingLatest=null;retryDelay=0;
                if(epoch==values.dirtyEpoch()&&captured.equals(values.packed()))values.checkpointed();
                System.getLogger(SavedWorldStart.class.getName()).log(System.Logger.Level.INFO,"Ordinary random sequences save resumed");
            }catch(IOException|RuntimeException failure){
                var uncertain=new SaveWriteUncertain(SaveWriteUncertain.Part.WORLD_TIME,failure);uncertainSave=uncertain;throw uncertain;
            }
        }
        private void checkpointNew(boolean defer,long nowNanos)throws IOException {
                if(ordinaryRandomSequenceOwner!=null&&ordinaryRandomSequenceOwner!=this)throw new IOException("random sequences belong to the bound ordinary owner");
                if(!accessed||!values.dirty())return;
                var captured=values.packed();long epoch=values.dirtyEpoch();
                var publication=new SavePublication();
                try {
                    WorldTimeFiles.StagedWitness ordinary=stages->{
                        rescueStages(stages);
                        publication.part=SaveWriteUncertain.Part.WORLD_TIME;
                    };
                    var journal=rescue;
                    if(journal!=null&&!lock.isShared()){
                        var lease=retryLease(journal);
                        var result=WorldTimeFiles.writeStockRandomSequenceData(root,image,captured,ordinary,
                                (stage,raw)->{lease.verify();journal.randomSequenceFile(stage,raw);publication.part=SaveWriteUncertain.Part.WORLD_TIME;},
                                lease,reissueWitness,defer);
                        if(result.pending()!=null){
                            setPending(result.pending(),captured,nowNanos,epoch);return;
                        }
                        image=result.saved();
                    }else image=WorldTimeFiles.writeSavedData(image,captured,ordinary);
                    if(epoch==values.dirtyEpoch()&&captured.equals(values.packed()))values.checkpointed();
                } catch(IOException|RuntimeException failure) {
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;throw uncertain;
                }
        }
    }

    /** Read the existing stock End fight saved-data source without
     * initializing a live encounter, claiming a dragon or writing a file.
     * The detached gateway order uses the exact configured stock generator
     * seed of this owned saved world, never a global/runtime random stream. */
    public synchronized Optional<StockDragonFightData.Snapshot> stockEndDragonFightSnapshot()throws IOException{
        active();requireKnownSave();
        if(managedRuntime!=null||declaredRegistryPresent||declaredBlockStorage!=null||voidFrontier!=null
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges()
                ||realm(END).filter(r->r.type().equals(END)&&!r.flat()).isEmpty())return Optional.empty();
        var generator=WorldTimeFiles.Image.capture(directory("data/minecraft",true).resolve("world_gen_settings.dat"));
        var rootData=compound(WorldTimeFiles.document(generator).tag());
        if(SavedDataMigration.version(rootData)!=MinecraftProtocol.DATA_VERSION)
            throw new IOException("End fight saved generator is not current");
        var settings=compound(rootData.children().get("data"));
        var stem=compound(compound(settings.children().get("dimensions")).children().get(END));
        var configured=compound(stem.children().get("generator"));
        if(!identifier(text(stem.children().get("type"))).equals(END)
                ||!identifier(text(configured.children().get("type"))).equals("minecraft:noise")
                ||!identifier(text(configured.children().get("settings"))).equals("minecraft:end"))return Optional.empty();
        var number=settings.children().get("seed");
        if(!(number instanceof LongTag)&&!(number instanceof IntTag))throw new IOException("unsupported stock End generator seed");
        long seed=longValue(number,true);
        var image=WorldTimeFiles.Image.capture(directory(dimensionPath(END)+"/data/minecraft",false).resolve("ender_dragon_fight.dat"));
        NbtCodec.Named original=null;
        if(image.bytes()!=null){
            original=WorldTimeFiles.document(image);
            if(SavedDataMigration.version(compound(original.tag()))!=MinecraftProtocol.DATA_VERSION)
                throw new IOException("End fight saved data is not current");
        }
        var snapshot=StockDragonFightData.read(seed,original,image.bytes());
        generator.verify();image.verify();
        return Optional.of(snapshot);
    }

    /** Native CAL-170's ordinary level saved-data owner. */
    private boolean ordinaryEmptyTraderScope(){
        if(lock.isShared()||editableContinuity||!ticketedBootstrap||!stockStorageOpened.contains(OVERWORLD)
                ||managedRuntime!=null||managedPlayerSource!=null||managedProviderQueue!=null
                ||declaredRegistryPresent||declaredBlockStorage!=null||voidFrontier!=null
                ||!dataPacks.enabled().equals(List.of("vanilla"))||dataPacks.hasWorldChanges())return false;
        synchronized(playerSessions){
            return playerSessions.isEmpty()&&pendingPlayerSaves.isEmpty()&&pendingReconnects.isEmpty()
                    &&failedPlayerSessions.isEmpty()&&failedPlayerMigrations.isEmpty();
        }
    }

    /** Current canonical ordinary peer-free Overworld trader saved data.
     * The separate native-shaped seed comes from the actual online owner;
     * a missing file stays missing until the first changed minute. */
    public synchronized Optional<StockWanderingTraderSave> prepareOrdinaryWanderingTrader(long seed)throws IOException{
        active();requireKnownSave();
        if(!ordinaryEmptyTraderScope()||ordinaryTraderOwner!=null)return Optional.empty();
        try{
            directory("data/minecraft",true);
            var source=WorldTimeFiles.OrdinaryTraderSource.capture(root);
            if(source==null)return Optional.empty();
            var state=StockWanderingTraderData.canonical(source.image());source.verify();
            ordinaryTraderOwner=new StockWanderingTraderSave(source,new StockWanderingTraderData(state,seed));
            return Optional.of(ordinaryTraderOwner);
        }catch(IOException|IllegalArgumentException unsuitable){
            // Unsupported historical/noncanonical sources retain their
            // original physical name and contents; no partial-load rewrite.
            return Optional.empty();
        }
    }

    public final class StockWanderingTraderSave{
        private WorldTimeFiles.OrdinaryTraderSource source;
        private final StockWanderingTraderData data;
        private boolean disabled;
        private long acceptedOrdinal;
        private WorldTimeFiles.StagedWitness stagedWitness;
        void observeStage(WorldTimeFiles.StagedWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                if(disabled||stagedWitness!=null||!ordinaryEmptyTraderScope())throw new IOException("wandering trader witness is not owned");
                stagedWitness=Objects.requireNonNull(witness);
            }
        }
        private StockWanderingTraderSave(WorldTimeFiles.OrdinaryTraderSource source,StockWanderingTraderData data){this.source=source;this.data=data;}
        /** Once any unsupported peer/managed/PREGEN owner is observed, do
         * not project its future spawn decisions or publish a stale cut. */
        public void disable(){synchronized(SavedWorldStart.this){disabled=true;}}
        public void tickEmpty(boolean normal,boolean mobs,boolean traders)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyTraderScope()){disabled=true;return;}
                data.tickEmpty(normal,mobs,traders);
            }
        }
        OrdinaryFixedSave<WorldTimeFiles.OrdinaryTraderSource> captureCheckpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyTraderScope()||!data.dirty())return null;
                var expected=directory("data/minecraft",true).resolve("wandering_trader.dat");
                if(!source.image().path().equals(expected))throw new IOException("ordinary fixed saved data source changed");
                return new OrdinaryFixedSave<>(this,acceptedOrdinal,data.dirtyEpoch(),rescue,capturedRescueTick(),WorldTimeFiles.captureOrdinaryTraderData(source,data.pack()));
            }
        }
        private void acceptCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryTraderSource> cut,
                WorldTimeFiles.FixedOrdinaryReceipt<WorldTimeFiles.OrdinaryTraderSource> receipt)throws IOException{
            if(disabled||!ordinaryEmptyTraderScope())throw new IOException("ordinary fixed saved data capture owner changed");
            cut.require(this,acceptedOrdinal,source);
            source=cut.accepted(receipt);acceptedOrdinal++;
            data.checkpointed(cut.dirtyEpoch);
        }
        public boolean hasCheckpointWork(){synchronized(SavedWorldStart.this){return !disabled&&data.dirty();}}
        public void checkpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                if(fixedPending.containsKey(this)){active();requireKnownSave();return;}
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyTraderScope()){disabled=true;return;}
                var cut=captureCheckpoint();if(cut==null)return;
                publishCheckpoint(cut);
            }
        }
        void publishCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryTraderSource> cut)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(cut==null||!(!disabled&&ordinaryEmptyTraderScope()&&data.dirty()))throw new IOException("ordinary fixed saved data capture no longer owned");
                cut.require(this,acceptedOrdinal,source);cut.requireScalarJournal(rescue,capturedRescueTick());
                var publication=new SavePublication();
                try{
                    var receipt=cut.file.publish((witness,exact)->{
                        var stage=new WorldTimeFiles.Staged(witness.target(),witness.physical());
                        publication.part=SaveWriteUncertain.Part.TRADER_DATA;
                        if(rescue!=null)rescue.ordinaryTraderData(stage,exact);
                        if(stagedWitness!=null)stagedWitness.staged(List.of(stage));
                    });
                    acceptCheckpoint(cut,receipt);
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                }
            }
        }
    }

    /** Native per-dimension CAL-170 empty-map lifecycle on the existing
     * ordinary local exclusive owner. Never partially load an active raid. */
    private boolean ordinaryEmptyRaidScope(String dimension){
        return ordinaryEmptyTraderScope()&&stockStorageOpened.contains(dimension)
                &&(OVERWORLD.equals(dimension)||NETHER.equals(dimension)||END.equals(dimension));
    }
    public synchronized Optional<StockEmptyRaidSave> prepareOrdinaryEmptyRaids(String dimension)throws IOException{
        active();requireKnownSave();
        if(!ordinaryEmptyRaidScope(dimension)||ordinaryEmptyRaidOwners.containsKey(dimension))return Optional.empty();
        try{
            String folder=dimensionPath(dimension)+"/data/minecraft";
            var directory=directory(folder,false);
            // Native first saved-data publication can create only the
            // owned stock dimension's own data directory.
            if(Files.notExists(directory,NOFOLLOW_LINKS)){
                if(!Files.getFileStore(directory(dimensionPath(dimension),true)).supportsFileAttributeView("unix"))return Optional.empty();
                ensureStockDirectory(folder);
            }
            var source=WorldTimeFiles.OrdinaryEmptyRaidSource.capture(root,dimension);
            if(source==null)return Optional.empty();
            var data=new StockEmptyRaidsData(StockEmptyRaidsData.canonical(source.image()),source.image().bytes()==null);
            source.verify();
            var owner=new StockEmptyRaidSave(dimension,source,data);
            ordinaryEmptyRaidOwners.put(dimension,owner);return Optional.of(owner);
        }catch(IOException|IllegalArgumentException unsuitable){return Optional.empty();}
    }
    public final class StockEmptyRaidSave{
        private final String dimension;
        private WorldTimeFiles.OrdinaryEmptyRaidSource source;
        private final StockEmptyRaidsData data;
        private boolean disabled;
        private long acceptedOrdinal;
        private WorldTimeFiles.StagedWitness stagedWitness;
        private StockEmptyRaidSave(String dimension,WorldTimeFiles.OrdinaryEmptyRaidSource source,StockEmptyRaidsData data){
            this.dimension=dimension;this.source=source;this.data=data;
        }
        void observeStage(WorldTimeFiles.StagedWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                if(disabled||stagedWitness!=null||!ordinaryEmptyRaidScope(dimension))throw new IOException("empty raids witness is not owned");
                stagedWitness=Objects.requireNonNull(witness);
            }
        }
        public void disable(){synchronized(SavedWorldStart.this){disabled=true;}}
        public void tick(boolean runs)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyRaidScope(dimension)){disabled=true;return;}
                data.tick(runs);
            }
        }
        OrdinaryFixedSave<WorldTimeFiles.OrdinaryEmptyRaidSource> captureCheckpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyRaidScope(dimension)||!data.dirty())return null;
                var expected=directory(dimensionPath(dimension)+"/data/minecraft",true).resolve("raids.dat");
                if(!source.image().path().equals(expected))throw new IOException("ordinary fixed saved data source changed");
                return new OrdinaryFixedSave<>(this,acceptedOrdinal,data.dirtyEpoch(),rescue,capturedRescueTick(),WorldTimeFiles.captureOrdinaryEmptyRaidData(source,data.pack()));
            }
        }
        private void acceptCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryEmptyRaidSource> cut,
                WorldTimeFiles.FixedOrdinaryReceipt<WorldTimeFiles.OrdinaryEmptyRaidSource> receipt)throws IOException{
            if(disabled||!ordinaryEmptyRaidScope(dimension))throw new IOException("ordinary fixed saved data capture owner changed");
            cut.require(this,acceptedOrdinal,source);
            source=cut.accepted(receipt);acceptedOrdinal++;
            data.checkpointed(cut.dirtyEpoch);
        }
        public boolean hasCheckpointWork(){synchronized(SavedWorldStart.this){return !disabled&&data.dirty();}}
        public void checkpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                if(fixedPending.containsKey(this)){active();requireKnownSave();return;}
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyRaidScope(dimension)){disabled=true;return;}
                var cut=captureCheckpoint();if(cut==null)return;
                publishCheckpoint(cut);
            }
        }
        void publishCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryEmptyRaidSource> cut)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(cut==null||!(!disabled&&ordinaryEmptyRaidScope(dimension)&&data.dirty()))throw new IOException("ordinary fixed saved data capture no longer owned");
                cut.require(this,acceptedOrdinal,source);cut.requireScalarJournal(rescue,capturedRescueTick());
                var publication=new SavePublication();
                try{
                    var receipt=cut.file.publish((witness,exact)->{
                        var stage=new WorldTimeFiles.Staged(witness.target(),witness.physical());
                        publication.part=SaveWriteUncertain.Part.EMPTY_RAIDS;
                        if(rescue!=null)rescue.ordinaryEmptyRaids(dimension,stage,exact);
                        if(stagedWitness!=null)stagedWitness.staged(List.of(stage));
                    });
                    acceptCheckpoint(cut,receipt);
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                }
            }
        }
    }

    /** Native ordinary D606 plaintext custom-boss saved-data bank.
     * It is neither a viewer table nor a command-facing gameplay owner. */
    public synchronized Optional<StockPlainBossSave> prepareOrdinaryPlainBossData()throws IOException{
        active();requireKnownSave();
        if(!ordinaryEmptyTraderScope()||ordinaryPlainBossOwner!=null)return Optional.empty();
        try{
            directory("data/minecraft",true);
            var source=WorldTimeFiles.OrdinaryPlainBossSource.capture(root);
            if(source==null)return Optional.empty();
            var state=StockPlainBossBarsData.canonical(source.image());source.verify();
            ordinaryPlainBossOwner=new StockPlainBossSave(source,state);
            return Optional.of(ordinaryPlainBossOwner);
        }catch(IOException|IllegalArgumentException unsuitable){return Optional.empty();}
    }
    public final class StockPlainBossSave{
        private WorldTimeFiles.OrdinaryPlainBossSource source;
        private final StockPlainBossBarsData data;
        private boolean disabled;
        private long acceptedOrdinal;
        private WorldTimeFiles.StagedWitness stagedWitness;
        private StockPlainBossSave(WorldTimeFiles.OrdinaryPlainBossSource source,StockPlainBossBarsData data){this.source=source;this.data=data;}
        void observeStage(WorldTimeFiles.StagedWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                if(disabled||stagedWitness!=null||!ordinaryEmptyTraderScope())throw new IOException("plaintext boss witness is not owned");
                stagedWitness=Objects.requireNonNull(witness);
            }
        }
        public void disable(){synchronized(SavedWorldStart.this){disabled=true;}}
        OrdinaryFixedSave<WorldTimeFiles.OrdinaryPlainBossSource> captureCheckpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyTraderScope()||!data.dirty())return null;
                var expected=directory("data/minecraft",true).resolve("custom_boss_events.dat");
                if(!source.image().path().equals(expected))throw new IOException("ordinary fixed saved data source changed");
                return new OrdinaryFixedSave<>(this,acceptedOrdinal,0,rescue,capturedRescueTick(),WorldTimeFiles.captureOrdinaryPlainBossData(source,data.pack()));
            }
        }
        private void acceptCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryPlainBossSource> cut,
                WorldTimeFiles.FixedOrdinaryReceipt<WorldTimeFiles.OrdinaryPlainBossSource> receipt)throws IOException{
            if(disabled||!ordinaryEmptyTraderScope())throw new IOException("ordinary fixed saved data capture owner changed");
            cut.require(this,acceptedOrdinal,source);
            source=cut.accepted(receipt);acceptedOrdinal++;
            data.checkpointed();
        }
        public boolean hasCheckpointWork(){synchronized(SavedWorldStart.this){return !disabled&&data.dirty();}}
        public void checkpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                if(fixedPending.containsKey(this)){active();requireKnownSave();return;}
                active();requireKnownSave();
                if(disabled||!ordinaryEmptyTraderScope()){disabled=true;return;}
                var cut=captureCheckpoint();if(cut==null)return;
                publishCheckpoint(cut);
            }
        }
        void publishCheckpoint(OrdinaryFixedSave<WorldTimeFiles.OrdinaryPlainBossSource> cut)throws IOException{
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(cut==null||!(!disabled&&ordinaryEmptyTraderScope()&&data.dirty()))throw new IOException("ordinary fixed saved data capture no longer owned");
                cut.require(this,acceptedOrdinal,source);cut.requireScalarJournal(rescue,capturedRescueTick());
                var publication=new SavePublication();
                try{
                    var receipt=cut.file.publish((witness,exact)->{
                        publication.part=SaveWriteUncertain.Part.PLAIN_BOSS_DATA;
                        if(rescue!=null)rescue.ordinaryPlainBossData(witness,exact);
                        if(stagedWitness!=null&&!witness.alreadyNamed())
                            stagedWitness.staged(List.of(new WorldTimeFiles.Staged(witness.target(),witness.physical())));
                    });
                    acceptCheckpoint(cut,receipt);
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);uncertainSave=uncertain;throw uncertain;
                }
            }
        }
    }

    public synchronized StockStopwatchSave prepareStockStopwatches()throws IOException{
        active();requireNoStockSavedDataCheckpoint();boolean constructing=constructingStockBoot();
        if(constructing)requireBootConstructionRead();else requireKnownSave();
        if(lock.isShared())throw new IOException("stopwatches require an exclusive saved world");
        if(ordinaryStopwatchOwner!=null)throw new IOException("ordinary stopwatch retry already bound");
        var read=startupStopwatchRead==null?captureStartupStopwatches():startupStopwatchRead;
        if(startupStopwatchRead!=null)read.image().verify();startupStopwatchRead=null;
        if(constructing)bootConstruction.remember(read.image());
        return new StockStopwatchSave(read.image(),read.value());
    }
    private StartupSidecar<SavedStopwatches> captureStartupStopwatches()throws IOException{
        var path=directory("data/minecraft",true).resolve("stopwatches.dat");
        var image=WorldTimeFiles.Image.capture(path);
        try{
            var watches=SavedStopwatches.load(image.bytes()==null?Optional.empty():
                    Optional.of(readData(path,true,"stopwatches")));
            image.verify();
            return new StartupSidecar<>(image,watches);
        }catch(IllegalArgumentException invalid){throw new IOException("unsupported saved stopwatches",invalid);}
    }

    public final class StockStopwatchSave {
        private final SavedWorldStart scope=SavedWorldStart.this;
        private final Thread owner=Thread.currentThread();
        private WorldTimeFiles.Image image;
        private final SavedStopwatches watches;
        private OrdinarySavedDataRetry retry;
        private StockStopwatchSave(WorldTimeFiles.Image image,SavedStopwatches watches){
            this.image=image;this.watches=watches;
        }
        private void check()throws IOException{
            active();requireKnownSave();
            if(lock.isShared()||Thread.currentThread()!=owner)
                throw new IOException("stopwatches require their world owner");
        }
        public void handedMillis(long now)throws IOException{
            check();watches.handedMillis(now);
        }
        public static String canonicalId(String raw){return SavedStopwatches.canonical(raw);}
        private void commandClock()throws IOException{
            check();
            if(!watches.started())throw new IOException("stopwatch clock has no monotonic handoff");
        }
        public java.util.OptionalLong elapsedMillis(String id)throws IOException{
            commandClock();return watches.elapsedMillis(id);
        }
        public List<String> ids()throws IOException{
            commandClock();return watches.ids();
        }
        public boolean create(String id)throws IOException{commandClock();return watches.create(id);}
        public boolean restart(String id)throws IOException{commandClock();return watches.restart(id);}
        public boolean remove(String id)throws IOException{commandClock();return watches.remove(id);}
        void observeReissue(WorldTimeFiles.RandomSequenceReissueWitness witness)throws IOException{
            synchronized(SavedWorldStart.this){if(retry==null)throw new IOException("ordinary stopwatch retry not bound");retry.observe(witness);}
        }
        public void retryDue(long now)throws IOException{
            synchronized(SavedWorldStart.this){check();if(retry==null)throw new IOException("ordinary stopwatch retry not bound");image=retry.retryDue(image,now,watches::packed,watches::checkpointed);}
        }
        public void checkpointPeriodic(long now)throws IOException{
            synchronized(SavedWorldStart.this){check();if(retry==null)throw new IOException("ordinary stopwatch retry not bound");image=retry.checkpoint(image,watches.needsSave(),true,now,watches::packed,watches::checkpointed);}
        }
        public void forcePending()throws IOException{
            synchronized(SavedWorldStart.this){check();if(retry!=null)image=retry.forcePending(image,watches::packed,watches::checkpointed);}
        }
        public void checkpoint()throws IOException{
            synchronized(SavedWorldStart.this){
                check();requireNoStockSavedDataCheckpoint();
                if(retry!=null){image=retry.checkpoint(image,watches.needsSave(),false,System.nanoTime(),watches::packed,watches::checkpointed);return;}
                if(!watches.needsSave())return;
                var publication=new SavePublication();
                try{
                    image=WorldTimeFiles.writeSavedData(image,watches.packed(),stages->{
                        publication.part=SaveWriteUncertain.Part.STOPWATCHES;
                        rescueStages(stages);
                    });
                    watches.checkpointed();
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;
                    throw uncertain;
                }
            }
        }
    }

    public record LocalClockStart(LevelData metadata, SavedWorldClocks clocks, boolean advanceTime) {}

    /** Snapshot for the clock-only local owner. Never rewrites level data, clocks or schedules. */
    public LocalClockStart localClockStart()throws IOException{
        active();
        if(!poseContinuity||editableContinuity||!level.spawn().dimension().equals(OVERWORLD))
            throw new IOException("local clock preview requires a pose-only Overworld");
        var storage=directory("data/minecraft",true);
        // Missing schedules are safe; a present file must encode an empty queue.
        var schedule=storage.resolve("scheduled_events.dat");
        try {
            var scheduled=SavedScheduledFunctions.loadStrict(Optional.of(readData(schedule,true,"scheduled_events")));
            if(!scheduled.ids().isEmpty())throw new IOException("local clock preview does not run saved functions");
        }catch(NoSuchFileException missing){
            if(Files.exists(schedule,NOFOLLOW_LINKS))throw missing;
        }catch(IllegalArgumentException invalid){throw new IOException("invalid saved function schedule",invalid);}
        for(var realm:realms){
            var border=directory(dimensionPath(realm.name())+"/data/minecraft",false).resolve("world_border.dat");
            var data=readData(border,false,"world_border");
            if(data.children().get("calcite:world_settings") instanceof CompoundTag settings&&settings.children().containsKey("clocks"))
                throw new IOException("local clock preview does not support saved realm clock overrides");
        }
        try{return new LocalClockStart(level,SavedWorldClocks.load(Optional.of(rawClocks)),advanceTime);}
        catch(IllegalArgumentException invalid){throw new IOException("invalid saved clock state",invalid);}
    }
    /** Frozen saved rule for the prepared player's command-success feedback. */
    public boolean commandFeedback()throws IOException {return flag(rule(rules,"send_command_feedback"),true);}
    public int sleepingPercentage()throws IOException {
        active();return Math.max(0,integer(rule(rules,"players_sleeping_percentage"),100));
    }
    @FunctionalInterface interface BeforeWorldTimePublish { void run() throws IOException; }

    /** Capture the source files while the world lease is held, without changing any of them. */
    public LocalClockSave prepareLocalClockSave() throws IOException {
        requireKnownSave();
        if(stockClockSave!=null)throw new IOException("stock clock save owns the world time files");
        var start=localClockStart();
        var clockFile=directory("data/minecraft",true).resolve("world_clocks.dat");
        var sources=WorldTimeFiles.Sources.capture(root,clockFile);
        if(!start.metadata().equals(LevelDatFile.readCurrent(root))||!rawClocks.equals(readData(clockFile,false,"world_clocks")))
            throw new IOException("time save source changed since the world opened");
        sources.verify();
        if(sources.clocks().bytes()==null)
            start=new LocalClockStart(level,SavedWorldClocks.load(Optional.empty()),advanceTime);
        return new LocalClockSave(start,sources);
    }

    /** One final completed owner snapshot; the existing pose writer runs after time targets are staged. */
    public final class LocalClockSave {
        private final LocalClockStart start;
        private final WorldTimeFiles.Sources sources;
        private boolean used;

        private LocalClockSave(LocalClockStart start,WorldTimeFiles.Sources sources){
            this.start=start;
            this.sources=sources;
        }

        public LocalClockStart start(){return start;}

        public void flush(ClockSavePermit permit)throws IOException{
            if(!permit.belongsTo(SavedWorldStart.this))throw new IOException("world time write belongs to another saved world");
            flush(permit.gameTime(),permit.clocks(),permit.lastPlayed(),permit::flushPose,ignored->{});
        }

        void flush(long gameTime,SavedWorldClocks clocks,long lastPlayed,BeforeWorldTimePublish pose,
                   WorldTimeFiles.Witness witness)throws IOException{
            synchronized(SavedWorldStart.this){
                if(closed||!lock.isValid())throw new IOException("world lease ended before world time write");
                if(used)throw new IOException("world time write already used");
                requireKnownSave();
                directory("data/minecraft",true);
                used=true;
                var publication=new SavePublication();
                try {
                    WorldTimeFiles.write(sources,start.metadata().withTime(gameTime),lastPlayed,clocks,
                            pose,()->publication.part=SaveWriteUncertain.Part.WORLD_TIME,witness,SavedWorldStart.this::rescueStages);
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;
                    throw uncertain;
                }
            }
        }
    }

    public PlayLevelInfoPackets.Border border(){return border(level.spawn().dimension());}
    public PlayLevelInfoPackets.Border border(String dimension){
        return liveBorder(dimension).packet();
    }
    /** The dimension's shared border, advanced by its simulation owner. */
    public PreparedWorldBorder liveBorder(String dimension) {
        var value=borders.get(Objects.requireNonNull(dimension));
        if(value==null)throw new IllegalArgumentException("unknown saved border dimension");
        return value;
    }
    /** Coherent per-border immutable snapshots for the storage lane. */
    public Map<String,PreparedWorldBorder.Settings> borderSettings() {
        var result=new HashMap<String,PreparedWorldBorder.Settings>();
        borders.forEach((name,border)->result.put(name,border.settings()));
        return Map.copyOf(result);
    }
    public PlayLevelInfoPackets.Spawn worldSpawn(){
        var spawn=level.spawn();
        return new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(spawn.dimension(),spawn.pos()),spawn.yaw(),spawn.pitch());
    }
    public LoginConfigurationSession.Configuration configuration(PinnedVanillaRegistrySnapshot registry,String brand)throws IOException {
        checkRegistries(registry);
        return LoginConfigurationSession.Configuration.fromPinnedVanilla(registry,brand);
    }
    private void checkRegistries(PinnedVanillaRegistrySnapshot registry)throws ProtocolException{
        active();
        for(var realm:realms)if(registry.networkId("minecraft:dimension_type",realm.type()).isEmpty())
            throw new ProtocolException("dimension type missing from pinned registry");
        PinnedJoinWire.time(registry,level.time(),clocks);
    }
    public PlayLevelInfoPackets.Time time(PinnedVanillaRegistrySnapshot registry)throws ProtocolException{
        active();return PinnedJoinWire.time(registry,level.time(),clocks);
    }

    /** Read only the pinned metadata and required spawn columns under an existing shared lock. */
    public static Preflight preflight(Path path,PinnedVanillaRegistrySnapshot registry)throws IOException{
        try(var world=open(path,false,false,true)){
            world.checkRegistries(world.registry(registry));
            var start=world.level.spawn();
            var realm=world.realm(start.dimension()).orElseThrow();
            var chunks=world.load(realm,start.pos().x(),start.pos().z(),world.spawnSearch(realm,start.pos()),false,null,true);
            world.savedShapes();
            return new Preflight(realm.name(),world.realms.size(),chunks.columns().size(),chunks.wireBytes());
        }
    }

    /** All disk reads happen here, prior to asking ConfigSpawnBridge to prepare the player. */
    public Prepared prepare(Result verified)throws IOException {
        if(poseContinuity)throw new IOException("continuity world requires a verified player session");
        return prepare(verified,null);
    }

    private synchronized Prepared prepare(Result verified,PlayerSession session)throws IOException {
        active();
        requireKnownSave();
        // The earlier no-peer cut can finish outside this monitor. A new
        // verified reservation remains cheap, but cannot prepare live data
        // while that old physical owner can still be writing.
        awaitTerrainAll();
        var profile=Objects.requireNonNull(verified).profile();
        Optional<PlayerSaveFiles.Loaded> original;
        PlayerSaveFiles.PreparedMigration migration=null;
        try{original=players.load(profile.id());}
        catch(PlayerSaveFiles.VersionMismatch old){
            if(session==null||lock.isShared())throw old;
            migration=players.prepareMigration(profile.id());
            original=Optional.of(new PlayerSaveFiles.Loaded(migration.data(),PlayerSaveFiles.From.CURRENT,Optional.empty()));
        }
        var data=original.map(PlayerSaveFiles.Loaded::data).orElse(null);
        var saved=SavedPlayerPosition.read(data);
        if(saved.dimension().isPresent()&&realm(saved.dimension().orElseThrow()).isEmpty()){
            String unknown=saved.dimension().orElseThrow();boolean managedName=true;
            try{ManagedAnvilRealm.checkIdentity(unknown.substring(0,unknown.indexOf(':')),unknown);}catch(IOException invalid){managedName=false;}
            if(managedName&&Files.exists(directory(dimensionPath(unknown),false).resolve("calcite-world-managed"),LinkOption.NOFOLLOW_LINKS))
                throw new IOException("saved managed realm requires explicit managed local context, not stock spawn fallback");
        }
        var spawn=level.spawn();
        var realm=saved.dimension().flatMap(this::realm).orElseGet(()->realm(spawn.dimension()).orElseThrow());
        var found=saved.position();
        int x,z,radius;
        if(found.isPresent()){
            var p=found.get();
            if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())||
                    Math.abs(p.x())>WORLD_EDGE||Math.abs(p.z())>WORLD_EDGE||p.y()<realm.bounds().minY()||p.y()>=realm.bounds().maxY())
                throw new IOException("saved position is outside the bounded world");
            x=(int)Math.floor(p.x());z=(int)Math.floor(p.z());radius=0;
        } else {
            x=spawn.pos().x();z=spawn.pos().z();
            radius=spawnSearch(realm,spawn.pos());
        }
        if(session!=null)session.claimRealm(realm.name());
        admitUnchangedRealm(realm);
        var orb=session==null?null:session.orbSection;
        if(orb!=null&&(!realm.name().equals(OVERWORLD)||!realm.flat()||found.isEmpty()))
            throw new IOException("ordinary orb requires a saved flat Overworld placement");
        var prepared=new Prepared(profile,realm,original,load(realm,x,z,radius,true,orb),savedShapes(),session);
        if(migration!=null)session.publishMigration(profile.id(),migration);
        return prepared;
    }

    private int spawnSearch(Realm realm,BlockPos pos)throws IOException{
        if(realm.ceiling())throw new IOException("initial spawn search in ceiling terrain is unsupported");
        double distance=distanceToBorder(realm,pos.x(),pos.z());
        if(pos.y()<realm.bounds().minY()||pos.y()>=realm.bounds().maxY()||distance<=0)
            throw new IOException("saved spawn is outside the bounded world");
        int radius=PlayerPlacement.searchRadius(searchRadius,distance);
        if(radius>MAX_SEARCH_RADIUS)throw new IOException("saved spawn search exceeds bounded preload");
        return radius;
    }

    /**
     * Before loading the verified UUID from disk, claim it on this exact locked world instance.
     * This does not kick a connection, block an unrelated player, allocate an entity, or perform I/O.
     */
    public PlayerSession reservePlayer(Result verified)throws IOException {
        return reservePlayer(verified,false,null);
    }
    /** The prepared realm must be exclusive to this owner until its edited stock and terrain are drained. */
    public PlayerSession reserveEditablePlayer(Result verified)throws IOException{
        if(!editableContinuity)throw new IOException("saved terrain edit continuity was not enabled");
        return reservePlayer(verified,true,null);
    }
    /** Opt in to exactly one saved ordinary orb; all other saved entity sections must be empty. */
    public PlayerSession reserveOrdinaryOrbPlayer(Result verified,ChunkPos section)throws IOException{
        return reservePlayer(verified,false,Objects.requireNonNull(section));
    }
    private PlayerSession reservePlayer(Result verified,boolean editing,ChunkPos orbSection)throws IOException{
        Objects.requireNonNull(verified);
        if(!poseContinuity)throw new IOException("verified player continuity was not enabled");
        synchronized(playerSessions){
            active();
            requireKnownSave();
            if(managedRuntime!=null||managedPlayerSource!=null)throw new IOException("ordinary player admission unavailable during private managed owner");
            var id=verified.profile().id();
            if(failedPlayerMigrations.contains(id))throw new IOException("player migration requires inspection before reconnecting");
            if(failedPlayerSessions.contains(id))throw new IOException("player session requires inspection before reconnecting");
            if(closingPlayerWrites)throw new IOException("saved world lease is closing");
            if(playerSessions.containsKey(id)||pendingPlayerSaves.containsKey(id))
                throw new IOException("verified player session or pose write is still in progress");
            if(playerSessions.size()>=MAX_PLAYER_SESSIONS)throw new IOException("too many verified player continuity sessions");
            var session=new PlayerSession(verified,editing,orbSection);
            pendingReconnects.remove(id); // any earlier candidate can never outlive this new reservation
            playerSessions.put(id,session);
            return session;
        }
    }

    private record StockClose(PlayerInventory<Stack> inventory,Stack cursor,int selection,CompoundTag vitals) {
        StockClose(PlayerInventory<Stack> inventory,Stack cursor,int selection){this(inventory,cursor,selection,null);}
    }
    @FunctionalInterface private interface RecipeClose {
        CompoundTag capture(Prepared prepared, Result authenticated)throws ProtocolException;
    }

    private enum PlayerSessionPhase { RESERVED, PREPARING, PREPARED, LIVE, DRAINED, QUEUED, FLUSHING, FAILED, RELEASED }

    /** All current player documents captured on one owner turn, bound to its exact reservation. */
    public final class PlayerCheckpoint {
        private final PlayerSession owner;
        private final CompoundTag data;
        private final String statistics;
        private final byte[] advancements;
        private final long savedTick;
        private final MixedRosterMember rosterMember;
        private boolean handed; // playerSessions monitor; a queued capture is one-use

        private PlayerCheckpoint(PlayerSession owner,PlayerPoseWrite pose,String statistics,byte[] advancements,BoundedPlayTranscript.CloseInfo close){
            this.owner=owner;this.data=pose.data;this.statistics=statistics;
            this.advancements=advancements==null?null:advancements.clone();
            this.savedTick=pose.savedTick;
            var realm=close.savedRealm().orElseThrow();
            rosterMember=new MixedRosterMember(realm.entity(),realm.dimension(),close.snapshot().position(),
                    close.snapshot().profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR);
        }
    }

    // A physical stock UUID key, not an arbitrary or name-derived path. Native
    // record_player_save/by_uuid keys the last handed snapshot of each file.
    enum PendingPlayerFile { DATA, STATISTICS, ADVANCEMENTS }
    record PendingPlayerVersion(long sequence,long tick,boolean departing,boolean writing) {}

    /** Each registered family owns the same immutable payload the actual writer
     * will publish. No pending save is accessible to a new player admission. */
    private final class PendingPlayerSave {
        private final PlayerSession owner;
        private final java.util.concurrent.ExecutorService lane;
        private final PlayerCheckpoint checkpoint;
        private final PlayerPoseWrite departure;
        private final String statistics;
        private final byte[] advancements;
        private final long sequence,tick;
        private final StockWorldRescue acceptedJournal;
        private final boolean acceptedLocal;
        private boolean writing,durable; // playerSessions monitor; durable only after exact terminal write
        private PendingPlayerSave(PlayerSession owner,java.util.concurrent.ExecutorService lane,
                PlayerCheckpoint checkpoint,PlayerPoseWrite departure,String statistics,byte[] advancements,long sequence){
            this.owner=owner;this.lane=lane;this.checkpoint=checkpoint;this.departure=departure;
            this.statistics=statistics;this.advancements=advancements;this.sequence=sequence;
            var journal=rescue;
            acceptedJournal=uncertainSave==null&&journal!=null&&journal.failure()==null?journal:null;
            acceptedLocal=uncertainSave==null&&journal==null&&!lock.isShared()&&!owner.editing&&owner.orbSection==null
                    &&(departure==null||departure.terrain==null&&departure.entities==null);
            tick=departure==null?checkpoint.savedTick:departure.savedTick;
        }
        private boolean has(PendingPlayerFile file){
            return switch(file){
                case DATA->true;
                case STATISTICS->statistics!=null;
                case ADVANCEMENTS->advancements!=null;
            };
        }
    }

    // The documents are redecoded from the actual kept family, not from the
    // old file or a fabricated admission. Empty progress means not kept in
    // this family; it is not a statement that the corresponding file is absent.
    record PendingDepartureDocuments(long sequence,long tick,CompoundTag data,
            Optional<HistoricalPlayerProgress.Loaded> statistics,
            Optional<HistoricalPlayerProgress.Loaded> advancements) {}

    final class PendingDepartureRead {
        private final PendingPlayerSave family;
        private PendingDepartureRead(PendingPlayerSave family){this.family=family;}

        private void requireCurrent()throws IOException{
            synchronized(playerSessions){
                if(closed||!lock.isValid())throw new IOException("pending departure world lease ended");
                requireKnownSave();
                var owner=family.owner;
                UUID id=owner.verified.profile().id();
                var queued=pendingPlayerSaves.get(id);
                var phase=owner.phase.get();
                if(playerSessions.get(id)!=owner||failedPlayerSessions.contains(id)||failedPlayerMigrations.contains(id)
                        ||queued==null||queued.isEmpty()||queued.getLast()!=family
                        ||family.departure==null||(phase!=PlayerSessionPhase.QUEUED&&phase!=PlayerSessionPhase.FLUSHING))
                    throw new IOException("pending departure read is stale or failed");
                // Native wait_player waits for unkept earlier files (statistics
                // that haven't been handed with the departure, for example).
                // Do not return old disk data in place of an unresolved key.
                if(queued.size()>1){
                    var prior=queued.getFirst();
                    if((!family.has(PendingPlayerFile.STATISTICS)&&prior.has(PendingPlayerFile.STATISTICS))
                            ||(!family.has(PendingPlayerFile.ADVANCEMENTS)&&prior.has(PendingPlayerFile.ADVANCEMENTS)))
                        throw new IOException("previous progress must finish before pending departure can be read");
                }
            }
        }

        /** Bound to one extant generation; an acknowledgement racing with a
         * read invalidates the receipt. Never consult the old physical file. */
        PendingDepartureDocuments read()throws IOException{
            requireCurrent();
            UUID id=family.owner.verified.profile().id();
            var data=PlayerSaveFiles.readPrepared(id,PlayerSaveFiles.prepare(id,family.departure.data));
            var statistics=family.statistics==null?Optional.<HistoricalPlayerProgress.Loaded>empty():
                    Optional.of(PlayerStatisticsFiles.readPendingSnapshot(id,family.statistics));
            var advancements=family.advancements==null?Optional.<HistoricalPlayerProgress.Loaded>empty():
                    Optional.of(PlayerProgressFiles.readPendingAdvancements(family.advancements));
            requireCurrent();
            return new PendingDepartureDocuments(family.sequence,family.tick,data,statistics,advancements);
        }
    }

    /** A verified next connection may decode the predecessor's immutable full family
     * while its writer is pending, without taking the UUID or the world I/O monitor.
     * It cannot admit PLAY before the exact prior physical save has succeeded. */
    public Optional<PendingReconnect> capturePendingReconnect(
            calcite.wire.LoginConfigurationSession.VerifiedPreparation verified)throws IOException{
        return capturePendingReconnect(Objects.requireNonNull(verified).result());
    }

    Optional<PendingReconnect> capturePendingReconnect(Result candidate)throws IOException{
        UUID id=Objects.requireNonNull(candidate).profile().id();
        PendingPlayerSave family;
        synchronized(playerSessions){
            var queued=pendingPlayerSaves.get(id);
            if(queued==null||queued.isEmpty()||pendingReconnects.containsKey(id)
                    ||failedPlayerSessions.contains(id)||failedPlayerMigrations.contains(id))return Optional.empty();
            active();requireKnownSave();
            family=queued.getLast();
            if(family.owner.verified==candidate||family.departure==null||family.statistics==null||family.advancements==null)
                return Optional.empty();
        }
        var reader=new PendingDepartureRead(family);
        PendingDepartureDocuments docs;
        try{docs=reader.read();}
        catch(IOException racedOrInvalid){return Optional.empty();} // ordinary path retains all writer/failure fences
        synchronized(playerSessions){
            try{reader.requireCurrent();}
            catch(IOException raced){return Optional.empty();}
            if(pendingReconnects.containsKey(id))return Optional.empty();
            var handoff=new PendingReconnect(candidate,family,docs);
            pendingReconnects.put(id,handoff);
            return Optional.of(handoff);
        }
    }

    public final class PendingReconnect implements AutoCloseable {
        private final Result candidate;
        private final PendingPlayerSave family;
        private final PendingDepartureDocuments documents;
        private PendingReconnect(Result candidate,PendingPlayerSave family,PendingDepartureDocuments documents){
            this.candidate=candidate;this.family=family;this.documents=documents;
        }
        long generation(){return family.sequence;}
        private void requireNext(Result verified)throws IOException{
            // caller holds the reservation monitor; a new normal reservation also
            // invalidates this one-use receipt, even if it subsequently leaves.
            UUID id=candidate.profile().id();
            active();requireKnownSave();
            if(verified!=candidate||pendingReconnects.get(id)!=this||!family.durable
                    ||playerSessions.containsKey(id)||pendingPlayerSaves.containsKey(id)
                    ||failedPlayerSessions.contains(id)||failedPlayerMigrations.contains(id))
                throw new IOException("pending reconnect has no durable predecessor or is stale");
        }
        public PlayerSession reserveAfterWrite(calcite.wire.LoginConfigurationSession.VerifiedPreparation verified)throws IOException{
            return reserveAfterWrite(Objects.requireNonNull(verified).result());
        }
        PlayerSession reserveAfterWrite(Result verified)throws IOException{
            UUID id=candidate.profile().id();
            synchronized(SavedWorldStart.this){
                synchronized(playerSessions){requireNext(verified);}
                var saved=players.load(id).orElseThrow(()->new IOException("departing player is missing after handoff"));
                var stats=WorldTimeFiles.Image.capture(directory("players/stats",true).resolve(id+".json"));
                var progress=WorldTimeFiles.Image.capture(directory("players/advancements",true).resolve(id+".json"));
                if(saved.from()!=PlayerSaveFiles.From.CURRENT||!saved.data().equals(documents.data())
                        ||!Arrays.equals(stats.bytes(),family.statistics.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        ||!Arrays.equals(progress.bytes(),family.advancements))
                    throw new IOException("departing player family differs after handoff");
                synchronized(playerSessions){
                    requireNext(verified);
                    return reservePlayer(verified); // original admission checks, one live reservation only
                }
            }
        }
        @Override public void close(){
            synchronized(playerSessions){pendingReconnects.remove(candidate.profile().id(),this);}
        }
    }

    private PendingPlayerSave registerPendingPlayer(PlayerSession owner,java.util.concurrent.ExecutorService lane,
            PlayerCheckpoint checkpoint,PlayerPoseWrite departure,String statistics,byte[] advancements)throws IOException {
        synchronized(playerSessions){
            UUID id=owner.verified.profile().id();
            active();
            if(closingPlayerWrites||playerSessions.get(id)!=owner||(checkpoint!=null&&failedPlayerSessions.contains(id))||failedPlayerMigrations.contains(id))
                throw new IOException("stale, closing or failed player save owner");
            var queued=pendingPlayerSaves.get(id);
            if(queued!=null&&(checkpoint!=null||queued.size()!=1||queued.getFirst().departure!=null
                    ||queued.getFirst().owner!=owner||queued.getFirst().lane!=lane))
                throw new IOException("player save was already handed to its ordered storage lane");
            if(checkpoint!=null&&checkpoint.handed)throw new IOException("resident checkpoint capture was already handed off");
            if(pendingPlayerSequence==Long.MAX_VALUE)throw new IOException("player save sequence exhausted");
            var next=new PendingPlayerSave(owner,lane,checkpoint,departure,statistics,advancements,++pendingPlayerSequence);
            pendingPlayerSaves.computeIfAbsent(id,key->new ArrayList<>(2)).add(next);
            if(checkpoint!=null)checkpoint.handed=true;
            return next;
        }
    }

    private void beginPendingPlayer(PendingPlayerSave next)throws IOException{
        synchronized(playerSessions){
            var id=next.owner.verified.profile().id();
            var queued=pendingPlayerSaves.get(id);
            if(playerSessions.get(id)!=next.owner||queued==null||queued.isEmpty()||queued.getFirst()!=next||next.writing)
                throw new IOException("player save publication is stale or out of order");
            next.writing=true;
        }
    }

    private void retirePendingPlayer(PendingPlayerSave exact){
        synchronized(playerSessions){
            var id=exact.owner.verified.profile().id();
            var queued=pendingPlayerSaves.get(id);
            if(queued==null||!queued.remove(exact))throw new IllegalStateException("unknown player save publication");
            if(queued.isEmpty())pendingPlayerSaves.remove(id);
        }
    }

    /** A wait-only receipt; neither cancelling the waiter nor running the work ahead of
     * earlier checkpoints may bypass the established writer order. */
    private record SaveReceipt<T>(java.util.concurrent.FutureTask<T> write)
            implements java.util.concurrent.Future<T>{
        @Override public boolean cancel(boolean interrupt){return false;}
        @Override public boolean isCancelled(){return false;}
        @Override public boolean isDone(){return write.isDone();}
        @Override public T get()throws InterruptedException,java.util.concurrent.ExecutionException{return write.get();}
        @Override public T get(long n,java.util.concurrent.TimeUnit unit)
                throws InterruptedException,java.util.concurrent.ExecutionException,java.util.concurrent.TimeoutException{
            return write.get(n,unit);
        }
    }

    /** Offline storage preparation, owner close snapshot, then explicit storage-lane pose commit. */
    public final class PlayerSession implements AutoCloseable {
        private final Result verified;
        private final boolean editing;
        private final ChunkPos orbSection;
        private String claimedRealm; // playerSessions monitor
        private final AtomicReference<PlayerSessionPhase> phase=new AtomicReference<>(PlayerSessionPhase.RESERVED);
        private Prepared prepared;
        private Optional<PlayerPoseWrite> detached=Optional.empty();
        private String statisticsSnapshot;
        private byte[] advancementSnapshot;
        // Storage-lane baseline, updated only after a successful resident publication.
        private PlayerSaveFiles.CheckpointSource checkpointSource;
        private byte[] coupledGuestPrimary;
        private boolean checkpointFailed;

        private PlayerSession(Result verified,boolean editing,ChunkPos orbSection){
            this.verified=verified;this.editing=editing;this.orbSection=orbSection;
        }
        private void claimRealm(String dimension)throws IOException{
            synchronized(playerSessions){
                if(playerSessions.get(verified.profile().id())!=this)throw new IOException("verified player reservation was cancelled");
                for(var peer:playerSessions.values()){
                    if(peer!=this&&dimension.equals(peer.claimedRealm)){
                        if(orbSection!=null||peer.orbSection!=null)
                            throw new IOException("saved realm already has a conflicting entity owner");
                        if(editing||peer.editing)throw new IOException("saved realm already has a conflicting edit owner");
                    }
                }
                claimedRealm=dimension;
            }
        }

        public Prepared prepare()throws IOException {
            if(!phase.compareAndSet(PlayerSessionPhase.RESERVED,PlayerSessionPhase.PREPARING))
                throw new IOException("verified player storage preparation already used");
            try{
                prepared=SavedWorldStart.this.prepare(verified,this);
                if(!phase.compareAndSet(PlayerSessionPhase.PREPARING,PlayerSessionPhase.PREPARED))
                    throw new IOException("verified player preparation was cancelled");
                return prepared;
            }catch(IOException|RuntimeException e){close();throw e;}
        }

        /** Cancellation cannot release this UUID while its verified migration is published. */
        private synchronized void publishMigration(UUID id,PlayerSaveFiles.PreparedMigration migration)throws IOException {
            if(phase.get()!=PlayerSessionPhase.PREPARING)throw new IOException("player migration was cancelled");
            var writer=new PlayerSaveFiles(directory("players/data",true),Clock.systemUTC());
            var publication=new SavePublication();
            try{
                writer.publishMigration(migration,()->publication.part=SaveWriteUncertain.Part.PLAYER);
            }catch(IOException|RuntimeException failure){
                if(publication.part==null)throw failure;
                synchronized(playerSessions){failedPlayerMigrations.add(id);}
                throw new IOException("player migration may be partial; inspect this player's save before reconnecting",failure);
            }
        }

        /** Call from BoundedPlayTranscript.Host.closed for the same owner's exact admission. */
        public void drained(Result authenticated,BoundedPlayTranscript.CloseInfo close)throws IOException {
            capture(authenticated,close,null,null);
        }

        /** Freeze the explicitly selected initial book along with this pose-only owner's close. */
        public void drainedFreshRecipeBook(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                                           PreparedFreshRecipeBook book)throws IOException{
            if(editing)throw new IOException("initial recipe book requires a pose-only owner");
            capture(authenticated,close,null,Objects.requireNonNull(book)::boundPlayerData);
        }

        /** Freeze the current player's verified recipe settings in the same clean pose save. */
        public void drainedSavedRecipeBook(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PreparedSavedRecipeBook book)throws IOException {
            if(editing)throw new IOException("saved recipe book requires a pose-only owner");
            capture(authenticated,close,null,Objects.requireNonNull(book)::boundPlayerData);
        }

        /** Atomically retain owner-backed ordinary stock plus pose. No cursor, crafting grid or equipment is discarded. */
        public void drainedStock(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                                 PlayerInventory<Stack> authoritative,Stack cursor)throws IOException{
            capture(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),cursor,-1),null);
        }

        /** Capture ordinary selected stock for a non-editing ticketed player. */
        public void drainedSelectedStock(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PlayerInventory<Stack> authoritative,Stack cursor,int selected)throws IOException {
            if(editing||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS)
                throw new IOException("invalid selected stock close");
            capture(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),cursor,selected),null);
        }

        /** Freeze the live survival health with the same inventory and pose assignment. */
        public void drainedLiveStock(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PlayerInventory<Stack> authoritative,Stack cursor,int selected,calcite.runtime.StockPlayVitals vitals)throws IOException {
            if(editing||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS)throw new IOException("invalid live stock close");
            capture(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),cursor,selected,
                    Objects.requireNonNull(vitals).snapshot()),null);
        }

        /** Freeze live stock and its owning recipe book in the same player save. */
        public void drainedLiveStockWithBook(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PlayerInventory<Stack> authoritative,Stack cursor,int selected,calcite.runtime.StockPlayVitals vitals,
                PreparedSavedRecipeBook savedBook,calcite.runtime.PreparedFreshRecipeBook freshBook)throws IOException {
            if(editing||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS||(savedBook!=null&&freshBook!=null))
                throw new IOException("invalid live stock book close");
            RecipeClose book=savedBook!=null?savedBook::boundPlayerData:
                    freshBook!=null?freshBook::boundPlayerData:null;
            capture(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),cursor,selected,
                    Objects.requireNonNull(vitals).snapshot()),book);
        }

        /** Native set_icon for this exact live player; the owner snapshots it with the real carried state. */
        public Optional<CompoundTag> modifyWaypointIcon(String style,boolean recolor,Integer color)throws IOException {
            if(editing||phase.get()!=PlayerSessionPhase.LIVE)
                throw new IOException("locator icon requires a live stock player");
            return prepared.modifyWaypointIcon(style,recolor,color);
        }

        /** Capture the live ticketed owner without ending its admission or changing its inventory. */
        public CompoundTag checkpointLiveStock(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PlayerInventory<Stack> authoritative,int selected,calcite.runtime.StockPlayVitals vitals)throws IOException {
            if(editing||phase.get()!=PlayerSessionPhase.LIVE||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS)
                throw new IOException("invalid resident player checkpoint");
            return prepared.capturePose(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),null,selected,
                    Objects.requireNonNull(vitals).snapshot()),null,true).orElseThrow().data;
        }

        /** Capture the active recipe book too, when this owner has one bound. */
        public PlayerCheckpoint checkpointLiveStockSnapshot(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PlayerInventory<Stack> authoritative,int selected,calcite.runtime.StockPlayVitals vitals,
                PreparedSavedRecipeBook savedBook,calcite.runtime.PreparedFreshRecipeBook freshBook,
                String statistics,byte[] advancements)throws IOException {
            if(editing||phase.get()!=PlayerSessionPhase.LIVE||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS
                    ||(savedBook!=null&&freshBook!=null))
                throw new IOException("invalid resident player checkpoint");
            RecipeClose book=savedBook!=null?savedBook::boundPlayerData:freshBook!=null?freshBook::boundPlayerData:null;
            var pose=prepared.capturePose(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),null,selected,
                    Objects.requireNonNull(vitals).snapshot()),book,true).orElseThrow();
            return new PlayerCheckpoint(this,pose,statistics,advancements,close);
        }

        // Inspect only this lease's indexed versions; no serialized or pending
        // private player data escapes the reservation.
        Optional<PendingPlayerVersion> pendingPlayerVersion(PendingPlayerFile file){
            synchronized(playerSessions){
                var queued=pendingPlayerSaves.get(verified.profile().id());
                if(queued!=null)for(int at=queued.size()-1;at>=0;at--){
                    var pending=queued.get(at);
                    if(pending.owner==this&&pending.has(file))
                        return Optional.of(new PendingPlayerVersion(pending.sequence,pending.tick,
                                pending.departure!=null,pending.writing));
                }
                return Optional.empty();
            }
        }

        // The original authenticated result and reservation must still own the
        // departing generation. This private-world read receipt is not a new
        // login, and cannot be used by a subsequent generation of this UUID.
        Optional<PendingDepartureRead> openPendingDepartureRead(Result authenticated)throws IOException{
            synchronized(playerSessions){
                if(closed||!lock.isValid())throw new IOException("pending departure world lease ended");
                requireKnownSave();
                UUID id=verified.profile().id();
                if(authenticated!=verified||playerSessions.get(id)!=this||failedPlayerSessions.contains(id)
                        ||failedPlayerMigrations.contains(id))
                    throw new IOException("pending departure read requires its exact original owner");
                var queued=pendingPlayerSaves.get(id);
                if(queued==null||queued.isEmpty()||queued.getLast().departure==null)return Optional.empty();
                var receipt=new PendingDepartureRead(queued.getLast());
                receipt.requireCurrent();return Optional.of(receipt);
            }
        }

        /** Actual stock autosave lane handoff, without changing the existing
         * one-flight checkpoint rule or sharing a mutable inventory. */
        public java.util.concurrent.Future<Void> queueCheckpoint(PlayerCheckpoint snapshot,
                java.util.concurrent.ExecutorService storage)throws IOException {
            Objects.requireNonNull(storage);
            if(Objects.requireNonNull(snapshot).owner!=this||phase.get()!=PlayerSessionPhase.LIVE
                    ||prepared.coordinator.get()!=Thread.currentThread())
                throw new IOException("checkpoint handoff requires its live tick owner");
            var family=registerPendingPlayer(this,storage,snapshot,null,snapshot.statistics,snapshot.advancements);
            var write=new java.util.concurrent.FutureTask<Void>(()->{
                try{
                    beginPendingPlayer(family);
                    writeCheckpoint(family.checkpoint.data,family.statistics,family.advancements,family.tick,family);
                    return null;
                }
                catch(IOException|RuntimeException failed){
                    // The ordinary checkpoint error path may already have set
                    // this exact fence. A malformed ordering must fence too.
                    checkpointFailed=true;
                    synchronized(playerSessions){failedPlayerSessions.add(verified.profile().id());}
                    throw failed;
                }finally{retirePendingPlayer(family);}
            });
            try{storage.execute(write);}
            catch(java.util.concurrent.RejectedExecutionException failed){
                synchronized(playerSessions){retirePendingPlayer(family);snapshot.handed=false;}
                throw failed;
            }
            return new SaveReceipt<>(write);
        }

        public void writeCheckpoint(PlayerCheckpoint snapshot)throws IOException{
            if(Objects.requireNonNull(snapshot).owner!=this)throw new IOException("checkpoint belongs to another player session");
            synchronized(playerSessions){
                if(snapshot.handed)throw new IOException("resident checkpoint capture was already handed off");
            }
            writeCheckpoint(snapshot.data,snapshot.statistics,snapshot.advancements,snapshot.savedTick);
        }

        /** Called on the serialized storage lane, including when a later close is already queued. */
        public void writeCheckpoint(CompoundTag snapshot)throws IOException{
            writeCheckpoint(snapshot,null,null,capturedRescueTick());
        }

        private void writeCheckpoint(CompoundTag snapshot,String statistics,byte[] advancements,long savedTick)throws IOException {
            writeCheckpoint(snapshot,statistics,advancements,savedTick,null);
        }
        private void writeCheckpoint(CompoundTag snapshot,String statistics,byte[] advancements,long savedTick,PendingPlayerSave family)throws IOException {
            if(prepared!=null&&prepared.coordinator.get()==Thread.currentThread())throw new IOException("resident checkpoint requires the storage lane");
            synchronized(SavedWorldStart.this){
                try{
                    active();requirePendingPlayerWrite(family);
                    var state=phase.get();
                    if(editing||checkpointFailed||(state!=PlayerSessionPhase.LIVE&&state!=PlayerSessionPhase.DRAINED
                            &&state!=PlayerSessionPhase.QUEUED))
                        throw new IOException("resident player checkpoint is unavailable");
                    if(prepared.original.isPresent()&&prepared.original.orElseThrow().from()!=PlayerSaveFiles.From.CURRENT)
                        throw new IOException("checkpoint cannot replace a recovered player file");
                    var writer=new PlayerSaveFiles(directory("players/data",true),Clock.systemUTC());
                    if(checkpointSource==null){
                        var captured=writer.captureCheckpoint(verified.profile().id());
                        var original=prepared.original.map(PlayerSaveFiles.Loaded::data);
                        if(!original.equals(captured.current()))throw new IOException("player data changed before checkpoint");
                        checkpointSource=captured.source();
                    }
                    UUID id=verified.profile().id();
                    var stats=statistics==null?null:new PlayerStatisticsFiles(root).prepareSnapshot(id,statistics);
                    var progress=advancements==null?null:new PlayerProgressFiles(root).prepareAdvancementsSnapshot(id,advancements);
                    // No player file or journal is published before all admitted progress targets have passed preflight.
                    if(stats!=null)stats.verify();
                    if(progress!=null)progress.verify();
                    publishCheckpoint(writer,snapshot,stats,progress,savedTick);
                }catch(IOException|RuntimeException failure){
                    checkpointFailed=true;
                    synchronized(playerSessions){failedPlayerSessions.add(verified.profile().id());}
                    throw failure;
                }
            }
        }

        private void publishCheckpoint(PlayerSaveFiles writer,CompoundTag snapshot,
                PlayerProgressFiles.PreparedSnapshot stats,PlayerProgressFiles.PreparedSnapshot progress,long savedTick)throws IOException {
            if(coupledGuestPrimary==null&&orbSection==null){
                boolean[] begun={false};
                try{
                    var cut=OrdinaryPlayerSaveCut.capture(root,verified.profile().id(),writer,checkpointSource,snapshot,
                            stats,progress,savedTick,rescue,false);
                    checkpointSource=cut.publish(()->begun[0]=true).accept(cut);
                }catch(IOException|RuntimeException failure){
                    checkpointFailed=true;
                    if(begun[0])synchronized(playerSessions){failedPlayerSessions.add(verified.profile().id());}
                    throw failure;
                }
                return;
            }
            var ready=PlayerSaveFiles.prepareCheckpoint(checkpointSource,snapshot);
            if(coupledGuestPrimary!=null&&!java.util.Arrays.equals(coupledGuestPrimary,ready.bytes()))
                throw new IOException("paired guest departure encoded player image changed");
            boolean[] begun={false};
            try{
                checkpointSource=writer.publishCheckpoint(ready,()->{
                    if(rescue!=null)rescue.playerCheckpoint(verified.profile().id(),ready.bytes(),
                            stats==null?null:stats.changedBytes(),progress==null?null:progress.changedBytes(),savedTick);
                    begun[0]=true;
                });
                // The family is already journaled before the first player rename. The actual files
                // still publish in native order; the journal, not a fictional multi-file transaction,
                // is what permits an interrupted publication to recover all changed documents.
                if(stats!=null)stats.publish(bytes->{});
                if(progress!=null)progress.publish(bytes->{});
            }catch(IOException|RuntimeException failure){
                checkpointFailed=true;
                if(begun[0])synchronized(playerSessions){failedPlayerSessions.add(verified.profile().id());}
                throw failure;
            }
        }

        /** Only the currently authenticated ordinary player, with a named rescue
         * writer and no queued checkpoint, can join a held cursor item to a close
         * snapshot. Fresh/unproven or unjournaled worlds keep the ordinary return. */
        public boolean canCoupleGuestDeparture(Result authenticated)throws IOException{
            if(rescue==null||editing||orbSection!=null||phase.get()!=PlayerSessionPhase.LIVE||checkpointFailed
                    ||authenticated!=verified||prepared==null||prepared.coordinator.get()!=Thread.currentThread()
                    ||prepared.original.isEmpty()||prepared.original.orElseThrow().from()!=PlayerSaveFiles.From.CURRENT)return false;
            synchronized(playerSessions){
                return playerSessions.get(verified.profile().id())==this&&!pendingPlayerSaves.containsKey(verified.profile().id())
                        &&!failedPlayerSessions.contains(verified.profile().id());
            }
        }

        /** Compare the exact ordinary player primary AND backup and the held
         * entity row, append one durable rescue frame, then publish the actual
         * entity sidecar. The same detached pose is the existing async departure
         * family's only player target; a journal cut can recover both images.
         * A known preflight refusal returns false. No fallback after journal attempt. */
        public boolean coupledGuestDeparture(Result admission,Result authenticated,BoundedPlayTranscript.CloseInfo close,
                PlayerInventory<Stack> authoritative,int selected,calcite.runtime.StockPlayVitals vitals,
                PreparedSavedRecipeBook savedBook,calcite.runtime.PreparedFreshRecipeBook freshBook,
                calcite.runtime.LiveItemEntities.GuestDepartureDrop drop)throws IOException{
            synchronized(SavedWorldStart.this){
                if(!canCoupleGuestDeparture(admission)||(close.reason()!=BoundedPlayTranscript.CloseReason.PEER_EOF
                        &&close.reason()!=BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN)
                        ||close.failure().isPresent()||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS
                        ||(savedBook!=null&&freshBook!=null)||!close.snapshot().profile().body().alive())return false;
                String dimension=close.savedRealm().map(PlaySavedRealmTransfer.Anchor::dimension).orElse(null);
                if(dimension==null||!stockStorageOpened.contains(dimension))return false;
                var store=stockEntityStorage(dimension);
                if(!drop.current(store))return false;
                var writer=new PlayerSaveFiles(directory("players/data",true),Clock.systemUTC());
                UUID id=verified.profile().id();
                final PlayerSaveFiles.CheckpointSource source;
                final PlayerPoseWrite pose;
                final PlayerSaveFiles.CoupledImages images;
                try{
                    if(checkpointSource==null){
                        var current=writer.captureCheckpoint(id);
                        if(!prepared.original.map(PlayerSaveFiles.Loaded::data).equals(current.current()))return false;
                        source=current.source();
                    }else source=checkpointSource;
                    RecipeClose book=savedBook!=null?savedBook::boundPlayerData:freshBook!=null?freshBook::boundPlayerData:null;
                    pose=prepared.capturePose(authenticated,close,new StockClose(authoritative,null,selected,
                            Objects.requireNonNull(vitals).snapshot()),book,true).orElseThrow();
                    images=writer.prepareCoupledImages(source,pose.data);
                }catch(IOException|RuntimeException refused){return false;}
                boolean[] attempted={false};
                try{
                    var pos=drop.position();
                    long now=Clock.systemUTC().instant().getEpochSecond();
                    if(now<0||now>0xffff_ffffL)return false;
                    var saved=store.write(Map.of(pos,drop.before()),Map.of(pos,drop.after()),(int)now,()->{},records->{
                        if(!canCoupleGuestDeparture(admission)||!drop.current(store)||records.size()!=1||records.get(pos)==null)
                            throw new IOException("guest departure family changed before journal");
                        writer.verifyUnpublishedCoupled(images);
                        attempted[0]=true;
                        rescue.guestDeparture(id,images.next(),dimensionPath(dimension)+"/entities",pos,records.get(pos),pose.savedTick);
                    });
                    if(!attempted[0])throw new IOException("guest departure entity row was not journaled");
                    // No guest callbacks or other owner turns intervene between
                    // the accepted frozen images and this one-shot admission.
                    checkpointSource=source;coupledGuestPrimary=images.next();prepared.detached=true;detached=Optional.of(pose);
                    if(!phase.compareAndSet(PlayerSessionPhase.LIVE,PlayerSessionPhase.DRAINED))
                        throw new IOException("guest departure player phase changed after journal");
                    drop.publishSaved(store,saved.get(pos));
                    return true;
                }catch(IOException|RuntimeException failure){
                    if(!attempted[0])return false;
                    phase.set(PlayerSessionPhase.FAILED);fenceFailedSession();
                    throw fenceStockEntityWrite(failure);
                }
            }
        }

        /** Explicit editable route: selection, stock, pose and owner terrain freeze together after drain. */
        public void drainedEditedStock(Result authenticated,BoundedPlayTranscript.CloseInfo close,
                                       PlayerInventory<Stack> authoritative,Stack cursor,int selected)throws IOException{
            if(!editing||selected<0||selected>=PlayerInventory.HOTBAR_SLOTS)throw new IOException("invalid edited stock selection");
            capture(authenticated,close,new StockClose(Objects.requireNonNull(authoritative),cursor,selected),null);
        }

        private void capture(Result authenticated,BoundedPlayTranscript.CloseInfo close,StockClose stock,
                             RecipeClose book)throws IOException{
            if(phase.get()!=PlayerSessionPhase.LIVE)throw new IOException("verified player session is not live");
            if(editing&&(stock==null||stock.selection()<0))throw new IOException("saved edit owner requires its complete stock/pose close");
            try{detached=prepared.capturePose(authenticated,close,stock,book);}
            catch(IOException|RuntimeException failure){
                if(editing&&prepared.detached)phase.set(PlayerSessionPhase.FAILED);
                throw failure;
            }
            if(!phase.compareAndSet(PlayerSessionPhase.LIVE,PlayerSessionPhase.DRAINED))
                throw new IllegalStateException("verified player drain changed phase");
        }

        public synchronized void stageAdvancements(Result authenticated,byte[] snapshot)throws IOException {
            if(authenticated!=verified||phase.get()!=PlayerSessionPhase.DRAINED||detached.isEmpty()
                    ||advancementSnapshot!=null)throw new IOException("advancements require this player's drained save");
            advancementSnapshot=Objects.requireNonNull(snapshot).clone();
        }

        /** Attach the immutable statistics view captured by this verified player's owner. */
        public synchronized void stageStatistics(Result authenticated,String snapshot)throws IOException {
            if(authenticated!=verified||phase.get()!=PlayerSessionPhase.DRAINED||detached.isEmpty()
                    ||statisticsSnapshot!=null)
                throw new IOException("statistics require this player's drained save");
            statisticsSnapshot=Objects.requireNonNull(snapshot);
        }

        /**
         * Hand the ordinary departing player's complete captured family to the stock serial
         * storage lane. No encoding, I/O or wait on the writer on the tick owner. While
         * queued neither a later progress attachment nor a discard can change this family.
         * Earlier resident writes on the same lane still precede it. The UUID remains
         * reserved through publication: held bytes do not authorize a second admission.
         */
        public synchronized Optional<java.util.concurrent.Future<Boolean>> queueOrdinaryDeparture(
                java.util.concurrent.ExecutorService storage)throws IOException {
            Objects.requireNonNull(storage);
            if(phase.get()!=PlayerSessionPhase.DRAINED)throw new IOException("player has no drained departure to queue");
            var pose=detached.orElse(null);
            if(editing||orbSection!=null||pose==null||pose.terrain!=null||pose.entities!=null)return Optional.empty();
            if(prepared.coordinator.get()!=Thread.currentThread())throw new IOException("player save handoff requires the tick owner");
            // stageAdvancements copied its caller's bytes. A rejected handoff
            // restores the drained phase and leaves any earlier pending keys.
            if(!phase.compareAndSet(PlayerSessionPhase.DRAINED,PlayerSessionPhase.QUEUED))
                throw new IOException("player save handoff was already used");
            final PendingPlayerSave family;
            try{family=registerPendingPlayer(this,storage,null,pose,statisticsSnapshot,advancementSnapshot);}
            catch(IOException|RuntimeException invalid){
                phase.compareAndSet(PlayerSessionPhase.QUEUED,PlayerSessionPhase.DRAINED);
                throw invalid;
            }
            var write=new java.util.concurrent.FutureTask<Boolean>(()->{
                boolean saved=false;
                try{
                    beginPendingPlayer(family);
                    if(!phase.compareAndSet(PlayerSessionPhase.QUEUED,PlayerSessionPhase.FLUSHING))
                        throw new IOException("stale player save handoff");
                    if(prepared.coordinator.get()==Thread.currentThread())throw new IOException("player pose flush requires the storage lane");
                    active();
                    family.departure.write(family.statistics,family.advancements,family);
                    saved=true;
                    return true;
                }catch(IOException|RuntimeException failure){
                    phase.set(PlayerSessionPhase.FAILED);
                    fenceFailedSession();
                    throw failure;
                }finally{
                    synchronized(playerSessions){
                        family.durable=saved;
                        retirePendingPlayer(family);
                        if(saved){phase.set(PlayerSessionPhase.RELEASED);remove();}
                    }
                }
            });
            try{storage.execute(write);}
            catch(java.util.concurrent.RejectedExecutionException rejected){
                retirePendingPlayer(family);
                phase.compareAndSet(PlayerSessionPhase.QUEUED,PlayerSessionPhase.DRAINED);
                throw rejected;
            }
            return Optional.of(new SaveReceipt<>(write));
        }

        /**
         * Explicitly finish on a storage lane. Clean close writes verified authoritative pose only.
         * A failed Play close does not overwrite prior data. A failed storage write fences this UUID
         * for the remaining world lease. A possibly partial write fences the world lease as well.
         */
        public void flush()throws IOException {
            if(phase.get()!=PlayerSessionPhase.DRAINED)throw new IOException("verified player session has not drained");
            if(prepared.coordinator.get()==Thread.currentThread())throw new IOException("player pose flush requires the storage lane");
            if(!phase.compareAndSet(PlayerSessionPhase.DRAINED,PlayerSessionPhase.FLUSHING))
                throw new IOException("verified player pose flush already started");
            try{
                active();
                var pose=detached.orElse(null);
                if(pose!=null&&pose.terrain==null&&pose.entities==null){
                    // Native save_player_as sends the departing player's complete family
                    // in one request. Do not change the separate coupled edit/orb owner.
                    pose.write(statisticsSnapshot,advancementSnapshot);
                }else{
                    if(pose!=null)pose.write();
                    if(statisticsSnapshot!=null){
                        UUID id=verified.profile().id();
                        new PlayerStatisticsFiles(root).saveSnapshot(id,statisticsSnapshot,
                                bytes->rescueFile("players/stats/"+id+".json",bytes));
                    }
                    if(advancementSnapshot!=null){
                        UUID id=verified.profile().id();
                        new PlayerProgressFiles(root).saveAdvancementsSnapshot(id,advancementSnapshot,
                                bytes->rescueFile("players/advancements/"+id+".json",bytes));
                    }
                }
                phase.set(PlayerSessionPhase.RELEASED);
                remove();
            }catch(IOException|RuntimeException failed){
                phase.set(PlayerSessionPhase.FAILED);
                fenceFailedSession();
                throw failed;
            }
        }

        /** Called after the Play owner has stopped, including when its close callback failed. */
        public void closeAfterPlayShutdown(){
            for(;;){
                var current=phase.get();
                if(current==PlayerSessionPhase.FAILED){fenceFailedSession();return;}
                if(current!=PlayerSessionPhase.LIVE)return;
                if(phase.compareAndSet(current,PlayerSessionPhase.FAILED)){
                    fenceFailedSession();
                    return;
                }
            }
        }

        private void fenceFailedSession(){
            synchronized(playerSessions){
                failedPlayerSessions.add(verified.profile().id());
                // An editing owner retains its realm claim until the world lease ends.
                if(!editing)playerSessions.remove(verified.profile().id(),this);
            }
        }

        /** A clean owner close captured a write, rather than only clearing admission. */
        public boolean hasDetachedWrite() {
            return phase.get()==PlayerSessionPhase.DRAINED&&detached.isPresent();
        }

        public boolean hasDrained(){return phase.get()==PlayerSessionPhase.DRAINED;}

        /** Release a drained admission after its transport failed, without publishing its snapshot. */
        public void discardDrained()throws IOException {
            if(!phase.compareAndSet(PlayerSessionPhase.DRAINED,PlayerSessionPhase.RELEASED))
                throw new IOException("verified player session is not drained");
            detached=Optional.empty();
            statisticsSnapshot=null;
            advancementSnapshot=null;
            remove();
        }

        /** Cancel unused/configuring claims. Does not discard a live or unflushed admission. */
        @Override public synchronized void close(){
            for(;;){
                var current=phase.get();
                if(current!=PlayerSessionPhase.RESERVED&&current!=PlayerSessionPhase.PREPARING&&current!=PlayerSessionPhase.PREPARED)return;
                if(phase.compareAndSet(current,PlayerSessionPhase.RELEASED)){remove();return;}
            }
        }

        private void remove(){
            synchronized(playerSessions){playerSessions.remove(verified.profile().id(),this);}
        }
        private void starting()throws IOException {
            if(phase.get()!=PlayerSessionPhase.PREPARED)throw new IOException("verified player session is not prepared");
        }
        private void activate()throws ProtocolException {
            if(!phase.compareAndSet(PlayerSessionPhase.PREPARED,PlayerSessionPhase.LIVE))
                throw new ProtocolException("verified player session is not available for Play");
        }
    }

    /** Explicit saved-realm target. This only reads and validates terrain, never signs in or moves a player. */
    public synchronized Landing prepareLanding(Result verified,String dimension,BlockPos feet)throws IOException {
        active();
        if(editableContinuity)throw new IOException("editable continuity does not authorize realm handoffs");Objects.requireNonNull(verified);Objects.requireNonNull(feet);
        var target=realm(identifier(dimension)).orElseThrow(()->new IOException("requested saved realm is unavailable"));
        if(Math.abs((long)feet.x())>=WORLD_EDGE||Math.abs((long)feet.z())>=WORLD_EDGE||
                feet.y()<target.bounds().minY()||feet.y()>=target.bounds().maxY()-1||distanceToBorder(target,feet.x()+.5,feet.z()+.5)<=0)
            throw new IOException("landing is outside the saved realm");
        admitUnchangedRealm(target);
        var columns=load(target,feet.x(),feet.z(),0,false).columns();
        var terrain=new SpawnTerrain((x,z)->columns.get(new ChunkPos(x,z)).terrain());
        if(!terrain.fits(feet.x(),feet.y(),feet.z()))throw new IOException("saved realm landing is obstructed");
        return new Landing(verified.profile(),target,feet,columns);
    }

    /** A portal exit retains its fractional position within the validated block. */
    public synchronized Landing prepareLanding(Result verified,String dimension,Vec3 position)throws IOException {
        Objects.requireNonNull(position);
        if(!Double.isFinite(position.x())||!Double.isFinite(position.y())||!Double.isFinite(position.z()))
            throw new IOException("invalid portal landing");
        var feet=new BlockPos((int)Math.floor(position.x()),(int)Math.floor(position.y()),(int)Math.floor(position.z()));
        var validated=prepareLanding(verified,dimension,feet);
        return new Landing(verified.profile(),validated.realm,position,validated.columns,null);
    }

    /** Off-owner preparation for bounded default-world or verified saved-block death respawn. No saved pose is reused. */
    public synchronized WorldRespawn prepareWorldRespawn(Result verified)throws IOException{
        active();
        if(editableContinuity)throw new IOException("editable continuity does not authorize realm respawn");Objects.requireNonNull(verified);
        var spawn=level.spawn();var realm=realm(spawn.dimension()).orElseThrow();
        int x=spawn.pos().x(),z=spawn.pos().z();
        var saved=players.load(verified.profile().id()).map(PlayerSaveFiles.Loaded::data);
        if(level.difficulty().hardcore()||level.gameType()!=0||keepInventory||immediateRespawn||realm.ceiling()||
                PlayerPlacement.searchRadius(searchRadius,distanceToBorder(realm,x,z))!=0)
            throw new IOException("saved respawn requires ordinary survival and radius zero");
        if(saved.isPresent()){
            var state=saved.get().children();
            for(String key:List.of("Inventory","equipment","active_effects","post_effects","attributes")){
                var value=state.get(key);
                if(value!=null&&!(value instanceof ListTag ls&&ls.elements().isEmpty())&&
                        !(value instanceof CompoundTag cp&&cp.children().isEmpty()))
                    throw new IOException("saved respawn cannot discard nonempty gameplay data: "+key);
            }
            if(finite(state.get("XpP"),0)!=0||integer(state.get("XpLevel"),0)!=0||integer(state.get("XpTotal"),0)!=0)
                throw new IOException("saved respawn cannot discard saved experience");
        }
        var weather=readData(directory("data/minecraft",true).resolve("weather.dat"),false,"weather");
        if(flag(weather.children().get("raining"),false)||flag(weather.children().get("thundering"),false))
            throw new IOException("saved respawn requires clear weather");
        boolean missing=false;LoadedColumns destination=null;
        Optional<BlockSpawn> configured=saved.flatMap(d->parsedBlockSpawn(d.children().get("respawn")));
        if(configured.isPresent()){
            var block=configured.orElseThrow();
            var configuredRealm=realm(block.dimension()).orElse(null);
            if(configuredRealm!=null){
                var p=block.pos();
                boolean nether=isPinnedNether(configuredRealm);
                if(block.forced()&&(!configuredRealm.name().equals(OVERWORLD)||!configuredRealm.type().equals(OVERWORLD)))
                    throw new IOException("forced saved respawn requires the bounded vanilla Overworld");
                if(Math.abs((long)p.x())>=WORLD_EDGE-4||Math.abs((long)p.z())>=WORLD_EDGE-4||
                        p.y()<configuredRealm.bounds().minY()+(nether?3:2)||p.y()>=configuredRealm.bounds().maxY()-4)
                    throw new IOException("recorded respawn block is outside the supported terrain bounds");
                if(!nether&&(!configuredRealm.name().equals(OVERWORLD)||!configuredRealm.type().equals(OVERWORLD)))
                    throw new IOException("saved respawn block requires the vanilla Overworld or Nether");
                if(nether&&netherAnchor.get().stage()!=AnchorStage.FRESH)
                    throw new IOException("saved anchor requires an unused Nether realm for this world lease");
                var cohort=load(configuredRealm,p.x(),p.z(),0,true);
                var here=cohort.columns().get(p.chunk()).terrain();
                if(block.forced()){
                    // Native findRespawnAndUseSpawnBlock puts the body one tenth above the saved block,
                    // not at a terrain-search height or the floor derived from a dismount collision shape.
                    if(distanceToBorder(configuredRealm,p.x()+.5,p.z()+.5)<=.31)
                        throw new IOException("forced saved respawn is outside the supported border");
                    boolean targetOpen=forcedOrdinaryOpen(here.block(p.x()&15,p.y(),p.z()&15));
                    boolean aboveOpen=forcedOrdinaryOpen(here.block(p.x()&15,p.y()+1,p.z()&15));
                    if(targetOpen&&aboveOpen){
                        return new WorldRespawn(new Landing(verified.profile(),configuredRealm,
                                new Vec3(p.x()+.5,p.y()+.1,p.z()+.5),cohort.columns(),cohort.packetDigest()),
                                new AuthoritativeMovement.Angles(block.yaw(),block.pitch()),false);
                    }
                }else{
                    int requiredBiome=nether?VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:nether_wastes")):
                            ChunkProperties.vanilla26_4_1().plainsBiome();
                    if(requiredBiome<0||here.biome(p.x()&15,p.y(),p.z()&15)!=requiredBiome)
                        throw new IOException("saved respawn requires the verified plain Overworld or Nether Wastes biome");
                    var edges=liveBorder(configuredRealm.name()).bounds();
                    var bounds=new SavedBedDismount.Border(edges.west(),edges.north(),edges.east(),edges.south());
                    SavedBedDismount.States states=(bx,by,bz)->cohort.columns().get(new ChunkPos(bx>>4,bz>>4)).terrain().block(bx&15,by,bz&15);
                    var shapes=savedShapes();
                    if(nether){
                        var anchor=SavedAnchorDismount.select(states,shapes,bounds,p);
                        if(anchor.isPresent())return prepareAnchorCharge(verified,configuredRealm,cohort,p,anchor.orElseThrow());
                    }else{
                        var stand=SavedBedDismount.select(states,shapes,bounds,p,block.yaw());
                        if(stand.isPresent()){
                            var found=stand.orElseThrow();
                            return new WorldRespawn(new Landing(verified.profile(),configuredRealm,found.point(),cohort.columns(),cohort.packetDigest()),
                                    new AuthoritativeMovement.Angles(found.yaw(),0F),false);
                        }
                    }
                }
                missing=true;
                if(configuredRealm.equals(realm)&&p.chunk().equals(spawn.pos().chunk()))destination=cohort;
            }
        }
        if(destination==null)destination=load(realm,x,z,0,true);
        var columns=destination.columns();
        var terrain=new SpawnTerrain((cx,cz)->columns.get(new ChunkPos(cx,cz)).terrain());
        int y=terrain.safeColumnY(x,z).orElseThrow(()->new IOException("saved respawn spawn column is obstructed or has no safe floor"));
        if(y<realm.bounds().minY()||y>=realm.bounds().maxY()-1)
            throw new IOException("saved respawn is outside destination world height");
        return new WorldRespawn(new Landing(verified.profile(),realm,new Vec3(x+.5,y,z+.5),columns,destination.packetDigest()),
                new AuthoritativeMovement.Angles(spawn.yaw(),spawn.pitch()),missing);
    }

    private static boolean isPinnedNether(Realm realm){return NETHER.equals(realm.name())&&NETHER.equals(realm.type())&&!realm.bounds().hasSky();}

    private void admitUnchangedRealm(Realm realm)throws IOException {
        if(!isPinnedNether(realm))return;
        for(;;){
            var lease=netherAnchor.get();
            if(lease.stage()==AnchorStage.RAW_LEASE)return;
            if(lease.stage()!=AnchorStage.FRESH)throw new IOException("anchor charge owns this bounded Nether realm until restart");
            if(netherAnchor.compareAndSet(lease,new AnchorLease(AnchorStage.RAW_LEASE,null)))return;
        }
    }
    private WorldRespawn prepareAnchorCharge(Result verified,Realm realm,LoadedColumns cohort,BlockPos anchor,
                                             SavedAnchorDismount.Stand selected)throws IOException {
        var exact=new HashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        cohort.columns().forEach((p,column)->exact.put(p,column.loaded()));
        // This is a disposable off-owner edit rehearsal. Nothing installed or on disk changes here.
        var replacement=SavedLightingWorld.fromLoaded(realm.bounds(),anchor.chunk(),exact);
        var changed=replacement.replaceBlock(anchor,selected.after()).orElseThrow(()->new IOException("anchor charge did not change"));
        if(changed.previousState()!=selected.before())throw new IOException("rehearsed anchor source mismatch");
        var write=replacement.prepareSave();
        if(!write.chunks().equals(List.of(anchor.chunk())))
            throw new IOException("anchor requires a charge whose block/light change stays inside one saved chunk");
        var packet=replacement.snapshot(anchor.chunk()).orElseThrow();
        if(cohort.wireBytes()-cohort.columns().get(anchor.chunk()).packet().encode().length
                +packet.encode().length>MAX_PREPARED_WIRE_BYTES)
            throw new IOException("rehearsed anchor body exceeds saved preload budget");
        var after=new HashMap<>(cohort.columns());
        after.put(anchor.chunk(),new Column(exact.get(anchor.chunk()),packet));
        var found=selected.landing();
        return new WorldRespawn(new Landing(verified.profile(),realm,found.point(),Map.copyOf(after),null),
                new AuthoritativeMovement.Angles(found.yaw(),0F),false,anchor,write);
    }

    /**
     * Explicit post-drain persistence under this exact open world lock. This limited path writes one
     * existing Anvil slot; it does not save new player data or reopen/refresh another realm cohort.
     */
    public synchronized void writeAnchorCharge(int timestamp)throws IOException {
        active();
        requireKnownSave();
        var lease=netherAnchor.get();
        if(lease.stage()!=AnchorStage.DRAINED)throw new ProtocolException("committed anchor charge is not ready for one-shot save");
        var target=lease.installed();
        var at=target.anchor.chunk();var region=SavedWorldWritePlan.Region.containing(at);
        var folder=directory(dimensionPath(NETHER)+"/region",true);
        // Confirm an existing regular data file before requesting the writable handle.
        if(!Files.readAttributes(folder.resolve("r."+region.x()+"."+region.z()+".mca"),BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
            throw new IOException("anchor save region is not an existing regular file");
        try(var file=AnvilRegionFile.open(folder,region.x(),region.z(),true)){
            target.anchorWrite.writeTo(Map.of(region,file),AnvilCompression.DEFLATE,timestamp);
            netherAnchor.set(new AnchorLease(AnchorStage.WRITTEN,target));
        }
    }

    private static boolean forcedOrdinaryOpen(int id)throws IOException {
        // Pinned native isSolid/isLiquid of these states. Excluded states do not get guessed,
        // notably attached blocks, unknown collisions, the original sign/plate/banner exceptions,
        // beds, and respawn anchors, which use their own original precedence/rules.
        String name=VanillaWorldRegistries.v26_4_1().blockAt(id).name();
        return switch(name){
            case "minecraft:air","minecraft:cave_air","minecraft:void_air" -> true;
            case "minecraft:stone" -> false;
            default -> throw new IOException("unsupported forced saved respawn state: "+name);
        };
    }

    private record BlockSpawn(String dimension,BlockPos pos,float yaw,float pitch,boolean forced){}
    private static Optional<BlockSpawn> parsedBlockSpawn(Tag raw){
        try{
            var tag=compound(raw).children();
            var id=identifier(text(tag.get("dimension")));
            if(!(tag.get("pos") instanceof IntArrayTag pos)||pos.value().length!=3)return Optional.empty();
            float yaw=(float)finite(tag.get("yaw"),Double.NaN),pitch=(float)finite(tag.get("pitch"),Double.NaN);
            if(!(yaw>=-180&&yaw<=180&&pitch>=-90&&pitch<=90))return Optional.empty();
            int[] xyz=pos.value();
            return Optional.of(new BlockSpawn(id,new BlockPos(xyz[0],xyz[1],xyz[2]),yaw,pitch,flag(tag.get("forced"),false)));
        }catch(IOException invalid){return Optional.empty();}
    }

    /** Exact saved landing, its look, and whether the recorded spawn could not be used. */
    public final class WorldRespawn {
        private final Landing landing;
        private final AuthoritativeMovement.Angles facing;
        private final boolean missing;
        private final BlockPos anchor;
        private final SavedWorldWritePlan anchorWrite;
        private Thread anchorOwner;
        private WorldRespawn(Landing landing,AuthoritativeMovement.Angles facing,boolean missing){
            this(landing,facing,missing,null,null);
        }
        private WorldRespawn(Landing landing,AuthoritativeMovement.Angles facing,boolean missing,BlockPos anchor,SavedWorldWritePlan anchorWrite){
            this.landing=landing;this.facing=facing;this.missing=missing;this.anchor=anchor;this.anchorWrite=anchorWrite;
        }
        public Optional<BlockPos> anchor(){active();return Optional.ofNullable(anchor);}
        /** The exact authenticated respawn on its world actor is the sole mutating publication point. */
        public void commitAnchor(Result verified)throws IOException {
            active();
            if(anchor==null||!landing.matches(verified,SavedWorldStart.this))throw new ProtocolException("invalid anchor charge authority");
            var lease=netherAnchor.get();
            if(lease.stage()!=AnchorStage.FRESH||!netherAnchor.compareAndSet(lease,new AnchorLease(AnchorStage.LIVE,this)))
                throw new ProtocolException("anchor charge is stale or already committed");
            anchorOwner=Thread.currentThread();
        }
        public void drainAnchor(){
            active();
            var lease=netherAnchor.get();
            if(anchorOwner!=Thread.currentThread()||lease.stage()!=AnchorStage.LIVE||lease.installed()!=this||
                    !netherAnchor.compareAndSet(lease,new AnchorLease(AnchorStage.DRAINED,this)))
                throw new IllegalStateException("anchor charge can only drain on its live owner");
        }
        public Landing landing(){active();return landing;}
        public AuthoritativeMovement.Angles facing(){active();return facing;}
        public boolean missing(){active();return missing;}
        public PlayLevelInfoPackets.Spawn defaultSpawn(){active();return worldSpawn();}
        public PlayLevelInfoPackets.Border border(){active();return SavedWorldStart.this.border(landing.dimension());}
        public PlayLevelInfoPackets.Time time(PinnedVanillaRegistrySnapshot registry)throws ProtocolException{
            return SavedWorldStart.this.time(registry);
        }
        public PlayJoinPackets.Difficulty difficulty(){active();return difficulty;}
        public boolean difficultyLocked(){active();return level.difficulty().locked();}
    }

    /** The already-decoded target. Chunk bodies can safely cross to a read worker; collision stays on the owner. */
    public final class Landing {
        private final LoginPackets.Profile profile;
        private final Realm realm;
        private final Vec3 position;
        private final Map<ChunkPos,Column> columns;
        private final MovementShapeCatalog shapes;
        private final byte[] packetDigest;
        private final AtomicReference<Thread> collisionOwner=new AtomicReference<>();

        private Landing(LoginPackets.Profile profile,Realm realm,BlockPos feet,Map<ChunkPos,Column> columns)throws IOException {
            this(profile,realm,new Vec3(feet.x()+.5,feet.y(),feet.z()+.5),columns,null);
        }
        private Landing(LoginPackets.Profile profile,Realm realm,Vec3 position,Map<ChunkPos,Column> columns,byte[] packetDigest)throws IOException {
            this.profile=profile;this.realm=realm;this.position=position;this.columns=columns;this.packetDigest=packetDigest;
            shapes=savedShapes();
        }
        private SavedWorldStart world(){return SavedWorldStart.this;}
        public boolean matches(Result verified,SavedWorldStart source){
            return SavedWorldStart.this==source&&!closed&&lock.isValid()&&profile.equals(verified.profile());
        }
        public String dimension(){active();return realm.name();}
        public String dimensionType(){active();return realm.type();}
        public Vec3 position(){active();return position;}
        public List<PinnedJoinWire.NamedDimension> catalogue(){
            active();
            return realms.stream().map(r->new PinnedJoinWire.NamedDimension(r.name(),r.type(),r.seaLevel(),difficulty,r.flat(),false)).toList();
        }
        public boolean difficultyLocked(){active();return level.difficulty().locked();}
        /** Prevalidated saved-only input to a distinct target distance graph. */
        public Map<ChunkPos,ChunkPacket> distanceCohort(){
            active();return detachedPackets(columns);
        }

        public PlayRegistryResume.View view(int radius){
            active();
            return new PlayRegistryResume.View(p->{
                active();return Optional.ofNullable(columns.get(p)).map(Column::packet);
            },PlayerChunkView.Rate.vanilla(),radius,2,2,PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        }
        public AuthoritativeMovement.World collision(){
            active();
            if(!collisionOwner.compareAndSet(null,Thread.currentThread()))throw new IllegalStateException("saved realm collision already handed off");
            return savedCollision(realm,columns,shapes,()->{
                active();
                if(Thread.currentThread()!=collisionOwner.get())throw new IllegalStateException("saved realm collision owner changed");
            });
        }
    }

    private synchronized MovementShapeCatalog savedShapes()throws IOException {
        if(movementShapes==null)movementShapes=MovementShapeCatalog.builtin();
        return movementShapes;
    }

    private AuthoritativeMovement.World savedCollision(Realm realm,Map<ChunkPos,Column> loaded,MovementShapeCatalog shapes,Runnable owner) {
        var border=liveBorder(realm.name());
        return new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
            private int state(int x,int y,int z){
                var c=loaded.get(new ChunkPos(x>>4,z>>4));
                if(c==null)throw new IllegalStateException("motion left the prevalidated saved realm cohort");
                return c.terrain().block(x&15,y,z&15);
            }
            @Override public BlockRaycast.Border border(AuthoritativeMovement.Snapshot at){owner.run();return border.bounds();}
            @Override public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot p,Aabb area,MovementCollisionWorld.Query q){
                owner.run();
                if(area.maxX()-area.minX()>32||area.maxY()-area.minY()>32||area.maxZ()-area.minZ()>32)
                    throw new IllegalStateException("motion exceeds saved realm collision budget");
                var out=new ArrayList<BodyKinematics.Contact>();
                for(int z=(int)Math.floor(area.minZ())-1;z<=(int)Math.floor(area.maxZ())+1;z++)
                    for(int y=(int)Math.floor(area.minY())-1;y<=(int)Math.floor(area.maxY())+1;y++)
                        for(int x=(int)Math.floor(area.minX())-1;x<=(int)Math.floor(area.maxX())+1;x++){
                            var shape=shapes.byState(state(x,y,z));
                            if(shape.boxes().isEmpty())continue;
                            var moved=shape.move(x,y,z);
                            if(moved.boxes().stream().anyMatch(area::intersects))
                                out.add(new BodyKinematics.Contact(new calcite.game.BlockPos(x,y,z),moved));
                        }
                return out;
            }
            @Override public boolean isAir(AuthoritativeMovement.Snapshot p,calcite.game.BlockPos at){
                owner.run();return state(at.x(),at.y(),at.z())==0;
            }
        });
    }

    private LoadedColumns load(Realm realm,int x,int z,int radius,boolean fingerprint)throws IOException {
        return load(realm,x,z,radius,fingerprint,null);
    }
    private LoadedColumns load(Realm realm,int x,int z,int radius,boolean fingerprint,ChunkPos orb)throws IOException {
        return load(realm,x,z,radius,fingerprint,orb,ticketedBootstrap);
    }
    private LoadedColumns load(Realm realm,int x,int z,int radius,boolean fingerprint,ChunkPos orb,
                               boolean projectBlockEntities)throws IOException {
        var folder=dimensionPath(realm.name());
        var region=directory(folder+"/region",true);
        var entityDir=directory(folder+"/entities",false);
        SavedChunkFeed.BlockEntityProjection projection=(c,n)->Optional.empty();
        if(ticketedBootstrap)projection=FreshStockLighting::project;
        else if(projectBlockEntities)projection=(c,n)->Optional.of(FreshStockLighting.project(c,n)
                .orElseThrow(()->new IOException("unsupported saved block entity at "+c)));
        var feed=chunkFeed(region,realm,projection);
        var entityStore=ticketedBootstrap&&orb==null?new ItemEntityAnvil(entityDir):null;
        var chunks=new HashMap<ChunkPos,Column>();
        MessageDigest digest=null;
        if(fingerprint)try{digest=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException unavailable){throw new AssertionError("required SHA-256 missing",unavailable);}
        long wireBytes=0;
        int area=PlayerPlacement.SPAWN_RADIUS;
        for(int cx=((x-radius)>>4)-area;cx<=((x+radius)>>4)+area;cx++)
            for(int cz=((z-radius)>>4)-area;cz<=((z+radius)>>4)+area;cz++){
                var p=new ChunkPos(cx,cz);
                awaitTerrainRegion(realm.name(),p);
                var source=feed.readLoaded(p);
                if(source.isEmpty()&&ticketedBootstrap){
                    generateBootstrap(realm.name(),p);
                    source=feed.readLoaded(p);
                }
                var loaded=source.orElseThrow(()->new IOException("missing required FULL Anvil chunk "+p));
                if(!projectBlockEntities&&!loaded.entityPositions().isEmpty())throw new IOException("block entities are not activated by the saved bootstrap");
                if(entityStore!=null)entityStore.read(p);
                else if(orb==null)requireNoSavedEntities(entityDir,p);
                var packet=loaded.packet();
                byte[] body=packet.encode();
                wireBytes+=body.length;
                if(wireBytes>MAX_PREPARED_WIRE_BYTES)throw new IOException("saved spawn exceeds prepared chunk packet budget");
                if(digest!=null){
                    int n=body.length;
                    digest.update((byte)(n>>>24));digest.update((byte)(n>>>16));
                    digest.update((byte)(n>>>8));digest.update((byte)n);digest.update(body);
                }
                chunks.put(p,new Column(loaded,packet));
            }
        var checked=orb==null?null:OrdinaryOrbAnvil.read(entityDir,chunks.keySet(),orb);
        return new LoadedColumns(Map.copyOf(chunks),digest==null?null:digest.digest(),wireBytes,checked);
    }

    public final class Prepared implements PlayerPlacement.LevelAccess {
        public boolean keepInventory() { active(); return keepInventory; }
        public boolean immediateRespawn() { active(); return immediateRespawn; }
        public boolean hardcore() { active(); return level.difficulty().hardcore(); }
        public boolean naturalHealthRegeneration() throws IOException {
            active();
            return flag(rule(rules,"natural_health_regeneration"),true);
        }
        public boolean blockDrops() throws IOException {
            active();
            return flag(rule(rules,"block_drops"),true);
        }
        /** Saved environmental damage rules used by the ticketed player owner. */
        public boolean environmentalDamage(String ruleName) throws IOException {
            active();
            if(!Set.of("drowning_damage","fire_damage","fall_damage").contains(ruleName))
                throw new IllegalArgumentException("unknown environmental damage rule");
            return flag(rule(rules,ruleName),true);
        }
        public PlayJoinPackets.Difficulty playDifficulty() { active(); return difficulty; }
        private final LoginPackets.Profile owner;
        private final Realm realm;
        private final CompoundTag data;
        private final byte[] packetDigest;
        private final Optional<PlayerSaveFiles.Loaded> original;
        private final PlayerSession continuity;
        private final Map<ChunkPos,Column> chunks;
        private final SpawnTerrain terrain;
        private final AtomicReference<Thread> coordinator=new AtomicReference<>();
        private PlayerPlacement placement;
        private PlaySavedRealmTransfer.Anchor anchor;
        private final MovementShapeCatalog shapes;
        private boolean detached,collisionGranted;
        private boolean waypointIconEdited;
        private CompoundTag waypointIcon;

        private Optional<CompoundTag> modifyWaypointIcon(String style,boolean recolor,Integer color)throws IOException {
            check();
            if(detached||continuity==null||editable!=null||orbOwner!=null)
                throw new IOException("locator icon requires a resident player owner");
            var fields=new LinkedHashMap<String,Tag>();
            Tag prior=waypointIconEdited?waypointIcon:data.children().get("locator_bar_icon");
            if(prior instanceof CompoundTag c)fields.putAll(c.children());
            if(style!=null)fields.put("style",new StringTag(calcite.wire.ConfigurationPackets.id(style)));
            if(recolor){
                if(color==null)fields.remove("color");else fields.put("color",new IntTag(color));
            }
            boolean plain=!(fields.get("style") instanceof StringTag s)||s.value().equals("minecraft:default");
            waypointIconEdited=true;
            if(plain&&!fields.containsKey("color"))waypointIcon=null;
            else {
                fields.putIfAbsent("style",new StringTag("minecraft:default"));
                waypointIcon=new CompoundTag(fields);
            }
            return Optional.ofNullable(waypointIcon);
        }
        private int joinedSelected;
        private PlayJoinPackets.GameMode joinedMode;
        private Optional<PlayJoinPackets.GameMode> joinedPrevious=Optional.empty();
        private PlayJoinPackets.Abilities joinedAbilities;
        private EditableCohort editable;
        private PlayPlayerStatus vitals;
        private StatusAdmission stagedRegeneration;
        private final OrdinaryOrbAnvil ordinaryOrb;
        private PreparedOrdinaryOrb orbOwner;

        private Prepared(LoginPackets.Profile owner,Realm realm,Optional<PlayerSaveFiles.Loaded> original,LoadedColumns loaded,
                         MovementShapeCatalog shapes,PlayerSession continuity){
            this.owner=owner;this.realm=realm;this.original=original;this.continuity=continuity;
            this.chunks=loaded.columns();this.packetDigest=loaded.packetDigest();this.shapes=shapes;
            this.ordinaryOrb=loaded.orb();
            this.data=original.map(PlayerSaveFiles.Loaded::data).orElseGet(()->new CompoundTag(Map.of()));
            terrain=new SpawnTerrain((x,z)->{
                var c=chunks.get(new ChunkPos(x,z));
                return c==null?null:c.terrain();
            });
        }
        /** Verify two detached read-only cohorts before any player can enter Play. */
        public void requireDisjointLocalOverworld(Prepared other)throws IOException{
            active();
            if (other.localCohortWorld()!=SavedWorldStart.this||coordinator.get()!=null||other.coordinator.get()!=null||
                    !realm.name().equals(OVERWORLD)||!other.realm.name().equals(OVERWORLD))
                throw new IOException("local cohort requires two unused Overworld poses under the same lease");
            if (chunks.keySet().stream().anyMatch(other.chunks::containsKey))
                throw new IOException("prepared local player cohorts overlap");
        }

        private SavedWorldStart localCohortWorld(){return SavedWorldStart.this;}

        /** The clock-only preview never dispatches saved block or fluid work. Check before handoff. */
        public void requireLocalClockCohort()throws IOException{
            active();
            if(coordinator.get()!=null||!realm.name().equals(OVERWORLD))
                throw new IOException("local clocks require an unused saved Overworld cohort");
            if(ordinaryOrb!=null)
                throw new IOException("local clocks do not run the checked ordinary orb owner");
            for(var column:chunks.values()){
                var fields=column.loaded().originalDocument().tag().children();
                for(var key:List.of("block_ticks","fluid_ticks")){
                    var tag=fields.get(key);
                    if(tag!=null&&(!(tag instanceof ListTag ticks)||!ticks.elements().isEmpty()))
                        throw new IOException("local clock preview does not run saved "+key);
                }
            }
        }

        public PlayerPlacement begin(Result authenticated,LongSupplier random)throws IOException{
            active();
            if(!authenticated.profile().equals(owner))throw new IOException("prepared save does not belong to the authenticated profile");
            if(continuity!=null)continuity.starting();
            if(!coordinator.compareAndSet(null,Thread.currentThread()))throw new IOException("player bootstrap already used");
            return placement=PlayerPlacement.begin(owner.id(),new PlayerPlacement.Settings(PlayJoinPackets.GameMode.values()[level.gameType()],
                    false,searchRadius),this,id->{check();if(!id.equals(owner.id()))throw new IOException("other player save");return data;},random,playerEntitySeeds);
        }
        public PlayJoinPackets.Prefix prefix(PinnedVanillaRegistrySnapshot registry,Result verified,PlayerPlacement.Join joined,
                                          int maxPlayers,int viewDistance,int simulationDistance,boolean secureChat)throws ProtocolException{
            check();
            if(!owner.equals(verified.profile())||!joined.dimension().equals(realm.name())||!chunks.containsKey(joined.chunk()))
                throw new ProtocolException("joined player is outside the prepared world cohort");
            var dimensions=realms.stream().map(r->new PinnedJoinWire.NamedDimension(r.name(),r.type(),r.seaLevel(),
                    difficulty,r.flat(),false)).toList();
            return PinnedJoinWire.prefix(registry,verified,joined,dimensions,new JoinWirePrefix.Settings(level.difficulty().hardcore(),
                    maxPlayers,viewDistance,simulationDistance,reducedDebug,immediateRespawn,limitedCrafting,secureChat,level.difficulty().locked()));
        }

        /** Before a dry pose-only owner starts, check the whole fixed collision cohort, not just spawn. */
        public void requireDryWalkingCohort() throws IOException {
            active();
            if(continuity==null||continuity.editing||coordinator.get()!=null||
                    !realm.name().equals(OVERWORLD)||!realm.type().equals(OVERWORLD))
                throw new IOException("dry walking requires an unopened stock Overworld pose owner");
            for(var column:chunks.values()) {
                var terrain=column.terrain();
                for(int section=0;section<terrain.sectionCount();section++) {
                    if(terrain.counts(section).fluid()!=0)throw new IOException("dry walking cohort contains fluid");
                }
            }
        }

        public Optional<HistoricalPlayerProgress.Loaded> savedAdvancements(Result verified,PlayerPlacement.Join joined)throws IOException {
            check();
            if(continuity==null||placement==null||!placement.committed(joined)||!owner.equals(verified.profile())||
                    !owner.id().equals(joined.player()))
                throw new ProtocolException("saved advancements require the committed verified player");
            return new PlayerProgressFiles(root).load(PlayerProgressFiles.Kind.ADVANCEMENTS,owner.id());
        }

        /** Locate statistics for this committed player under the same exclusive save and UUID lease. */
        public Optional<HistoricalPlayerProgress.Loaded> savedStatistics(Result verified,PlayerPlacement.Join joined)throws IOException {
            check();
            if(continuity==null||placement==null||!placement.committed(joined)||!owner.equals(verified.profile())||
                    !owner.id().equals(joined.player()))
                throw new ProtocolException("saved statistics require the committed verified player");
            synchronized(SavedWorldStart.this){
                active();requireKnownSave();
                if(lock.isShared())throw new IOException("owned statistics require an exclusive saved world");
                synchronized(playerSessions){
                    if(playerSessions.get(owner.id())!=continuity)
                        throw new IOException("player statistics reservation ended");
                }
                return new PlayerProgressFiles(root).loadOwnedStatistics(owner.id(),owner.name());
            }
        }

        /** The initialized border for this exact verified admission, not the default spawn realm's. */
        public PlayLevelInfoPackets.Border border(Result verified,PlayerPlacement.Join joined)throws ProtocolException{
            requireDistanceJoin(joined);
            if(!owner.equals(verified.profile()))throw new ProtocolException("saved border belongs to another profile");
            return SavedWorldStart.this.border(realm.name());
        }

        public enum PlayerSaveOrigin { NO_FILES_AT_PREPARATION, CURRENT, PREVIOUS }

        /** Where the committed placement's saved data came from, without rereading the files. */
        public PlayerSaveOrigin playerSaveOrigin(Result verified,PlayerPlacement.Join joined)throws ProtocolException{
            requireDistanceJoin(joined);
            if(!owner.equals(verified.profile()))throw new ProtocolException("player save belongs to another profile");
            if(original.isEmpty())return PlayerSaveOrigin.NO_FILES_AT_PREPARATION;
            return switch(original.orElseThrow().from()){
                case CURRENT -> PlayerSaveOrigin.CURRENT;
                case PREVIOUS -> PlayerSaveOrigin.PREVIOUS;
            };
        }

        public record JoinLevelInfo(PlayLevelInfoPackets.Border border,PlayLevelInfoPackets.Time time,
                                    PlayLevelInfoPackets.Spawn defaultSpawn){}

        /** The bounded placement's own level view and stored time, not a different save or live clock. */
        public JoinLevelInfo joinLevelInfo(PinnedVanillaRegistrySnapshot registry,Result verified,PlayerPlacement.Join joined)
                throws ProtocolException {
            return new JoinLevelInfo(border(verified,joined),SavedWorldStart.this.time(registry),SavedWorldStart.this.worldSpawn());
        }

        /** Give the committed player's owner its one read-only collision view of the actual saved realm. */
        public AuthoritativeMovement.World collision(Result verified,PlayerPlacement.Join joined)throws ProtocolException{
            requireDistanceJoin(joined);
            if(collisionGranted||!owner.equals(verified.profile()))
                throw new ProtocolException("saved collision already granted or belongs to another profile");
            collisionGranted=true;
            return savedCollision(realm,chunks,shapes,this::check);
        }
        /** Single editable snapshot sharing the exact LoadedChunk terrain already used by collision. */
        public EditableCohort editable(Result verified,PlayerPlacement.Join joined)throws IOException{
            requireDistanceJoin(joined);
            if(continuity==null||!continuity.editing||editable!=null||!owner.equals(verified.profile())||
                    joined.mode()!=PlayJoinPackets.GameMode.SURVIVAL)
                throw new ProtocolException("saved edit requires an exclusive verified survival admission");
            var checked=new HashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
            chunks.forEach((p,c)->checked.put(p,c.loaded()));
            return editable=new EditableCohort(this,SavedLightingWorld.fromLoaded(realm.bounds(),joined.chunk(),checked));
        }

        /** Grant one owner-thread realm capability for this saved player, after placement commits. */
        public PlaySavedRealmTransfer.Anchor realmAnchor(Result verified,PlayerPlacement.Join joined)throws ProtocolException{
            if(stagedRegeneration!=null)throw new ProtocolException("prepared regeneration requires its staged admission");
            if(ordinaryOrb!=null)throw new ProtocolException("ordinary orb requires the checked entity owner");
            checkAnchor(verified,joined);
            return activateAnchor(joined,new PlaySavedRealmTransfer.Anchor(SavedWorldStart.this,realm.name(),joined.entityId()));
        }

        private void checkAnchor(Result verified,PlayerPlacement.Join joined)throws ProtocolException{
            check();
            if(anchor!=null||placement==null||!placement.committed(joined)||!owner.equals(verified.profile())||!owner.id().equals(joined.player())||
                    !realm.name().equals(joined.dimension())||!chunks.containsKey(joined.chunk()))
                throw new ProtocolException("saved realm cannot bind this placement");
            if(continuity!=null&&continuity.editing&&editable==null)
                throw new ProtocolException("saved edit owner did not bind its checked cohort");
        }

        private PlaySavedRealmTransfer.Anchor activateAnchor(PlayerPlacement.Join joined,PlaySavedRealmTransfer.Anchor checked)throws ProtocolException{
            if(continuity!=null)continuity.activate();
            joinedSelected=joined.selectedSlot();
            joinedMode=joined.mode();joinedPrevious=joined.previousMode();joinedAbilities=joined.abilities();
            return anchor=checked;
        }

        public record StatusAdmission(PlaySavedRealmTransfer.Anchor anchor,PlayPlayerStatus status){}
        public record OrbAdmission(PlaySavedRealmTransfer.Anchor anchor,PreparedOrdinaryOrb owner){}

        /** Attach the sole orb to this exact committed actor and its saved distance owner. */
        public OrbAdmission realmAnchorWithOrdinaryOrb(Result verified,PlayerPlacement.Join joined,SavedDistanceOwner distances,
                AuthoritativeMovement motion,int entityId)throws IOException{
            checkAnchor(verified,joined);
            if(stagedRegeneration!=null)throw new ProtocolException("prepared regeneration requires its staged admission");
            if(ordinaryOrb==null||continuity==null||verified!=continuity.verified||
                    original.isEmpty()||original.orElseThrow().from()!=PlayerSaveFiles.From.CURRENT||
                    joined.mode()!=PlayJoinPackets.GameMode.SURVIVAL||entityId<0||entityId==joined.entityId()||
                    ordinaryOrb.orb().uuid().equals(joined.player()))
                throw new ProtocolException("orb requires a verified local ordinary survival admission");
            var p=joined.position();
            var capability=new PlaySavedRealmTransfer.Anchor(SavedWorldStart.this,realm.name(),joined.entityId());
            var entrant=new PreparedOrdinaryOrb(this,ordinaryOrb,verified,capability,distances,motion,new Vec3(p.x(),p.y(),p.z()),entityId,
                    (x,y,z)->{
                        var column=chunks.get(new ChunkPos(x>>4,z>>4));
                        return column!=null&&y>=realm.bounds().minY()&&y<realm.bounds().maxY()&&
                                column.terrain().block(x&15,y,z&15)==0&&SavedWorldStart.this.distanceToBorder(realm,x+.5,z+.5)>1;
                    },realm.bounds().minY());
            var checked=activateAnchor(joined,capability);
            orbOwner=entrant;
            return new OrbAdmission(checked,entrant);
        }

        String orbDimension(){check();return realm.name();}

        /** Bind a persisted vitals snapshot to the checked idle peaceful owner before activating its lease. */
        public StatusAdmission realmAnchorWithPlayerStatus(Result verified,PlayerPlacement.Join joined)throws IOException{
            if(stagedRegeneration!=null)throw new ProtocolException("prepared regeneration requires its staged admission");
            var feet=checkStatusAdmission(verified,joined,false);
            var checked=new PlaySavedRealmTransfer.Anchor(SavedWorldStart.this,realm.name(),joined.entityId());
            var status=new PlayPlayerStatus(checked,feet,data,flag(rule(rules,"natural_health_regeneration"),true));
            activateAnchor(joined,checked);
            vitals=status;
            return new StatusAdmission(checked,status);
        }

        /** Stage the same owner that will continue the saved effect; no lease is activated during join encoding. */
        public StatusAdmission stagePreparedRegeneration(Result verified,PlayerPlacement.Join joined,
                Consumer<PlayerEffects.Changed<Void>> criteria)throws IOException{
            if(stagedRegeneration!=null)throw new ProtocolException("prepared regeneration already staged");
            var feet=checkStatusAdmission(verified,joined,true);
            if(verified!=continuity.verified)
                throw new ProtocolException("prepared regeneration requires the bound local admission");
            if(original.isEmpty()||original.orElseThrow().from()!=PlayerSaveFiles.From.CURRENT)
                throw new ProtocolException("prepared regeneration requires a current player save");
            var checked=new PlaySavedRealmTransfer.Anchor(SavedWorldStart.this,realm.name(),joined.entityId());
            var status=PlayPlayerStatus.preparedRegeneration(checked,feet,data,
                    flag(rule(rules,"natural_health_regeneration"),true),criteria);
            return stagedRegeneration=new StatusAdmission(checked,status);
        }

        /** Last step of installing the exact staged local owner, after fallible join/session setup. */
        public void activatePreparedRegeneration(Result verified,PlayerPlacement.Join joined,StatusAdmission staged)
                throws ProtocolException{
            checkAnchor(verified,joined);
            if(staged==null||staged!=stagedRegeneration||verified!=continuity.verified||
                    staged.anchor().entity()!=joined.entityId())
                throw new ProtocolException("wrong staged regeneration admission");
            activateAnchor(joined,staged.anchor());
            vitals=staged.status();
            stagedRegeneration=null;
        }

        private Vec3 checkStatusAdmission(Result verified,PlayerPlacement.Join joined,boolean regeneration)throws IOException{
            if(ordinaryOrb!=null)throw new ProtocolException("ordinary orb requires the checked entity owner");
            checkAnchor(verified,joined);
            if(continuity==null||continuity.editing||!owner.equals(verified.profile())||
                    joined.mode()!=PlayJoinPackets.GameMode.SURVIVAL||level.difficulty().hardcore()||
                    difficulty!=PlayJoinPackets.Difficulty.PEACEFUL||!realm.name().equals(OVERWORLD)||!realm.flat())
                throw new ProtocolException("saved vitals require a verified peaceful flat survival admission");
            var fields=data.children();
            for(String key:List.of("Inventory","equipment","attributes","Attributes","active_effects","post_effects",
                    "RootVehicle","EnderItems","SelectedItem","ShoulderEntityLeft","ShoulderEntityRight")){
                if(regeneration&&(key.equals("active_effects")||key.equals("post_effects")))continue;
                Tag value=fields.get(key);
                if(value!=null&&!(value instanceof ListTag ls&&ls.elements().isEmpty())&&
                        !(value instanceof CompoundTag cp&&cp.children().isEmpty()))
                    throw new ProtocolException("saved vitals cannot ignore player state: "+key);
            }
            if(integer(fields.get("Fire"),0)>0||finite(fields.get("FallDistance"),0)>0||
                    finite(fields.get("fall_distance"),0)>0)
                throw new ProtocolException("saved vitals cannot ignore pending environmental damage");
            var p=joined.position();
            int x=(int)Math.floor(p.x()),y=(int)Math.floor(p.y()),z=(int)Math.floor(p.z());
            var column=chunks.get(joined.chunk()).terrain();
            var stock=VanillaWorldRegistries.v26_4_1().blockStates();
            int stone=stock.decode(new StringTag("minecraft:stone")),air=stock.decode(new StringTag("minecraft:air"));
            if(p.x()!=x+.5||p.y()!=y||p.z()!=z+.5||
                    column.block(x&15,y-1,z&15)!=stone||column.block(x&15,y,z&15)!=air||
                    column.block(x&15,y+1,z&15)!=air)
                throw new ProtocolException("saved vitals require idle feet over a clear stone floor");
            return new Vec3(p.x(),p.y(),p.z());
        }

        /** Freeze the coordinator's clean close pose. Call write() later on the serialized storage lane. */
        public Optional<PlayerPoseWrite> detachPose(Result verified,BoundedPlayTranscript.CloseInfo close)throws IOException{
            if(continuity!=null)throw new IOException("continuity world requires the verified player's drain path");
            return capturePose(verified,close,null,null);
        }
        private Optional<PlayerPoseWrite> capturePose(Result verified,BoundedPlayTranscript.CloseInfo close,StockClose stock,
                                                      RecipeClose book)throws IOException{
            return capturePose(verified,close,stock,book,false);
        }
        private Optional<PlayerPoseWrite> capturePose(Result verified,BoundedPlayTranscript.CloseInfo close,StockClose stock,
                                                      RecipeClose book,boolean checkpoint)throws IOException{
            check();
            var current=close.savedRealm().orElse(null);
            if(detached||anchor==null||!anchor.sameAdmission(current)||!owner.equals(verified.profile()))
                throw new ProtocolException("saved pose close does not match this admission");
            if(stock!=null&&(vitals!=null||orbOwner!=null))
                throw new ProtocolException("saved stock drain cannot replace the vitals or orb owner");
            if(checkpoint&&(editable!=null||orbOwner!=null||stock==null))
                throw new IOException("resident checkpoint requires a ticketed stock owner");
            if(!checkpoint)detached=true;
            boolean transportFailure=close.reason()==BoundedPlayTranscript.CloseReason.TRANSPORT_FAILURE&&close.failure().isPresent();
            if(!transportFailure&&(close.failure().isPresent()||(close.reason()!=BoundedPlayTranscript.CloseReason.PEER_EOF&&
                    close.reason()!=BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN))){
                if(editable!=null&&!editable.lighting.prepareSave().chunks().isEmpty())
                    throw new IOException("edited realm cannot discard committed terrain on a failed close");
                return Optional.empty();
            }
            if(original.isPresent()&&original.get().from()!=PlayerSaveFiles.From.CURRENT)
                throw new IOException("pose-only save cannot replace a recovered player file");
            if(orbOwner!=null&&current!=anchor)
                throw new ProtocolException("ordinary orb save cannot follow a realm transfer");
            var destination=SavedWorldStart.this.realm(current.dimension()).orElseThrow();
            var p=close.snapshot().position();var r=close.snapshot().facing();
            if(!Double.isFinite(p.x())||!Double.isFinite(p.y())||!Double.isFinite(p.z())||p.y()<destination.bounds().minY()||
                    p.y()>=destination.bounds().maxY()||Math.abs(p.x())>WORLD_EDGE||Math.abs(p.z())>WORLD_EDGE||
                    !Float.isFinite(r.yaw())||!Float.isFinite(r.pitch()))throw new IOException("closed player pose is outside the saved realm");
            CompoundTag retained=vitals==null?data:vitals.saved(current,data);
            int selected=stock!=null&&stock.selection()>=0?stock.selection():joinedSelected;
            if(stock!=null){
                if(stock.cursor()!=null)
                    throw new IOException("saved stock requires an empty cursor");
                if(stock.vitals()==null&&close.snapshot().profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL)
                    throw new IOException("ordinary edited stock requires survival");
                retained=players.stockInventory().write(data,stock.inventory(),selected);
                if(stock.vitals()!=null)retained=calcite.runtime.StockPlayVitals.merge(retained,stock.vitals());
            }
            if(book!=null){
                var fields=new LinkedHashMap<>(retained.children());
                fields.put("recipeBook",book.capture(this,verified).children().get("recipeBook"));
                retained=new CompoundTag(fields);
            }
            if(waypointIconEdited){
                var fields=new LinkedHashMap<>(retained.children());
                if(waypointIcon==null)fields.remove("locator_bar_icon");
                else fields.put("locator_bar_icon",waypointIcon);
                retained=new CompoundTag(fields);
            }
            var pose=PlayerSaveFiles.withPose(retained,current.dimension(),new SavedPlayerPosition.Position(p.x(),p.y(),p.z()),
                    new SavedPlayerPosition.Rotation(r.yaw(),r.pitch()));
            var fields=new LinkedHashMap<>(pose.children());var id=owner.id();
            if(stock!=null){
                fields.put("SelectedItemSlot",new IntTag(selected));
                if(stock.vitals()!=null){
                    var profile=close.snapshot().profile();
                    var mode=calcite.runtime.PlayerModes.fromMovement(profile.mode());
                    fields.put("playerGameType",new IntTag(mode.ordinal()));
                    var previous=mode==joinedMode?joinedPrevious:Optional.ofNullable(joinedMode);
                    if(previous.isPresent())fields.put("previousPlayerGameType",new IntTag(previous.orElseThrow().ordinal()));
                    else fields.remove("previousPlayerGameType");
                    var abilities=new LinkedHashMap<String,Tag>();
                    if(fields.get("abilities") instanceof CompoundTag prior)abilities.putAll(prior.children());
                    var defaults=PlayJoinPackets.Abilities.of(mode);
                    abilities.put("invulnerable",new ByteTag((byte)(defaults.invulnerable()?1:0)));
                    abilities.put("flying",new ByteTag((byte)(profile.abilities().flying()?1:0)));
                    abilities.put("mayfly",new ByteTag((byte)(profile.abilities().mayFly()?1:0)));
                    abilities.put("instabuild",new ByteTag((byte)(defaults.instantBuild()?1:0)));
                    abilities.put("mayBuild",new ByteTag((byte)(mode==PlayJoinPackets.GameMode.SURVIVAL||
                            mode==PlayJoinPackets.GameMode.CREATIVE?1:0)));
                    abilities.put("flySpeed",new FloatTag(profile.abilities().flyingSpeed()));
                    abilities.put("walkSpeed",new FloatTag(joinedAbilities.walkingSpeed()));
                    fields.put("abilities",new CompoundTag(abilities));
                    var physics=close.snapshot().physics();
                    var velocity=physics.velocity();
                    if(!Double.isFinite(velocity.x())||!Double.isFinite(velocity.y())||!Double.isFinite(velocity.z()))
                        throw new IOException("closed player motion is not finite");
                    fields.put("Motion",new ListTag(6,List.of(motionNumber(velocity.x()),motionNumber(velocity.y()),
                            motionNumber(velocity.z()))));
                    fields.put("OnGround",new ByteTag((byte)(physics.onGround()?1:0)));
                    fields.put("current_impulse_context_reset_grace_time",new IntTag(profile.body().impulseGrace()));
                }
            }
            fields.put("UUID",new IntArrayTag(new int[]{(int)(id.getMostSignificantBits()>>>32),(int)id.getMostSignificantBits(),
                    (int)(id.getLeastSignificantBits()>>>32),(int)id.getLeastSignificantBits()}));
            var plan=checkpoint||editable==null?null:editable.freeze();
            var entities=checkpoint||orbOwner==null?null:orbOwner.freeze(close.snapshot());
            return Optional.of(new PlayerPoseWrite(id,original.map(PlayerSaveFiles.Loaded::data),new CompoundTag(fields),realm.name(),plan,entities,continuity));
        }
        private static DoubleTag motionNumber(double value){return new DoubleTag(value==0.0?0.0:value);}
        /** Already verified FULL and entity-safe terrain, detached before giving a view to its reader. */
        public Map<ChunkPos,ChunkPacket> distanceCohort(PlayerPlacement.Join joined)throws ProtocolException{
            requireDistanceJoin(joined);return detachedPackets(chunks);
        }
        public String distanceDimensionType(PlayerPlacement.Join joined)throws ProtocolException{
            requireDistanceJoin(joined);return realm.type();
        }
        public void requireDistanceRealm(PlayerPlacement.Join joined,PlaySavedRealmTransfer.Anchor expected)throws ProtocolException{
            requireDistanceJoin(joined);
            if(anchor==null||anchor!=expected)throw new ProtocolException("saved distance source does not match its exact realm admission");
        }
        /** Admit another committed player only under the same live lock and exact detached terrain. */
        public void requireSharedDistanceCohort(Prepared other,PlayerPlacement.Join joined)throws ProtocolException{
            check();Objects.requireNonNull(other).requireDistanceJoin(joined);
            if(SavedWorldStart.this!=other.world()||!realm.equals(other.realm)||!chunks.keySet().equals(other.chunks.keySet())||
                    !MessageDigest.isEqual(packetDigest,other.packetDigest))
                throw new ProtocolException("saved distance cohort differs from this live world snapshot");
        }
        /** Same-realm rebirth reuses one graph only if its exact checked Anvil projection is unchanged. */
        public void requireSameDistanceRespawn(Landing landing)throws ProtocolException{
            check();
            if(landing.world()!=SavedWorldStart.this||!realm.equals(landing.realm)||!chunks.keySet().equals(landing.columns.keySet())||
                    landing.packetDigest==null||!MessageDigest.isEqual(packetDigest,landing.packetDigest))
                throw new ProtocolException("same-realm respawn must retain the exact checked saved cohort");
        }
        private SavedWorldStart world(){return SavedWorldStart.this;}
        private void requireDistanceJoin(PlayerPlacement.Join joined)throws ProtocolException{
            check();
            if(placement==null||!placement.committed(joined)||!realm.name().equals(joined.dimension())||!chunks.containsKey(joined.chunk()))
                throw new ProtocolException("saved distance requires the committed placement's cohort");
        }
        public Optional<ChunkPacket> packet(ChunkPos chunk){
            check();return Optional.ofNullable(chunks.get(chunk)).map(Column::packet);
        }
        private void check(){
            active();if(coordinator.get()!=Thread.currentThread())throw new IllegalStateException("saved spawn is coordinator-owned");
        }
        private void need(String dimension,ChunkPos chunk){
            if(!full(dimension,chunk))throw new IllegalStateException("outside preloaded saved terrain: "+chunk);
        }
        private void square(String d,ChunkPos center,int radius){
            for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++)
                need(d,new ChunkPos(center.x()+x,center.z()+z));
        }
        @Override public List<String> dimensions(){check();return realms.stream().map(Realm::name).toList();}
        @Override public PlayerPlacement.Spawn worldSpawn(){
            check();var s=level.spawn();return new PlayerPlacement.Spawn(s.dimension(),s.pos(),new SavedPlayerPosition.Rotation(s.yaw(),s.pitch()));
        }
        @Override public boolean worldSpawnPending(){check();return false;}
        @Override public double distanceToBorder(String d,int x,int z){check();return SavedWorldStart.this.distanceToBorder(SavedWorldStart.this.realm(d).orElseThrow(),x,z);}
        @Override public void requestSearchChunk(String d,ChunkPos c){need(d,c);}
        @Override public void touchSearchChunk(String d,ChunkPos c){need(d,c);}
        @Override public boolean full(String d,ChunkPos c){check();return realm.name().equals(d)&&chunks.containsKey(c);}
        @Override public OptionalInt safeColumnY(String d,int x,int z){need(d,new ChunkPos(x>>4,z>>4));return terrain.safeColumnY(x,z);}
        @Override public int fixupHeight(String d,BlockPos p){need(d,p.chunk());return terrain.fixupHeight(p.x(),p.y(),p.z(),realm.bounds().minY(),realm.bounds().maxY()-1);}
        @Override public void requestSpawnArea(String d,ChunkPos c,int r){square(d,c,r);}
        @Override public int loadingLevel(String d,ChunkPos c){return full(d,c)?PlayerPlacement.FULL_LEVEL:PlayerPlacement.FULL_LEVEL+1;}
        @Override public void updateEntities(String d,ChunkPos c,int r){square(d,c,r);}
        @Override public boolean entitiesLoaded(String d,ChunkPos c){return full(d,c);}
        @Override public void keepSpawnArea(String d,ChunkPos c,int r){square(d,c,r);}
    }

    /** Current owner-only edited projection, never a second terrain model or replacement admission. */
    public final class EditableCohort {
        private final Prepared prepared;
        private final SavedLightingWorld lighting;
        private final Map<ChunkPos,ChunkPacket> changed=new HashMap<>();
        private boolean sealed;
        private EditableCohort(Prepared prepared,SavedLightingWorld lighting){this.prepared=prepared;this.lighting=lighting;}
        public SavedLightingWorld lighting(){check();return lighting;}
        public boolean matches(PlaySavedRealmTransfer.Anchor anchor){check();return anchor!=null&&prepared.anchor==anchor;}
        public ChunkPacket project(ChunkPacket packet){check();return changed.getOrDefault(packet.position(),packet);}
        public void publish(SavedLightingWorld.Edit edit){
            check();
            var dirty=new HashSet<ChunkPos>();
            dirty.add(BlockPos.unpack(edit.block().packedPosition()).chunk());
            for(var update:edit.light())dirty.add(update.position());
            for(var pos:dirty)changed.put(pos,lighting.snapshot(pos).orElseThrow());
        }
        private SavedWorldWritePlan freeze()throws IOException{
            check();
            var worldWrite=lighting.prepareSave();
            for(var pos:worldWrite.chunks()){
                var published=changed.get(pos);
                if(published==null||!Arrays.equals(published.encode(),lighting.snapshot(pos).orElseThrow().encode()))
                    throw new IOException("latest saved edit projection was not published to Play");
            }
            sealed=true;
            return worldWrite;
        }
        private void check(){
            prepared.check();
            var phase=prepared.continuity.phase.get();
            if(sealed||(phase!=PlayerSessionPhase.PREPARED&&phase!=PlayerSessionPhase.LIVE))
                throw new IllegalStateException("editable saved cohort is outside its active owner phase");
        }
    }

    /** Detached one-shot pose assignment, optionally with scoped stock, terrain or one ordinary orb. */
    public final class PlayerPoseWrite {
        private final UUID id;
        private final Optional<CompoundTag> before;
        private final CompoundTag data;
        private final String realm;
        private final SavedWorldWritePlan terrain;
        private final OrdinaryOrbAnvil.Write entities;
        private final PlayerSession session;
        private final long savedTick;
        private boolean used;

        private PlayerPoseWrite(UUID id,Optional<CompoundTag> before,CompoundTag data,String realm,SavedWorldWritePlan terrain,
                                OrdinaryOrbAnvil.Write entities,PlayerSession session){
            this.id=id;this.before=before;this.data=data;this.realm=realm;this.terrain=terrain;this.entities=entities;this.session=session;
            this.savedTick=capturedRescueTick();
        }
        public void write()throws IOException{write(null,null);}

        private void write(String statistics,byte[] advancements)throws IOException{
            write(statistics,advancements,null);
        }
        private void write(String statistics,byte[] advancements,PendingPlayerSave family)throws IOException{
            synchronized(SavedWorldStart.this){
                if(closed||!lock.isValid())throw new IOException("world lease ended before player pose write");
                if(used)throw new IOException("player pose write already used");
                requirePendingPlayerWrite(family);
                used=true;
                if(session!=null&&session.checkpointFailed)
                    throw new IOException("resident player checkpoint failed; inspect this player before saving");
                if((statistics!=null||advancements!=null)&&(terrain!=null||entities!=null))
                    throw new IOException("departing progress requires an ordinary player save");
                // Refuse a stale admission before preparing any progress targets.
                if(session==null||session.checkpointSource==null){
                    var current=players.load(id);
                    if((current.isPresent()&&current.get().from()!=PlayerSaveFiles.From.CURRENT)||
                            !before.equals(current.map(PlayerSaveFiles.Loaded::data)))
                        throw new IOException("player data changed after pose preparation");
                }
                var stats=statistics==null?null:new PlayerStatisticsFiles(root).prepareSnapshot(id,statistics);
                var progress=advancements==null?null:new PlayerProgressFiles(root).prepareAdvancementsSnapshot(id,advancements);
                if(stats!=null)stats.verify();
                if(progress!=null)progress.verify();
                if(session!=null&&session.checkpointSource!=null){
                    if(terrain!=null||entities!=null)throw new IOException("resident checkpoint cannot replace coupled player data");
                    session.publishCheckpoint(new PlayerSaveFiles(directory("players/data",true),Clock.systemUTC()),data,stats,progress,savedTick);
                    return;
                }
                if(session!=null&&!session.editing&&session.orbSection==null&&session.coupledGuestPrimary==null
                        &&terrain==null&&entities==null){
                    // A first ordinary terminal save uses the same exact
                    // compressed primary/previous source CAS as a resident
                    // checkpoint, while retaining its original unnamed root.
                    var writer=new PlayerSaveFiles(directory("players/data",false),Clock.systemUTC());
                    var captured=writer.captureCheckpoint(id);
                    if(!before.equals(captured.current()))throw new IOException("player data changed after pose preparation");
                    var cut=OrdinaryPlayerSaveCut.capture(root,id,writer,captured.source(),data,stats,progress,savedTick,rescue,true);
                    boolean[] begun={false};
                    try{
                        session.checkpointSource=cut.publish(()->begun[0]=true).accept(cut);
                    }catch(IOException|RuntimeException failure){
                        if(!begun[0])throw failure;
                        synchronized(playerSessions){failedPlayerSessions.add(id);}
                        throw new IOException("player write may be partial; inspect this player's save before reconnecting",failure);
                    }
                    return;
                }
                var ready=PlayerSaveFiles.prepare(id,data);
                var playerFolder=directory("players/data",false);
                players.checkSaveTargets(ready);
                var publication=new SavePublication();
                boolean sharedPublished=false;
                try{
                    if(terrain!=null&&!terrain.chunks().isEmpty())
                        writeEditedTerrain(realm,terrain,()->publication.part=SaveWriteUncertain.Part.TERRAIN);
                    if(entities!=null){
                        long now=Clock.systemUTC().instant().getEpochSecond();
                        if(now<0||now>0xffff_ffffL)throw new IOException("saved orb time is outside Anvil support");
                        entities.publish((int)now,()->publication.part=SaveWriteUncertain.Part.ENTITIES);
                    }
                    sharedPublished=publication.part!=null;
                    if(rescue!=null)rescue.playerCheckpoint(id,ready.bytes(),
                            stats==null?null:stats.changedBytes(),progress==null?null:progress.changedBytes(),savedTick);
                    publication.part=SaveWriteUncertain.Part.PLAYER;
                    new PlayerSaveFiles(playerFolder,Clock.systemUTC()).savePrepared(ready);
                    if(stats!=null)stats.publish(bytes->{});
                    if(progress!=null)progress.publish(bytes->{});
                }catch(IOException|RuntimeException failure){
                    if(publication.part==null)throw failure;
                    if(publication.part==SaveWriteUncertain.Part.PLAYER&&!sharedPublished){
                        synchronized(playerSessions){failedPlayerSessions.add(id);}
                        throw new IOException("player write may be partial; inspect this player's save before reconnecting",failure);
                    }
                    var uncertain=new SaveWriteUncertain(publication.part,failure);
                    uncertainSave=uncertain;
                    throw uncertain;
                }
            }
        }
    }

    private static final class SavePublication {
        // Confined to the serialized writer. Null means no write has been attempted.
        SaveWriteUncertain.Part part;
    }

    private Throwable rescueFailure(){
        var journal=rescue;
        return journal==null?null:journal.failure();
    }
    /** Existing level metadata refresh is the only outstanding first writer.
     * The journal recovery is already over. Immutable independent file reads
     * may finish without waiting for that writer; no subsequent write, live
     * handoff or admission uses this guard. If it has failed, report failure
     * rather than lending new read state from a fenced save. */
    private void requireStartupReadableSave()throws IOException{
        var first=firstLevel;
        if(first!=null&&!first.ready){
            var task=first.task;
            if(task==null||task.isDone()){requireUnfencedSave();return;}
            requireHealthySave();
            return;
        }
        requireUnfencedSave();
    }
    private void requireKnownStartupRead()throws IOException{
        requireStartupReadableSave();
        if(!level.initialized()&&!initializingStockSpawn)throw new IOException("world requires stock spawn initialization");
    }
    private void requireUnfencedSave()throws IOException{
        if(bootConstruction!=null||bootConstructionFailed)throw new IOException("stock startup construction is not activated");
        awaitStockFirstLevel();requireHealthySave();
    }
    private void requireHealthySave()throws IOException{
        var failed=uncertainSave;
        var pois=stockPoiCheckpoint;
        if(failed==null&&pois!=null)failed=pois.fence;
        var terrain=stockTerrainCheckpoint;
        if(failed==null&&terrain!=null)failed=terrain.fence;
        if(failed!=null)throw new IOException("saved world is fenced after a possibly partial write",failed);
        var journalFailed=rescueFailure();
        if(journalFailed!=null)throw new IOException("saved world is fenced after a failed rescue journal write",journalFailed);
    }
    private void requireKnownSave()throws IOException{
        requireOrdinaryRegistry();requireUnfencedSave();
        if(!level.initialized()&&!initializingStockSpawn)throw new IOException("world requires stock spawn initialization");
    }

    /** CAL-2892 scoped local prerequisite: do not extend a terrain failure
     * into an independent already admitted player writer. No new reservation,
     * world action, handoff, coupled save or ordinary direct write is admitted. */
    private void requirePendingPlayerWrite(PendingPlayerSave family)throws IOException{
        try{requireKnownSave();return;}
        catch(IOException fenced){
            if(family==null||closed||!lock.isValid()||lock.isShared()||!level.initialized()
                    ||family.owner.editing||family.owner.orbSection!=null
                    ||family.departure!=null&&(family.departure.terrain!=null||family.departure.entities!=null)
                    ||stockClockSave!=null&&stockClockSave.inFlight!=null
                    ||ordinarySavedDataPending()!=null)throw fenced;
            synchronized(playerSessions){
                UUID id=family.owner.verified.profile().id();
                var queued=pendingPlayerSaves.get(id);
                if(!family.writing||queued==null||queued.isEmpty()||queued.getFirst()!=family
                        ||playerSessions.get(id)!=family.owner||failedPlayerSessions.contains(id)
                        ||failedPlayerMigrations.contains(id))throw fenced;
            }
            var journalCut=isolatedTerrainFailure;
            if(journalCut!=null&&uncertainSave==journalCut.fence()&&rescue==journalCut.journal()
                    &&family.acceptedJournal==journalCut.journal()&&rescueFailure()==null
                    &&journalCut.journal().verifyIsolatedPlayerDrain(journalCut.receipt()))return;
            var local=localTerrainFailure;
            if(local!=null&&uncertainSave==local.fence()&&rescue==null&&family.acceptedLocal
                    &&family.sequence<=local.before().through()){
                try{if(local.before().image().stillExact())return;}
                catch(IOException unreadable){fenced.addSuppressed(unreadable);}
            }
            throw fenced;
        }
    }

    private void writeEditedTerrain(String realm,SavedWorldWritePlan plan,Runnable beginWrite)throws IOException{
        var folder=directory(dimensionPath(realm)+"/region",true);
        var keys=plan.chunks().stream().map(SavedWorldWritePlan.Region::containing).distinct().toList();
        long time=Clock.systemUTC().instant().getEpochSecond();
        if(time<0||time>0xffff_ffffL)throw new IOException("saved edit time is outside Anvil support");
        writeEditedRegions(folder,keys,0,new HashMap<>(),plan,(int)time,beginWrite);
    }
    private static void writeEditedRegions(Path folder,List<SavedWorldWritePlan.Region> keys,int index,
                                           Map<SavedWorldWritePlan.Region,AnvilRegionFile> regions,SavedWorldWritePlan plan,
                                           int timestamp,Runnable beginWrite)throws IOException{
        if(index==keys.size()){
            plan.writeTo(regions,AnvilCompression.DEFLATE,timestamp,beginWrite);
            return;
        }
        var at=keys.get(index);
        if(!Files.readAttributes(folder.resolve("r."+at.x()+"."+at.z()+".mca"),BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
            throw new IOException("saved edit region is not an existing regular file");
        try(var file=AnvilRegionFile.open(folder,at.x(),at.z(),true)){
            regions.put(at,file);writeEditedRegions(folder,keys,index+1,regions,plan,timestamp,beginWrite);
        }
    }

    private static Map<ChunkPos,ChunkPacket> detachedPackets(Map<ChunkPos,Column> columns){
        var packets=new HashMap<ChunkPos,ChunkPacket>();
        for(var e:columns.entrySet())packets.put(e.getKey(),e.getValue().packet());
        return Map.copyOf(packets);
    }

    /** Read-only portal discovery for a storage worker. Does not hold the world monitor during I/O. */
    public Optional<calcite.game.BlockPos> findPortal(String dimension,calcite.game.BlockPos origin,int radius,
            Set<calcite.game.BlockPos> rejected)throws IOException {
        if(radius<0||radius>128)throw new IllegalArgumentException("invalid portal search radius");
        StockPoiCheckpoint receipt;
        synchronized(this){active();requireKnownSave();portalPoiReaders++;receipt=stockPoiCheckpoint;}
        try{
            if(receipt!=null){receipt.cut.awaitPortal(dimension,origin,radius);requireHealthySave();}
            var target=realm(dimension).orElseThrow(()->new IOException("unknown portal dimension"));
            Path dir=directory(dimensionPath(dimension)+"/poi",false);
            return PortalPoiSearch.find(dir,target.bounds().minY()>>4,target.bounds().sections(),origin,radius,
                    Set.copyOf(rejected),pos->pendingStockPoi(dimension,pos));
        }finally{synchronized(this){portalPoiReaders--;}}
    }

    private Optional<Realm> realm(String id){return realms.stream().filter(d->d.name().equals(id)).findFirst();}
    private double distanceToBorder(Realm realm,double x,double z){
        return liveBorder(realm.name()).distance(x,z);
    }
    private void active(){if(closed||!lock.isValid())throw new IllegalStateException("saved world lease is closed");}
    @Override public synchronized void close()throws IOException {
        if(managedRuntime!=null||managedPlayerSource!=null)throw new IOException("private managed runtime and local pose must drain and close before saved world lease");
        if(bootConstruction!=null)throw new IOException("stock startup construction must retire before closing saved world lease");
        if(stockEntityCheckpoint!=null)throw new IOException("stock entity checkpoint must drain before closing saved world lease");
        if(stockSavedDataCheckpoint!=null)throw new IOException("stock saved data checkpoint must drain before closing saved world lease");
        if(stockPoiCheckpoint!=null)throw new IOException("stock POI checkpoint must drain before closing saved world lease");
        if(stockTerrainCheckpoint!=null)throw new IOException("stock terrain checkpoint must drain before closing saved world lease");
        if(declaredBlockStorage!=null&&!declaredBlockStorage.closed())throw new IOException("declared-block physical owner must close before saved world lease");
        if(!closed){
            synchronized(playerSessions){
                // Native Saving.wait is called by the stop owner before releasing its
                // world lock. Here the cohort owns the storage lane and drains it
                // before closing us. Never await under this I/O monitor or release
                // its lease while a previously accepted family needs that monitor.
                if(!pendingPlayerSaves.isEmpty())throw new IOException("player saves must drain before closing saved world lease");
                closingPlayerWrites=true;
            }
            try{
                if(managedProviderQueue!=null)managedProviderQueue.close();
                var firstFailure=drainFirstLevel();
                closed=true;
                stockRegionInbox.close();
                try(var channel=lockFile;var lease=lock;var journal=rescue){
                    for(var stage:List.copyOf(stagedStockRegions.values()))stage.close();
                    awaitingStockRegionResults.clear();publishRegionReceiptCut();
                    if(firstFailure!=null)throw firstFailure;
                    if(stockClockSave!=null&&stockClockSave.inFlight!=null)stockClockSave.inFlight.close();
                    if(journal!=null&&uncertainSave!=null)
                        throw new IOException("rescue journal retained after a possibly partial "+uncertainSave.part()+" write",uncertainSave);
                    var pendingSaved=ordinarySavedDataPending();
                    if(pendingSaved!=null)throw new IOException(ordinaryRandomSequenceOwner!=null&&ordinaryRandomSequenceOwner.pending!=null?
                            "rescue journal retained with pending ordinary random sequences":"rescue journal retained with pending ordinary saved data",pendingSaved);
                    var journalFailed=rescueFailure();
                    if(journalFailed!=null)
                        throw new IOException("rescue journal retained after a failed journal write",journalFailed);
                }
            }finally{
                synchronized(playerSessions){closingPlayerWrites=false;}
            }
        }
    }

    private Path directory(String relative,boolean exists)throws IOException {
        Path out=root;
        for(String component:relative.split("/")){out=out.resolve(component);requireDirectory(out,exists);}
        return out;
    }
    /** Create missing dimension storage only under the exclusive world lease. */
    private Path ensureStockDirectory(String relative)throws IOException {
        if(lock.isShared())throw new IOException("dimension storage requires an exclusive world lease");
        Path out=root;
        for(String component:relative.split("/")){
            out=out.resolve(component);
            try{Files.createDirectory(out);}
            catch(FileAlreadyExistsException exists){requireDirectory(out,true);continue;}
            RescueFilesystem.syncDirectory(out.getParent());
        }
        return out;
    }
    private static void requireDirectory(Path path,boolean exists)throws IOException {
        try {
            if(!Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS).isDirectory())
                throw new IOException("expected a real directory: "+path);
        }catch(NoSuchFileException missing){if(exists)throw missing;}
    }
    private static List<CompoundTag> prependGeneratedEntities(ItemEntityAnvil.Snapshot prior,
                                                               List<CompoundTag> generated)throws IOException{
        var ordered=new ArrayList<CompoundTag>(generated.size()+prior.entities().size());
        ordered.addAll(generated);ordered.addAll(prior.entities());
        var ids=new HashSet<IntArrayTag>();
        for(var row:ordered){
            var fields=row.children();
            if(fields.containsKey("Passengers")||!(fields.get("UUID") instanceof IntArrayTag id)
                    ||id.value().length!=4||!ids.add(id))
                throw new IOException("unresolved generated entity identity in saved sidecar at "+prior.position());
        }
        return List.copyOf(ordered);
    }

    private static String dimensionPath(String id){return "dimensions/"+id.replace(':','/');}

    private static CompoundTag readStartupGenerator(Path path,boolean startup)throws IOException{
        try{return readData(path,true,"world_gen_settings");}
        catch(IOException missing){
            if(startup)throw new IOException("Unable to read or access the world gen settings file! Refusing to replace the saved world's generator.",missing);
            throw missing;
        }
    }

    private static CompoundTag readData(Path path,boolean required)throws IOException {
        return readData(path,required,null);
    }

    private static CompoundTag readData(Path path,boolean required,String migration)throws IOException {
        int max=NbtCodec.DEFAULT_LIMITS.bytes();
        try(var raw=Files.newInputStream(path,NOFOLLOW_LINKS);var probe=new PushbackInputStream(raw,2)){
            byte[] magic=probe.readNBytes(2);probe.unread(magic);
            NbtCodec.Named named;
            if(magic.length==2&&(magic[0]&255)==31&&(magic[1]&255)==139){
                named=NbtCodec.readCompressedNamed(probe,NbtCodec.DEFAULT_LIMITS);
            }else{
                byte[] bytes=probe.readNBytes(max+1);
                if(bytes.length>max)throw new IOException("saved data exceeds NBT limit: "+path.getFileName());
                named=NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS);
            }
            var top=compound(named.tag());
            int version=SavedDataMigration.version(top);
            if(version!=MinecraftProtocol.DATA_VERSION) {
                if(migration==null||version<1343||version>MinecraftProtocol.DATA_VERSION)
                    throw new IOException("saved data needs explicit migration: "+path.getFileName());
                try {
                    top=SavedDataMigration.upgrade(migration,top,version,MinecraftProtocol.DATA_VERSION).data();
                } catch (HistoricalWorldgenSettings.OldCustomWorld | HistoricalWorldgenSettings.UnreadableSettings invalid) {
                    throw new IOException("saved data migration failed: "+path.getFileName(),invalid);
                }
            }
            return compound(top.children().get("data"));
        }catch(NoSuchFileException missing){if(required)throw missing;return new CompoundTag(Map.of());}
    }
    private static void requireNoSavedEntities(Path folder,ChunkPos p)throws IOException {
        AnvilRegionFile file;
        try{file=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ());}
        catch(NoSuchFileException absent){return;}
        try(var region=file){
            if(!region.diagnostics().isEmpty())throw new IOException("unsafe entity region at "+p);
            var content=region.read(p);
            if(content.isEmpty())return;
            var decoded=EntityChunkData.readCurrent(p,compound(NbtCodec.readNamed(content.get(),NbtCodec.DEFAULT_LIMITS).tag()));
            if(decoded.placement()!=EntityChunkData.Placement.RIGHT||!decoded.diagnostics().isEmpty()||!decoded.entities().isEmpty())
                throw new IOException("unloaded or invalid entities at "+p);
        }catch(IllegalArgumentException bad){throw new IOException("incompatible entity chunk "+p,bad);}
    }

    private static List<Realm> dimensionSettings(CompoundTag data,ServerDimensionTypes types,ServerDataPacks packs)throws IOException {
        longValue(data.children().get("seed"),true);
        var dimensions=compound(data.children().get("dimensions"));
        if(dimensions.children().size()>64)throw new IOException("too many prepared dimensions");
        var catalogue=new TreeMap<String,Realm>();
        for(var e:dimensions.children().entrySet()){
            var id=identifier(e.getKey());var stem=compound(e.getValue());
            String type=identifier(text(stem.children().get("type")));
            var resolved=types.resolve(type,packs);
            var bounds=resolved.bounds();
            var generator=compound(stem.children().get("generator"));
            String gen=identifier(text(generator.children().get("type")));
            int sea=switch(gen){
                case "minecraft:flat" -> -63;
                case "minecraft:debug" -> 63;
                case "minecraft:noise" -> switch(identifier(text(generator.children().get("settings")))){
                    case "minecraft:nether","minecraft:caves" -> 32;
                    case "minecraft:end" -> 0;
                    case "minecraft:floating_islands" -> -64;
                    case OVERWORLD,"minecraft:amplified","minecraft:large_biomes" -> 63;
                    default -> throw new IOException("unsupported saved noise settings");
                };
                default -> throw new IOException("unsupported dimension generator "+gen);
            };
            if(catalogue.putIfAbsent(id,new Realm(id,type,bounds,resolved.ceiling(),
                    gen.equals("minecraft:flat"),sea))!=null)throw new IOException("duplicate saved dimension "+id);
        }
        if(!catalogue.containsKey(OVERWORLD))throw new IOException("saved world is missing the Overworld");
        var ordered=new ArrayList<Realm>();
        for(var dim:VANILLA_DIMS)if(catalogue.containsKey(dim))ordered.add(catalogue.remove(dim));
        ordered.addAll(catalogue.values());return List.copyOf(ordered);
    }
    private static List<PinnedJoinWire.NamedClock> readClocks(CompoundTag data,boolean advance)throws IOException {
        try {
            var clocks=SavedWorldClocks.load(Optional.of(data));
            return clocks.clocks().stream().map(c->new PinnedJoinWire.NamedClock(c.name(),c.totalTicks(),
                    c.partialTick(),advance&&!c.paused()?c.rate():0f)).toList();
        }catch(IllegalArgumentException invalid){
            throw new IOException("invalid saved clocks: "+invalid.getMessage(),invalid);
        }
    }

    private Map<String,PreparedWorldBorder> readRealmBorders(Path legacyRoot)throws IOException{
        var explicit=new HashMap<String,PreparedWorldBorder>();
        for(var realm:realms){
            var file=directory(dimensionPath(realm.name())+"/data/minecraft",false).resolve("world_border.dat");
            BasicFileAttributes stat;
            try{stat=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);}
            catch(NoSuchFileException missing){continue;}
            if(!stat.isRegularFile())throw new IOException("saved border is not a regular file");
            var tag=readData(file,true,"world_border");var fields=tag.children();
            // A current settings record requires every field, including the moving extent.
            for(String key:List.of("center_x","center_z","damage_per_block","safe_zone","warning_blocks","warning_time","size","lerp_time","lerp_target"))
                if(!fields.containsKey(key))throw new IOException("incomplete saved realm border: "+key);
            var border=readBorder(tag);
            if(fields.get("calcite:world_settings") instanceof CompoundTag settings){
                var pvp=ChunkSidecarNbt.number(settings.children().get("pvp"));
                var spawning=ChunkSidecarNbt.number(settings.children().get("spawning"));
                if(pvp!=null)border.setPvp(pvp.doubleValue()!=0);
                if(spawning!=null)border.setSpawning(spawning.doubleValue()!=0);
                var difficulty=ChunkSidecarNbt.number(settings.children().get("difficulty"));
                if(difficulty!=null&&difficulty.intValue()>=0&&difficulty.intValue()<=3)
                    border.restoreDifficulty(PlayJoinPackets.Difficulty.values()[difficulty.intValue()]);
            }
            explicit.put(realm.name(),border);
        }
        // Preserve the existing root-only compatibility projection, but never use it to override
        // another realm's default once a real per-realm catalog is present.
        var fallback=readBorder(explicit.isEmpty()?readData(legacyRoot.resolve("world_border.dat"),false,"world_border"):new CompoundTag(Map.of()));
        for(var realm:realms)explicit.putIfAbsent(realm.name(),new PreparedWorldBorder(fallback.settings(),WORLD_EDGE));
        return Map.copyOf(explicit);
    }

    static PreparedWorldBorder readBorder(CompoundTag data)throws IOException {
        var f=data.children();
        double x=finite(f.get("center_x"),0),z=finite(f.get("center_z"),0);
        double size=finite(f.get("size"),PreparedWorldBorder.MAX_SIZE);
        double target=finite(f.get("lerp_target"),size);
        double damage=finite(f.get("damage_per_block"),.2),safe=finite(f.get("safe_zone"),5);
        long ticks=longValue(f.get("lerp_time"),false);
        int blocks=integer(f.get("warning_blocks"),5),time=integer(f.get("warning_time"),300);
        if(Math.abs(x)>PreparedWorldBorder.MAX_CENTER||Math.abs(z)>PreparedWorldBorder.MAX_CENTER||
                size<=0||size>PreparedWorldBorder.MAX_SIZE||ticks<0||
                (ticks>0&&(target<=0||target>PreparedWorldBorder.MAX_SIZE))||
                damage<0||safe<0||blocks<0||time<0)
            throw new IOException("unsupported saved world border");
        var border=new PreparedWorldBorder(new PreparedWorldBorder.Settings(x,z,damage,safe,blocks,time,size,ticks,target),WORLD_EDGE);
        var bounds=border.bounds();
        if(bounds.west()>=bounds.east()||bounds.north()>=bounds.south())
            throw new IOException("saved border has no interior");
        return border;
    }
    private static Tag rule(CompoundTag c,String key)throws IOException {
        var bare=c.children().get(key);var namespaced=c.children().get("minecraft:"+key);
        if(bare!=null&&namespaced!=null)throw new IOException("duplicate saved rule "+key);
        return namespaced==null?bare:namespaced;
    }
    private static String identifier(String id)throws IOException{
        String key=id.startsWith(":")?"minecraft"+id:id.indexOf(':')<0?"minecraft:"+id:id;
        if(!key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")||key.substring(0,key.indexOf(':')).equals(".."))
            throw new IOException("invalid saved identifier "+id);
        for(String part:key.substring(key.indexOf(':')+1).split("/",-1))
            if(part.isEmpty()||part.equals(".")||part.equals(".."))throw new IOException("unsafe saved identifier path "+id);
        return key;
    }
    private static CompoundTag compound(Tag t)throws IOException{if(t instanceof CompoundTag c)return c;throw new IOException("expected saved compound");}
    private static String text(Tag t)throws IOException{if(t instanceof StringTag s)return s.value();throw new IOException("expected saved string");}
    private static long longValue(Tag t,boolean required)throws IOException{
        return switch(t){
            case LongTag v -> v.value();case IntTag v -> v.value();case ShortTag v -> v.value();case ByteTag v -> v.value();
            case null -> {if(required)throw new IOException("missing saved integer");yield 0;}
            default -> throw new IOException("expected saved integer");
        };
    }
    /** MapIndex's Codec.INT uses Number.intValue. Preserve the
     * existing nonnegative allocation/exhaustion, collision and image
     * fences; this only decodes the authoritative existing numeric tag. */
    private static int mapIndexValue(Tag t)throws IOException {
        return switch(t){
            case null -> -1;
            case ByteTag n -> n.value();case ShortTag n -> n.value();case IntTag n -> n.value();
            case LongTag n -> (int)n.value();
            case FloatTag n -> {if(!Float.isFinite(n.value()))throw new IOException("invalid map index");yield (int)n.value();}
            case DoubleTag n -> {if(!Double.isFinite(n.value()))throw new IOException("invalid map index");yield (int)n.value();}
            default -> throw new IOException("invalid map index");
        };
    }
    private static int integer(Tag t,int fallback)throws IOException {
        if(t==null)return fallback;long value=longValue(t,true);
        if(value<Integer.MIN_VALUE||value>Integer.MAX_VALUE)throw new IOException("out-of-range saved integer");
        return (int)value;
    }
    private static boolean flag(Tag t,boolean fallback)throws IOException {return t==null?fallback:longValue(t,true)!=0;}
    private static double finite(Tag t,double fallback)throws IOException{
        double n=switch(t){case null -> fallback;case DoubleTag v -> v.value();case FloatTag v -> v.value();default -> longValue(t,true);};
        if(!Double.isFinite(n))throw new IOException("nonfinite saved number");return n;
    }
}
