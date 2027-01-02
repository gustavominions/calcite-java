package calcite.runtime;

import calcite.wire.SharedPlayPackets;

import calcite.game.AuthoritativeMovement;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.wire.ProtocolException;
import calcite.world.SavedWorldStart;
import calcite.world.BlockPos;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Explicit loopback service with one world lease and one tick owner for all verified peers. */
public final class PreparedCohortService {
    private PreparedCohortService() {}

    /** Explicitly configured service authorities for secure player chat. */
    public record ChatPolicy(List<java.security.PublicKey> authorities,int chatSeconds,int commandSeconds) {
        public ChatPolicy {
            authorities=List.copyOf(authorities);
            if(authorities.isEmpty())throw new IllegalArgumentException("chat authorities required");
        }
    }

    /** CAL-2257: observe actual owner waits without taking locks,
     * interrupting a saver or changing shutdown/watchdog policy. */
    public static final class ShutdownStatus {
        private volatile String waitingFor="server startup";
        private volatile SavedWorldStart saved;
        private volatile StorageLane saver;
        private volatile TicketedWorld ticketed;
        private volatile List<Slot> closing=List.of();
        private volatile boolean journalRemoval;
        public String waitingFor(){return waitingFor;}
        public String waitingForDetails(){
            String phase=waitingFor;
            if(phase.equals("nothing"))return phase;
            var parts=new ArrayList<String>();
            var slots=closing;int connections=0;
            for(var slot:slots)if(!slot.finished)connections++;
            if(connections>0)parts.add(connections+" connections closing");
            if(journalRemoval)parts.add("the journal's removal");
            var lane=saver;int away=lane==null?0:lane.pending();
            if(away>0)parts.add(away+" with the saver");
            var world=saved;
            if(world!=null){
                var region=world.regionWaitDetails();
                var cut=region.total();
                if(cut.total()>0)parts.add(cut.queuedWrites()+" queued region writes, "+cut.queuedReads()+
                        " queued region reads, active "+(cut.writing()?"region write":cut.reading()?"region read":"none"));
                for(var d:region.dimensions()){
                    var c=d.counts();
                    parts.add(d.dimension()+" region I/O: "+c.queuedWrites()+" queued writes, "+c.queuedReads()+
                            " queued reads"+(c.writing()?", active write":c.reading()?", active read":""));
                }
                var receipts=world.regionReceiptWait();
                if(receipts.staged()>0||receipts.uncollectedResults()>0)parts.add(receipts.staged()+" staged region passes, "+
                        receipts.uncollectedResults()+" uncollected region results");
                var poi=world.poiWait();
                if(poi!=null)parts.add(poi.remaining()+" of "+poi.dimension()+"'s point of interest plans");
            }
            var worlds=ticketed;
            if(worlds!=null)for(var dimension:worlds.shutdownWaits()){
                if(dimension.workers()>0)parts.add(dimension.workers()+" of "+dimension.dimension()+"'s generation threads");
                if(!dimension.phase().isEmpty())parts.add(dimension.dimension()+" "+dimension.phase());
            }
            return parts.isEmpty()?phase:phase+" ("+String.join(", ",parts)+")";
        }
        private void bind(SavedWorldStart world,StorageLane storage){saved=world;saver=storage;}
        private void bind(TicketedWorld worlds){ticketed=worlds;}
        private void bindClosing(List<Slot> slots){closing=List.copyOf(slots);}
        private void retire(){saved=null;saver=null;ticketed=null;closing=List.of();journalRemoval=false;enter("nothing");}
        private void enter(String phase){waitingFor=phase;}
    }

    /** Same ordinary single-thread storage executor and unbounded FIFO
     * as before, with accepted-but-not-completed work counted at its own
     * submission/completion boundaries (not queue polling under a lock). */
    private static final class StorageLane extends java.util.concurrent.ThreadPoolExecutor {
        private final java.util.concurrent.atomic.AtomicInteger pending=new java.util.concurrent.atomic.AtomicInteger();
        StorageLane(){super(1,1,0L,TimeUnit.MILLISECONDS,new java.util.concurrent.LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("calcite-cohort-storage").factory());}
        int pending(){return pending.get();}
        @Override public void execute(Runnable task){
            pending.incrementAndGet();
            try{super.execute(task);}catch(RuntimeException|Error refused){pending.decrementAndGet();throw refused;}
        }
        @Override protected void afterExecute(Runnable task,Throwable problem){
            try{super.afterExecute(task,problem);}finally{pending.decrementAndGet();}
        }
        @Override public List<Runnable> shutdownNow(){
            var notRun=super.shutdownNow();pending.addAndGet(-notRun.size());return notRun;
        }
    }
    /** Per-dimension real synchronous close stage and live detached
     * generation thread count. Never alias POI/entity work as workers. */
    public record DimensionShutdownWait(String dimension,String phase,int workers){}

    public record Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                         TickRate rate,LongSupplier spawnRandom,int capacity,long tickBudget,Duration drainTimeout,
                         TickLoop.WatchPolicy watchdog,Path stallSnapshotFolder,ShutdownStatus shutdownStatus) {
        public Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                      TickRate rate,LongSupplier spawnRandom,int capacity,long tickBudget,Duration drainTimeout,
                      TickLoop.WatchPolicy watchdog,Path stallSnapshotFolder){
            this(brand,sessionId,compressionThreshold,verifyAddress,rate,spawnRandom,capacity,tickBudget,
                    drainTimeout,watchdog,stallSnapshotFolder,new ShutdownStatus());
        }
        public Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                      TickRate rate,LongSupplier spawnRandom,int capacity,long tickBudget,Duration drainTimeout){
            this(brand,sessionId,compressionThreshold,verifyAddress,rate,spawnRandom,capacity,tickBudget,drainTimeout,null,null);
        }
        public Policy(String brand,UUID sessionId,int compressionThreshold,boolean verifyAddress,
                      TickRate rate,LongSupplier spawnRandom,int capacity,long tickBudget,Duration drainTimeout,
                      TickLoop.WatchPolicy watchdog){
            this(brand,sessionId,compressionThreshold,verifyAddress,rate,spawnRandom,capacity,tickBudget,drainTimeout,watchdog,null);
        }
        public Policy {
            Objects.requireNonNull(brand);Objects.requireNonNull(sessionId);Objects.requireNonNull(rate);
            Objects.requireNonNull(spawnRandom);Objects.requireNonNull(drainTimeout);Objects.requireNonNull(shutdownStatus);
            if(capacity<2||capacity>64||tickBudget<1||drainTimeout.isNegative()||drainTimeout.isZero()||
                    drainTimeout.compareTo(Duration.ofSeconds(30))>0)throw new IllegalArgumentException("invalid cohort policy");
        }
    }
    public record Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level,
                         int food,float saturation,int selectedSlot,float health,calcite.plugin.CalciteV1AdmissionView.Net connection,
                         double commandLocalAnchorLift,long selectorJoined,long selectorEntered) {
        public Player {
            if(!Double.isFinite(commandLocalAnchorLift)||commandLocalAnchorLift<0)
                throw new IllegalArgumentException("invalid command-local anchor");
            if(selectorJoined<0||selectorEntered<0||(selectorJoined==0)!=(selectorEntered==0))
                throw new IllegalArgumentException("invalid selector order");
        }
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level,
                      int food,float saturation,int selectedSlot,float health,calcite.plugin.CalciteV1AdmissionView.Net connection,
                      double commandLocalAnchorLift){
            this(id,name,entity,dimension,motion,level,food,saturation,selectedSlot,health,connection,
                    commandLocalAnchorLift,0,0);
        }
        public Player withSelectorOrder(long joined,long entered){
            return new Player(id,name,entity,dimension,motion,level,food,saturation,selectedSlot,health,connection,
                    commandLocalAnchorLift,joined,entered);
        }
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level,
                      int food,float saturation,int selectedSlot,float health,calcite.plugin.CalciteV1AdmissionView.Net connection){
            this(id,name,entity,dimension,motion,level,food,saturation,selectedSlot,health,connection,0);
        }
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level,
                      int food,float saturation,int selectedSlot,float health){
            this(id,name,entity,dimension,motion,level,food,saturation,selectedSlot,health,null);
        }
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion,int level){
            this(id,name,entity,dimension,motion,level,-1,0,-1,Float.NaN);
        }
        public Player(UUID id,String name,int entity,String dimension,AuthoritativeMovement.Snapshot motion){
            this(id,name,entity,dimension,motion,0);
        }
        public Player(UUID id,int entity,String dimension,AuthoritativeMovement.Snapshot motion){this(id,"",entity,dimension,motion,0);}
    }
    public record Interaction(Player source,Player target,calcite.wire.PlayPeerInteraction.Request request) {}
    public record ResidentInteraction(Player source,UUID target,calcite.wire.PlayPeerInteraction.Request request) {}
    public record BlockPlacement(Player player,calcite.game.BlockPos pos,calcite.game.BlockPos against,
                                 int state,boolean cancelled) {}
    public record PlacementDecision(int state,boolean cancelled) {}
    /** Actual accumulated net durability loss in physical menu-slot order. */
    public record StockWear(int slot,calcite.wire.ScalarItemStacks.Stack item,int max,int left){}
    public record StockItemWear(Player player,List<StockWear> changes){
        public StockItemWear{changes=List.copyOf(changes);}
    }
    /** At the settled ordinary player barrier, not a guest item lease. */
    public record StockEquipmentView(Player player,long body,java.util.Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack> worn){
        public StockEquipmentView{worn=java.util.Map.copyOf(worn);}
    }
    // A dead or reconfiguring body can temporarily leave the published
    // player roster without ending its already verified connection.
    public record StockEquipmentSession(UUID player,long connection){}
    public record StockEquipmentCut(List<StockEquipmentSession> owned,List<StockEquipmentView> worn){
        public StockEquipmentCut{owned=List.copyOf(owned);worn=List.copyOf(worn);}
    }
    /** Actual accepted ordinary placement after synchronous neighbour callbacks. */
    public record StockBlockPlaced(Player player,calcite.game.BlockPos pos,calcite.game.BlockPos against,
                                   int state,calcite.game.PlayerBlockUse.Hand hand,String item){}
    /** Trusted Java SPI only; this is not a guest ABI event registration. */
    public record DirectItemUse(Player player,calcite.game.PlayerBlockUse.Hand hand,
                                calcite.wire.ScalarItemStacks.Stack item,boolean sneaking) {}
    public record DirectUseDecision(boolean cancelled,boolean handled,int cooldownTicks) {
        public static final DirectUseDecision ALLOW=new DirectUseDecision(false,false,0);
        public static final DirectUseDecision CANCELLED=new DirectUseDecision(true,false,0);
    }
    /** Only an explicitly enabled stock-memory menu may offer a player-authored toss. */
    public record StockMenuDrop(Player player,calcite.wire.ScalarItemStacks.Stack stack,boolean cancelled){
        public StockMenuDrop{Objects.requireNonNull(player);Objects.requireNonNull(stack);}
    }
    public record StockMenuDropDecision(calcite.wire.ScalarItemStacks.Stack stack,boolean cancelled){
        public StockMenuDropDecision{Objects.requireNonNull(stack);}
    }
    /** Only an actual accepted ordinary stock crafting click supplies these batches. */
    public record StockCrafted(Player player,String recipe,calcite.wire.ScalarItemStacks.Stack result,
            List<calcite.wire.ScalarItemStacks.Stack> grid,int width,int button,int action,int batch,int batches){
        public StockCrafted{grid=java.util.Collections.unmodifiableList(new ArrayList<>(grid));}
    }
    public record InventoryClick(Player player,calcite.wire.PlayContainerPackets.Header header,
            List<calcite.wire.ScalarItemStacks.Stack> visible,calcite.wire.ScalarItemStacks.Stack carried,
            boolean cancelled){
        public InventoryClick{visible=java.util.Collections.unmodifiableList(new ArrayList<>(visible));}
    }
    public record BlockBreak(Player player,calcite.game.BlockPos pos,int state,
                             List<calcite.wire.ScalarItemStacks.Stack> drops,boolean cancelled,boolean clearDrops) {
        public BlockBreak { drops=List.copyOf(drops); }
    }
    public record BreakDecision(boolean cancelled,boolean clearDrops) {}
    /** Short-lived owner-thread access for authorized stock command handlers. */
    /** Actual accepted player loot slots and the last native drop index
     * (drops.size() denotes an accepted empty replacement). */
    public record LootPlacement(int hits,int lastDrop){}
    @FunctionalInterface public interface CommandAccess {
        boolean give(List<UUID> players,calcite.wire.ScalarItemStacks.Stack item,int count)throws IOException;
        default void deliverSigned(calcite.wire.AuthenticatedPlayChat.MessageAccepted message,UUID recipient,
                String chatType,calcite.wire.NbtCodec.Tag senderName,Optional<calcite.wire.NbtCodec.Tag> targetName,
                Optional<calcite.wire.NbtCodec.Tag> shown)throws IOException {
            throw new IllegalStateException("no signed chat owner");
        }
        /** A complete no-read locate proof on the same direct operator command source. */
        default Optional<StockLocateCommand.Located> knownLocate(String command)throws IOException{return Optional.empty();}
        /** Only the explicit private diagnostic fixture accepts a deferred generated locate. */
        default boolean queuePrivateLocate(String command,boolean feedback)throws IOException{return false;}
        default int editRecipes(List<UUID> players,boolean give,String key)throws IOException {return -1;}
        default Optional<calcite.wire.ScalarItemStacks.Stack> commandHand(UUID player,boolean offhand)throws IOException {
            return Optional.empty();
        }
        /** One read-only physical inventory cut; null elements represent empty slots. */
        default Optional<List<calcite.wire.ScalarItemStacks.Stack>> commandItems(UUID player,int[] slots)throws IOException {
            return Optional.empty();
        }
        /** Native count-only (0), unlimited (-1), or bounded removal on one player owner. */
        default int clearCommandItems(UUID player,java.util.function.Predicate<calcite.wire.ScalarItemStacks.Stack> predicate,int most)
                throws IOException {return -1;}
        /** A copied source stack, including an empty slot and its ephemeral bundle selection. */
        default Optional<calcite.game.PlayerInventory.PickedStack<calcite.wire.ScalarItemStacks.Stack>> readCommandCopy(UUID player,int slot)
                throws IOException {return Optional.empty();}
        default boolean replaceCommandCopy(UUID player,int slot,calcite.game.PlayerInventory.PickedStack<calcite.wire.ScalarItemStacks.Stack> copy)
                throws IOException {return false;}
        /** Apply a compiled direct modifier to one actual physical inventory slot on its owner. */
        default boolean modifyItem(UUID player,int slot,java.util.function.UnaryOperator<calcite.wire.ScalarItemStacks.Stack> modifier)
                throws IOException {return false;}
        default int replaceCommandCopies(UUID player,int[] slots,
                List<calcite.game.PlayerInventory.PickedStack<calcite.wire.ScalarItemStacks.Stack>> copies)throws IOException {return 0;}
        default int modifyItems(UUID player,int[] slots,java.util.function.UnaryOperator<calcite.wire.ScalarItemStacks.Stack> modifier)
                throws IOException {return 0;}
        default int insertLoot(List<UUID> players,calcite.wire.ScalarItemStacks.Stack stack)throws IOException {return 0;}
        default int replaceLoot(List<UUID> players,int slot,int count,List<calcite.wire.ScalarItemStacks.Stack> drops)throws IOException {return 0;}
        default LootPlacement replaceLootReceipt(List<UUID> players,int slot,int count,List<calcite.wire.ScalarItemStacks.Stack> drops)throws IOException{
            int hits=replaceLoot(players,slot,count,drops);
            return new LootPlacement(hits,hits==1&&count==1?0:-1);
        }
        default void broadcast(List<byte[]> packets)throws IOException {throw new IllegalStateException("no packet owner");}
        /** Non-overlay system messages honor each recipient's current chat visibility. */
        default void broadcastSystem(List<byte[]> packets)throws IOException {broadcast(packets);}
        default void sendTo(List<UUID> players,byte[] packet)throws IOException {throw new IllegalStateException("no packet owner");}
        default List<UUID> changeModes(List<UUID> players,calcite.wire.PlayJoinPackets.GameMode mode)throws IOException {
            throw new IllegalStateException("no player mode owner");
        }
        default PinnedVanillaRegistrySnapshot registries(){throw new IllegalStateException("no registry owner");}
        default boolean modifyWaypointIcon(UUID player,String style,boolean recolor,Integer color)throws IOException {return false;}
        default void notifyAdmins(UUID source,byte[] packet)throws IOException {throw new IllegalStateException("no packet owner");}
        default void publishClockChanges()throws IOException {throw new IllegalStateException("no clock owner");}
        default void publishGameRuleChanges()throws IOException {throw new IllegalStateException("no game rule packet owner");}
        default void publishBorderChanges()throws IOException {throw new IllegalStateException("no border owner");}
        default void tickingStep(int steps){throw new IllegalStateException("no tick owner");}
        default void tickingState(TickRate.Snapshot state){throw new IllegalStateException("no tick owner");}
        default void sprintFinished(TickRate.Report report)throws IOException {throw new IllegalStateException("no tick owner");}
    }
    /** A trusted host request, prepared off the tick owner before changing the live player. */
    public record Transfer(UUID player,String dimension,BlockPos feet,AuthoritativeMovement.Angles facing,
                           Optional<PlayDimensionTransition.Rain> rain) {
        public Transfer { Objects.requireNonNull(player);Objects.requireNonNull(dimension);Objects.requireNonNull(feet);
            Objects.requireNonNull(facing);Objects.requireNonNull(rain); }
    }
    public record TransferResult(Transfer request,boolean moved,Optional<String> failure) {}
    public record Exit(Optional<UUID> player,boolean saved,Optional<String> failure) {}
    public enum RescueDrain { NOT_CONFIGURED, RETIRED, RETAINED }
    public record Completion(long ticks,List<Exit> exits,RescueDrain rescueDrain,Optional<StockFunctionCommands.FunctionSite> recoveredFunction) {
        public Completion {exits=List.copyOf(exits);Objects.requireNonNull(rescueDrain);Objects.requireNonNull(recoveredFunction);}
        public Completion(long ticks,List<Exit> exits,RescueDrain rescueDrain){this(ticks,exits,rescueDrain,Optional.empty());}
        public Completion(long ticks,List<Exit> exits){this(ticks,exits,RescueDrain.NOT_CONFIGURED);}
    }
    /** Owner-confined packet delivery for a live plugin callback. */
    @FunctionalInterface public interface PluginMessages {
        boolean send(UUID player, byte[] packet);
    }
    public interface PluginWorldMessages extends PluginMessages {
        /** Resolve playing recipients on the owner when the accepted effect is published. */
        void particles(String dimension,double x,double y,double z,byte[] packet);
    }
    /** Deferred sound parameters. The dimension's RNG is sampled once at publication, not during Wasm. */
    public record PluginSound(UUID player,String dimension,calcite.game.Vec3 at,int id,float volume,float pitch) {
        public PluginSound {
            Objects.requireNonNull(dimension);Objects.requireNonNull(at);
            if(id<0||id>=calcite.wire.ScalarItemStacks.builtin().stockSoundCount()||!(volume>=0)||!Float.isFinite(volume)
                    ||!(pitch>=0)||!Float.isFinite(pitch))throw new IllegalArgumentException("invalid stock sound");
        }
        public double radius(){return 16.0*Math.max(1f,volume);}
        public boolean receives(UUID peer,String world,calcite.game.Vec3 position){
            if(!dimension.equals(world))return false;
            if(player!=null)return player.equals(peer);
            double dx=at.x()-position.x(),dy=at.y()-position.y(),dz=at.z()-position.z(),range=radius();
            return dx*dx+dy*dy+dz*dz<range*range;
        }
        /** Native broadcasts consume one seed even with no listeners; directed effects first resolve the target. */
        public <P> void deliver(Iterable<P> peers,java.util.function.Predicate<P> accepts,
                java.util.function.BiConsumer<P,byte[]> send,java.util.function.LongSupplier next)throws calcite.wire.ProtocolException{
            byte[] frame=player==null?encode(next.getAsLong()):null;
            for(P peer:peers)if(accepts.test(peer)){
                if(frame==null)frame=encode(next.getAsLong());
                send.accept(peer,frame);
                if(player!=null)return;
            }
        }
        public byte[] encode(long seed)throws calcite.wire.ProtocolException{
            var source=calcite.wire.PlaySoundPackets.Source.MASTER;
            return new calcite.wire.PlaySoundPackets.At(new calcite.wire.PlaySoundPackets.Registered(id),source,
                    calcite.wire.PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),volume,pitch,seed).encode();
        }
    }
    public interface PluginSoundMessages extends PluginWorldMessages {
        boolean hasSoundWorld(String dimension);
        void sound(PluginSound effect);
    }
    /** Owner-thread access to the live player controls during plugin callbacks. */
    @FunctionalInterface public interface PluginHealing { void heal(float amount); }
    @FunctionalInterface public interface PluginInventoryWriter {
        void apply(java.util.Map<Integer,Optional<calcite.wire.ScalarItemStacks.Stack>> slots)throws IOException;
    }
    @FunctionalInterface public interface PluginBook { void open(calcite.wire.PlayBookPresentation book)throws IOException; }
    @FunctionalInterface public interface PluginVelocity { void set(calcite.game.Vec3 value) throws IOException; }
    @FunctionalInterface public interface PluginRegionPoint { boolean contains(double x,double z); }
    public interface PluginPlayers {
        default Optional<PluginInventoryWriter> inventoryWriter(UUID player){return Optional.empty();}
        default Optional<PluginBook> book(UUID player){return Optional.empty();}
        default Optional<PluginVelocity> velocity(UUID player,String dimension,PluginRegionPoint region){return Optional.empty();}
        /** Only loan a live player owner that can resolve its effective health cap. */
        default Optional<PluginHealing> healing(UUID player){return Optional.empty();}
        Optional<calcite.wire.PlayJoinPackets.Abilities> abilities(UUID player);
        /** Assemble only the named current player's saved form, never a directory-wide snapshot. */
        default Optional<calcite.wire.NbtCodec.CompoundTag> playerNbt(UUID player,int entity,String dimension)throws IOException{
            return Optional.empty();
        }
        /** Detached inventory in plugin slot order, with empty slots preserved. */
        Optional<List<Optional<calcite.wire.ScalarItemStacks.Stack>>> inventory(UUID player);
        boolean mode(UUID player, calcite.wire.PlayJoinPackets.GameMode mode) throws IOException;
        boolean abilities(UUID player, calcite.wire.PlayJoinPackets.Abilities abilities) throws IOException;
    }
    /** Only a stock player owner with a writable food state implements this service. */
    public interface PluginFoodPlayers extends PluginPlayers {
        void food(UUID player,int food,float saturation);
    }
    public interface PluginExperiencePlayers extends PluginFoodPlayers {
        boolean hasExperienceOwner(UUID player);
        void experience(UUID player,int points) throws IOException;
    }
    /** Local holder only: execute a synchronous checkpoint at this exact settled owner cut.
     * The callback is invoked only after every active roster member has a complete snapshot. */
    @FunctionalInterface public interface LocalCheckpoint {
        boolean save(DiskWait beforeDisk)throws IOException;
    }
    @FunctionalInterface public interface DiskWait {
        void begin()throws IOException;
    }
    @FunctionalInterface public interface StockAutosaveCut {
        void beforeSave()throws IOException;
    }
    @FunctionalInterface public interface StockPlayerAutosaveCut {
        List<SavedWorldStart.PlayerCheckpoint> capture()throws IOException;
    }
    public record StockAutosaveResult(boolean due,boolean playersSaved){}
    @FunctionalInterface public interface AfterTick {
        boolean continuePlaying(long tick,List<Player> players)throws IOException;
        /** The owner exposes the entire currently switching roster, not one representative socket. */
        default boolean continuePlaying(long tick,List<Player> players,boolean registryPending)throws IOException{
            return continuePlaying(tick,players);
        }
        default boolean wantsLocalCheckpointCut(){return false;}
        /** Only an opt-in local supervisor observes accepted complete turns,
         * after all world, storage and placement phases. A false/failed turn
         * must not end a disk-saving grace. */
        default boolean wantsCompletedOwnerBeat(){return false;}
        default void completedOwnerTurn(long tick)throws IOException{}
        /** Existing trusted stock autosave owner only; not a manual save or guest event. */
        default boolean wantsStockAutosave(){return false;}
        default void stockAutosave()throws IOException{}

        /** Existing trusted local owner, not a player command or guest callback. */
        default boolean continuePlaying(long tick,List<Player> players,boolean registryPending,
                LocalCheckpoint checkpoint)throws IOException{
            return continuePlaying(tick,players,registryPending);
        }
        /** Runs on the world owner after signature validation. Signed text remains immutable. */
        default Optional<PlaySignedChatAudience.Moderation> moderateChat(
                calcite.wire.AuthenticatedPlayChat.MessageAccepted message)throws IOException {
            return Optional.of(new PlaySignedChatAudience.Moderation(new calcite.wire.PlayChatPackets.Pass(),false,java.util.Set.of()));
        }
        /** The live owner snapshot supplies the region and recipient handles for moderation. */
        default Optional<PlaySignedChatAudience.Moderation> moderateChat(Player sender,
                calcite.wire.AuthenticatedPlayChat.MessageAccepted message,List<Player> players)throws IOException {
            return moderateChat(message);
        }
        /** Optional caller-owned recording. Replay requires a detached session driver. */
        default Optional<ReplayInputTape> inputTape(){return Optional.empty();}
        /** Called once on the tick owner after opening the shared world, before the first tick. */
        default void bindPluginMessages(PluginMessages messages) {}
        default void bindPluginPayloads(calcite.plugin.CalciteV1ConnectionPosts.Sink sink) {}
        default void bindPluginPlayers(PluginPlayers players) {}
        /** Index of the effective saved-world damage registry (not a built-in guess). */
        default void bindPluginDamageTypes(java.util.function.ToIntFunction<String> ids) {}
        default void worldOpened(TicketedWorld world)throws IOException {}
        default LoginConfigurationSession.Configuration networkConfiguration(LoginConfigurationSession.Configuration config)
                throws IOException { return config; }
        default void beforeTick(long tick)throws IOException {}
        default boolean listensForStockItemWear(){return false;}
        default void stockItemWear(StockItemWear event)throws IOException{}
        default boolean listensForStockEquipment(){return false;}
        default void stockEquipmentCut(StockEquipmentCut cut)throws IOException{}
        /** Trusted ordinary stock observer, not a guest event registration. */
        default boolean listensForStockEffectRemovals(){return false;}
        default void stockEffectRemoved(Player player,calcite.game.MobEffects.Kind effect,boolean activeAgain)throws IOException{}
        default boolean listensForPlayerHeal(){return false;}
        default LiveItemEntities.HealDecision playerHeal(Player player,float amount,String reason)throws IOException {
            return new LiveItemEntities.HealDecision(false,amount);
        }
        /** Current committed stock scoreboard/team join packets, captured at first owner Play tick. */
        default List<byte[]> scoreboardJoinState()throws IOException {return List.of();}
        /** The saved/live scoreboard's RGB fallback for player locator icons, or -1. */
        default int locatorTeamColor(String profile){return -1;}
        /** Resolve stock player display names once for the ordered shutdown list. */
        default StockSignedMessageCommands.Names shutdownNames(List<Player> players) {
            return player->Optional.of(plainDisplayName(player));
        }
        default void stopped()throws IOException {}
        default boolean allowPlayer(UUID id){return true;}
        /** Trusted host operator level for an authenticated UUID. */
        default int operatorLevel(UUID id){return 0;}
        default boolean listensForMovement(boolean block) { return false; }
        default calcite.game.AuthoritativeMovement.Cancel cancelMovement(Player player,
                calcite.game.AuthoritativeMovement.Proposed move) throws IOException {
            return calcite.game.AuthoritativeMovement.Cancel.NONE;
        }
        default void resourcePackStatus(Player player, calcite.wire.ConfigurationPackets.ResourcePackReply reply)
                throws IOException {}
        default boolean hasPlayChannels(){return false;}
        default List<String> playChannelNames(){return List.of();}
        default void playPayload(calcite.plugin.CalciteV1AdmissionView.Net connection,String channel,byte[] bytes)throws IOException {}
        default boolean hasConfigurationChannels(){return false;}
        default List<String> configurationChannelNames(){return List.of();}
        default void configurationPayload(calcite.plugin.CalciteV1AdmissionView.Net connection,String channel,byte[] bytes)throws IOException {}
        default boolean listensForConfigurationStart(){return false;}
        default void configurationStarted(calcite.plugin.CalciteV1AdmissionView.Net connection,
                calcite.wire.LoginPackets.Profile profile)throws IOException {}
        default void configurationResourcePackStatus(long connection,
                calcite.wire.ConfigurationPackets.ResourcePackReply reply) throws IOException {}
        default void configurationResourcePackStatus(calcite.plugin.CalciteV1AdmissionView.Net connection,
                calcite.wire.ConfigurationPackets.ResourcePackReply reply) throws IOException {
            configurationResourcePackStatus(connection.liveConnection(), reply);
        }
        /** Runs on the world owner for a paired, in-range player interaction. */
        default void interacted(Interaction interaction)throws IOException {}
        /** Let cancellable plugin adapters settle the interaction before gameplay changes. */
        default boolean allowInteraction(Interaction interaction)throws IOException { interacted(interaction);return true; }
        default boolean allowResidentInteraction(ResidentInteraction interaction)throws IOException { return true; }
        /** Runs only for a valid changed hotbar selection before it reaches the stock owner. */
        default boolean allowHeldSelection(Player player,int oldSlot,int requested)throws IOException { return true; }
        /** Only the admitted stock direct-consumable path, and only a trusted local listener. */
        default boolean listensForDirectItemUse(){return false;}
        default DirectUseDecision directItemUse(DirectItemUse event,DirectUseDecision previous)throws IOException{return previous;}
        /** Before food, effects or stock mutate when the owner's use actually completes. */
        default boolean allowConsumption(Player player,calcite.wire.ScalarItemStacks.Stack item)throws IOException {
            return true;
        }
        /** Runs before a validated live placement is committed. */
        default PlacementDecision blockPlacement(BlockPlacement event)throws IOException {
            return new PlacementDecision(event.state(),event.cancelled());
        }
        default boolean listensForStockBlockPlaced(){return false;}
        default void stockBlockPlaced(StockBlockPlaced event)throws IOException{}
        /** Local ticketed host only. The returned one-use menu names this exact peer entry. */
        default boolean offersLocalStockMenus(){return false;}
        default Optional<LocalStockMenu> localStockMenu(long tick,Player player){return Optional.empty();}
        default boolean listensForStockMenuDrop(){return false;}
        default StockMenuDropDecision stockMenuDrop(StockMenuDrop event)throws IOException{return new StockMenuDropDecision(event.stack(),event.cancelled());}
        default boolean listensForStockCrafted(){return false;}
        default void stockCrafted(StockCrafted event)throws IOException{}
        default boolean listensForInventoryClick(){return false;}
        default boolean inventoryClick(InventoryClick event)throws IOException{return event.cancelled();}
        default BreakDecision blockBreak(BlockBreak event)throws IOException {
            return new BreakDecision(event.cancelled(),event.clearDrops());
        }
        /** Return false to let the projectile pass through the proposed hit. */
        default boolean allowProjectileHit(String dimension,LiveItemEntities.ProjectileImpact impact)throws IOException { return true; }
        default boolean allowNaturalSpawn(String dimension,LiveItemEntities.NaturalSpawn spawn)throws IOException { return true; }
        default boolean allowBreedingSpawn(String dimension,LiveItemEntities.NaturalSpawn spawn)throws IOException { return true; }
        /** Trusted local Java only: an already admitted same-realm peer
         * may request one ordinary bounded relative displacement. */
        /** Explicit local host refresh: same verified registry, no signed chat or custom pack. */
        default boolean enablesSameStockRegistryRefresh(){return false;}
        default boolean requestsSameStockRegistryRefresh(long tick,Player current){return false;}
        /** Local plugin replacement must preflight the entire admitted roster before disposing its old owner. */
        default boolean requiresFullStockRegistryRoster(){return false;}
        /** Only the explicit local stock pack owner may commit an offer with no peers. */
        default boolean allowsEmptyStockRegistryRefresh(){return false;}
        default boolean prepareSameStockRegistryRefresh(List<Player> roster){return true;}
        default boolean listensForStockRelativeMoves(){return false;}
        default Optional<calcite.game.Vec3> stockRelativeMove(long tick,Player player){return Optional.empty();}
        /** Opt-in for trusted local Java hosts only. The current verified peer
         * is the sole recipient; no guest ABI/translated client is admitted. */
        default boolean listensForStockChunkResends(){return false;}
        default List<calcite.world.ChunkPos> stockChunkResends(long tick,Player player){return List.of();}
        default List<Transfer> transfers(long tick,List<Player> players)throws IOException { return List.of(); }
        default void transferred(TransferResult result)throws IOException {}
        /** Observe a committed realm change on the destination owner. */
        default void changedWorld(Player player,String from)throws IOException {}
        /** Execute an unsigned command for this verified player on the world owner. */
        default Optional<List<byte[]>> command(Player player,String command)throws IOException { return Optional.empty(); }
        default calcite.wire.PlayCommandSuggestions.Response suggestions(Player player,
                calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
            return calcite.wire.PlayCommandSuggestions.empty(request);
        }
        /** Lazy current admitted roster, only evaluated by a provider that needs it. */
        default calcite.wire.PlayCommandSuggestions.Response suggestions(Player player,
                calcite.wire.PlayCommandSuggestions.Request request,
                java.util.function.Supplier<List<Player>> roster)throws IOException {
            return suggestions(player,request);
        }
        /** Only an admitted player's already-validated command reaches this owner event. */
        default Optional<String> preprocessCommand(Player player,String command)throws IOException{return Optional.of(command);}
        /** The live, admitted players at the moment the command is dispatched. */
        default Optional<List<byte[]>> command(Player player,String command,List<Player> players)throws IOException {
            return command(player,command);
        }
        default Optional<List<byte[]>> command(Player player,String command,List<Player> players,
                CommandAccess access)throws IOException {
            return command(player,command,players);
        }
        /**
         * Execute a validated command with its signed message arguments. Implementations must
         * preserve the validated messages for signed delivery and recheck live permissions.
         * The default permits ordinary commands and declines message arguments.
         */
        default Optional<List<byte[]>> signedCommand(Player player,
                calcite.wire.AuthenticatedPlayChat.CommandAccepted command,List<Player> players,
                CommandAccess access)throws IOException {
            return command.arguments().isEmpty()?command(player,command.command(),players,access):Optional.empty();
        }
        /** Project the commands visible to a newly admitted player. Runs on the world owner. */
        default calcite.wire.CommandTreePacket.Tree commandTree(Player player,calcite.wire.CommandTreePacket.Tree stock) {
            return stock;
        }
    }

    /** Created, ticked and closed on the shared world owner thread. */
    public interface TicketedWorld extends AutoCloseable, StockGameRuleCommands.RulesAccess {
        /** Called only for read-only out-of-owner stop diagnosis. */
        /** Explicit trusted local synchronous stock checkpoint, no guest or network command. */
        default void checkpointLocalWorld()throws IOException {throw new IOException("local world checkpoint unavailable");}
        default List<String> localStockPregen(String command)throws IOException{return List.of("Local stock pregen unavailable");}
        default boolean stockPregenPending(){return false;}
        default List<DimensionShutdownWait> shutdownWaits(){return List.of();}
        @FunctionalInterface interface FunctionRunner {
            void run(calcite.world.SavedScheduledFunctions.Callback callback)throws IOException;
        }
        default void bindFunctionRunner(FunctionRunner runner) {}
        default Optional<calcite.world.SavedScheduledFunctions> scheduledFunctions(){return Optional.empty();}
        /** Only an opt-in exact local stock function owner can offer terminal recovery. */
        default Optional<StockFunctionCommands.FunctionSite> functionRecovery(Throwable failure){return Optional.empty();}
        /** Exact local recovery may discard fault-mutated, unhanded snapshots;
         * generic shutdown and unsupported owners retain their existing close. */
        default void beginRecoveredFunction()throws IOException{}
        default void closeRecoveredFunction()throws IOException{close();}
        default void persistFunctionRecovery(StockFunctionCommands.FunctionSite site)throws IOException{
            throw new IOException("function recovery unavailable");
        }
        default Optional<calcite.pack.ServerFunctions> functions() { return Optional.empty(); }
        default Optional<calcite.world.SavedRandomSequences> randomSequences(){return Optional.empty();}
        /** Seed of this dimension's generation owner, when present (CAL-3259).
         * No generator means the caller uses the server's saved seed. */
        default java.util.OptionalLong generationSeed(String dimension){return java.util.OptionalLong.empty();}
        default Optional<SavedWorldStart.StockStopwatchSave> stopwatches(){return Optional.empty();}
        default java.util.OptionalInt commandRandom(String dimension,int bound){return java.util.OptionalInt.empty();}
        /** Borrow the current level's gameplay RNG on the world owner for one synchronous loot command. */
        default Optional<java.util.random.RandomGenerator> commandLootRandom(String dimension){return Optional.empty();}
        default Optional<java.util.function.LongSupplier> pluginSoundRandom(String dimension){return Optional.empty();}
        default calcite.world.StockGameRules stockGameRules() {
            throw new UnsupportedOperationException("game rules are unavailable");
        }
        default int gameRule(String name) throws IOException { return stockGameRules().value(name); }
        default boolean setGameRule(String name,int value) throws IOException { return stockGameRules().set(name,value); }
        default boolean stockClientStateScreens(){return false;}
        default boolean setClientGameRule(String name,int value)throws IOException{return false;}
        /** Returns true for an accepted screen request, including a same-value resync. */
        default boolean changeClientDifficulty(calcite.wire.PlayJoinPackets.Difficulty value)throws IOException{return false;}
        /** Internal trusted Java SPI notification owner. No guest bindings are granted. */
        default void stockStateNotices(boolean enabled) {}
        default Optional<calcite.plugin.StockWorldState> readStockWorldState(String dimension){return Optional.empty();}
        default int stockWorldStateTypeId(String dimensionType){return -1;}
        default void guestStockStateNotices(boolean enabled){}
        default List<calcite.plugin.PluginEvent> drainGuestStockStateNotices(){return List.of();}
        default Optional<String> readStockWorldGameRule(String dimension,String rule){return Optional.empty();}
        @FunctionalInterface interface PluginWorldStateMutation {void apply() throws IOException;}
        /** Only existing committed world-service setters use this owner cut. */
        default void commitPluginWorldStateChange(PluginWorldStateMutation mutation)throws IOException{mutation.apply();}
        default List<calcite.plugin.PluginEvent> drainStockStateNotices(){return List.of();}
        default List<StockGameRuleCommands.ClientChange> drainClientRuleUpdates(){return List.of();}
        TicketedStockLevel level();
        /** Bound ordinary stock holder owners for the trusted local session lifecycle only. */
        default java.util.Map<String,TicketedStockLevel> trustedChunkSessionLevels(){return java.util.Map.of();}
        /** Ticket-owner placement captured after the server's player turns. */
        default RegionScheduler.Placement regionPlacement(){return RegionScheduler.Placement.empty();}
        /** Fresh topology after a completed placement cut, for detached reads only. */
        default void publishRegionCut(RegionLayout.Snapshot layout){}
        default void publishWeatherWorkCut(RegionLayout.Snapshot layout,long tick){}
        default void completeResidentHomes(RegionLayout.Snapshot layout){}
        /** Current saved-world game time, or -1 when the owner has no clock publication. */
        default long gameTime() { return -1; }
        /** An actual level's game_time; an absent owner is distinct from any signed saved time. */
        default java.util.OptionalLong authoritativeGameTime(){return java.util.OptionalLong.empty();}
        /** Current monotonic caller handoff, shared with the recording/replay tick timestamp. */
        default void handedMillis(long now)throws IOException {}
        default calcite.world.PreparedWorldBorder border(String dimension)throws IOException {
            throw new IOException("world border is unavailable");
        }
        /** Explicit stock level admission for the bounded no-read locate caller. */
        default Optional<TicketedStockLevel> locateLevel(String dimension){return Optional.empty();}
        /** Resolve on the world owner when a verified player joins a saved dimension. */
        default TicketedStockLevel level(String dimension)throws IOException {
            if(!"minecraft:overworld".equals(dimension))throw new IOException("dimension is not available in this world owner");
            return level();
        }
        default calcite.wire.PlayLevelInfoPackets.Time time(PinnedVanillaRegistrySnapshot registry,String dimension,
                calcite.wire.PlayLevelInfoPackets.Time fallback)throws IOException { return fallback; }
        default Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension)throws IOException {
            return Optional.empty();
        }
        /** Resolve in the effective bank for a query or the global bank before a write. */
        default Optional<calcite.world.SavedWorldClocks.Clock> commandClock(String dimension,String name,boolean global)throws IOException {
            return Optional.empty();
        }
        record ClockChange(String name,long value,boolean changed) {}
        /** Mutate the global bank on the world owner, after command authorization. */
        default ClockChange changeClock(String name,boolean add,int amount)throws IOException {
            throw new IOException("world clock writes are unavailable");
        }
        enum MarkerMove { MISSING, ALREADY, MOVED }
        default boolean stockTimeMarkersAvailable(){return false;}
        default List<String> shownTimeMarkers(String clock){return List.of();}
        record TimelineReading(String clock,long currentTicks,int periodCount){}
        default List<String> stockTimelineNames(){return List.of();}
        default Optional<TimelineReading> stockTimeline(String name){return Optional.empty();}
        default MarkerMove moveTimeMarker(String clock,String marker)throws IOException{
            throw new IOException("world time markers are unavailable");
        }
        /** Move this dimension's effective day clock to its next morning marker. */
        /** Current admitted stock sleep rule; detached and recorded owners
         * retain their original saved rule. */
        default java.util.OptionalInt stockSleepingPercentage(String dimension){return java.util.OptionalInt.empty();}
        /** Existing ordinary player-vitals turn samples the admitted global
         * rule on its owner, while detached/replay paths retain saved rules. */
        default boolean stockNaturalRegeneration(boolean saved){return saved;}
        /** Drowning=1, fire=2, fall=4; read-only current stock damage rules.
         * Unsupported/recorded owners retain their prepared mask unchanged. */
        default int stockEnvironmentalDamageRules(int savedMask){return savedMask;}
        /** Current stock block-drop rule at the existing mining completion cut. */
        default boolean stockBlockDrops(boolean saved){return saved;}
        /** Current ordinary stock keep-inventory rule. Empty means the
         * owner still uses its prepared death/respawn behavior. */
        default Optional<Boolean> stockKeepInventory(){return Optional.empty();}
        default boolean skipNight(String dimension)throws IOException {return false;}
        /** After the existing sleep-owner wake loop; stock weather is reset at
         * this cut, separately from whether its clock advanced. */
        default void sleepWeather(String dimension)throws IOException {}
        default boolean pauseClock(String name,boolean paused)throws IOException {
            throw new IOException("world clock writes are unavailable");
        }
        default boolean rateClock(String name,float rate)throws IOException {
            throw new IOException("world clock writes are unavailable");
        }
        default void settleBeforeGlobalPhase(){level().settleBetweenTicks();}
        /** Timing only: idle, admission and paused turns bypass generation CPU waits. */
        default boolean generationCpuRoomBound(){return false;}
        default void generationCpuRoomTicks(boolean active){}
        /** Periodic age-only broadcast, captured before this tick's world simulation. */
        default Optional<byte[]> periodicTime(long serverTick)throws IOException { return Optional.empty(); }
        /** Time packets for dimensions that share the changed global clock bank. */
        default java.util.Map<String,byte[]> drainClockUpdates(PinnedVanillaRegistrySnapshot registry)throws IOException {
            return java.util.Map.of();
        }
        default Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(){return Optional.empty();}
        default Optional<calcite.wire.PlayJoinPackets.DifficultyChange> difficulty(String dimension){return difficulty();}
        @FunctionalInterface interface PluginClock { void set(int ticks) throws IOException; }
        default Optional<PluginClock> pluginClock(String dimension){return Optional.empty();}
        default boolean pluginWeatherSupported(String dimension){return false;}
        default void applyPluginWeather(String dimension,int kind,int ticks)throws IOException{}
        default void deferPluginWeatherChanges(PluginWorldStateMutation mutation)throws IOException{mutation.apply();}
        default void bindPluginWeatherChoice(StockWeatherCycle.Choice choice){}
        default void flushPluginWeather()throws IOException{}
        default StockWeatherCommands.Kind sharedWeatherKind(StockWeatherCommands.Kind fallback){return fallback;}
        default java.util.Map<String,List<byte[]>> drainPluginClocks(PinnedVanillaRegistrySnapshot registry)throws IOException{return java.util.Map.of();}
        record DifficultyPolicy(boolean hardcore,boolean locked){}
        default Optional<DifficultyPolicy> pluginDifficulty(String dimension){return Optional.empty();}
        /** Global difficulty broadcasts use effective per-realm values if any override is present. */
        default java.util.Map<String,List<byte[]>> drainDimensionDifficulties(){return java.util.Map.of();}
        /** Apply an authorized weather command to the shared weather bank. */
        default void changeWeather(String dimension,StockWeatherCommands.Kind kind,java.util.OptionalInt duration)throws IOException {
            throw new IOException("weather writes are unavailable");
        }
        default Optional<calcite.world.PreparedOverworldEnvironment.Levels> weatherLevels(String dimension) {
            return Optional.empty();
        }
        default java.util.Map<String,List<byte[]>> drainWeatherUpdates(){return java.util.Map.of();}
        /** Border updates are scoped to the dimension owning the border. */
        default java.util.Map<String,List<byte[]>> drainBorderUpdates()throws IOException{return java.util.Map.of();}
        /** Apply an authorized difficulty command. False means the requested value was already set. */
        default boolean changeDifficulty(calcite.wire.PlayJoinPackets.Difficulty value)throws IOException {
            throw new IOException("difficulty writes are unavailable");
        }
        default Optional<byte[]> drainDifficultyUpdate(){return Optional.empty();}
        default boolean stockTemplateAvailable(){return false;}
        default Optional<calcite.world.StockTemplatePlacement.Plan> stockTemplatePlan(String id,calcite.game.BlockPos position,int rotation,int mirror,float integrity,int seed)throws IOException{return Optional.empty();}
        default Optional<LiveSimulationHooks> liveHooks(String dimension)throws IOException { return Optional.empty(); }
        /** Existing admitted in-world player cut just before the simulation turn. */
        default void arrowVibrationPlayers(java.util.Set<UUID> online){}
        /** Bind the cohort-wide entity ID allocator on the world owner before ticking. */
        default void bindEntityIds(java.util.function.IntSupplier ids)throws IOException {}
        /** First actual tick-owner receipt, before any admissions; optional
         * factories remain on their existing ID-only branch. */
        default void bindEntityIds(java.util.function.IntSupplier ids,long ownerMillis)throws IOException {bindEntityIds(ids);}
        /** Only the current ordinary stock constructor drawer, not a
         * detached/replay/custom owner. Existing acknowledged placement
         * supplies the exact already consumed constructor state. */
        default boolean stockPlayerRandomOwner(){return false;}
        /** Native respawn consumes a fresh constructor ID/seed even though
         * the new player retains the old public entity ID. Empty means the
         * precise current constructor route cannot supply a private seed. */
        default java.util.OptionalLong stockPlayerRespawnSeed(){return java.util.OptionalLong.empty();}
        /** Route upward block displacement to the admitted players of each dimension. */
        default void bindPlayerPushUp(java.util.function.BiConsumer<String,calcite.game.BlockPos> pushUp) {}
        /** A successful ordinary stock birth credits its actual playing cause,
         * which may be in another owned dimension. No plugin listener. */
        default void bindStockBreedingStatistics(java.util.function.Consumer<StockBreedingStatistics.Parents> receipt){}
        default void bindStockMobTeamConversions(StockScoreboardCommands board){}
        default List<byte[]> drainStockMobTeamChanges(){return List.of();}
        /** Keep the private parent-pair receipt inside the runtime. A stock
         * factory decorator only forwards the already verified recipient
         * predicate, never constructs an award/cause itself. */
        default void bindStockBreedingRecipient(java.util.function.Predicate<UUID> recipient){
            bindStockBreedingStatistics(receipt->receipt.deliver(recipient));
        }
        default Optional<LiveItemEntities> liveItems(String dimension)throws IOException { return Optional.empty(); }
        /** Count all currently accessible stock loose items or refuse an incomplete owner cut. */
        default java.util.OptionalLong selectorItemCount(){return java.util.OptionalLong.empty();}
        record StorageLensItemCut(long count,calcite.wire.NbtCodec.CompoundTag first){}
        /** Selected deterministic world-storage lens, no entity actor or mutation authority. */
        default Optional<StorageLensItemCut> storageLensItemCut(boolean first){return Optional.empty();}
        default java.util.OptionalLong selectorPigCount(List<String> tags){return java.util.OptionalLong.empty();}
        /** Positive exact type of an already admitted stock living owner only. */
        default java.util.OptionalLong selectorLivingCount(String family,List<String> tags){
            return family.equals("minecraft:pig")?selectorPigCount(tags):java.util.OptionalLong.empty();
        }
        /** Count only complete, currently accessible positive stock types. */
        default java.util.OptionalLong selectorStockCount(String family,List<String> tags){
            return family.equals("minecraft:item")&&tags.isEmpty()?selectorItemCount():selectorLivingCount(family,tags);
        }
        /** Existing positive stock family and exact current dimension only; no target IDs. */
        default Optional<List<StockResidentActor>> residentCommandActors(List<StockResidentPick> picked,boolean withData)throws IOException{return Optional.empty();}
        default Optional<StockResidentActor> residentCommandActor(StockResidentPick pick,boolean withData)throws IOException{
            return residentCommandActors(List.of(pick),withData).map(List::getFirst);
        }
        default Optional<List<StockResidentPick>> selectorLivingPicks(String dimension,String family,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard)throws IOException{return Optional.empty();}
        default java.util.OptionalLong selectorScoredResident(String family,String dimension,List<String> tags,StockResidentSelectorArea area,java.util.function.Predicate<UUID> scoreboard)throws IOException{return java.util.OptionalLong.empty();}
        default java.util.OptionalLong selectorProjectileTag(String id,String dimension,List<String> tags,StockResidentSelectorArea area)throws IOException{return java.util.OptionalLong.empty();}
        default java.util.OptionalLong selectorResidentArea(String dimension,String family,List<String> tags,StockResidentSelectorArea area){return java.util.OptionalLong.empty();}
        default void flushItemTransfers(String dimension)throws IOException {}
        /** Optional verified stock crafting catalog shared by all admitted players. */
        default Optional<StockCraftingRecipes> crafting() { return Optional.empty(); }
        default Optional<StockAdvancementCatalog> advancements() { return Optional.empty(); }
        default Optional<StockBlockLoot> blockLoot() { return Optional.empty(); }
        default Optional<StockMiningTools> miningTools() { return Optional.empty(); }
        /** Advance simulation after the ticket graph settles and before the peer turns. */
        void tick() throws IOException;
        default void bringAutosaveForward(int interval) {}
        default boolean sprintReportToOperators(){return false;}
        /** Work due only after a successful, nonterminal server tick. */
        default boolean completedTick(int nextAutosaveInterval)throws IOException {return false;}
        /** The actual stock countdown invokes the hook before its save cut.
         * Other/replay owners retain their existing, unobserved route. */
        default boolean completedTick(int nextAutosaveInterval,StockAutosaveCut beforeAutosave)throws IOException {
            return completedTick(nextAutosaveInterval);
        }
        default StockAutosaveResult completedStockTick(int nextAutosaveInterval,StockAutosaveCut beforeAutosave,
                StockPlayerAutosaveCut players)throws IOException{
            return new StockAutosaveResult(completedTick(nextAutosaveInterval,beforeAutosave),false);
        }
        @Override void close() throws IOException;
    }

    @FunctionalInterface public interface TicketedWorldFactory {
        TicketedWorld open(SavedWorldStart world) throws IOException;
        /** Optional ordinary storage handoff. Replay and custom owners keep
         * their existing open route unless they explicitly use this lane. */
        default TicketedWorld open(SavedWorldStart world,ExecutorService storage)throws IOException{return open(world);}
        /** Ordinary cold reopen only; private staging, replay and newly
         * created or special restart worlds retain their separate routes. */
        default boolean refreshReopenedLevel(){return false;}
        /** Optional host-owned existing scoreboard, only on the admitted
         * ordinary stock path. This is not a plugin/guest callback. */
        default Optional<StockScoreboardCommands> passiveScoreboard(){return Optional.empty();}

    }

    private static final class Slot {
        final long sequence;
        final PreparedCohortListener.Connection connection;
        boolean replayJoined,replayFinalized,replayLeft;
        volatile PreparedWorldPlay owner;
        volatile boolean finished;
        volatile Throwable failure;
        volatile boolean ownerFailed;
        volatile boolean hasPermit;
        boolean closed;
        Future<Boolean> write;
        Future<Void> checkpoint;
        Transfer transfer;
        Future<SavedWorldStart.Landing> landing;
        final long handle;
        final calcite.plugin.CalciteV1AdmissionView.ConnectionState pluginState;
        volatile java.util.function.Consumer<calcite.wire.ConfigurationPackets.CustomPayload> configSink;
        Slot(long sequence,PreparedCohortListener.Connection connection){
            this.sequence=sequence;this.connection=connection;
            handle=calcite.plugin.CalciteV1.Handle.make(9,sequence & 0xffff_ffffL,(int)(sequence >>> 32)+1).raw();
            pluginState=new calcite.plugin.CalciteV1AdmissionView.ConnectionState(handle);
        }
        calcite.plugin.CalciteV1AdmissionView.Net directPeer(int threshold){
            return calcite.plugin.CalciteV1AdmissionView.Net.directConfiguration(handle,
                    connection.handshakeInfo().orElseThrow(),connection.peerAddress(),threshold).withState(pluginState);
        }
        void closeOwner(){closeOwner(false);}

        void closeOwner(boolean serverStop){closeOwner(serverStop,List.of());}

        void closeOwner(boolean serverStop,List<byte[]> departures){
            if(closed||owner==null)return;
            closed=true;
            pluginState.close();
            try{
                if(serverStop)owner.closeForServerStop(departures);else owner.close();
            }catch(RuntimeException error){ownerFailed=true;failure=error;}
        }
    }

    private static final class Gates {
        final LinkedHashMap<Long,Slot> slots=new LinkedHashMap<>();
        boolean stopping;
        long next;
        private final java.util.LinkedHashSet<PreparedWorldPlay> registryRefresh=new java.util.LinkedHashSet<>();
        // The roster is cut under the same lock as accept. A first-time CONFIG
        // already admitted before the cut must finish before a refresh begins.
        synchronized void refreshRoster(java.util.Map<PreparedWorldPlay,Player> requested,AfterTick actions){
            if(stopping||!registryRefresh.isEmpty()||requested.isEmpty())return;
            for(var slot:slots.values())
                if(!slot.finished&&!slot.closed&&(slot.owner==null||slot.owner.listedLatency().isEmpty()))return;
            if(actions.requiresFullStockRegistryRoster()){
                for(var slot:slots.values())if(!slot.finished&&!slot.closed){
                    var receipt=requested.get(slot.owner);
                    if(receipt==null||!slot.owner.canRefreshStockRegistry(receipt))return;
                }
                if(!actions.prepareSameStockRegistryRefresh(List.copyOf(requested.values())))return;
            }
            for(var slot:slots.values()){
                var owner=slot.owner;var receipt=requested.get(owner);
                if(!slot.finished&&!slot.closed&&receipt!=null&&owner.refreshStockRegistry(receipt))
                    registryRefresh.add(owner);
            }
        }
        synchronized void publishEmptyLocalPack(AfterTick actions){
            if(stopping||!registryRefresh.isEmpty()||!actions.allowsEmptyStockRegistryRefresh())return;
            // Same admission lock as first-time verified sessions. No registry
            // transition exists in this path; a fresh session sees the new
            // local offer or existing trusted plugin incarnation.
            for(var slot:slots.values())if(!slot.finished&&!slot.closed)return;
            actions.prepareSameStockRegistryRefresh(List.of());
        }
        synchronized void settleRegistry(){
            if(!registryRefresh.isEmpty()){
                registryRefresh.removeIf(peer->!peer.refreshingStockRegistry());
                if(registryRefresh.isEmpty())notifyAll();
            }
        }
        synchronized boolean registryPending(){return !registryRefresh.isEmpty();}
        // Called by the world owner only. Include the other configuring players
        // because the native tab-list roster retains their admitted entity.
        synchronized List<PreparedWorldPlay.PeerState> registryRoster(Slot self,AfterTick actions){
            var roster=new ArrayList<PreparedWorldPlay.PeerState>();
            for(var slot:slots.values())if(slot!=self&&slot.owner!=null&&!slot.finished&&!slot.closed&&actions.allowPlayer(slot.owner.peerId()))
                slot.owner.registryListedPeer().ifPresent(roster::add);
            return List.copyOf(roster);
        }
        synchronized void awaitRegistry()throws IOException{
            try{
                while(!registryRefresh.isEmpty()&&!stopping)wait();
                if(stopping)throw new IOException("cohort stopped before registry admission");
            }catch(InterruptedException interrupted){
                Thread.currentThread().interrupt();throw new java.io.InterruptedIOException("registry admission interrupted");
            }
        }
        synchronized Slot add(PreparedCohortListener.Connection connection){
            if(stopping)return null;
            var slot=new Slot(++next,connection);
            slots.put(slot.sequence,slot);
            return slot;
        }
        synchronized void publish(Slot slot,PreparedWorldPlay owner){
            if(stopping||slot.owner!=null)throw new IllegalStateException("cohort owner is no longer available");
            slot.owner=owner;
        }
        synchronized List<Slot> snapshot(){return List.copyOf(slots.values());}
        synchronized void remove(Slot slot){slots.remove(slot.sequence);}
        synchronized List<Slot> stop(){stopping=true;registryRefresh.clear();notifyAll();return snapshot();}
        synchronized boolean stopping(){return stopping;}
    }

    public static Completion run(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick)throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,null,null);
    }

    /** Route every admitted peer through one ticketed world and its simulation owner. */
    public static Completion runWithTicketedWorld(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory factory)throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,Objects.requireNonNull(factory),null);
    }

    /** Publish live block and lighting changes to the players who have the affected columns. */
    public static Completion runWithTicketedWorld(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory factory,LiveBlockPublications publications)throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,Objects.requireNonNull(factory),
                Objects.requireNonNull(publications));
    }

    /** An explicitly selected, separate rescue directory and its rotation threshold. */
    public record RescueOptions(Path directory,long maxBytes) {
        public RescueOptions {
            Objects.requireNonNull(directory);
            if(maxBytes<1)throw new IllegalArgumentException("rescue journal size must be positive");
        }
    }

    /** Enable secure chat using explicitly trusted service keys. */
    public static Completion runWithTicketedWorld(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory factory,LiveBlockPublications publications,ChatPolicy chat)
            throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,Objects.requireNonNull(factory),
                Objects.requireNonNull(publications),Objects.requireNonNull(chat));
    }

    private static Completion run(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot baseRegistries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory worldFactory,LiveBlockPublications publications)throws IOException,InterruptedException {
        return run(listener,path,baseRegistries,verifier,policy,presentation,afterTick,worldFactory,publications,null);
    }

    /** Enable the selected rescue journal and, optionally, secure chat. */
    public static Completion runWithTicketedWorld(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot registries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory factory,LiveBlockPublications publications,ChatPolicy chat,RescueOptions rescue)
            throws IOException,InterruptedException {
        return run(listener,path,registries,verifier,policy,presentation,afterTick,Objects.requireNonNull(factory),
                Objects.requireNonNull(publications),chat,rescue);
    }

    private static Completion run(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot baseRegistries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory worldFactory,LiveBlockPublications publications,ChatPolicy chat)
            throws IOException,InterruptedException {
        return run(listener,path,baseRegistries,verifier,policy,presentation,afterTick,worldFactory,publications,chat,null);
    }

    private static SavedWorldStart openWorld(Path path,RescueOptions rescue,TicketedWorldFactory stock)throws IOException {
        if(stock!=null){
            final SavedWorldStart world;
            Path name=path.toAbsolutePath().normalize().getFileName();
            if(rescue!=null&&name==null)throw new IOException("rescue requires a named world directory");
            if(stock.refreshReopenedLevel())
                world=SavedWorldStart.openForReopenedStockStartup(path,rescue==null?null:rescue.directory(),
                        rescue==null?null:name.toString(),rescue==null?0:rescue.maxBytes(),System.currentTimeMillis());
            else if(rescue==null)world=SavedWorldStart.openForStockStartup(path,null,null,0);
            else world=SavedWorldStart.openForStockStartup(path,rescue.directory(),name.toString(),rescue.maxBytes());
            // Stock cold startup, after metadata migration/recovery and
            // before any generation, not passive reads or private staging.
            for(var warning:calcite.world.OlderDimensions.warnings(path))
                System.err.println("Warning: "+warning.message());
            return world;
        }
        if(rescue==null)return SavedWorldStart.openWithPlayerPoseContinuity(path);
        Path name=path.toAbsolutePath().normalize().getFileName();
        if(name==null)throw new IOException("rescue requires a named world directory");
        return SavedWorldStart.openWithRescueJournal(path,rescue.directory(),name.toString(),rescue.maxBytes());
    }

    private static Completion run(PreparedCohortListener listener,Path path,PinnedVanillaRegistrySnapshot baseRegistries,
            LoginConfigurationSession.SessionVerifier verifier,Policy policy,PreparedJoinPresentation.OwnerSource presentation,
            AfterTick afterTick,TicketedWorldFactory worldFactory,LiveBlockPublications publications,ChatPolicy chat,
            RescueOptions rescue)throws IOException,InterruptedException {
        Objects.requireNonNull(listener);Objects.requireNonNull(verifier);Objects.requireNonNull(policy);
        Objects.requireNonNull(presentation);Objects.requireNonNull(afterTick);
        var tape=afterTick.inputTape().orElse(null);
        if(tape!=null&&tape.mode()!=ReplayInputTape.Mode.RECORD)
            throw new IllegalArgumentException("online cohort accepts recording tapes only");
        var gates=new Gates();
        record EffectRemoval(Slot slot,PreparedWorldPlay peer,calcite.game.MobEffects.Kind effect){}
        var effectRemovals=new ArrayList<EffectRemoval>();

        var permits=new Semaphore(policy.capacity());
        var ids=new StockEntityIds();
        var selectorEntries=new java.util.concurrent.atomic.AtomicLong();
        var acceptFailure=new AtomicReference<IOException>();
        var tickFailure=new AtomicReference<IOException>();
        var recoveredFunction=new AtomicReference<StockFunctionCommands.FunctionSite>();
        var loop=new AtomicReference<TickLoop>();
        var freezeSent=new java.util.concurrent.atomic.AtomicLong(policy.rate().freezeRevision());
        var exits=new ArrayList<Exit>();
        // Save completions collected during the barrier belong to the next loop
        // boundary when reported as replay inputs (native #1650).
        var saveLines=new java.util.ArrayDeque<ReplayInputTape.LogLine>();
        var tracking=new PreparedPeerTracking();
        var locator=new StockLocator();
        // The same owner maintains both the tab projection and the signed-chat audience.
        var plates=new LivePressurePlates();
        var tickSamples=new TickDebugSamples<Slot>();
        var ticketed=new CompletableFuture<TicketedWorld>();
        var passiveBoard=new AtomicReference<StockScoreboardCommands>();
        var stockLocate=new AtomicReference<StockLiveLocate>();
        var privateLocate=new AtomicReference<StockLocateTcpAudit>();
        var configurationEvents=new ConfigurationTurns();
        var shutdown=policy.shutdownStatus();
        shutdown.enter("saved world startup");
        try(listener;var world=openWorld(path,rescue,worldFactory);
            var stalls=policy.stallSnapshotFolder()==null?null:new TickStallSnapshots(
                    policy.stallSnapshotFolder(),java.time.Clock.systemDefaultZone(),System.err::println);
            var storage=new StorageLane();
            var peers=Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("calcite-cohort-connection-",0).factory())) {
            shutdown.bind(world,storage);
            if(worldFactory!=null){
                world.enableTicketedBootstrap();
                world.enqueueStockFirstLevel(storage);
            }
            var registries=world.registry(baseRegistries);
            var config=Objects.requireNonNull(afterTick.networkConfiguration(world.configuration(registries,policy.brand())));
            boolean sameStockRefresh=afterTick.enablesSameStockRegistryRefresh()&&worldFactory!=null&&tape==null&&chat==null
                    &&listener.boundAddress().getAddress().isLoopbackAddress()&&config.supportsSameStockReload()&&!world.dataPacks().hasWorldChanges();
            boolean emptyLocalPack=worldFactory!=null&&tape==null&&chat==null&&listener.boundAddress().getAddress().isLoopbackAddress()
                    &&config.supportsEmptyLocalPackPublication()&&!world.dataPacks().hasWorldChanges();
            // All direct ticketed peers share native admission ordering.
            // Offline recording retains its separately pinned replay driver.
            boolean globalGameplay=worldFactory!=null&&tape==null;
            StockAutosaveCut stockAutosave=globalGameplay&&afterTick.wantsStockAutosave()?afterTick::stockAutosave:null;
            var ingressOrder=new BoundedPlayTranscript.GlobalIngressOrder();
            var chatAudience=chat==null?null:PlaySignedChatAudience.authenticatedCohort(registries,policy.capacity(),
                    System::currentTimeMillis,tracking::knowsTab,message->{
                        var present=new ArrayList<Player>();
                        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished)
                            slot.owner.peerState().ifPresent(state->present.add(selectorPlayer(state,slot.owner)));
                        var sender=present.stream().filter(p->p.id().equals(message.profile().id())).findFirst();
                        return sender.isEmpty()?Optional.empty():afterTick.moderateChat(sender.orElseThrow(),message,List.copyOf(present));
                    },chat.chatSeconds(),
                    chat.commandSeconds(),id->afterTick.operatorLevel(id)>0);
            var packets=new PreparedJoinPresentation(registries,(ack,placed)->{
                var view=presentation.capture(ack,placed);
                if(!policy.rate().snapshot().equals(view.ticking())||!view.effects().active().isEmpty()||
                        !calcite.game.PlayerEffects.read(placed.savedData()).effects().isEmpty())
                    throw new ProtocolException("cohort presentation requires matching ticks and no active effects");
                return view;
            },chat!=null);
            Thread accept=Thread.ofVirtual().name("calcite-cohort-accept").start(()->{
                while(!gates.stopping()){
                    PreparedCohortListener.Connection connection;
                    try{connection=listener.accept();}
                    catch(SocketTimeoutException timeout){continue;}
                    catch(PreparedCohortListener.RejectedConnection rejected){continue;}
                    catch(IOException failure){
                        if(!gates.stopping()&&!listener.idleAdmissionClosed()){
                            acceptFailure.set(failure);
                            var ticks=loop.get();if(ticks!=null)ticks.requestStop();
                        }
                        return;
                    }
                    var slot=gates.add(connection);
                    if(slot==null){
                        try{connection.close();}catch(IOException ignored){}
                        return;
                    }
                    peers.submit(()->{
                        try{
                            var session=new LoginConfigurationSession(verifier,config,policy.sessionId(),
                                    policy.compressionThreshold(),policy.verifyAddress());
                            if(sameStockRefresh)session.beforeVerifiedConfiguration(profile->gates.awaitRegistry());
                            if(globalGameplay)session.observeConfigurationDebugTurns(new LoginConfigurationSession.OrderedConfigurationDebugTurns(){
                                public void schedule(Runnable read,Runnable work){ingressOrder.admitConfiguration(read,work,configurationEvents::addRead);}
                            });
                            else session.observeConfigurationDebugTurns(configurationEvents::add);
                            if(afterTick.hasConfigurationChannels()||afterTick.hasPlayChannels())session.observeConfigurationChannels(new LoginConfigurationSession.ConfigurationChannelObserver(){
                                public List<String> channelNames()throws IOException{
                                    return configurationResult(configurationEvents,afterTick::configurationChannelNames);
                                }
                                public boolean supportsDeferred(){return true;}
                                public void deferred(java.util.function.Consumer<calcite.wire.ConfigurationPackets.CustomPayload> sink){
                                    slot.configSink=sink;
                                }
                                public void clientChannels(boolean add,byte[] bytes){slot.pluginState.clientChannels(add,bytes);}
                                public List<calcite.wire.ConfigurationPackets.CustomPayload> takeSends(){
                                    return slot.pluginState.takeConfigurationSends();
                                }
                                public void received(String channel,byte[] bytes)throws IOException{
                                    var snapshot=slot.directPeer(policy.compressionThreshold());
                                    configurationResult(configurationEvents::addRead,()->{afterTick.configurationPayload(snapshot,channel,bytes);return null;});
                                }
                                public LoginConfigurationSession.ConfigurationReadReceipt readReceipt(String channel,byte[] bytes){
                                    var snapshot=slot.directPeer(policy.compressionThreshold());
                                    return ()->afterTick.configurationPayload(snapshot,channel,bytes);
                                }
                            });
                            if(afterTick.listensForConfigurationStart())session.observeConfigurationStart(profile->{
                                var snapshot=slot.directPeer(policy.compressionThreshold());
                                configurationTurn(configurationEvents,()->afterTick.configurationStarted(snapshot,profile));
                            });
                            session.observeResourcePacks(new LoginConfigurationSession.ResourcePackObserver(){
                                public void received(calcite.wire.ConfigurationPackets.ResourcePackReply reply)throws IOException{
                                    var snapshot=slot.directPeer(policy.compressionThreshold());
                                    configurationTurn(configurationEvents,()->afterTick.configurationResourcePackStatus(snapshot,reply));
                                }
                                public LoginConfigurationSession.ConfigurationReadReceipt ownerReceipt(calcite.wire.ConfigurationPackets.ResourcePackReply reply){
                                    var snapshot=slot.directPeer(policy.compressionThreshold());
                                    return ()->afterTick.configurationResourcePackStatus(snapshot,reply);
                                }
                            });
                            @FunctionalInterface interface PreparePeer {
                                PreparedWorldPlay prepare(LoginConfigurationSession.VerifiedPreparation receipt,
                                        SavedWorldStart.PendingReconnect handoff)throws IOException;
                            }
                            PreparePeer preparePeer=(receipt,handoff)->storageResult(storage.submit(()->{
                                if(worldFactory!=null)storageResult(ticketed);
                                var owner=handoff==null?PreparedWorldPlay.prepare(world,receipt.result(),tape==null?policy.spawnRandom():tape::randomLong,
                                        ids,packets):PreparedWorldPlay.preparePendingReconnect(world,receipt,handoff,policy.spawnRandom(),ids,packets);
                                if(sameStockRefresh)owner.bindSameStockRegistry(config,()->afterTick.operatorLevel(owner.peerId()),
                                        ()->afterTick.allowPlayer(owner.peerId()),policy.rate()::snapshot,
                                        ()->gates.registryRoster(slot,afterTick),tracking::resetRegistryViewer);
                                owner.withSelectorEntryClock(selectorEntries::incrementAndGet);
                                owner.withScoreboardJoin(afterTick::scoreboardJoinState);
                                var playPeer=slot.directPeer(policy.compressionThreshold()).inPlay();
                                owner.withCohortConnection(playPeer);
                                owner.withLocatorTeamColors(afterTick::locatorTeamColor);
                                if(globalGameplay)owner.bindGlobalIngressOrder(ingressOrder);
                                if(globalGameplay||tape==null&&afterTick.hasPlayChannels())owner.withCohortReadTurns(configurationEvents::addRead);
                                if(sameStockRefresh&&afterTick.hasConfigurationChannels())owner.withCohortConfigurationChannels(new BoundedPlayTranscript.PlayChannels(){
                                    public List<String> names(){return afterTick.configurationChannelNames();}
                                    public List<calcite.wire.ConfigurationPackets.CustomPayload> received(String name,byte[] bytes)throws IOException{
                                        if(name.equals("minecraft:register")||name.equals("minecraft:unregister")){
                                            slot.pluginState.clientChannels(name.equals("minecraft:register"),bytes);return List.of();
                                        }
                                        if(!names().contains(name))return List.of();
                                        afterTick.configurationPayload(slot.directPeer(policy.compressionThreshold()),name,bytes);
                                        return slot.pluginState.takeConfigurationSends();
                                    }
                                });
                                if(afterTick.hasPlayChannels())owner.withCohortChannels(new BoundedPlayTranscript.PlayChannels(){
                                    public List<String> names(){return afterTick.playChannelNames();}
                                    public List<calcite.wire.ConfigurationPackets.CustomPayload> received(String name,byte[] bytes)throws IOException{
                                        if(name.equals("minecraft:register")||name.equals("minecraft:unregister")){
                                            slot.pluginState.clientChannels(name.equals("minecraft:register"),bytes);
                                            return List.of();
                                        }
                                        afterTick.playPayload(playPeer,name,bytes);
                                        return slot.pluginState.takePayloads(playPeer.protocolState());
                                    }
                                });
                                if(tape!=null)owner.withCohortReplay(tape,slot.sequence);
                                if(worldFactory!=null){
                                    try{owner.withTicketedWorld(storageResult(ticketed),registries);}
                                    catch(IOException|RuntimeException failure){owner.close();throw failure;}
                                }
                                owner.withCohortCollision(box->clearOfPlayers(gates,owner,box));
                                if(chatAudience!=null)owner.withCohortChat(chat.authorities(),chatAudience);
                                owner.withCohortRealmChange((from,peer)->afterTick.changedWorld(player(peer),from));
                                owner.withCohortConsumption((peer,item)->afterTick.allowConsumption(player(peer),item));
                                owner.withCohortDirectItemUse(afterTick::listensForDirectItemUse,
                                        (peer,hand,item,sneaking)->afterTick.directItemUse(
                                                new DirectItemUse(player(peer),hand,item,sneaking),DirectUseDecision.ALLOW));
                                if(worldFactory!=null&&tape==null)
                                    owner.withCohortWear(afterTick::listensForStockItemWear,changes->{
                                        if(slot.closed||slot.finished||slot.owner!=owner||!afterTick.listensForStockItemWear())return;
                                        var source=owner.peerState().orElse(null);
                                        if(source==null)return;
                                        try{afterTick.stockItemWear(new StockItemWear(selectorPlayer(source,owner),changes));}
                                        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                                    });
                                owner.withCohortHeal(afterTick::listensForPlayerHeal,
                                        (peer,amount,reason)->afterTick.playerHeal(player(peer),amount,reason));
                                if(worldFactory!=null&&tape==null)
                                    owner.withCohortEffectRemoval(afterTick::listensForStockEffectRemovals,
                                            effect->effectRemovals.add(new EffectRemoval(slot,owner,effect)));
                                owner.withCohortHeldSelection((peer,oldSlot,requested)->
                                        afterTick.allowHeldSelection(player(peer),oldSlot,requested));
                                owner.withCohortMovement(new calcite.game.AuthoritativeMovement.MoveGate() {
                                    @Override public boolean listensForMove() { return afterTick.listensForMovement(false); }
                                    @Override public boolean listensForMoveBlock() { return afterTick.listensForMovement(true); }
                                    @Override public calcite.game.AuthoritativeMovement.Cancel cancel(
                                            calcite.game.AuthoritativeMovement.Proposed move) {
                                        var peer = owner.peerState().orElse(null);
                                        if (peer == null) return calcite.game.AuthoritativeMovement.Cancel.NONE;
                                        try { return afterTick.cancelMovement(player(peer), move); }
                                        catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
                                    }
                                });
                                if(sameStockRefresh)owner.withCohortRegistryPack(reply->
                                        afterTick.configurationResourcePackStatus(slot.directPeer(policy.compressionThreshold()),reply));
                                owner.withCohortResourcePack(reply -> {
                                    var peer = owner.peerState().orElse(null);
                                    if (peer == null) return;
                                    try { afterTick.resourcePackStatus(player(peer), reply); }
                                    catch (IOException failure) { throw new java.io.UncheckedIOException(failure); }
                                });
                                if(worldFactory!=null&&tape==null)
                                    owner.withCohortCommittedPlacement(afterTick::listensForStockBlockPlaced,(pos,against,state,hand,item)->{
                                        if(slot.closed||slot.finished||slot.owner!=owner)return;
                                        var source=owner.peerState().orElse(null);
                                        if(source==null||!afterTick.listensForStockBlockPlaced())return;
                                        try{afterTick.stockBlockPlaced(new StockBlockPlaced(selectorPlayer(source,owner),pos,against,state,hand,item));}
                                        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                                    });
                                owner.withCohortBlockPlacement((pos,against,state)->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return new PlacementDecision(state,true);
                                    return afterTick.blockPlacement(new BlockPlacement(player(source),pos,against,state,false));
                                });
                                if(worldFactory!=null&&tape==null)
                                    owner.withCohortCommittedCrafts(afterTick::listensForStockCrafted,(header,width,batches)->{
                                        for(int i=0;i<batches.size();i++){
                                            if(slot.closed||slot.finished||slot.owner!=owner||!afterTick.listensForStockCrafted())break;
                                            var source=owner.peerState().orElse(null);
                                            if(source==null)break;
                                            var batch=batches.get(i);
                                            try{afterTick.stockCrafted(new StockCrafted(selectorPlayer(source,owner),batch.recipe(),batch.result(),
                                                    batch.grid(),width,header.button(),header.input().ordinal(),i+1,batches.size()));}
                                            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                                        }
                                    });
                                owner.withCohortInventoryClick(afterTick::listensForInventoryClick,(header,slots,cursor)->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return true;
                                    boolean cancelled=afterTick.inventoryClick(new InventoryClick(player(source),header,slots,cursor,false));
                                    var after=owner.peerState().orElse(null);
                                    return cancelled||after==null||!after.dimension().equals(source.dimension())
                                            ||after.motion().awaitingTeleport()||!after.motion().profile().body().alive();
                                });
                                owner.withCohortStockMenuDrop(afterTick::listensForStockMenuDrop,stack->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return new StockMenuDropDecision(stack,true);
                                    var result=afterTick.stockMenuDrop(new StockMenuDrop(selectorPlayer(source,owner),stack,false));
                                    var after=owner.peerState().orElse(null);
                                    if(after==null||after.entity()!=source.entity()||!after.dimension().equals(source.dimension())
                                            ||after.motion().awaitingTeleport()||!after.motion().profile().body().alive()
                                            ||after.motion().profile().mode()!=source.motion().profile().mode()||after.selectedSlot()!=source.selectedSlot())
                                        return new StockMenuDropDecision(stack,true);
                                    return result;
                                });
                                owner.withCohortBlockBreak((pos,state,drops)->{
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return new BreakDecision(true,false);
                                    return afterTick.blockBreak(new BlockBreak(player(source),pos,state,drops,false,false));
                                });
                                owner.withCohortHat(body->{
                                    for(var recipient:gates.snapshot())if(recipient.owner!=null&&!recipient.closed&&!recipient.finished
                                            &&afterTick.allowPlayer(recipient.owner.peerId()))
                                        tracking.sendHat(owner.peerId(),recipient.owner,body);
                                });
                                owner.withCohortTrackingOutput((source,body,transientPacket)->{
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer==null||viewer==owner||slotView.closed||slotView.finished)continue;
                                        if(tracking.paired(viewer.listedEntity().orElse(-1),source.entity())&&viewer.seesPeer(source)){
                                            if(transientPacket)viewer.sendTransientPeer(body);
                                            else viewer.sendPeer(List.of(body));
                                        }
                                    }
                                });
                                if(publications!=null)owner.withConsumablePublications(publications);
                                owner.withCohortStockRocket((source,shot)->{
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer!=null&&viewer!=owner&&!slotView.closed&&!slotView.finished)viewer.pairStockRocket(source,shot);
                                    }
                                });
                                owner.withCohortStockSnowball((source,shot)->{
                                    // Only the existing admitted dimension peers
                                    // may pair the actual new ordinary projectile.
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer!=null&&viewer!=owner&&!slotView.closed&&!slotView.finished)viewer.pairStockSnowball(source,shot);
                                    }
                                });
                                owner.withCohortResidentStrike((source,hit)->{
                                    // No new resident lookup or cross-dimension audience: each
                                    // current viewer already owns a paired resident tracker row.
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer!=null&&!slotView.closed&&!slotView.finished)viewer.presentStockResidentStrike(source,hit);
                                    }
                                });
                                owner.withCohortMeleeParticles((source,update)->{
                                    try{
                                        byte[] body=update.encode();
                                        for(var slotView:gates.snapshot()){
                                            var viewer=slotView.owner;
                                            if(viewer!=null&&!slotView.closed&&!slotView.finished&&
                                                    viewer.receivesPluginParticles(source.dimension(),update.x(),update.y(),update.z()))
                                                viewer.sendPeer(List.of(body));
                                        }
                                    }catch(calcite.wire.ProtocolException failure){throw new java.io.UncheckedIOException(failure);}
                                });
                                owner.withCohortSound((source,body)->{
                                    for(var slotView:gates.snapshot()){
                                        var viewer=slotView.owner;
                                        if(viewer==null||viewer==owner||slotView.closed||slotView.finished)continue;
                                        var listeningPeer=viewer.peerState().orElse(null);
                                        if(listeningPeer==null||!source.dimension().equals(listeningPeer.dimension()))continue;
                                        var at=source.motion().position();var ear=listeningPeer.motion().position();
                                        double dx=at.x()-ear.x(),dy=at.y()-ear.y(),dz=at.z()-ear.z();
                                        if(dx*dx+dy*dy+dz*dz<16*16)viewer.sendTransientPeer(body);
                                    }
                                });
                                owner.withCohortInput((source,request)->{
                                    var resident=owner.residentTarget(request.entity(),request.kind()==calcite.wire.PlayPeerInteraction.Kind.ATTACK);
                                    if(resident.isPresent()){
                                        if(afterTick.allowResidentInteraction(new ResidentInteraction(
                                                player(source),resident.orElseThrow(),request))){
                                            if(request.kind()==calcite.wire.PlayPeerInteraction.Kind.ATTACK)
                                                owner.attackResident(request.entity());
                                            else {
                                                var feedback=owner.interactResident(request.entity(),request.hand());
                                                if(feedback!=null){
                                                    for(var effect:feedback.effects()){
                                                        // Native send_level_events_with sends the acting player
                                                        // first and then the other viewers for each effect.
                                                        if(effect.reaches(source.motion().position(),true,owner.entityInLevel()))
                                                            owner.sendPeer(List.of(effect.packet()));
                                                        for(var viewingSlot:gates.snapshot()){
                                                            if(viewingSlot.owner==null||viewingSlot.closed||viewingSlot.owner==owner)continue;
                                                            var peer=viewingSlot.owner.peerState().orElse(null);
                                                            if(peer!=null&&peer.dimension().equals(source.dimension())
                                                                    &&effect.reaches(peer.motion().position(),false,viewingSlot.owner.entityInLevel()))
                                                                viewingSlot.owner.sendPeer(List.of(effect.packet()));
                                                        }
                                                    }
                                                    var conversion=feedback.mooshroom();
                                                    if(conversion!=null){
                                                        // Native add_item and add_mob send each entity to
                                                        // the other current peers, then the lent acting peer.
                                                        // The removal of its old pairing is last.
                                                        for(int phase=0;phase<=conversion.drops().size()+1;phase++){
                                                            for(var viewingSlot:gates.snapshot()){
                                                                var viewer=viewingSlot.owner;
                                                                if(viewer!=null&&viewer!=owner&&!viewingSlot.closed&&!viewingSlot.finished)
                                                                    viewer.presentMooshroomConversion(source,conversion,phase);
                                                            }
                                                            owner.presentMooshroomConversion(source,conversion,phase);
                                                        }
                                                        if(!feedback.actorAfter().isEmpty())owner.sendPeer(feedback.actorAfter());
                                                    }
                                                }
                                            }
                                        }
                                        return;
                                    }
                                    if(!tracking.paired(source.entity(),request.entity()))return;
                                    for(var other:gates.snapshot()){
                                        if(other.owner==null||other.closed)continue;
                                        var target=other.owner.peerState().orElse(null);
                                        if(target==null||target.entity()!=request.entity()||
                                                !target.dimension().equals(source.dimension()))continue;
                                        if(inReach(source.motion(),target.motion())){
                                            var interaction=new Interaction(player(source),player(target),request);
                                            if(afterTick.allowInteraction(interaction)){
                                                var hurt=owner.attackPlayer(other.owner,request);
                                                if(hurt.isPresent())for(var viewer:gates.snapshot())if(viewer.owner!=null&&!viewer.closed&&
                                                        viewer.owner!=other.owner&&viewer.owner.seesPeer(target))
                                                    viewer.owner.sendPeer(List.of(hurt.orElseThrow()));
                                            }
                                        }
                                        return;
                                    }
                                });
                                owner.withCohortCommand(new PreparedWorldPlay.PeerCommand(){
                                  @Override public int permission(){
                                    var source=owner.peerState().orElse(null);
                                    return source==null?0:afterTick.operatorLevel(player(source).id());
                                  }
                                  @Override public boolean clientStateScreens(){
                                    var w=ticketed.getNow(null);return w!=null&&w.stockClientStateScreens();
                                  }
                                  @Override public List<byte[]> clientStateScreen(calcite.wire.PlayGameRulePackets.Request request)throws IOException{
                                    var source=owner.peerState().orElse(null);
                                    var w=ticketed.getNow(null);
                                    // Native menu packets are independent of chat command preprocessing. They
                                    // borrow precisely the authenticated current peer's existing operator grant.
                                    if(source==null||w==null||!w.stockClientStateScreens()||!afterTick.allowPlayer(source.tab().id())
                                            ||permission()<2||permission()>4||w.difficulty(source.dimension()).isEmpty())return List.of();
                                    var replies=new ArrayList<byte[]>();
                                    if(request instanceof calcite.wire.PlayGameRulePackets.ChangeDifficulty edit){
                                        if(!w.changeClientDifficulty(edit.value()))return List.of();
                                        // Native sends the source and every other peer its effective difficulty;
                                        // consume the corresponding owner queue to prevent a second broadcast.
                                        w.drainDimensionDifficulties();w.drainDifficultyUpdate();
                                        replies.add(calcite.wire.PlayJoinPackets.writeDifficulty(w.difficulty(source.dimension()).orElseThrow()));
                                        for(var other:gates.snapshot())if(other.owner!=null&&other.owner!=owner&&!other.closed&&!other.finished&&afterTick.allowPlayer(other.owner.peerId())){
                                            var peer=other.owner.peerState().orElse(null);
                                            if(peer!=null)w.difficulty(peer.dimension()).ifPresent(d->other.owner.sendPeer(List.of(calcite.wire.PlayJoinPackets.writeDifficulty(d))));
                                        }
                                    }else if(request instanceof calcite.wire.PlayGameRulePackets.EditRules edit){
                                        for(var item:edit.edits()){
                                            String name=item.rule().name().toLowerCase(java.util.Locale.ROOT);
                                            Integer value=calcite.world.StockGameRules.parseScreen(name,item.value());
                                            if(value==null)continue;
                                            if(w.stockGameRules().known(name)){
                                                w.setClientGameRule(name,value);
                                                var clocks=w.drainClockUpdates(registries);
                                                var changes=w.drainClientRuleUpdates();
                                                byte[] ownClock=clocks.get(source.dimension());if(ownClock!=null)replies.add(ownClock);
                                                for(var update:changes)replies.add(update.packetFor(source.entity()));
                                                for(var other:gates.snapshot())if(other.owner!=null&&other.owner!=owner&&!other.closed&&!other.finished&&afterTick.allowPlayer(other.owner.peerId())){
                                                    var peer=other.owner.peerState().orElse(null);if(peer==null)continue;
                                                    var packets=new ArrayList<byte[]>();
                                                    byte[] clock=clocks.get(peer.dimension());if(clock!=null)packets.add(clock);
                                                    for(var update:changes)packets.add(update.packetFor(peer.entity()));
                                                    if(!packets.isEmpty())other.owner.sendPeer(packets);
                                                }
                                            }else System.err.println("Tried to set disabled stock game rule minecraft:"+name);
                                            var message=new calcite.wire.TranslatableText("commands.gamerule.set",Optional.empty(),List.of(
                                                    new calcite.wire.TranslatableText.Text(new calcite.wire.NbtCodec.StringTag(name)),
                                                    new calcite.wire.TranslatableText.Text(new calcite.wire.NbtCodec.StringTag(calcite.world.StockGameRules.showScreen(name,value))))).toNbt();
                                            byte[] packet=new calcite.wire.PlayChatPresentation.SystemMessage(message,false).encode();
                                            replies.add(packet);
                                            for(var other:gates.snapshot())if(other.owner!=null&&other.owner!=owner&&!other.closed&&!other.finished
                                                    &&afterTick.allowPlayer(other.owner.peerId())&&afterTick.operatorLevel(other.owner.peerId())>0)
                                                other.owner.sendPeer(List.of(packet));
                                        }
                                    }
                                    return List.copyOf(replies);
                                  }
                                  @Override public java.util.Set<String> commandRegistryNames(String registry){
                                    if(!registry.equals(StockLocateCommand.REGISTRY))return null;
                                    var locate=stockLocate.get();var source=owner.peerState().orElse(null);
                                    var auditLocate=privateLocate.get();
                                    if(locate==null&&auditLocate==null||source==null||permission()<2||permission()>4)return null;
                                    var names=locate!=null?locate.names(source.dimension()):auditLocate.names(source.dimension());
                                    return names.isEmpty()?null:names;
                                  }
                                  @Override public calcite.wire.PlayCommandSuggestions.Response suggestions(
                                          calcite.wire.PlayCommandSuggestions.Request request)throws IOException {
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return calcite.wire.PlayCommandSuggestions.empty(request);
                                    return afterTick.suggestions(selectorPlayer(source,owner),request,()->{
                                        var present=new ArrayList<Player>();
                                        for(var candidate:gates.snapshot())if(candidate.owner!=null&&!candidate.closed&&!candidate.finished)
                                            candidate.owner.peerState().ifPresent(state->present.add(selectorPlayer(state,candidate.owner)));
                                        return List.copyOf(present);
                                    });
                                  }
                                  @Override public Optional<String> preprocess(String command)throws IOException {
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return Optional.empty();
                                    var edited=afterTick.preprocessCommand(selectorPlayer(source,owner),command);
                                    return owner.peerState().isEmpty()?Optional.empty():edited;
                                  }
                                  @Override public Optional<List<byte[]>> execute(String command)throws IOException {
                                    return dispatch(command,null);
                                  }
                                  @Override public Optional<List<byte[]>> executeValidated(
                                          calcite.wire.AuthenticatedPlayChat.CommandAccepted command)throws IOException {
                                    return dispatch(command.command(),command);
                                  }
                                  private Optional<List<byte[]>> dispatch(String command,
                                          calcite.wire.AuthenticatedPlayChat.CommandAccepted validated)throws IOException {
                                    var source=owner.peerState().orElse(null);
                                    if(source==null)return Optional.empty();
                                    var present=new ArrayList<Player>();
                                    var owners=new LinkedHashMap<UUID,PreparedWorldPlay>();
                                    for(var candidate:gates.snapshot())if(candidate.owner!=null&&!candidate.closed&&!candidate.finished)
                                        candidate.owner.peerState().ifPresent(state->{
                                            var p=selectorPlayer(state,candidate.owner);present.add(p);owners.put(p.id(),candidate.owner);
                                        });
                                    boolean[] active={true};
                                    Thread caller=Thread.currentThread();
                                    CommandAccess access=new CommandAccess(){
                                        private void check() {
                                            if(!active[0]||Thread.currentThread()!=caller)
                                                throw new IllegalStateException("command access expired");
                                        }
                                        @Override public Optional<StockLocateCommand.Located> knownLocate(String requested)throws IOException{
                                            check();
                                            // The observer/plugin wrappers may not use a nested/rewritten context
                                            // to borrow this direct command's source or operator authority.
                                            if(tape!=null||!requested.equals(command)||slot.finished||slot.closed)return Optional.empty();
                                            var locate=stockLocate.get();var current=owner.peerState().orElse(null);
                                            if(locate==null||current==null||current.entity()!=source.entity()
                                                    ||!current.tab().id().equals(source.tab().id())
                                                    ||!current.dimension().equals(source.dimension())
                                                    ||!current.motion().position().equals(source.motion().position()))return Optional.empty();
                                            int permission=afterTick.operatorLevel(current.tab().id());
                                            return locate.command(requested,permission,selectorPlayer(current,owner));
                                        }
                                        @Override public boolean queuePrivateLocate(String requested,boolean feedback)throws IOException{
                                            check();
                                            // Exactly the same source/identity/direct command constraints
                                            // as the established known-only CommandAccess route.
                                            if(tape==null||!tape.stockLocateAudit()||!requested.equals(command)||slot.finished||slot.closed)return false;
                                            var locate=privateLocate.get();var current=owner.peerState().orElse(null);
                                            if(locate==null||current==null||current.entity()!=source.entity()
                                                    ||!current.tab().id().equals(source.tab().id())
                                                    ||!current.dimension().equals(source.dimension())
                                                    ||!current.motion().position().equals(source.motion().position()))return false;
                                            int permission=afterTick.operatorLevel(current.tab().id());
                                            return locate.queue(requested,permission,selectorPlayer(current,owner),owner,feedback);
                                        }
                                        @Override public void broadcast(List<byte[]> packets) {
                                            check();
                                            sendGroup(owners.values(),packets);
                                        }
                                        @Override public void broadcastSystem(List<byte[]> packets) {
                                            check();
                                            var group=SharedPlayPackets.forRecipients(packets,owners.size());
                                            for(var target:owners.values())target.sendSystemChat(group);
                                        }
                                        @Override public void sendTo(List<UUID> players,byte[] packet) {
                                            check();
                                            var group=SharedPlayPackets.forRecipients(List.of(packet),players.size());
                                            for(var id:new java.util.LinkedHashSet<>(players)){
                                                var target=owners.get(id);
                                                if(target!=null)target.sendPeer(group);
                                            }
                                        }
                                        @Override public void deliverSigned(
                                                calcite.wire.AuthenticatedPlayChat.MessageAccepted message,UUID recipient,
                                                String chatType,calcite.wire.NbtCodec.Tag senderName,
                                                Optional<calcite.wire.NbtCodec.Tag> targetName,
                                                Optional<calcite.wire.NbtCodec.Tag> shown)throws IOException {
                                            check();
                                            owner.deliverSignedCommand(player(source).id(),message,recipient,chatType,
                                                    senderName,targetName,shown);
                                        }
                                        @Override public List<UUID> changeModes(List<UUID> players,
                                                calcite.wire.PlayJoinPackets.GameMode mode)throws IOException {
                                            check();Objects.requireNonNull(mode);
                                            var changed=new ArrayList<UUID>();
                                            for(var id:new java.util.LinkedHashSet<>(players)){
                                                var target=owners.get(id);
                                                if(target!=null&&target.changeGameMode(mode))changed.add(id);
                                            }
                                            return List.copyOf(changed);
                                        }
                                        @Override public PinnedVanillaRegistrySnapshot registries(){check();return registries;}
                                        @Override public boolean modifyWaypointIcon(UUID id,String style,boolean recolor,Integer color)throws IOException {
                                            check();
                                            var target=owners.get(id);
                                            if(worldFactory==null||target==null||!target.modifyWaypointIcon(style,recolor,color))return false;
                                            boolean enabled;
                                            try{enabled=ticketed.getNow(null).gameRule("locator_bar")!=0;}
                                            catch(UnsupportedOperationException unavailable){enabled=false;}
                                            // Publish each modification before its feedback, not just the final icon at the tick barrier.
                                            locator.update(new ArrayList<>(owners.values()),enabled);
                                            return true;
                                        }
                                        @Override public void notifyAdmins(UUID source,byte[] packet) {
                                            check();
                                            var group=SharedPlayPackets.forRecipients(List.of(packet),present.size()-1);
                                            for(var p:present)if(!p.id().equals(source)&&afterTick.operatorLevel(p.id())>0){
                                                var target=owners.get(p.id());
                                                if(target!=null)target.sendSystemChat(group);
                                            }
                                        }
                                        @Override public boolean give(List<UUID> targets,calcite.wire.ScalarItemStacks.Stack item,
                                                int count)throws IOException {
                                            check();
                                            var work=new ArrayList<PreparedWorldPlay.GiveWork>();
                                            for(var id:new java.util.LinkedHashSet<>(targets)){
                                                var target=owners.get(id);
                                                if(target==null)return false;
                                                var plan=target.prepareCommandGive(item,count);
                                                if(plan.isEmpty())return false;
                                                work.add(plan.orElseThrow());
                                            }
                                            for(var plan:work)plan.commit();
                                            return true;
                                        }
                                        @Override public int editRecipes(List<UUID> targets,boolean give,String key)throws IOException {
                                            check();
                                            int changed=0;
                                            for(var id:new java.util.LinkedHashSet<>(targets)) {
                                                var target=owners.get(id);
                                                if(target==null)return -1;
                                                int result=target.editCommandRecipes(give,key);
                                                if(result<0)return -1;
                                                changed=Math.addExact(changed,result);
                                            }
                                            return changed;
                                        }
                                        @Override public Optional<calcite.wire.ScalarItemStacks.Stack> commandHand(UUID id,boolean offhand) {
                                            check();
                                            var target=owners.get(id);
                                            return target==null?Optional.empty():target.commandHand(offhand);
                                        }
                                        @Override public Optional<List<calcite.wire.ScalarItemStacks.Stack>> commandItems(UUID id,int[] slots) {
                                            check();
                                            var target=owners.get(id);
                                            return target==null?Optional.empty():target.commandItems(slots);
                                        }
                                        @Override public int clearCommandItems(UUID id,java.util.function.Predicate<calcite.wire.ScalarItemStacks.Stack> predicate,
                                                int most)throws IOException {
                                            check();
                                            var target=owners.get(id);
                                            return target==null?-1:target.clearCommandItems(predicate,most);
                                        }
                                        @Override public Optional<calcite.game.PlayerInventory.PickedStack<calcite.wire.ScalarItemStacks.Stack>> readCommandCopy(UUID id,int slot) {
                                            check();
                                            var target=owners.get(id);
                                            return target==null?Optional.empty():target.readCommandCopy(slot);
                                        }
                                        @Override public boolean replaceCommandCopy(UUID id,int slot,
                                                calcite.game.PlayerInventory.PickedStack<calcite.wire.ScalarItemStacks.Stack> copy)throws IOException {
                                            check();
                                            var target=owners.get(id);
                                            return target!=null&&target.replaceCommandCopy(slot,copy);
                                        }
                                        @Override public boolean modifyItem(UUID id,int slot,
                                                java.util.function.UnaryOperator<calcite.wire.ScalarItemStacks.Stack> modifier)throws IOException {
                                            check();
                                            var target=owners.get(id);
                                            return target!=null&&target.modifyCommandItem(slot,modifier);
                                        }
                                        @Override public int replaceCommandCopies(UUID id,int[] slots,
                                                List<calcite.game.PlayerInventory.PickedStack<calcite.wire.ScalarItemStacks.Stack>> copies)throws IOException {
                                            check();
                                            var target=owners.get(id);
                                            return target==null?0:target.replaceCommandCopies(slots,copies);
                                        }
                                        @Override public int modifyItems(UUID id,int[] slots,
                                                java.util.function.UnaryOperator<calcite.wire.ScalarItemStacks.Stack> modifier)throws IOException {
                                            check();
                                            var target=owners.get(id);
                                            return target==null?0:target.modifyCommandItems(slots,modifier);
                                        }
                                        @Override public int insertLoot(List<UUID> targets,calcite.wire.ScalarItemStacks.Stack stack)throws IOException {
                                            check();
                                            int count=0;
                                            for(var id:new java.util.LinkedHashSet<>(targets)) {
                                                var target=owners.get(id);
                                                if(target!=null&&target.insertCommandLoot(stack))count++;
                                            }
                                            return count;
                                        }
                                        @Override public int replaceLoot(List<UUID> targets,int slot,int count,
                                                List<calcite.wire.ScalarItemStacks.Stack> drops)throws IOException {
                                            return replaceLootReceipt(targets,slot,count,drops).hits();
                                        }
                                        @Override public LootPlacement replaceLootReceipt(List<UUID> targets,int slot,int count,
                                                List<calcite.wire.ScalarItemStacks.Stack> drops)throws IOException {
                                            check();
                                            int changed=0,last=-1;
                                            for(var id:new java.util.LinkedHashSet<>(targets)) {
                                                var target=owners.get(id);
                                                if(target==null)continue;
                                                var receipt=target.replaceCommandLootReceipt(slot,count,drops);
                                                changed+=receipt.hits();
                                                if(receipt.hits()>0)last=receipt.lastDrop();
                                            }
                                            return new LootPlacement(changed,last);
                                        }
                                        @Override public void publishClockChanges()throws IOException {
                                            check();
                                            var worldOwner=Objects.requireNonNull(ticketed.getNow(null),"world not opened");
                                            sendClockChanges(worldOwner.drainClockUpdates(registries),owners.values(),afterTick);
                                            sendWeatherChanges(worldOwner.drainPluginClocks(registries),gates,afterTick);
                                        }
                                        @Override public void publishGameRuleChanges()throws IOException {
                                            check();
                                            var worldOwner=Objects.requireNonNull(ticketed.getNow(null),"world not opened");
                                            sendGameRuleChanges(worldOwner.drainClientRuleUpdates(),gates,afterTick);
                                        }
                                        @Override public void publishBorderChanges()throws IOException {
                                            check();
                                            var worldOwner=Objects.requireNonNull(ticketed.getNow(null),"world not opened");
                                            sendWeatherChanges(worldOwner.drainBorderUpdates(),gates,afterTick);
                                        }
                                        @Override public void sprintFinished(TickRate.Report report)throws IOException {
                                            check();
                                            reportSprint(report,ticketed.getNow(null),afterTick,gates);
                                        }
                                        @Override public void tickingState(TickRate.Snapshot state) {
                                            check();
                                            var packet=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                                    new calcite.wire.PlayLevelInfoPackets.TickingState(state.rate(),state.frozen())));
                                            sendGroup(owners.values(),packet);
                                            freezeSent.set(policy.rate().freezeRevision());
                                        }
                                        @Override public void tickingStep(int steps) {
                                            check();
                                            var packet=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingStep(steps));
                                            sendGroup(owners.values(),packet);
                                        }
                                    };
                                    try{return validated==null?afterTick.command(selectorPlayer(source,owner),command,List.copyOf(present),access)
                                            :afterTick.signedCommand(selectorPlayer(source,owner),validated,List.copyOf(present),access);}
                                    finally{active[0]=false;}
                                  }
                                });
                                owner.withCohortCommandTree(afterTick::commandTree);
                                return owner;
                            }));
                            var factory=PreparedWorldPlay.verifiedPreparationWithBarrier(
                                    receipt->preparePeer.prepare(receipt,null),receipt->{
                                var handoff=tape==null?world.capturePendingReconnect(receipt).orElse(null):null;
                                return handoff==null?Optional.empty():Optional.of(new PreparedWorldPlay.DeferredVerifiedOwner(
                                        verified->preparePeer.prepare(verified,handoff),handoff::close));
                            },owner->gates.publish(slot,owner));
                            connection.run(session,factory,()->{
                                if(gates.stopping()||!permits.tryAcquire())return false;
                                slot.hasPermit=true;
                                return true;
                            });
                        }catch(IOException|RuntimeException failure){slot.failure=failure;}
                        finally{slot.pluginState.close();slot.finished=true;}
                    });
                }
            });
            // The stock world and peer owners are thread confined. Run the whole-owner
            // phases on the tick thread while publishing the ticket layout at each barrier.
            class CohortTurn implements WholeRegions.Work<calcite.world.SavedWorldStart> {
                private TickLoop current;
                private boolean messagesBound;
                private long number,now;
                public boolean packets(calcite.world.SavedWorldStart unused,long timestamp)throws IOException {
                    now=timestamp;
                    current=loop.get();
                    publishSaveLines(tape,saveLines);
                    if(tape!=null)tape.tick(TimeUnit.NANOSECONDS.toMillis(now));
                    if(acceptFailure.get()!=null)throw acceptFailure.get();
                    number=current.completedTicks()+1;
                    if(!messagesBound){
                        Thread pluginOwner=Thread.currentThread();
                        if(publications!=null)publications.bindFrameLoadSounds(sound->{
                            for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                    &&(sound.except()<0||slot.owner.peerEntityId()!=sound.except())
                                    &&slot.owner.seesEffect(sound.dimension(),sound.effect(),sound.radius()))
                                slot.owner.sendPeer(List.of(sound.body()));
                        });
                        if(publications!=null)publications.bindVibrationParticles((dimension,at,body)->{
                            boolean sent=false;
                            for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                    &&slot.owner.receivesPluginParticles(dimension,at.x(),at.y(),at.z())){
                                slot.owner.sendPeer(List.of(body));sent=true;
                            }
                            return sent;
                        });
                        afterTick.bindPluginPayloads((handle,states,payload)->{
                            if(Thread.currentThread()!=pluginOwner)throw new IllegalStateException("foreign network owner");
                            for(var slot:gates.snapshot()){
                                if(slot.handle!=handle)continue;
                                if(slot.closed||slot.finished)break;
                                var configSink=slot.configSink;
                                if(configSink!=null){
                                    if((states&8)!=0)configSink.accept(payload);
                                }else if((states&16)!=0&&slot.owner!=null&&slot.pluginState.announced(payload.channel())){
                                    slot.owner.sendPluginPayload(payload);
                                }
                                break;
                            }
                        });
                        afterTick.bindPluginMessages(new PluginSoundMessages(){
                            private Optional<java.util.function.LongSupplier> random(String dimension){
                                if(Thread.currentThread()!=pluginOwner)throw new IllegalStateException("foreign packet owner");
                                var world=ticketed.getNow(null);return world==null?Optional.empty():world.pluginSoundRandom(dimension);
                            }
                            @Override public boolean hasSoundWorld(String dimension){return random(dimension).isPresent();}
                            @Override public void sound(PluginSound fx){
                                var random=random(fx.dimension()).orElse(null);if(random==null)return;
                                try{
                                    fx.deliver(gates.snapshot(),slot->slot.owner!=null&&!slot.closed&&!slot.finished
                                                    &&slot.owner.receivesPluginSound(fx),
                                            (slot,packet)->slot.owner.sendPeer(List.of(packet)),random);
                                }catch(calcite.wire.ProtocolException invalid){throw new java.io.UncheckedIOException(invalid);}
                            }
                            @Override public boolean send(UUID id,byte[] packet){
                                if(Thread.currentThread()!=pluginOwner)throw new IllegalStateException("foreign packet owner");
                                for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                        &&slot.owner.peerId().equals(id)){
                                    slot.owner.sendPeer(List.of(packet.clone()));
                                    return true;
                                }
                                return false;
                            }
                            @Override public void particles(String dimension,double x,double y,double z,byte[] packet){
                                if(Thread.currentThread()!=pluginOwner)throw new IllegalStateException("foreign packet owner");
                                for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                        &&slot.owner.receivesPluginParticles(dimension,x,y,z))slot.owner.sendPeer(List.of(packet));
                            }
                        });
                        messagesBound=true;
                    }
                    if(worldFactory!=null){
                        if(!ticketed.isDone()){
                            try{
                                var opened=Objects.requireNonNull(worldFactory.open(world,tape==null?storage:null));
                                try{
                                    opened.bindEntityIds(ids,TimeUnit.NANOSECONDS.toMillis(now));
                                    opened.bindPlayerPushUp((dimension,pos)->{
                                        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished)
                                            slot.owner.liftFromBlock(dimension,pos);
                                    });
                                    // Keep the bounded recording/replay paths unchanged until
                                    // their player-stat event ordering has a native witness.
                                    if(tape==null)opened.bindStockBreedingRecipient(id->{
                                        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                                &&slot.owner.peerId().equals(id)
                                                &&slot.owner.awardStockBreedingStatistic(id))return true;
                                        return false;
                                    });
                                    // Do not admit a new action into a recording that lacks the live
                                    // replay dispatcher for this command. The ordinary parser path remains.
                                    if(tape!=null&&tape.stockLocateAudit()){
                                        privateLocate.set(StockLocateTcpAudit.open(world,opened,tape));
                                    }else if(tape==null){
                                        for(int dim=0;dim<world.realms().size();dim++){
                                            String name=world.realms().get(dim).name();
                                            if(name.equals("minecraft:the_nether")){
                                                var level=opened.locateLevel(name);
                                                if(level.isPresent())stockLocate.set(StockLiveLocate.open(level.get(),dim,null).orElse(null));
                                                break;
                                            }
                                        }
                                    }
                                    // Bind the actual stock owner once, not
                                    // a per-turn provider or mutable guest lens.
                                    if(tape==null){
                                        var stockBoard=worldFactory.passiveScoreboard().orElse(null);
                                        passiveBoard.set(stockBoard);
                                        if(stockBoard!=null)opened.bindStockMobTeamConversions(stockBoard);
                                    }
                                }
                                catch(IOException|RuntimeException failure){try{opened.close();}catch(IOException close){failure.addSuppressed(close);}throw failure;}
                                // Passive release record only after the real locked world factory
                                // succeeded. Dev or replay-fixture startup does not write it.
                                if(tape==null)calcite.world.WorldBuildRecord.noteRunning(path,System.err::println);
                                shutdown.bind(opened);
                                ticketed.complete(opened);
                            }
                            catch(IOException|RuntimeException failure){ticketed.completeExceptionally(failure);throw failure;}
                            Thread pluginOwner=Thread.currentThread();
                            afterTick.bindPluginPlayers(new PluginExperiencePlayers() {
                                private PreparedWorldPlay find(UUID id) {
                                    if(Thread.currentThread()!=pluginOwner)throw new IllegalStateException("foreign player owner");
                                    for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                            &&slot.owner.peerId().equals(id))return slot.owner;
                                    return null;
                                }
                                @Override public Optional<calcite.wire.PlayJoinPackets.Abilities> abilities(UUID id) {
                                    var player=find(id);return player==null?Optional.empty():player.pluginAbilities();
                                }
                                @Override public Optional<List<Optional<calcite.wire.ScalarItemStacks.Stack>>> inventory(UUID id) {
                                    var player=find(id);return player==null?Optional.empty():player.pluginInventory();
                                }
                                @Override public Optional<calcite.wire.NbtCodec.CompoundTag> playerNbt(UUID id,int entity,String dimension)throws IOException {
                                    var player=find(id);
                                    return player==null?Optional.empty():player.pluginNbt(entity,dimension);
                                }
                                @Override public Optional<PluginVelocity> velocity(UUID id,String dimension,PluginRegionPoint region){
                                    var player=find(id);
                                    if(player==null)return Optional.empty();
                                    return player.pluginVelocity(dimension,region).map(loan->value->{
                                        if(find(id)==player)loan.set(value);
                                    });
                                }
                                @Override public Optional<PluginInventoryWriter> inventoryWriter(UUID id){
                                    var player=find(id);
                                    return player==null?Optional.empty():player.pluginInventoryWriter().map(loan->slots->{if(find(id)==player)loan.apply(slots);});
                                }
                                @Override public Optional<PluginBook> book(UUID id){
                                    var player=find(id);
                                    return player==null?Optional.empty():player.pluginBook().map(loan->book->{if(find(id)==player)loan.open(book);});
                                }
                                @Override public Optional<PluginHealing> healing(UUID id){
                                    var player=find(id);return player==null?Optional.empty():player.pluginHealing();
                                }
                                @Override public boolean hasExperienceOwner(UUID id){
                                    var player=find(id);return player!=null&&player.hasPluginExperience()&&publications!=null;
                                }
                                @Override public void experience(UUID id,int points)throws IOException {
                                    var player=find(id);
                                    if(player==null||publications==null)return;
                                    var sound=player.givePluginExperience(points,publications);
                                    if(sound==null)return;
                                    for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished
                                            &&slot.owner.entityInLevel()&&slot.owner.seesEffect(sound.dimension(),sound.position(),16))
                                        slot.owner.sendPeer(List.of(sound.packet()));
                                }
                                @Override public void food(UUID id,int food,float saturation){
                                    var player=find(id);if(player!=null)player.setPluginFood(food,saturation);
                                }
                                @Override public boolean mode(UUID id,calcite.wire.PlayJoinPackets.GameMode mode)throws IOException {
                                    var player=find(id);return player!=null&&player.changeGameMode(mode);
                                }
                                @Override public boolean abilities(UUID id,calcite.wire.PlayJoinPackets.Abilities abilities)throws IOException {
                                    var player=find(id);return player!=null&&player.setPluginAbilities(abilities);
                                }
                            });
                            afterTick.bindPluginDamageTypes(name->registries.networkId("minecraft:damage_type",name).orElse(-1));
                            afterTick.worldOpened(ticketed.getNow(null));
                        }
                    }
                    if(worldFactory!=null)ticketed.getNow(null).handedMillis(TimeUnit.NANOSECONDS.toMillis(now));
                    var report=policy.rate().takeCompletedSprint();
                    if(report!=null){
                        var worldOwner=ticketed.getNow(null);
                        reportSprint(report,worldOwner,afterTick,gates);
                        var state=policy.rate().snapshot();
                        var packet=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                new calcite.wire.PlayLevelInfoPackets.TickingState(state.rate(),state.frozen())));
                        broadcastActive(gates,afterTick,packet);
                        freezeSent.set(policy.rate().freezeRevision());
                        if(worldOwner!=null)worldOwner.bringAutosaveForward(policy.rate().autosaveInterval(false));
                    }
                    afterTick.beforeTick(number);
                    // Seal read callbacks before scheduled About and before any world/connection
                    // packet drain. The old total owner budget remains 64.
                    ConfigurationTurns.Cut cut;
                    if(globalGameplay){
                        // Same lock order as receipt admission: no future paired read can
                        // slip into this cut after its scheduled sequence was sealed.
                        synchronized(ingressOrder){
                            gameplayCut=ingressOrder.seal();
                            cut=configurationEvents.cutBoth(64,Math.min(16,ingressOrder.configurationSize()));
                        }
                    }else{gameplayCut=0;cut=configurationEvents.cutBoth(64);}
                    configurationBudget=64-cut.reads().size()-cut.scheduled().size();
                    for(var event:cut.reads())event.run();
                    for(var event:cut.scheduled())event.run();
                    // Retire exits that arrived between ticks before levels use their previous positions.
                    for(var slot:gates.snapshot())if(slot.finished)slot.closeOwner();
                    if(worldFactory!=null)tickSamples.begin(now,current.previousWorkNanos(),
                            slot->eligibleTickDebug(slot,afterTick),(slot,packet)->slot.owner.sendPeer(packet));
                    return true;
                }
                private long gameplayCut;
                private int configurationBudget;
                public void global(calcite.world.SavedWorldStart unused,long now)throws IOException {
                    if(worldFactory!=null){
                        var tickWorld=ticketed.getNow(null);
                        tickWorld.settleBeforeGlobalPhase();
                        var age=tickWorld.periodicTime(number);
                        if(age.isPresent())broadcastActive(gates,afterTick,List.of(age.orElseThrow()));
                    }
                }
                public void world(calcite.world.SavedWorldStart unused,long now)throws IOException {
                    if(worldFactory!=null){
                        var tickWorld=ticketed.getNow(null);
                        var online=new java.util.HashSet<UUID>();
                        boolean reserveCpu=tape==null&&tickWorld.generationCpuRoomBound(),waiting=false;
                        for(var slot:gates.snapshot()){
                            if(slot.owner!=null&&!slot.finished&&!slot.closed&&slot.owner.entityInLevel())
                                online.add(slot.owner.peerId());
                            else if(reserveCpu&&!slot.finished&&!slot.closed)waiting=true;
                        }
                        if(reserveCpu)tickWorld.generationCpuRoomTicks(!online.isEmpty()&&!waiting&&policy.rate().runs());
                        tickWorld.arrowVibrationPlayers(java.util.Set.copyOf(online));
                        tickWorld.tick();
                        sendWeatherChanges(tickWorld.drainWeatherUpdates(),gates,afterTick);
                        var mobTeamChanges=tickWorld.drainStockMobTeamChanges();
                        if(!mobTeamChanges.isEmpty())for(var slot:gates.snapshot())
                            if(slot.owner!=null&&!slot.closed&&!slot.finished&&afterTick.allowPlayer(slot.owner.peerId()))
                                slot.owner.sendPeer(mobTeamChanges);
                    }
                }
                public void published(calcite.world.SavedWorldStart unused,RegionLayout.Snapshot layout){
                    if(worldFactory!=null&&tape==null)ticketed.getNow(null).publishRegionCut(layout);
                }
                public void completedLayout(calcite.world.SavedWorldStart unused,RegionLayout.Snapshot layout){
                    if(worldFactory!=null&&tape==null){
                        var world=ticketed.getNow(null);
                        world.completeResidentHomes(layout);world.publishWeatherWorkCut(layout,number);
                    }
                }
                public RegionScheduler.Placement barrier(calcite.world.SavedWorldStart unused)throws IOException {
                    var live=new ArrayList<PreparedWorldPlay>();
                    var passiveScores=passiveBoard.get();
                    var peerCut=gates.snapshot();
                    long packetCut=gameplayCut;
                    var globalTurns=globalGameplay?new ArrayList<java.util.Map.Entry<Slot,PreparedWorldPlay.GlobalTick>>():null;
                    // Spawn owner IDs are an observation of the same active
                    // cohort, not a recipient admission or interaction check.
                    java.util.Map<UUID,Integer> knownArrowOwners=new java.util.HashMap<>();
                    for(var slot:peerCut)if(slot.owner!=null&&!slot.closed&&!slot.finished&&slot.owner.entityInLevel())
                        slot.owner.listedEntity().ifPresent(id->knownArrowOwners.put(slot.owner.peerId(),id));
                    var arrowOwners=java.util.Map.copyOf(knownArrowOwners);
                    for(var slot:peerCut){
                        if(tape!=null&&slot.owner!=null){
                            if(!slot.replayJoined){
                                tape.playJoined(slot.sequence,slot.owner.replayInitialAdmission());slot.replayJoined=true;
                            }
                            if(!slot.replayFinalized){
                                var admission=slot.owner.replayAdmission();
                                if(admission.isPresent()){
                                    tape.playFinalOptions(slot.sequence,admission.orElseThrow());slot.replayFinalized=true;
                                }
                            }
                            if(slot.replayJoined&&!slot.replayLeft&&(slot.finished||slot.closed)){
                                tape.playLeft(slot.sequence);slot.replayLeft=true;
                            }
                        }
                        if(slot.landing!=null&&(slot.finished||slot.closed||slot.landing.isDone())){
                            var request=slot.transfer;boolean moved=false;String failure=null;String from=null;
                            if(slot.finished||slot.closed){slot.landing.cancel(false);failure="player left before transfer";}
                            else try{
                                var state=slot.owner.peerState().orElse(null);
                                if(state==null)failure="player is not in Play";
                                else {
                                    from=state.dimension();
                                    moved=slot.owner.transferTicketed(request,storageResult(slot.landing),tracking.spawnedFor(state.entity()));
                                    if(moved)tracking.resetSpawned(state.entity());
                                    else failure="transfer is not available for this player";
                                }
                            }catch(IOException|RuntimeException rejected){failure=Objects.toString(rejected.getMessage(),"transfer failed");}
                            slot.landing=null;slot.transfer=null;
                            slot.owner.portalTransferFinished(request,moved);
                            if(moved)slot.owner.publishedRealmChange(from);
                            afterTick.transferred(new TransferResult(request,moved,Optional.ofNullable(failure)));
                        }
                        if(slot.checkpoint!=null&&slot.checkpoint.isDone())settleCheckpoint(slot,saveLines);
                        if(slot.finished){
                            slot.closeOwner();
                            if(slot.write==null){
                                var owner=slot.owner;
                                boolean allowed=!slot.ownerFailed&&(slot.failure==null||slot.failure instanceof IOException);
                                slot.write=owner==null?CompletableFuture.completedFuture(false):owner.submitVerifiedPose(storage,allowed);
                            }
                            // A terminal refusal can be an already-completed future.
                            // It cannot retire the earlier accepted player's checkpoint.
                            if(slot.write.isDone()&&slot.checkpoint==null){
                                try{collect(slot,exits,saveLines);}
                                catch(InterruptedException interrupted){
                                    Thread.currentThread().interrupt();
                                    throw new IOException("cohort storage collection interrupted",interrupted);
                                }
                                gates.remove(slot);
                                if(slot.hasPermit)permits.release();
                            }
                        }else if(slot.owner!=null&&!slot.closed){
                            try{
                                if(!afterTick.allowPlayer(slot.owner.peerId())){
                                    slot.closeOwner();
                                    try{slot.connection.close();}catch(IOException failure){slot.failure=failure;}
                                    continue;
                                }
                                if(passiveScores!=null&&!slot.owner.stockDeathScoresBound()){
                                    var deathOwner=slot.owner;
                                    deathOwner.bindStockDeathScores(passiveScores,scored->broadcastStockDeathScores(gates,afterTick,deathOwner,scored),
                                            ()->slot.owner==deathOwner&&!slot.closed&&!slot.finished
                                                    &&afterTick.allowPlayer(deathOwner.peerId())&&deathOwner.peerState().isPresent());
                                }
                                slot.owner.arrowTrackingOwners(arrowOwners);
                                if(globalGameplay){
                                    globalTurns.add(java.util.Map.entry(slot,slot.owner.beginGlobalTick(TimeUnit.NANOSECONDS.toMillis(now),packetCut)));
                                    continue;
                                }
                                slot.owner.tick(TimeUnit.NANOSECONDS.toMillis(now));
                                if(passiveScores!=null){
                                    var scored=slot.owner.recordPassiveScoreCriteria(passiveScores);
                                    if(!scored.isEmpty())broadcastActive(gates,afterTick,scored);
                                }
                                live.add(slot.owner);
                            }
                            catch(RuntimeException failure){
                                if(failure instanceof calcite.plugin.CalciteV1WorldBlocks.CommitFailure)throw failure;
                                slot.ownerFailed=true;slot.failure=failure;slot.closeOwner();
                            }
                        }
                    }
                    if(globalGameplay){
                        var offered=new java.util.PriorityQueue<PreparedWorldPlay.GlobalTick>(
                                java.util.Comparator.comparingLong(PreparedWorldPlay.GlobalTick::headSequence));
                        for(var entry:globalTurns)if(entry.getValue().headSequence()<=packetCut)offered.add(entry.getValue());
                        // Earliest head wins globally. The original per-peer
                        // input cap remains a hard cut, even if other heads wait.
                        while(true){
                            var next=offered.peek();
                            var configuration=ingressOrder.configurationHead();
                            if(configuration!=null&&configuration.sequence<=packetCut
                                    &&(next==null||configuration.sequence<next.headSequence())){
                                if(configurationBudget==0||!configuration.readReady)break;
                                ingressOrder.removeConfiguration(configuration);
                                configurationBudget--;
                                configuration.work.run();
                                continue;
                            }
                            if(next==null)break;
                            offered.remove();
                            if(!next.canDrain())break;
                            if(next.drainOne()&&next.headSequence()<=packetCut)offered.add(next);
                        }
                        for(var entry:globalTurns){
                            var slot=entry.getKey();
                            try{
                                entry.getValue().finish();
                                if(passiveScores!=null){
                                    var scored=slot.owner.recordPassiveScoreCriteria(passiveScores);
                                    if(!scored.isEmpty())broadcastActive(gates,afterTick,scored);
                                }
                                live.add(slot.owner);
                            }catch(RuntimeException failure){
                                if(failure instanceof calcite.plugin.CalciteV1WorldBlocks.CommitFailure)throw failure;
                                slot.ownerFailed=true;slot.failure=failure;slot.closeOwner();
                            }
                        }
                    }
                    // The peer turns above have accepted direct commands. Known-only locate
                    // answers already shown to their source leave only zero-read map receipts.
                    var locate=stockLocate.get();
                    if(locate!=null)locate.afterPeers();
                    var auditLocate=privateLocate.get();if(auditLocate!=null)auditLocate.afterPeers();
                    if(worldFactory!=null)finishSleeping(live,world,ticketed.getNow(null));
                    if(publications!=null){
                        var changes=publications.drain();
                        for(var owner:live){
                            var publishedPackets=LiveBlockPublications.packetsFor(changes,owner.peerEntityId(),owner::seesChunk,owner::seesEffect);
                            if(!publishedPackets.isEmpty())owner.sendPeer(publishedPackets);
                        }
                    }
                    if(worldFactory!=null) {
                        sendClockChanges(ticketed.getNow(null).drainClockUpdates(registries),live,afterTick);
                        sendWeatherChanges(ticketed.getNow(null).drainPluginClocks(registries),gates,afterTick);
                        sendGameRuleChanges(ticketed.getNow(null).drainClientRuleUpdates(),gates,afterTick);
                        sendWeatherChanges(ticketed.getNow(null).drainBorderUpdates(),gates,afterTick);
                        sendWeatherChanges(ticketed.getNow(null).drainDimensionDifficulties(),gates,afterTick);
                        var difficulty=ticketed.getNow(null).drainDifficultyUpdate();
                        if(difficulty.isPresent())sendGroup(live,List.of(difficulty.orElseThrow()));
                    }
                    long freezeRevision=policy.rate().freezeRevision();
                    if(freezeSent.getAndSet(freezeRevision)!=freezeRevision){
                        var rate=policy.rate().snapshot();
                        var state=List.of(calcite.wire.PlayLevelInfoPackets.writeTickingState(
                                new calcite.wire.PlayLevelInfoPackets.TickingState(rate.rate(),rate.frozen())));
                        sendGroup(live,state);
                    }
                    // Same actual stock peer and already sent held FULL body.
                    // No forced ticket, demand, foreign realm or recording route.
                    if(worldFactory!=null&&tape==null&&afterTick.listensForStockRelativeMoves())
                        for(var owner:live)if(afterTick.allowPlayer(owner.peerId())){
                            var state=owner.peerState();if(state.isEmpty())continue;
                            var receipt=selectorPlayer(state.orElseThrow(),owner);
                            afterTick.stockRelativeMove(number,receipt).ifPresent(by->owner.localStockRelativeMove(receipt,by));
                        }
                    if(worldFactory!=null&&tape==null&&afterTick.offersLocalStockMenus())
                        for(var owner:live)if(afterTick.allowPlayer(owner.peerId())){
                            var state=owner.peerState();if(state.isEmpty())continue;
                            var receipt=selectorPlayer(state.orElseThrow(),owner);
                            var offer=afterTick.localStockMenu(number,receipt);
                            if(offer.isPresent()&&!owner.openLocalStockMenu(receipt,offer.get(),()->afterTick.allowPlayer(owner.peerId())))offer.get().rejected();
                        }
                    if(emptyLocalPack||sameStockRefresh)gates.publishEmptyLocalPack(afterTick);
                    if(sameStockRefresh){
                        gates.settleRegistry();
                        if(!gates.registryPending()){
                            var requested=new java.util.LinkedHashMap<PreparedWorldPlay,Player>();
                            for(var owner:live)if(afterTick.allowPlayer(owner.peerId())){
                                var state=owner.peerState();if(state.isEmpty())continue;
                                var current=selectorPlayer(state.orElseThrow(),owner);
                                if(afterTick.requestsSameStockRegistryRefresh(number,current))requested.put(owner,current);
                            }
                            gates.refreshRoster(requested,afterTick);
                        }
                    }
                    tracking.update(live);
                    if(worldFactory!=null) {
                        boolean enabled;
                        try { enabled=ticketed.getNow(null).gameRule("locator_bar")!=0; }
                        catch(UnsupportedOperationException unavailable) { enabled=false; }
                        locator.update(live,enabled);
                    }
                    var players=new ArrayList<Player>();
                    for(var owner:live)owner.peerState().ifPresent(p->players.add(selectorPlayer(p,owner)));
                    if(worldFactory!=null)plates.update(ticketed.getNow(null),players);
                    var travelRequests=new ArrayList<Transfer>(afterTick.transfers(number,List.copyOf(players)));
                    for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.finished&&!slot.closed&&slot.landing==null) {
                        try { slot.owner.pollPortalTransfer(storage).ifPresent(travelRequests::add); }
                        catch(IOException unavailable) { /* A missing destination does not stop other players. */ }
                    }
                    for(var request:travelRequests){
                        Slot selected=null;
                        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.finished&&!slot.closed&&slot.owner.peerId().equals(request.player())){
                            selected=slot;break;
                        }
                        if(selected==null||selected.landing!=null){
                            afterTick.transferred(new TransferResult(request,false,Optional.of("player unavailable or transfer already pending")));
                        }else{
                            var owner=selected.owner;selected.transfer=request;
                            selected.landing=storage.submit(()->owner.prepareTicketedLanding(request));
                        }
                    }
                    // The shared world has settled block/light publication
                    // before this existing transport barrier. No new recipient
                    // or terrain demand, and no recording without a replay owner.
                    if(worldFactory!=null&&tape==null&&afterTick.listensForStockChunkResends())
                        for(var owner:live)if(afterTick.allowPlayer(owner.peerId())){
                            var state=owner.peerState();
                            if(state.isEmpty())continue;
                            var receipt=selectorPlayer(state.orElseThrow(),owner);
                            var asked=afterTick.stockChunkResends(number,receipt);
                            if(asked!=null&&!asked.isEmpty())owner.queueStockChunkResends(receipt,asked);
                        }
                    finishChunkBarrier(()->tracking.tickPlayerList(live),live,
                            owner->worldFactory!=null&&afterTick.allowPlayer(owner.peerId()),PreparedWorldPlay::sendChunksAtBarrier);
                    tracking.refreshStatus(listener,now);
                    // Configuration replaces a listener, not the plugin-visible player session.
                    if(gates.registryPending())for(var peer:live)if(peer.refreshingStockRegistry())
                        peer.registryListedPeer().ifPresent(state->players.add(selectorPlayer(state,peer)));
                    // Native tell_effects records the real removal packet; the
                    // subsequent plugin barrier observes the actual final chain,
                    // before level-change/state notifications. A retired/replaced
                    // socket is never resolved to a different player's snapshot.
                    if(!effectRemovals.isEmpty()){
                        var pending=List.copyOf(effectRemovals);effectRemovals.clear();
                        var current=new java.util.HashMap<Long,Player>();
                        for(var p:players)if(p.connection()!=null)current.put(p.connection().liveConnection(),p);
                        for(var notice:pending){
                            if(!afterTick.listensForStockEffectRemovals())break;
                            var slot=notice.slot();
                            if(slot.closed||slot.finished||slot.owner!=notice.peer())continue;
                            var p=current.get(slot.handle);if(p==null||!notice.peer().peerId().equals(p.id()))continue;
                            var active=notice.peer().stockEffectActive(notice.effect());
                            if(active.isPresent())afterTick.stockEffectRemoved(p,notice.effect(),active.get());
                        }
                    }
                    if(worldFactory!=null&&tape==null&&afterTick.listensForStockEquipment()){
                        var worn=new ArrayList<StockEquipmentView>();
                        for(var owner:live){
                            var body=owner.stockEquipmentBody();
                            if(body.isEmpty()||!afterTick.allowPlayer(owner.peerId()))continue;
                            var state=owner.peerState().orElse(null);
                            if(state!=null)worn.add(new StockEquipmentView(selectorPlayer(state,owner),body.getAsLong(),state.equipment()));
                        }
                        worn.sort(java.util.Comparator.comparingLong(view->view.player().selectorJoined()));
                        var owned=new ArrayList<StockEquipmentSession>();
                        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished&&
                                slot.owner.ownsStockEquipmentSession(slot.handle))
                            owned.add(new StockEquipmentSession(slot.owner.peerId(),slot.handle));
                        afterTick.stockEquipmentCut(new StockEquipmentCut(owned,worn));
                    }
                    // Grant the local holder a single-use checkpoint of this settled cut.
                    // No owner or write can be used outside this callback or from another thread.
                    boolean keepPlaying;
                    if(afterTick.wantsLocalCheckpointCut()){
                    var checkpointThread=Thread.currentThread();
                    final boolean[] cutOpen={true},used={false};
                    try {
                        keepPlaying=afterTick.continuePlaying(number,List.copyOf(players),gates.registryPending(),beforeDisk->{
                            if(Thread.currentThread()!=checkpointThread||!cutOpen[0]||used[0]||worldFactory==null
                                    ||tape!=null||gates.registryPending())return false;
                            used[0]=true;
                            return localCheckpointCut(gates.snapshot(),ticketed.getNow(null),storage,beforeDisk);
                        });
                    }finally{cutOpen[0]=false;}
                    }else keepPlaying=afterTick.continuePlaying(number,List.copyOf(players),gates.registryPending());
                    if(!keepPlaying)current.requestStop();
                    else if(number>=policy.tickBudget())throw new IOException("cohort tick budget exhausted");
                    else if(worldFactory!=null){
                        var autosave=ticketed.getNow(null).completedStockTick(policy.rate().autosaveInterval(true),stockAutosave,
                                globalGameplay&&!gates.registryPending()?()->captureOrdinaryPlayerAutosave(gates.snapshot()):null);
                        if(autosave.due()&&!autosave.playersSaved()){
                            for(var slot:gates.snapshot()){
                                if(slot.owner==null||slot.finished||slot.closed||slot.checkpoint!=null)continue;
                                var snapshot=slot.owner.checkpointSnapshot();
                                if(snapshot.isEmpty())continue;
                                var owner=slot.owner;var data=snapshot.orElseThrow();
                                slot.checkpoint=owner.enqueueCheckpoint(data,storage);
                            }
                        }
                        tickSamples.finish(gates.snapshot().stream().filter(slot->eligibleTickDebug(slot,afterTick)).toList());
                    }
                    if(tape!=null)tape.flush();
                    if(worldFactory==null)return RegionScheduler.Placement.empty();
                    var placement=ticketed.getNow(null).regionPlacement();
                    var slots=gates.snapshot();
                    var indices=new java.util.HashMap<Integer,Integer>();
                    for(int i=0;i<slots.size();i++){
                        var slot=slots.get(i);
                        if(slot.owner==null||slot.closed||slot.finished)continue;
                        var state=slot.owner.peerState().orElse(null);
                        if(state!=null)indices.put(state.entity(),i);
                    }
                    var placed=placement.players().stream().map(p->new RegionLayout.Player(
                            p.id(),p.dim(),p.x(),p.z(),p.simulation(),indices.getOrDefault(p.id(),p.slot()))).toList();
                    return new RegionScheduler.Placement(placed,placement.tickets());
                }
            }
            var regions=new WholeRegions<>(world,new CohortTurn(),stalls,System::nanoTime);
            // CAL-3232: do not make the normal path allocate another
            // callback or send a beat inside the half-finished barrier.
            boolean completedOwnerBeat=afterTick.wantsCompletedOwnerBeat();
            try(var ticks=new TickLoop(policy.rate(),now->{
                var current=loop.get();
                try{
                    boolean accepted=regions.tick(now);
                    if(accepted&&completedOwnerBeat)afterTick.completedOwnerTurn(current.completedTicks()+1);
                    return accepted;
                }catch(IOException|RuntimeException failure){
                    // This is deliberately a clean-stop conversion only for a known,
                    // exact unchecked stock function fault with no connections. Any
                    // later shutdown failure retains its normal failure path.
                    if(worldFactory!=null&&ticketed.isDone()&&!ticketed.isCompletedExceptionally()
                            &&gates.snapshot().isEmpty()&&failure instanceof RuntimeException){
                        var site=ticketed.getNow(null).functionRecovery(failure);
                        if(site.isPresent())try{
                            if(listener.idle(true)){
                                recoveredFunction.set(site.get());
                                // Cut off fresh world work at the exact
                                // accepted local fault, before shutdown callbacks.
                                try{ticketed.getNow(null).beginRecoveredFunction();}
                                catch(IOException|RuntimeException refused){
                                    tickFailure.set(refused instanceof IOException io?io:new IOException("function fault owner cut failed",refused));
                                }
                                current.requestStop();return false;
                            }
                        }catch(IOException admissionFailure){failure.addSuppressed(admissionFailure);}
                    }
                    tickFailure.set(failure instanceof IOException io?io:new IOException("cohort owner failed",failure));
                    current.requestStop();return false;
                }
            },warning->{
                System.err.printf("Can't keep up! Is the server overloaded? Running %dms or %d ticks behind%n",
                        warning.behindMillis(),warning.skippedTicks());
                if(warning.ticks()>0)System.err.printf("Backlog: %d turns over %ds, average %dms%n",
                        warning.ticks(),warning.windowSeconds(),warning.averageMillis());
                else System.err.println("Backlog mostly accumulated between ticks");
            },()->{
                shutdown.enter("connection admission shutdown");
                var slots=gates.stop();shutdown.bindClosing(slots);
                // A listener or stopping callback failure does not invalidate a healthy player's snapshot.
                var failureBeforeStop=tickFailure.get();
                boolean publishPlayers=failureBeforeStop==null||failureBeforeStop==acceptFailure.get();
                shutdown.enter("listener stop");
                try{listener.stopAccepting();}catch(IOException failure){acceptFailure.compareAndSet(null,failure);}
                shutdown.enter("server-stopping callbacks");
                try{afterTick.stopped();}
                catch(IOException|RuntimeException failure){tickFailure.compareAndSet(null,
                        failure instanceof IOException io?io:new IOException("cohort stop callback failed",failure));}
                var locate=stockLocate.getAndSet(null);
                if(locate!=null)try{locate.close();}catch(RuntimeException failure){
                    tickFailure.compareAndSet(null,new IOException("locate owner close failed",failure));
                }
                var auditLocate=privateLocate.getAndSet(null);
                if(auditLocate!=null)try{auditLocate.close();}catch(RuntimeException failure){
                    tickFailure.compareAndSet(null,new IOException("private locate owner close failed",failure));
                }
                shutdown.enter("transfer and peer owner shutdown");
                for(var slot:slots){
                    if(slot.landing!=null){
                        slot.landing.cancel(false);
                        try{afterTick.transferred(new TransferResult(slot.transfer,false,Optional.of("world stopped before transfer")));}
                        catch(IOException|RuntimeException failure){tickFailure.compareAndSet(null,
                                failure instanceof IOException io?io:new IOException("transfer callback failed",failure));}
                        slot.landing=null;slot.transfer=null;
                    }
                }
                closeShutdownPeers(slots,afterTick,publishPlayers,tape);
                if(worldFactory!=null&&!ticketed.isDone())
                    ticketed.completeExceptionally(new IOException("cohort stopped before world initialization"));
                try{
                    drainPlayers(slots,storage,policy.drainTimeout(),exits,publishPlayers,saveLines,shutdown);
                }catch(InterruptedException interrupted){
                    Thread.currentThread().interrupt();
                    tickFailure.compareAndSet(null,new IOException("cohort player drain interrupted",interrupted));
                }catch(IOException failed){tickFailure.compareAndSet(null,failed);}
                finally{
                    if(worldFactory!=null&&!ticketed.isCompletedExceptionally()){
                        shutdown.enter("ticketed world owner close");
                        try{
                            var current=ticketed.getNow(null);
                            if(recoveredFunction.get()!=null)current.closeRecoveredFunction();else current.close();
                        }catch(IOException|RuntimeException failure){tickFailure.compareAndSet(null,
                                failure instanceof IOException io?io:new IOException("ticketed world close failed",failure));}
                    }
                    // The final drain has no next tick. Write its completions before closing.
                    shutdown.enter("final save log and recording flush");
                    publishSaveLines(tape,saveLines);
                    if(tape!=null)tape.flush();
                }
            },policy.watchdog())){
                loop.set(ticks);shutdown.enter("tick owner");ticks.start();ticks.awaitStopped();
                if(ticks.failure().isPresent())throw new IOException("cohort owner stopped unexpectedly",ticks.failure().orElseThrow());
                if(tickFailure.get()!=null)throw tickFailure.get();
                if(acceptFailure.get()!=null)throw acceptFailure.get();
                shutdown.enter("connection accept thread");
                accept.interrupt();accept.join();
                RescueDrain drain=rescue==null?RescueDrain.NOT_CONFIGURED:RescueDrain.RETAINED;
                if(rescue!=null&&worldFactory!=null&&exits.stream().allMatch(exit->exit.failure().isEmpty()&&(exit.player().isEmpty()||exit.saved()))){
                    // The resource scope used to close these after the checkpoint.
                    // No still-running cohort storage task may publish behind a
                    // completed rescue receipt (CAL-3250). Peer tasks may depend
                    // on storage; fence them first, as the existing scope does.
                    shutdown.journalRemoval=true;
                    try{
                        shutdown.enter("connection and storage lanes drain");
                        peers.close();
                        storage.close();
                        shutdown.enter("rescue journal checkpoint");
                        if(world.checkpointDrainedRescue())drain=RescueDrain.RETIRED;
                    }finally{shutdown.journalRemoval=false;}
                }
                var recovered=recoveredFunction.get();
                if(recovered!=null){
                    if(drain==RescueDrain.RETAINED||!exits.isEmpty())throw new IOException("function fault recovery did not drain cleanly");
                    // In non-journal mode reach the same worker fence before writing the hold.
                    if(rescue==null){peers.close();storage.close();}
                    ticketed.getNow(null).persistFunctionRecovery(recovered);
                }
                return new Completion(ticks.completedTicks(),exits,drain,Optional.ofNullable(recovered));
            }finally{
                shutdown.enter("listener, storage and saved world release");
                gates.stop();accept.interrupt();
                try{listener.close();}finally{accept.join();}
            }
        }finally{
            shutdown.retire();
        }
    }

    /** Count eligible players by dimension after their owner turns have advanced sleep timers. */
    static void finishSleeping(List<PreparedWorldPlay> live,calcite.world.SavedWorldStart world,
            TicketedWorld owner)throws IOException {
        var byDimension=new java.util.LinkedHashMap<String,List<PreparedWorldPlay>>();
        for(var player:live){
            var state=player.peerState().orElse(null);
            if(state==null||state.motion().profile().mode()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR)continue;
            byDimension.computeIfAbsent(state.dimension(),ignored->new ArrayList<>()).add(player);
        }
        for(var entry:byDimension.entrySet()){
            var players=entry.getValue();
            if(players.stream().noneMatch(PreparedWorldPlay::sleeping))continue;
            var livePercent=owner.stockSleepingPercentage(entry.getKey());
            long required=livePercent.isPresent()?stockSleepersNeeded(players.size(),livePercent.getAsInt()):
                    Math.max(1,(players.size()*(long)world.sleepingPercentage()+99)/100);
            long rested=players.stream().filter(p->p.sleeping()&&p.sleepTicks()>=100).count();
            if(rested<required)continue;
            owner.skipNight(entry.getKey());
            for(var player:players)if(player.sleeping())player.wakeFromSleep();
            owner.sleepWeather(entry.getKey());
        }
    }

    /** Native SleepStatus.sleepersNeeded: wrapping i32 product, then f32
     * conversion/division followed by ceil and saturating i32 conversion. */
    static int stockSleepersNeeded(int active,int percent){
        return Math.max(1,(int)Math.ceil((float)(active*percent)/100F));
    }

    /** Atomically seal the existing configuration owner FIFO at each tick
     * cut; arrivals while callbacks execute belong to a later tick. */
    static final class ConfigurationTurns {
        private final java.util.ArrayDeque<Runnable> pending=new java.util.ArrayDeque<>(),read=new java.util.ArrayDeque<>();
        synchronized void addRead(Runnable event){read.addLast(java.util.Objects.requireNonNull(event));}
        record Cut(List<Runnable> reads,List<Runnable> scheduled){}
        synchronized Cut cutBoth(int limit){return cutBoth(limit,0);}
        synchronized Cut cutBoth(int limit,int orderedReservation){
            // Keep bounded shares for each class of scheduled configuration
            // work. The total legacy owner budget is unchanged.
            int local=limit-orderedReservation;
            var reads=cutRead(local-Math.min(pending.size(),16));
            return new Cut(reads,cut(local-reads.size()));
        }
        private List<Runnable> cutRead(int limit){
            var batch=new ArrayList<Runnable>(Math.min(limit,read.size()));
            while(batch.size()<limit&&!read.isEmpty())batch.add(read.removeFirst());
            return List.copyOf(batch);
        }
        synchronized void add(Runnable event){pending.addLast(java.util.Objects.requireNonNull(event));}
        synchronized List<Runnable> cut(int limit){
            var batch=new ArrayList<Runnable>(Math.min(limit,pending.size()));
            while(batch.size()<limit&&!pending.isEmpty())batch.add(pending.removeFirst());
            return List.copyOf(batch);
        }
    }
    @FunctionalInterface private interface ConfigurationTurn {void run()throws IOException;}
    private static void configurationTurn(ConfigurationTurns events,ConfigurationTurn turn)throws IOException {
        configurationResult(events,()->{turn.run();return null;});
    }
    private static <T> T configurationResult(ConfigurationTurns events,Callable<T> turn)throws IOException{
        return configurationResult(events::add,turn);
    }
    private static <T> T configurationResult(java.util.function.Consumer<Runnable> events,Callable<T> turn)throws IOException{
        var done=new CompletableFuture<T>();
        events.accept(()->{
            if(done.isDone())return;
            try{done.complete(turn.call());}
            catch(Throwable error){done.completeExceptionally(error);}
        });
        try{return done.get(10,TimeUnit.SECONDS);}
        catch(InterruptedException error){
            done.cancel(false);Thread.currentThread().interrupt();throw new IOException("configuration callback interrupted",error);
        }catch(ExecutionException|TimeoutException error){
            done.cancel(false);throw new IOException("configuration callback failed",error);
        }
    }

    /** Save each detached player in admission order before the shared world flush (CAL-1416). */
    @FunctionalInterface interface BeforeChunks {void run()throws IOException;}

    static <Peer> void finishChunkBarrier(BeforeChunks listPhase,List<Peer> peers,
            java.util.function.Predicate<Peer> eligible,java.util.function.Consumer<Peer> publishChunks)throws IOException {
        listPhase.run();
        for(var peer:peers)if(eligible.test(peer))publishChunks.accept(peer);
    }

    private static void sendClockChanges(java.util.Map<String,byte[]> updates,
            java.util.Collection<PreparedWorldPlay> peers,AfterTick actions) {
        if(updates.isEmpty())return;
        for(var peer:peers)if(actions.allowPlayer(peer.peerId())){
            var state=peer.peerState().orElse(null);
            if(state==null)continue;
            var packet=updates.get(state.dimension());
            if(packet!=null)peer.sendPeer(List.of(packet));
        }
    }

    private static void sendGameRuleChanges(List<StockGameRuleCommands.ClientChange> updates,Gates gates,AfterTick actions) {
        if(updates.isEmpty())return;
        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished&&actions.allowPlayer(slot.owner.peerId())){
            var player=slot.owner.peerState().orElse(null);
            if(player==null)continue;
            var packets=new ArrayList<byte[]>(updates.size());
            for(var change:updates)packets.add(change.packetFor(player.entity()));
            slot.owner.sendPeer(packets);
        }
    }

    private static void sendWeatherChanges(java.util.Map<String,List<byte[]>> updates,Gates gates,AfterTick actions) {
        if(updates.isEmpty())return;
        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished&&actions.allowPlayer(slot.owner.peerId())){
            var state=slot.owner.peerState().orElse(null);
            if(state==null)continue;
            var packets=updates.get(state.dimension());
            if(packets!=null)slot.owner.sendPeer(packets);
        }
    }

    private static boolean eligibleTickDebug(Slot slot,AfterTick actions) {
        if(slot.owner==null||slot.finished||slot.closed||!slot.owner.requestsTickTime())return false;
        var id=slot.owner.peerId();
        return actions.allowPlayer(id)&&actions.operatorLevel(id)>0;
    }

    private static void sendGroup(java.util.Collection<PreparedWorldPlay> recipients,List<byte[]> packets) {
        var group=SharedPlayPackets.forRecipients(packets,recipients.size());
        for(var owner:recipients)owner.sendPeer(group);
    }

    /** Native score_criteria sends each changed body to its subject first,
     * then the same already-admitted ordinary active recipients. */
    private static void broadcastStockDeathScores(Gates gates,AfterTick actions,PreparedWorldPlay subject,List<byte[]> packets){
        var slots=gates.snapshot();
        for(byte[] packet:packets){
            var group=SharedPlayPackets.forRecipients(List.of(packet),slots.size());
            for(int pass=0;pass<2;pass++)for(var slot:slots)
                if(slot.owner!=null&&(slot.owner==subject)==(pass==0)&&!slot.closed&&!slot.finished
                        &&actions.allowPlayer(slot.owner.peerId())&&slot.owner.peerState().isPresent())
                    slot.owner.sendPeer(group);
        }
    }

    private static void broadcastActive(Gates gates,AfterTick actions,List<byte[]> packets) {
        var slots=gates.snapshot();
        var group=SharedPlayPackets.forRecipients(packets,slots.size());
        for(var slot:slots)if(slot.owner!=null&&!slot.closed&&!slot.finished
                &&actions.allowPlayer(slot.owner.peerId())&&slot.owner.peerState().isPresent())
            slot.owner.sendPeer(group);
    }

    static void runWorldPhase(TicketedWorld world,long number,java.util.function.Consumer<List<byte[]>> broadcastAge)
            throws IOException {
        world.settleBeforeGlobalPhase();
        var age=world.periodicTime(number);
        if(age.isPresent())broadcastAge.accept(List.of(age.orElseThrow()));
        world.tick();
    }

    private static void reportSprint(TickRate.Report report,TicketedWorld world,AfterTick actions,Gates gates)throws IOException {
        System.out.println("Sprint completed with "+report.ticksPerSecond()+" ticks per second, or "
                +report.millisecondsPerTick()+" ms per tick");
        if(world==null||!world.sprintReportToOperators())return;
        byte[] body=StockPlayerCommands.sprintAdminReport(report);
        for(var slot:gates.snapshot())if(slot.owner!=null&&!slot.closed&&!slot.finished){
            var peer=slot.owner.peerState().orElse(null);
            if(peer!=null&&actions.operatorLevel(peer.tab().id())>0&&actions.allowPlayer(peer.tab().id()))
                slot.owner.sendSystemChat(List.of(body));
        }
    }

    private record ShutdownPeer(Slot slot,Player player) {}

    static calcite.wire.NbtCodec.Tag plainDisplayName(Player player) {
        return StockChatNames.player(player.id(),player.name(),Optional.empty(),Optional.empty());
    }

    static byte[] leftMessage(calcite.wire.NbtCodec.Tag name)throws IOException {
        var content=new java.util.HashMap<String,calcite.wire.NbtCodec.Tag>();
        content.put("translate",new calcite.wire.NbtCodec.StringTag("multiplayer.player.left"));
        content.put("color",new calcite.wire.NbtCodec.StringTag("yellow"));
        content.put("with",new calcite.wire.TranslatableText("multiplayer.player.left",Optional.empty(),
                List.of(new calcite.wire.TranslatableText.Text(name))).toNbt().children().get("with"));
        return new calcite.wire.PlayChatPresentation.SystemMessage(new calcite.wire.NbtCodec.CompoundTag(content),false).encode();
    }

    /** CAL-3107: each player hears those joined before them, then their own shutdown.
     * Placement allocates entity IDs on the tick owner in committed join order. Socket
     * acceptance (and preparation, authentication and Configuration) can be reordered.
     * Keep the existing independent storage drain and the ordinary egress bounds.
     */
    private static void closeShutdownPeers(List<Slot> slots,AfterTick actions,boolean publishPlayers,ReplayInputTape tape) {
        if(!publishPlayers&&tape!=null&&tape.stockViewAudit())tape.stockShutdown(false,List.of());
        if(publishPlayers) {
            var joined=new ArrayList<ShutdownPeer>();
            for(var slot:slots)if(slot.owner!=null&&!slot.closed&&!slot.finished&&slot.failure==null)
                slot.owner.shutdownPlayer().ifPresent(player->joined.add(new ShutdownPeer(slot,player)));
            joined.sort(java.util.Comparator.comparingInt(peer->peer.player().entity()));
            if(tape!=null&&tape.stockViewAudit())tape.stockShutdown(true,joined.stream().map(peer->
                    new StockShutdownReceipt.Peer(peer.slot().sequence,peer.player().id(),peer.player().entity())).toList());
            var players=joined.stream().map(ShutdownPeer::player).toList();
            StockSignedMessageCommands.Names names;
            try{names=actions.shutdownNames(players);}
            catch(RuntimeException invalidNames){names=player->Optional.empty();}
            var preceding=new ArrayList<byte[]>(joined.size());
            for(var peer:joined){
                peer.slot().closeOwner(true,preceding);
                // Closing captures this player's save before exposing its terminal write.
                // Earlier leave bodies are immutable and shared between writer reservations.
                if(peer.slot().ownerFailed)continue;
                try{
                    byte[] packet;
                    try{packet=leftMessage(names.player(peer.player()).orElseGet(()->plainDisplayName(peer.player())));}
                    catch(IOException|RuntimeException invalidName){packet=leftMessage(plainDisplayName(peer.player()));}
                    // Reserve at most 64KiB of departure data per joined player. A badly
                    // oversized team decoration must not suppress the final disconnect.
                    if(packet.length>64*1024)packet=leftMessage(plainDisplayName(peer.player()));
                    preceding.add(packet);
                }catch(IOException invalidFallback){/* A cosmetic message cannot invalidate the save. */}
            }
        }
        // Pending Configuration and rejected/failed peers still drain as before.
        for(var slot:slots)slot.closeOwner(publishPlayers&&!slot.finished&&slot.failure==null);
    }

    private static void drainPlayers(List<Slot> slots,ExecutorService storage,Duration timeout,List<Exit> exits,
                                     boolean publishPlayers,java.util.ArrayDeque<ReplayInputTape.LogLine> saveLines,
                                     ShutdownStatus shutdown)
            throws InterruptedException,IOException {
        shutdown.enter("player connection drain");
        long deadline=System.nanoTime()+timeout.toNanos();
        for(var slot:slots){
            while(!slot.finished&&System.nanoTime()-deadline<0)Thread.sleep(1);
            if(!slot.finished){
                var timeoutFailure=new IOException("cohort connection did not drain");
                slot.failure=timeoutFailure;
                try{slot.connection.close();}
                catch(IOException close){timeoutFailure.addSuppressed(close);}
            }
        }
        long closedDeadline=deadline+TimeUnit.SECONDS.toNanos(5);
        IOException unfinished=null;
        for(var slot:slots){
            shutdown.enter("player connection drain");
            while(!slot.finished&&System.nanoTime()-closedDeadline<0)Thread.sleep(1);
            if(!slot.finished){
                var failure=new IOException("cohort connection did not stop after close");
                if(unfinished==null)unfinished=failure;else unfinished.addSuppressed(failure);
                // Even an unresponsive peer cannot cancel a snapshot already
                // handed to its ordered writer. Report its exact receipt.
                shutdown.enter("player storage lane");
                settleCheckpoint(slot,saveLines);
                continue;
            }
            if(slot.write==null){
                var owner=slot.owner;
                // Native saves these players before sending the shutdown notification.
                boolean allowed=publishPlayers&&owner!=null&&!slot.ownerFailed&&
                        (slot.failure==null||slot.failure instanceof IOException||owner.hasVerifiedOwnerShutdownSnapshot());
                slot.write=owner==null?CompletableFuture.completedFuture(false):owner.submitVerifiedPose(storage,allowed);
            }
            shutdown.enter("player storage lane");
            // Keep the final handoff pipelined behind its immutable predecessor.
            // Observe both receipts even if the final request was not accepted.
            settleCheckpoint(slot,saveLines);
            collect(slot,exits,saveLines);
        }
        if(unfinished!=null)throw unfinished;
    }

    private static void settleCheckpoint(Slot slot,java.util.ArrayDeque<ReplayInputTape.LogLine> saveLines){
        if(slot.checkpoint==null)return;
        try{storageResult(slot.checkpoint);}
        catch(IOException failed){
            saveFailed(slot,saveLines);
            slot.failure=failed;slot.ownerFailed=true;slot.closeOwner();
        }finally{slot.checkpoint=null;}
    }

    private static void saveFailed(Slot slot,java.util.ArrayDeque<ReplayInputTape.LogLine> lines){
        if(slot.owner!=null)lines.add(new ReplayInputTape.LogLine(1,null,
                "Failed to save player data for "+slot.owner.replayInitialAdmission().profile().name()));
    }

    private static void publishSaveLines(ReplayInputTape tape,java.util.ArrayDeque<ReplayInputTape.LogLine> lines){
        for(ReplayInputTape.LogLine line;(line=lines.pollFirst())!=null;){
            if(tape!=null)tape.savedBetweenTicks(List.of(line));
            System.err.println(line.message());
        }
    }

    private static void collect(Slot slot,List<Exit> exits,
                                java.util.ArrayDeque<ReplayInputTape.LogLine> saveLines)throws InterruptedException {
        boolean saved=false;
        try{saved=slot.write.get();}
        catch(ExecutionException failure){slot.failure=failure.getCause();saveFailed(slot,saveLines);}
        var state=slot.owner==null?Optional.<UUID>empty():Optional.of(slot.owner.peerId());
        exits.add(new Exit(state,saved,Optional.ofNullable(slot.failure).map(Throwable::getMessage)));
    }

    private static Player player(PreparedWorldPlay.PeerState state){
        return new Player(state.tab().id(),state.tab().name(),state.entity(),state.dimension(),state.motion(),state.level(),
                state.food(),state.saturation(),state.selectedSlot(),state.health(),state.connection());
    }

    private static Player selectorPlayer(PreparedWorldPlay.PeerState state,PreparedWorldPlay owner){
        var p=player(state);long entered=owner.selectorEntryOrder();
        // ConfigSpawnBridge allocates entity IDs monotonically at the committed
        // join on the same tick owner; socket acceptance order is not join order.
        return entered>0?p.withSelectorOrder(state.entity(),entered):p;
    }

    /** Called on the world owner, using only authoritative player boxes in the same dimension. */
    private static boolean clearOfPlayers(Gates gates,PreparedWorldPlay source,calcite.game.Aabb box) {
        var actor=source.peerState().orElse(null);
        if(actor==null)return false;
        for(var slot:gates.snapshot()){
            if(slot.owner==null||slot.owner==source||slot.closed)continue;
            var other=slot.owner.peerState().orElse(null);
            if(other!=null&&other.dimension().equals(actor.dimension())&&other.motion().box().intersects(box))return false;
        }
        return true;
    }

    private static boolean inReach(AuthoritativeMovement.Snapshot source,AuthoritativeMovement.Snapshot target){
        var p=source.position();var body=source.profile().body();var b=target.box();
        double eye=p.y()+body.pose().eyeHeight(body.scale());
        double x=Math.max(0,Math.max(b.minX()-p.x(),p.x()-b.maxX()));
        double y=Math.max(0,Math.max(b.minY()-eye,eye-b.maxY()));
        double z=Math.max(0,Math.max(b.minZ()-p.z(),p.z()-b.maxZ()));
        return x*x+y*y+z*z<36;
    }

    /** Snapshot only the actual settled roster in its existing native
     * admission order. A partially admitted or one-flight owner keeps the
     * previous independent player/world checkpoint dispatch. */
    private static List<SavedWorldStart.PlayerCheckpoint> captureOrdinaryPlayerAutosave(List<Slot> slots)throws IOException{
        var result=new ArrayList<SavedWorldStart.PlayerCheckpoint>();
        for(var slot:slots){
            if(slot.owner==null||slot.ownerFailed||slot.finished||slot.closed||slot.landing!=null||
                    slot.checkpoint!=null||slot.write!=null)return null;
            var snapshot=slot.owner.checkpointSnapshot();
            if(snapshot.isEmpty())return null;
            result.add(snapshot.orElseThrow());
        }
        return List.copyOf(result);
    }

    /** A settled ordinary stock roster. Capture privately before authorizing the
     * busy interval; never checkpoint a half-admitted, transferring or unsettled
     * player. Older in-flight writes finish before the new snapshot is queued. */
    private static boolean localCheckpointCut(List<Slot> slots,TicketedWorld world,ExecutorService storage,
            DiskWait beforeDisk)throws IOException {
        var snapshots=new LinkedHashMap<Slot,SavedWorldStart.PlayerCheckpoint>();
        for(var slot:slots){
            if(slot.finished||slot.closed){
                if(slot.ownerFailed||slot.owner!=null&&slot.write==null)return false;
                continue;
            }
            if(slot.owner==null||slot.landing!=null)return false;
            var snapshot=slot.owner.checkpointSnapshot();
            if(snapshot.isEmpty())return false;
            snapshots.put(slot,snapshot.orElseThrow());
        }
        Objects.requireNonNull(beforeDisk).begin();
        for(var slot:slots){
            if(slot.checkpoint!=null){
                storageResult(slot.checkpoint);
                slot.checkpoint=null;
            }
            if(slot.write!=null)storageResult(slot.write);
        }
        // Player checkpoint writes use the existing generation-qualified lease
        // queue in admission order, never an independent physical save path.
        for(var entry:snapshots.entrySet()){
            var slot=entry.getKey();
            slot.checkpoint=slot.owner.enqueueCheckpoint(entry.getValue(),storage);
        }
        for(var slot:snapshots.keySet()){
            storageResult(slot.checkpoint);
            slot.checkpoint=null;
        }
        world.checkpointLocalWorld();
        return true;
    }

    private static <T> T storageResult(Future<T> future)throws IOException {
        boolean interrupted=false;
        try{
            for(;;)try{return future.get();}
            catch(InterruptedException stop){interrupted=true;}
            catch(ExecutionException failure){
                if(failure.getCause() instanceof IOException io)throw io;
                throw new IOException("cohort storage preparation failed",failure.getCause());
            }
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
}
