package calcite.runtime;

import calcite.wire.SharedPlayPackets;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.wire.AuthenticatedPlayChat;
import calcite.wire.ConfigurationPackets;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.ConnectionPackets;
import calcite.wire.LoginConfigurationSession;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginConfigurationSession.VerifiedFinish;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayPlayerAbilitiesRequest;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.PlayStatsPackets;
import calcite.wire.ProtocolException;
import calcite.wire.RegistryReconfiguration;
import calcite.world.ChunkPos;
import calcite.world.PreparedOrdinaryOrb;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * One explicit post-bootstrap Play transcript. Run only after authenticated join packet delivery,
 * never as the default listener. Socket I/O and authoritatively owned world state are separate.
 */
public final class BoundedPlayTranscript {
    interface PlayChannels {
        List<String> names();
        List<calcite.wire.ConfigurationPackets.CustomPayload> received(String name,byte[] data)throws IOException;
    }
    /** Immutable ingress body and optional already-decoded registered callback receipt. */
    private record Ingress(long sequence,byte[] body,ReadPayload read,CountDownLatch phaseFence,long ackEpoch,boolean ackLane){}
    private static final class ReadPayload {
        final calcite.wire.ConfigurationPackets.CustomPayload payload;
        volatile boolean ready;
        boolean handled;
        IOException failure;
        final MinecraftProtocol.State phase;
        final byte[] chatBody;
        final int chatId;
        final boolean callbackAllowed;
        Ingress receipt;
        ReadPayload(calcite.wire.ConfigurationPackets.CustomPayload payload,MinecraftProtocol.State phase,boolean callbackAllowed){this.payload=payload;this.phase=phase;this.callbackAllowed=callbackAllowed;chatBody=null;chatId=-1;}
        ReadPayload(byte[] body,int id){payload=null;phase=PLAY;chatBody=body;chatId=id;callbackAllowed=true;}
        boolean about(){return payload!=null&&(payload.channel().equals("minecraft:brand")||payload.channel().equals("minecraft:mod_list"));}
    }
    private record Output(List<byte[]> bodies,long bytes) {}
    private record Terminal(byte[] body,CloseReason reason,List<byte[]> preceding) {
        Terminal(byte[] body,CloseReason reason){this(body,reason,List.of());}
    }
    private record ChatSetup(AuthenticatedPlayChat adapter,PlaySignedChatAudience audience) {}
    private static final class TickOutput {
        final List<byte[]> bodies=new ArrayList<>();
        private long bytes;
        void add(byte[] packet){
            bytes+=packet.length;
            if(bytes>EGRESS_BYTE_LIMIT)throw new IllegalStateException("Play transcript tick egress limit exceeded");
            bodies.add(packet);
        }
    }
    private static final int EGRESS_BYTE_LIMIT=32<<20, PACKET_LIMIT=16<<10, CHUNK_ACK=id("chunk_batch_received"), KEEP_ALIVE=id("keep_alive"), TELEPORT_ACK=id("accept_teleportation"),
            CLIENT_COMMAND=id("client_command"), CLIENT_INFORMATION=id("client_information"), CUSTOM_PAYLOAD=id("custom_payload"),
            RESOURCE_PACK=id("resource_pack"), CUSTOM_CLICK=id("custom_click_action"),
            LATENCY=id("ping_request"), PONG=id("pong"), COOKIE_REPLY=id("cookie_response");
    private static final int CHAT_SESSION=id("chat_session_update");
    private static final int CONFIG_CUSTOM_PAYLOAD=PacketRegistry.id(MinecraftProtocol.State.CONFIGURATION,
            PacketRegistry.Direction.SERVERBOUND,"custom_payload");
    private static final int CONFIG_COOKIE_REPLY=PacketRegistry.id(MinecraftProtocol.State.CONFIGURATION,
            PacketRegistry.Direction.SERVERBOUND,"cookie_response");
    private static final String UNEXPECTED_COOKIE="multiplayer.disconnect.unexpected_query_response";
    private static final MinecraftProtocol.State PLAY=MinecraftProtocol.State.PLAY;
    private static int id(String name){return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,name);}

    public interface PacketChannel {
        byte[] receive() throws IOException; // null = a clean frame-boundary EOF
        void send(byte[] body) throws IOException;
        default void sendShared(SharedPlayPackets packets) throws IOException {
            for(byte[] body:packets)send(body);
        }
        default boolean resourcePackRequired(){return false;}
        default void localPackAnswered(calcite.wire.ConfigurationPackets.ResourcePackReply reply){}
        default LoginConfigurationSession.ModListReceiver modList(){return LoginConfigurationSession.ModListReceiver.fresh();}
        /** Must unblock receive, without closing the writer unless the transport itself failed. */
        void stopReading() throws IOException;
    }
    @FunctionalInterface public interface Host {
        /** Consume committed login data for exactly this authenticated result. Owner thread only. */
        Session open(Result authenticated)throws IOException;
        /** Clean leave cut while the actual player still owns its session ticket.
         * Default does nothing; ordinary close always follows. */
        default void closing(Result authenticated,CloseInfo info,long selector,boolean ticketHeld)throws IOException {}
        /** Owner only, exactly once for a successfully installed session; not a socket callback. */
        default void closed(Result authenticated, CloseInfo info)throws IOException {}
    }
    public enum CloseReason { PEER_EOF, REJECTED_PACKET, TRANSPORT_FAILURE, OWNER_FAILURE, OWNER_SHUTDOWN, KEEP_ALIVE_FAILED }
    public record CloseInfo(CloseReason reason, AuthoritativeMovement.Snapshot snapshot,
                            Optional<IOException> failure, Optional<PlaySavedRealmTransfer.Anchor> savedRealm) {
        public CloseInfo(CloseReason reason,AuthoritativeMovement.Snapshot snapshot,Optional<IOException> failure){
            this(reason,snapshot,failure,Optional.empty());
        }
        public CloseInfo {
            Objects.requireNonNull(reason); Objects.requireNonNull(snapshot);
            Objects.requireNonNull(failure); Objects.requireNonNull(savedRealm);
        }
    }
    @FunctionalInterface public interface OwnerObservation {
        void accepted(Result authenticated,PlayMotionBinding.Reply reply);
    }

    private record OptionsSetup(Result verified,PlayerPlacement.Join joined,PlayOptionsAudience audience,
                                int serverView,int forcedView) {}
    public static final class Session implements AutoCloseable {
        /** Optional owner for common Play responses and virtual dialog actions. */
        public interface CommonEvents {
            default void resourcePack(calcite.wire.ConfigurationPackets.ResourcePackReply reply)throws IOException {}
            default void customClick(calcite.wire.ConfigurationPackets.CustomClickAction action)throws IOException {}
        }
        private CommonEvents commonEvents;
        public Session withCommonEvents(CommonEvents events){
            if(commonEvents!=null)throw new IllegalStateException("common Play events already bound");
            commonEvents=Objects.requireNonNull(events);return this;
        }
        private final PlayMotionBinding motion;
        private PlayerChunkView view;
        private SavedChunkViewSource saved;
        private int radius,readBudget;
        private final AuthoritativeMovement.Snapshot initial;
        private final OwnerObservation observed;
        private PlayInventoryIngress inventory;
        private final PlayHeldIngress held;
        private final PlayDigIngress digging;
        private PlayOrbTracking orb;
        private PreparedOrdinaryOrb preparedOrdinaryOrb;
        private SavedDistanceOwner.Member distance;
        private final PlaySavedRespawn respawn;
        private PlayPlayerStatus vitals;
        private BooleanSupplier preparedRegenerationTracker;
        private PreparedOrdinaryHelp ordinaryHelp;
        private PreparedSavedRecipeBook savedRecipes;
        private PlayerStatistics statistics;
        private PreparedWorldEdit localEdit;
        private boolean localPeerPlacement;
        private boolean didRespawn,carriedRealmBatchFlow,anchorLive,ticketRespawnRequested;
        private PlaySavedRealmTransfer.Anchor realm;
        private int awaitingRealmAck=-1;
        private long realmAckBegan=Long.MIN_VALUE;
        private OptionsSetup optionsSetup;
        private PlayClientOptions options;
        private PlayOptionsAudience.Member optionsMember;
        private boolean tickTimeRequested;
        private PeerInput peerInput;
        PlayChannels playChannels,configurationChannels;
        @FunctionalInterface interface Appearance { byte[] update(ClientInformation options)throws IOException; }
        Appearance appearance;
        private java.util.function.Consumer<calcite.wire.ConfigurationPackets.ResourcePackReply> resourcePackStatus;
        private LoginConfigurationSession.ResourcePackObserver registryPackStatus;
        private PreparedWorldPlay.PeerCommand peerCommand;
        private PlayItemUseIngress itemUse;
        private LiveGliding gliding;
        private TicketedStockLevel ticketLevel;
        private int ticketEntity;
        private boolean ticketPlaced;
        private java.util.function.LongSupplier selectorEntryClock;
        private long selectorEntered;
        Session withSelectorEntryClock(java.util.function.LongSupplier clock){
            if(ticketLevel!=null||selectorEntryClock!=null)throw new IllegalStateException("selector entry clock already bound");
            selectorEntryClock=Objects.requireNonNull(clock);return this;
        }
        void stampSelectorEntry(){
            if(selectorEntryClock==null)return;
            long next=selectorEntryClock.getAsLong();
            if(next<=selectorEntered)throw new IllegalStateException("selector entry order did not advance");
            selectorEntered=next;
        }
        long selectorEntryOrder(){return selectorEntered;}
        private List<byte[]> scoreboardJoin=List.of();
        private boolean scoreboardJoinBound;
        Session withScoreboardJoin(List<byte[]> packets)throws IOException{
            if(scoreboardJoinBound)throw new IllegalStateException("scoreboard join already bound");
            scoreboardJoin=checkedBoardSnapshot(packets);scoreboardJoinBound=true;return this;
        }
        static List<byte[]> checkedBoardSnapshot(List<byte[]> packets)throws IOException{
            var teams=new java.util.HashSet<String>();
            var objectives=new java.util.HashSet<String>();
            var slots=new java.util.HashSet<calcite.wire.PlayScoreboardPackets.DisplaySlot>();
            var scores=new java.util.HashSet<List<String>>();
            var bounded=new ArrayList<byte[]>(packets.size());
            long bytes=0;boolean scoreboard=false;
            int teamId=PacketRegistry.id(PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_player_team");
            for(byte[] raw:packets){
                bytes+=raw.length;if(bytes>EGRESS_BYTE_LIMIT)throw new ProtocolException("scoreboard join exceeds egress budget");
                if(new PacketReader(raw).varInt()==teamId){
                    var team=calcite.wire.PlayTeamPackets.decode(raw);
                    if(scoreboard||!(team.action() instanceof calcite.wire.PlayTeamPackets.Add)||!teams.add(team.name()))
                        throw new ProtocolException("invalid scoreboard join team");
                }else{
                    scoreboard=true;
                    switch(calcite.wire.PlayScoreboardPackets.decode(raw)){
                        case calcite.wire.PlayScoreboardPackets.SetObjective o -> {
                            if(!(o.action() instanceof calcite.wire.PlayScoreboardPackets.Add)||!objectives.add(o.objective()))
                                throw new ProtocolException("invalid scoreboard join objective");
                        }
                        case calcite.wire.PlayScoreboardPackets.SetDisplayObjective display -> {
                            if(!slots.add(display.slot())||display.objective().isEmpty()||!objectives.contains(display.objective().orElseThrow()))
                                throw new ProtocolException("invalid scoreboard join display");
                        }
                        case calcite.wire.PlayScoreboardPackets.SetScore score -> {
                            if(!objectives.contains(score.objective())||!scores.add(List.of(score.holder(),score.objective())))
                                throw new ProtocolException("invalid scoreboard join score");
                        }
                        default -> throw new ProtocolException("invalid scoreboard join packet");
                    }
                }
                bounded.add(raw.clone());
            }
            return List.copyOf(bounded);
        }
        private List<byte[]> takeScoreboardJoin(){
            var ready=scoreboardJoin;scoreboardJoin=List.of();return ready;
        }
        private StockPlayInventoryOwner stockOwner;
        private StockPlayInventoryOwner.HeldSelection heldSelection;
        private LivePlayerPunch punch;
        private LiveBlockUseIngress blockUse;
        private LiveDiggingIngress liveDigging;

        private boolean stockAuditChunkBarrier;
        void withStockAuditChunkBarrier(){stockAuditChunkBarrier=true;}
        private boolean sharedChunkBarrier(){return ticketLevel!=null&&(peerCommand!=null||stockAuditChunkBarrier);}

        /** Bind this fixed-dimension session to its shared level before the first Play tick. */
        public Session withTicketedPlayer(TicketedStockLevel level,int entity)throws ProtocolException{
            if(view.layout().isPresent()||!view.uses(saved)||ticketLevel!=null||distance!=null||localEdit!=null||respawn!=null||
                    !Objects.requireNonNull(level).owns(saved))throw new ProtocolException("ticket level does not own this view");
            level.enter(entity,initial);ticketLevel=level;ticketEntity=entity;ticketPlaced=true;
            stampSelectorEntry();return this;
        }

        boolean tickTicketedDeath(int deathTime,Runnable removalEvent) {
            var profile=motion.snapshot().profile();
            if(!ticketPlaced||profile.body().alive()||!profile.posture().waitingForRespawn()||deathTime<20)return false;
            removalEvent.run();
            retireTicketedDeathView();
            return true;
        }

        boolean entityInLevel(){return ticketLevel==null||ticketPlaced;}

        private boolean wantsLiveWorldPackets(){
            return !sharedChunkBarrier()||(ticketPlaced&&motion.snapshot().profile().body().alive());
        }

        // A same-level local cross-column relative teleport has no ticket
        // move until the existing client ACK is accepted as movement.
        private boolean localRelativeAwaitingTicket;
        void acceptLocalRelativeTicket(PlayMovementPackets.Inbound packet,PlayMotionBinding.Reply reply){
            if(!localRelativeAwaitingTicket||!(packet instanceof PlayMovementPackets.TeleportAccepted))return;
            var result=reply.result();var snapshot=reply.snapshot();
            if(result!=null&&result.outcome()==AuthoritativeMovement.Outcome.ACCEPTED
                    &&result.correction()==null&&!snapshot.awaitingTeleport()&&ticketPlaced){
                ticketLevel.moved(ticketEntity,snapshot);localRelativeAwaitingTicket=false;
            }
        }
        void updateTicketedLocation(AuthoritativeMovement.Snapshot snapshot){
            if(!ticketPlaced)return;
            if(localRelativeAwaitingTicket&&snapshot.profile().mode()!=AuthoritativeMovement.Mode.SPECTATOR){
                ticketLevel.localRelativeAwaiting(ticketEntity,snapshot);return;
            }
            localRelativeAwaitingTicket=false;ticketLevel.moved(ticketEntity,snapshot);
        }

        void retireTicketedDeathView() {
            if(!ticketPlaced)return;
            var body=motion.snapshot().profile();
            if(body.body().alive()||!body.posture().waitingForRespawn())
                throw new IllegalStateException("ticket view retirement requires a dead player");
            view.retire();
            ticketPlaced=false;localRelativeAwaitingTicket=false;
            ticketLevel.leave(ticketEntity);
        }

        void arriveTicketed(TicketedStockLevel target,AuthoritativeMovement.Snapshot snapshot) {
            if(ticketLevel==null||!snapshot.profile().body().alive())
                throw new IllegalStateException("ticket arrival requires a live player");
            if(ticketPlaced&&target==ticketLevel)target.moved(ticketEntity,snapshot);
            else {
                target.enter(ticketEntity,snapshot);
                if(ticketPlaced)ticketLevel.leave(ticketEntity);
            }
            ticketLevel=target;ticketPlaced=true;localRelativeAwaitingTicket=false;
            // Level transfer and respawn both call this owner arrival. Death
            // retirement, movement and acknowledgement do not create entries.
            stampSelectorEntry();
        }

        PlayerChunkView carryTicketedView(TicketedStockLevel target,SavedChunkViewSource source,
                AuthoritativeMovement.Snapshot snapshot,int radius,int requests,int bytes) {
            if(!target.owns(source))throw new IllegalStateException("ticket arrival view belongs to another level");
            var replacement=view.rebuildCarryingFlow(source,bytes);
            replacement.track(new PlayerChunkView.View(chunk(snapshot),radius),true);
            arriveTicketed(target,snapshot);
            saved.close();saved=source;view=replacement;this.radius=radius;readBudget=requests;
            return replacement;
        }

        void beginRealmWait(int teleportId,boolean carryBatchFlow){
            awaitingRealmAck=teleportId;carriedRealmBatchFlow=carryBatchFlow;realmAckBegan=Long.MIN_VALUE;
        }

        boolean openChunkView(){return awaitingRealmAck<0&&wantsLiveWorldPackets();}

        PlayMotionBinding.Reply receiveWhileAwaitingRealm(int id,byte[] packet,boolean transportActive)throws IOException{
            if(awaitingRealmAck<0)return null;
            if(id==TELEPORT_ACK){
                var ack=(PlayMovementPackets.TeleportAccepted)PlayMovementPackets.read(packet);
                if(ack.teleportId()==awaitingRealmAck)return motion.receive(ack);
            } else if(id==CHUNK_ACK&&carriedRealmBatchFlow&&transportActive){
                // A receipt on this transport grants flow credit, not entry into the new realm.
                view.batchReceived(packet);
            }
            return null;
        }

        void finishRealmWait(AuthoritativeMovement.Snapshot snapshot){
            if(!snapshot.awaitingTeleport()){
                awaitingRealmAck=-1;carriedRealmBatchFlow=false;
            }
        }

        List<byte[]> trackAcceptedStockMovement(PlayMovementPackets.Inbound packet,PlayMotionBinding.Reply reply){
            if(!ticketPlaced||awaitingRealmAck>=0||!(packet instanceof PlayMovementPackets.Position
                    ||packet instanceof PlayMovementPackets.PositionRotation))return List.of();
            var result=reply.result();
            var snapshot=reply.snapshot();
            if(result==null||result.outcome()!=AuthoritativeMovement.Outcome.ACCEPTED||result.correction()!=null
                    ||snapshot.awaitingTeleport()||!snapshot.profile().body().alive())return List.of();
            var old=view.layout().orElse(null);
            if(old==null)return List.of();
            saved.takeStockReady(view);
            if(old.center().equals(chunk(snapshot)))return List.of();
            // Update demand but leave holder settlement to the world phase.
            ticketLevel.moved(ticketEntity,snapshot);
            return trackView(snapshot).packets();
        }

        private PlayerChunkView.Delta trackView(AuthoritativeMovement.Snapshot snapshot){
            var center=chunk(snapshot);
            var alive=snapshot.profile().body().alive();
            var policy=optionsSetup;
            return options==null?view.track(new PlayerChunkView.View(center,radius),alive)
                    :options.trackAtTick(center,alive,policy.serverView(),policy.forcedView()).tracking();
        }

        Session withTicketedStock(StockPlayInventoryOwner stock)throws ProtocolException {
            if(ticketLevel==null||stockOwner!=null||inventory!=null||view.layout().isPresent())
                throw new ProtocolException("stock inventory does not belong to the ticketed session");
            inventory=Objects.requireNonNull(stock).ingress();
            inventory.attach();
            stockOwner=stock;
            return this;
        }
        void withTicketedHeldSelection(StockPlayInventoryOwner.HeldSelection callback)throws ProtocolException {
            if(stockOwner==null||heldSelection!=null)throw new ProtocolException("held selection requires ticketed stock");
            heldSelection=Objects.requireNonNull(callback);
        }
        Session withGliding(LiveGliding owner)throws ProtocolException {
            if(ticketLevel==null||stockOwner==null||gliding!=null)throw new ProtocolException("gliding requires ticketed stock");
            gliding=Objects.requireNonNull(owner);return this;
        }
        Session withTicketedPunch(LivePlayerPunch owner)throws ProtocolException {
            if(stockOwner==null||held!=null||punch!=null)throw new ProtocolException("punch requires ticketed stock");
            punch=Objects.requireNonNull(owner);return this;
        }
        Session withTicketedBlocks(LiveBlockUseIngress blocks,LiveDiggingIngress digging)throws ProtocolException {
            if(ticketLevel==null||stockOwner==null||blockUse!=null)throw new ProtocolException("block input needs a ticketed stock owner");
            blockUse=Objects.requireNonNull(blocks);liveDigging=Objects.requireNonNull(digging);return this;
        }

        /** Bind the admitted player's authoritative item world before Play begins. */
        public Session withItemUse(calcite.game.PlayerItemUse.World<?> world) throws ProtocolException {
            if (view.layout().isPresent() || itemUse != null || localEdit != null || respawn != null)
                throw new ProtocolException("item use requires a fixed active Play owner");
            itemUse = new PlayItemUseIngress(world, motion, digging);
            itemUse.attach();
            return this;
        }

        @FunctionalInterface interface PeerInput {
            void receive(calcite.wire.PlayPeerInteraction.Request request)throws IOException;
        }

        Session withResourcePackStatus(java.util.function.Consumer<calcite.wire.ConfigurationPackets.ResourcePackReply> listener) {
            if (resourcePackStatus != null) throw new IllegalStateException("resource-pack status already bound");
            resourcePackStatus = Objects.requireNonNull(listener);
            return this;
        }

        Session withRegistryPackStatus(LoginConfigurationSession.ResourcePackObserver listener){
            if(registryPackStatus!=null)throw new IllegalStateException("registry pack status already bound");
            registryPackStatus=Objects.requireNonNull(listener);return this;
        }
        Session withPreparedPeerInput(PeerInput input)throws ProtocolException{
            if(view.layout().isPresent()||realm==null||peerInput!=null||localEdit!=null)
                throw new ProtocolException("peer input requires the prepared pose owner");
            peerInput=Objects.requireNonNull(input);
            return this;
        }

        Session withPreparedPeerCommand(PreparedWorldPlay.PeerCommand command)throws ProtocolException {
            if(view.layout().isPresent()||realm==null||peerCommand!=null||ordinaryHelp!=null)
                throw new ProtocolException("cohort commands require the prepared realm owner");
            peerCommand=Objects.requireNonNull(command);return this;
        }

        /** Actual admitted snapshot and matching motion controller, not packet defaults. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed){
            this(motion,view,saved,radius,readBudget,initial,observed,null);
        }
        /** Optional owner-bound container-zero route; the original transcript remains unchanged without it. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,null);
        }
        /** Optional independent owner-bound inventory and held input, absent in old transcripts. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,held,null);
        }
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held,PlayDigIngress digging){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,held,digging,null);
        }
        /** Optional owner-produced entity track; unset for all previous transcript clients. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held,PlayDigIngress digging,PlayOrbTracking orb){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,held,digging,orb,null);
        }
        /** Optional realm authority is scoped to a clean session without unrelated gameplay adapters. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held,PlayDigIngress digging,PlayOrbTracking orb,
                       PlaySavedRealmTransfer.Anchor realm){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,held,digging,orb,realm,null);
        }
        /** Optional saved distance actor; explicit realm transfers require their own checked target graph. */
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held,PlayDigIngress digging,PlayOrbTracking orb,
                       PlaySavedRealmTransfer.Anchor realm,SavedDistanceOwner.Member distance){
            this(motion,view,saved,radius,readBudget,initial,observed,inventory,held,digging,orb,realm,distance,null);
        }
        public Session(PlayMotionBinding motion,PlayerChunkView view,SavedChunkViewSource saved,
                       int radius,int readBudget,AuthoritativeMovement.Snapshot initial,OwnerObservation observed,
                       PlayInventoryIngress inventory,PlayHeldIngress held,PlayDigIngress digging,PlayOrbTracking orb,
                       PlaySavedRealmTransfer.Anchor realm,SavedDistanceOwner.Member distance,PlaySavedRespawn respawn){
            this.motion=Objects.requireNonNull(motion);this.view=Objects.requireNonNull(view);
            this.saved=Objects.requireNonNull(saved);this.initial=Objects.requireNonNull(initial);
            this.observed=Objects.requireNonNull(observed);
            if(radius<1||radius>PlayerChunkView.VANILLA_MAX_VIEW||readBudget<1||readBudget>64)
                throw new IllegalArgumentException("invalid Play transcript view limits");
            this.radius=radius;this.readBudget=readBudget;
            boolean edits=digging!=null&&digging.boundSavedEdit(realm);
            if(edits&&(inventory==null||held==null||distance==null||respawn!=null||orb!=null))
                throw new IllegalArgumentException("saved edit requires its fixed stock, held slot and distance owner");
            if(!edits&&(realm!=null||distance!=null)&&(held!=null||digging!=null||orb!=null))
                throw new IllegalArgumentException("saved realm/distance requires a clean bounded session");
            if(inventory!=null&&(realm!=null||distance!=null)&&(realm==null||distance==null||respawn!=null))
                throw new IllegalArgumentException("saved inventory requires a fixed checked realm and distance owner");
            if(respawn!=null&&(realm==null||(distance==null)!=(respawn.targetDistance()==null)))
                throw new IllegalArgumentException("saved respawn requires a checked source, and both ticket graphs or neither");
            if(held!=null&&motion.ownsOnFootInput())throw new IllegalArgumentException("two owner routes for player input");
            this.realm=realm;this.distance=distance;this.respawn=respawn;
            if(distance!=null)saved.restrictTo(distance::eligible);
            if(edits)digging.bindSavedProjection(saved);
            if(inventory!=null)inventory.attach();
            if(held!=null)held.attach();
            if(digging!=null)digging.attach();
            if(orb!=null)orb.attach();
            this.inventory=inventory;this.held=held;this.digging=digging;this.orb=orb;
        }
        /**
         * The admitted owner may opt a clean single-realm session into Play options. The scoped
         * proof is not valid for a fixed-distance graph or a replaceable registry/realm view.
         */
        public Session withClientOptions(Result verified,PlayerPlacement placement,PlayerPlacement.Join joined,
                                         PlayOptionsAudience audience,int serverView,int forcedView){
            boolean started=view.layout().isPresent(); // Also checks the coordinator bound to this view.
            Objects.requireNonNull(verified);Objects.requireNonNull(placement);Objects.requireNonNull(joined);Objects.requireNonNull(audience);
            if(started||optionsSetup!=null||vitals!=null||realm!=null||distance!=null||respawn!=null||orb!=null||
                    inventory!=null||held!=null||digging!=null)
                throw new IllegalStateException("Play client options require a clean fixed-realm session");
            if(!placement.committed(joined)||!joined.player().equals(verified.profile().id())||joined.entityId()<0||
                    joined.position().x()!=initial.position().x()||joined.position().y()!=initial.position().y()||
                    joined.position().z()!=initial.position().z())
                throw new IllegalArgumentException("Play client options do not match the admitted placement");
            if(serverView<2||serverView>PlayerChunkView.VANILLA_MAX_VIEW||
                    (forcedView!=0&&(forcedView<2||forcedView>PlayerChunkView.VANILLA_MAX_VIEW))||
                    radius!=PlayerChunkView.negotiatedRadius(verified.clientInformation().viewDistance(),serverView,forcedView))
                throw new IllegalArgumentException("initial view does not match admitted Play client options");
            optionsSetup=new OptionsSetup(verified,joined,audience,serverView,forcedView);
            return this;
        }

        /** Use this verified solo placement's fixed cohort, not a new audience or distance graph. */
        Session withPreparedClientOptions(VerifiedFinish finish, PlayerPlacement.Join joined)
                throws ProtocolException {
            if(view.layout().isPresent()||optionsSetup!=null||vitals!=null||localEdit!=null||realm==null||
                    distance!=null||respawn!=null||inventory!=null||held!=null||digging!=null||orb!=null||
                    radius!=PreparedWorldPlay.VIEW_RADIUS||realm.entity()!=joined.entityId()||
                    !realm.dimension().equals(joined.dimension())||!joined.player().equals(finish.result().profile().id())||
                    !joined.chunk().equals(chunk(initial))||joined.position().x()!=initial.position().x()||
                    joined.position().y()!=initial.position().y()||joined.position().z()!=initial.position().z())
                throw new ProtocolException("prepared client options require the same verified saved placement");
            optionsSetup=new OptionsSetup(finish.result(),joined,null,radius,0);
            return this;
        }

        /** opt an admitted stationary peaceful saved player into the original food and vitals tick */
        public Session withPlayerStatus(PlayPlayerStatus status)throws ProtocolException{
            if(Objects.requireNonNull(status).hasPreparedRegeneration())
                throw new ProtocolException("prepared regeneration needs its own tracker gate");
            return bindPlayerStatus(status);
        }

        Session withPreparedRegeneration(PlayPlayerStatus status,BooleanSupplier trackerEligible)throws ProtocolException{
            if(!Objects.requireNonNull(status).hasPreparedRegeneration()||distance!=null||motion.ownsOnFootInput())
                throw new ProtocolException("regeneration requires the stationary prepared local owner");
            Objects.requireNonNull(trackerEligible);
            bindPlayerStatus(status);
            preparedRegenerationTracker=trackerEligible;
            return this;
        }

        private Session bindPlayerStatus(PlayPlayerStatus status)throws ProtocolException{
            if(view.layout().isPresent()||vitals!=null||localEdit!=null||realm==null||optionsSetup!=null||inventory!=null||
                    held!=null||digging!=null||orb!=null||respawn!=null)
                throw new ProtocolException("saved peaceful vitals require a clean fixed-realm Play owner");
            Objects.requireNonNull(status).attach(realm,initial);
            vitals=status;
            return this;
        }

        /** Reuse the same fixed editable owner for staged use or its single opted-in peer. */
        Session withPreparedLocalEdit(PreparedWorldEdit edit, boolean peerPlacement) throws ProtocolException {
            if(view.layout().isPresent()||realm==null||localEdit!=null||ticketLevel!=null||itemUse!=null||vitals!=null||distance!=null||
                    optionsSetup!=null||inventory!=null||held!=null||digging!=null||orb!=null||respawn!=null)
                throw new ProtocolException("prepared local editing requires a fixed headless session");
            edit.installProjection(realm,motion,saved);
            localEdit=edit;
            localPeerPlacement=peerPlacement;
            return this;
        }

        /** Install only the tracker minted by this exact saved orb and distance admission. */
        Session withPreparedOrdinaryOrb(SavedWorldStart.Prepared.OrbAdmission admission)throws ProtocolException{
            if(view.layout().isPresent()||realm==null||realm!=admission.anchor()||distance==null||orb!=null||
                    vitals!=null||localEdit!=null||optionsSetup!=null||ordinaryHelp!=null||savedRecipes!=null||
                    inventory!=null||held!=null||digging!=null||respawn!=null||motion.ownsOnFootInput())
                throw new ProtocolException("ordinary orb tracking requires its fixed prepared saved owner");
            var tracking=admission.owner().bindTracking(realm,distance);
            tracking.attach();
            orb=tracking;preparedOrdinaryOrb=admission.owner();
            return this;
        }

        /** The placed player's current options, available only on this session's owner. */
        public Optional<ClientInformation> clientOptions(){
            view.layout();
            return options==null?Optional.empty():Optional.of(options.information());
        }

        void withPreparedOrdinaryHelp(PreparedOrdinaryHelp help) throws ProtocolException {
            if(view.layout().isPresent()||ordinaryHelp!=null||optionsSetup!=null||realm==null||vitals!=null||
                    localEdit!=null||distance!=null||respawn!=null||inventory!=null||held!=null||digging!=null||orb!=null)
                throw new ProtocolException("ordinary help requires the fixed prepared pose owner");
            ordinaryHelp=Objects.requireNonNull(help);
        }

        void withPreparedSavedRecipes(PreparedSavedRecipeBook book)throws ProtocolException {
            if(view.layout().isPresent()||savedRecipes!=null||optionsSetup!=null||realm==null||vitals!=null||
                    localEdit!=null||distance!=null||respawn!=null||inventory!=null||held!=null||digging!=null||orb!=null)
                throw new ProtocolException("saved recipe settings require the fixed prepared pose owner");
            savedRecipes=Objects.requireNonNull(book);
        }

        void withTicketedRecipes(PreparedSavedRecipeBook book)throws ProtocolException{
            if(view.layout().isPresent()||savedRecipes!=null||ticketLevel==null||stockOwner==null||realm==null
                    ||!Objects.requireNonNull(book).ticketed())
                throw new ProtocolException("recipe book does not belong to this ticketed player");
            savedRecipes=book;
        }

        void withPreparedStatistics(VerifiedFinish finish, PlayerPlacement.Join joined, PlayerStatistics loaded)
                throws ProtocolException {
            if (statistics!=null||realm==null||realm.entity()!=joined.entityId()||
                    !realm.dimension().equals(joined.dimension())||!joined.player().equals(finish.result().profile().id()))
                throw new ProtocolException("statistics require the same verified saved placement");
            statistics=Objects.requireNonNull(loaded);
            if(stockOwner!=null)stockOwner.bindStatistics(statistics);
            statistics.markAllDirty();
        }

        /** Offline replay has a recorded profile, and cannot supply a live verification receipt. */
        void withReplayStatistics(Result admission,PlayerPlacement.Join joined,PlayerStatistics loaded)throws ProtocolException{
            if(statistics!=null||realm==null||realm.entity()!=joined.entityId()||
                    !realm.dimension().equals(joined.dimension())||!joined.player().equals(admission.profile().id()))
                throw new ProtocolException("replay statistics do not match the saved placement");
            statistics=Objects.requireNonNull(loaded);
            if(stockOwner!=null)stockOwner.bindStatistics(statistics);
            statistics.markAllDirty();
        }

        private void resetStockRegistry(PlayRegistryResume.View next,AuthoritativeMovement.Snapshot position)throws ProtocolException{
            if(ticketLevel==null||ticketLevel!=next.level()||!ticketPlaced||!ticketLevel.owns(saved)||!position.profile().body().alive())
                throw new ProtocolException("registry resume must retain the placed level and player");
            var source=ticketLevel.view(); // same holder graph; only this listener's send quota and seen set reset
            try{
                var replacement=new PlayerChunkView(source,next.rate(),next.bytesPerTick());
                replacement.track(new PlayerChunkView.View(chunk(position),next.radius()),true);
                saved.close();saved=source;view=replacement;radius=next.radius();readBudget=next.requestsPerTick();
            }catch(RuntimeException failure){source.close();throw failure;}
        }
        private void reenter(PlayRegistryResume.View next,AuthoritativeMovement.Snapshot snapshot,SavedDistanceOwner.Member arrived){
            reenter(next,snapshot,arrived,false);
        }
        private void reenter(PlayRegistryResume.View next,AuthoritativeMovement.Snapshot snapshot,SavedDistanceOwner.Member arrived,boolean carryFlow){
            if(ticketLevel!=null)throw new IllegalStateException("ticketed sessions require a level-owned transfer");
            var source=new SavedChunkViewSource(next.chunks(),next.slots());
            try {
                if(arrived!=null)source.restrictTo(arrived::eligible);
                var replacement=carryFlow?view.rebuildCarryingFlow(source,next.bytesPerTick()):
                        new PlayerChunkView(source,next.rate(),next.bytesPerTick());
                replacement.track(new PlayerChunkView.View(chunk(snapshot),next.radius()),snapshot.profile().body().alive());
                saved.close();view=replacement;saved=source;radius=next.radius();readBudget=next.requestsPerTick();
            } catch(RuntimeException failure) {
                source.close();throw failure;
            }
        }
        @Override public void close(){
            try{if(ticketPlaced){ticketPlaced=false;ticketLevel.leave(ticketEntity);}ticketLevel=null;if(itemUse!=null)itemUse.close();if(optionsMember!=null)optionsMember.close();if(orb!=null)orb.close();saved.close();}
            finally{
                try{if(distance!=null)distance.close();}
                finally{if(anchorLive){respawn.target().drainAnchor();anchorLive=false;}}
            }
        }
    }

    private final Host host;
    private final int inboundCount,outboundGroups;
    /** Serial receipt admission is atomic with publication in the bounded
     * per-connection inbox. Only the world owner consumes these receipts. */
    static final class GlobalIngressOrder {
        private long sequence;
        private final java.util.ArrayDeque<ConfigurationReceipt> configuration=new java.util.ArrayDeque<>();
        static final class ConfigurationReceipt {
            final long sequence;
            final Runnable work;
            boolean readReady;
            ConfigurationReceipt(long sequence,Runnable work,boolean ready){this.sequence=sequence;this.work=work;readReady=ready;}
        }
        synchronized void admitConfiguration(Runnable read,Runnable work,java.util.function.Consumer<Runnable> turns){
            var receipt=new ConfigurationReceipt(Math.incrementExact(sequence),work,read==null);
            sequence=receipt.sequence;
            configuration.addLast(receipt);
            if(read!=null)turns.accept(()->{try{read.run();}finally{receipt.readReady=true;}});
        }
        synchronized ConfigurationReceipt configurationHead(){return configuration.peekFirst();}
        synchronized int configurationSize(){return configuration.size();}
        synchronized void removeConfiguration(ConfigurationReceipt receipt){
            if(configuration.removeFirst()!=receipt)throw new IllegalStateException("configuration receipt order");
        }
        synchronized boolean admit(Exchange e,byte[] body,ReadPayload read,CountDownLatch fence,Runnable callback,
                java.util.function.Consumer<Runnable> turns,boolean validChunkAck){
            long next=Math.incrementExact(sequence);
            long epoch=validChunkAck?e.chunkAckCredits.epoch():0;
            boolean backed=epoch!=0&&e.chunkAckCredits.available();
            boolean lane=backed&&e.queuedChunkAcks<StockChunkAckCredits.MAX;
            if(!lane&&e.queuedOrdinary>=e.ordinaryIngressLimit)return false;
            var receipt=new Ingress(next,body,read,fence,epoch,lane);
            if(!e.inbound.offer(receipt))return false;
            if(lane)e.queuedChunkAcks++;else e.queuedOrdinary++;
            if(epoch!=0)e.chunkAckCredits.admitted(backed);
            sequence=next;if(read!=null){read.receipt=receipt;turns.accept(callback);}return true;
        }
        synchronized Object poll(Exchange e){
            Object value=e.inbound.poll();
            if(value instanceof Ingress receipt)removed(e,receipt);
            return value;
        }
        synchronized boolean remove(Exchange e,Ingress receipt){
            if(!e.inbound.remove(receipt))return false;
            removed(e,receipt);return true;
        }
        private void removed(Exchange e,Ingress receipt){
            if(receipt.ackLane()){if(--e.queuedChunkAcks<0)throw new IllegalStateException("chunk ACK accounting");}
            else if(--e.queuedOrdinary<0)throw new IllegalStateException("ordinary ingress accounting");
            e.chunkAckCredits.consumed(receipt.ackEpoch());
        }
        synchronized long seal(){return sequence;}
    }
    private GlobalIngressOrder globalIngress;
    void withGlobalIngressOrder(GlobalIngressOrder order){
        if(owner.get()!=null||lease.get()!=null||globalIngress!=null)throw new IllegalStateException("Play order already bound");
        globalIngress=Objects.requireNonNull(order);
    }
    private java.util.function.Consumer<Runnable> globalReadTurns;
    void withGlobalReadTurns(java.util.function.Consumer<Runnable> turns){
        if(owner.get()!=null||lease.get()!=null||globalReadTurns!=null)throw new IllegalStateException("Play read turns already bound");
        globalReadTurns=Objects.requireNonNull(turns);
    }
    private final long drainNanos;
    private final AtomicReference<Thread> owner=new AtomicReference<>();
    private final AtomicReference<Exchange> lease=new AtomicReference<>();
    private volatile boolean stopped;
    private java.util.function.Consumer<byte[]> ownerPacketObserver;
    private java.util.function.Consumer<byte[]> ownerOutputObserver;

    /** Bind before the verified transport starts. The callback runs on the Play owner. */
    private ReplayInputTape stockOpeningTape;
    private long stockOpeningConnection;
    void withStockPlayOpening(ReplayInputTape tape,long connection){
        if(owner.get()!=null||lease.get()!=null||stockOpeningTape!=null)throw new IllegalStateException("stock Play opening already started");
        stockOpeningTape=tape;stockOpeningConnection=connection;
    }
    private boolean stockOpening(Result source)throws IOException{
        if(stockOpeningTape==null)return true;
        var player=source.profile().id();
        if(stockOpeningTape.stockAuditReplay()&&stockOpeningTape.peekStockPlay(stockOpeningConnection,player,StockPlayReceipt.Kind.OPEN).isEmpty())return false;
        stockOpeningTape.stockPlay(new StockPlayReceipt(stockOpeningConnection,player,StockPlayReceipt.Kind.OPEN,new byte[0]));
        return true;
    }
    void observeOwnerPackets(java.util.function.Consumer<byte[]> observer){
        if(owner.get()!=null||lease.get()!=null||ownerPacketObserver!=null)
            throw new IllegalStateException("Play packet observer already bound or started");
        ownerPacketObserver=Objects.requireNonNull(observer);
    }
    void observeOwnerOutput(java.util.function.Consumer<byte[]> observer){
        if(owner.get()!=null||lease.get()!=null||ownerOutputObserver!=null)
            throw new IllegalStateException("Play output observer already bound or started");
        ownerOutputObserver=Objects.requireNonNull(observer);
    }
    private void observePacket(byte[] packet){
        if(ownerPacketObserver!=null)ownerPacketObserver.accept(packet.clone());
    }

    /** An opaque sink for transient swings for one live connection, not for a profile or future lease. */
    public static final class SwingViewer {
        private final WeakReference<Exchange> lease;
        private final Thread owner;
        private SwingViewer(Exchange exchange,Thread owner){this.lease=new WeakReference<>(exchange);this.owner=owner;}
        boolean offer(byte[] body){
            if(Thread.currentThread()!=owner)return false;
            var exchange=lease.get();
            if(exchange==null||!exchange.canTrack())return false;
            // A saturated recipient drops only this transient packet.
            try{exchange.emit(List.of(body));return true;}catch(IOException saturated){return false;}
        }
    }
    private static final class Exchange {
        Result authenticated; // only read/replaced on the world owner
        calcite.wire.ConfigurationPackets.ChatVisibility chatVisibility;
        final PacketChannel channel;
        final PlayRegistryResume reload;
        final ChatSetup chatSetup;
        // Ordinary hot-path frames remain raw byte[]; only a read callback carries an envelope.
        final BlockingQueue<Object> inbound;
        final GlobalIngressOrder ingressOrder;
        final int ordinaryIngressLimit;
        // Only the global ingress lock admits/consumes these two independent bounded classes.
        final StockChunkAckCredits chunkAckCredits=new StockChunkAckCredits();
        int queuedOrdinary,queuedChunkAcks;
        Object pollIngress(){return ingressOrder==null?inbound.poll():ingressOrder.poll(this);}
        boolean removeIngress(Ingress receipt){return ingressOrder==null?inbound.remove(receipt):ingressOrder.remove(this,receipt);}
        void clearChunkAckOwner(){if(ingressOrder!=null)synchronized(ingressOrder){chunkAckCredits.owner(null);}}
        void reconcileChunkAckOwner(Session s){
            if(ingressOrder!=null)synchronized(ingressOrder){
                Object selected=!reconfiguring&&canTrack()&&s.openChunkView()&&s.sharedChunkBarrier()&&s.ticketLevel!=null&&s.ticketLevel.chunkSendRate().maxBatches()>1?s.view:null;
                chunkAckCredits.owner(selected);chunkAckCredits.reconcile(s.view.unacknowledged());
            }
        }
        final java.util.concurrent.atomic.AtomicInteger pendingReads=new java.util.concurrent.atomic.AtomicInteger();
        final BlockingQueue<Output> outbound;
        final AtomicLong outboundBytes=new AtomicLong();
        final CountDownLatch done=new CountDownLatch(1);
        final AtomicReference<IOException> reported=new AtomicReference<>();
        final java.util.function.Consumer<byte[]> outputObserver;
        java.util.function.Supplier<byte[]> replayInput;
        volatile boolean eof,finished,transportLeft;
        volatile CountDownLatch phaseFence;
        // Owner-selected terminal body, not displaced by ordinary traffic. A clean server stop
        // may reserve up to 63 earlier leave bodies (64KiB each, bounded cohort capacity).
        // The writer drains previously published groups before that terminal sequence.
        volatile Terminal terminal;
        Session session;    // owner only
        TickTurn turn;      // reusable owner-local turn scratch
        PlaySignedChatAudience.Member chat;
        AuthoritativeMovement.Snapshot latest;
        ConnectionKeepAlive liveness;
        final LoginConfigurationSession.ModListReceiver mods;
        calcite.wire.ClientBrand brand;
        SwingViewer viewer;
        boolean closing, reloadRequested, reconfiguring;
        boolean canTrack(){return !eof&&!closing&&!finished&&terminal==null&&!reloadRequested&&!reconfiguring&&reported.get()==null;}
        Exchange(Result auth,PacketChannel channel,int in,int out,PlayRegistryResume reload,ChatSetup chatSetup,
                 java.util.function.Consumer<byte[]> outputObserver,GlobalIngressOrder ingressOrder){
            authenticated=auth;chatVisibility=auth.clientInformation().chatVisibility();this.channel=channel;this.reload=reload;this.chatSetup=chatSetup;
            this.outputObserver=outputObserver;mods=channel.modList();
            brand=new calcite.wire.ClientBrand(auth.clientBrand(),auth.clientBrand().isPresent());
            this.ingressOrder=ingressOrder;ordinaryIngressLimit=in;
            inbound=new ArrayBlockingQueue<>(in+(ingressOrder==null?0:StockChunkAckCredits.MAX));outbound=new ArrayBlockingQueue<>(out);
        }
        void stopInput(IOException e){
            if(e!=null)reported.compareAndSet(null,e);
            eof=true;
            var fence=phaseFence;if(fence!=null)fence.countDown();
            try{channel.stopReading();}catch(IOException close){reported.compareAndSet(null,close);}
        }
        void emit(List<byte[]> bodies)throws IOException{
            if(bodies.isEmpty())return;
            enqueue(session==null?bodies:session.saved.blockDeltas(bodies));
        }
        private void enqueue(List<byte[]> bodies)throws IOException{
            if(bodies.isEmpty())return;
            if(replayInput!=null){
                if(outputObserver!=null)for(byte[] body:bodies)outputObserver.accept(body);
                return;
            }
            long bytes=0;
            if(bodies instanceof SharedPlayPackets shared)bytes=shared.byteSize();
            else {for(byte[] p:bodies)bytes+=p.length;bodies=List.copyOf(bodies);}
            if(outboundBytes.addAndGet(bytes)>EGRESS_BYTE_LIMIT||!outbound.offer(new Output(bodies,bytes))){
                outboundBytes.addAndGet(-bytes);
                throw new IOException("Play transcript egress limit exceeded");
            }
            if(outputObserver!=null)for(byte[] body:bodies)outputObserver.accept(body);
        }
    }

    public BoundedPlayTranscript(Host host,int inboundCount,int outboundGroups,Duration drainTimeout){
        this.host=Objects.requireNonNull(host);
        if(inboundCount<1||inboundCount>128||outboundGroups<1||outboundGroups>32
                ||drainTimeout.isNegative()||drainTimeout.isZero()||drainTimeout.compareTo(Duration.ofSeconds(30))>0)
            throw new IllegalArgumentException("invalid bounded transcript limits");
        this.inboundCount=inboundCount;this.outboundGroups=outboundGroups;drainNanos=drainTimeout.toNanos();
    }
    public boolean connected(){return lease.get()!=null;}

    /** Install a transport-free exchange for a private offline replay only. */
    void startReplay(Result admission,java.util.function.Supplier<byte[]> input){
        bindOwner();Objects.requireNonNull(input);
        var sink=new PacketChannel(){
            @Override public byte[] receive(){throw new UnsupportedOperationException();}
            @Override public void send(byte[] body){}
            @Override public void stopReading(){}
        };
        var exchange=new Exchange(Objects.requireNonNull(admission),sink,inboundCount,outboundGroups,null,null,
                ownerOutputObserver,null);
        exchange.replayInput=input;
        if(stopped||!lease.compareAndSet(null,exchange))throw new IllegalStateException("Play replay already started");
    }

    private Exchange activePreparedPlay(){
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("prepared Play time is owner only");
        var e=lease.get();
        return e!=null&&e.session!=null&&e.canTrack()&&e.session.awaitingRealmAck<0?e:null;
    }

    boolean hasActivePreparedPlay(){return activePreparedPlay()!=null;}
    boolean residentShift(){
        var e=activePreparedPlay();
        return e!=null&&e.session.motion.onFootInput().map(PlayMotionBinding.OnFootInput::shift).orElse(false);
    }

    // A placed player stays on the tab list while changing dimension or returning to Configuration.
    java.util.OptionalInt listedLatency(){
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("player list is owner only");
        var e=lease.get();
        return e==null||e.session==null||e.liveness==null||e.finished||e.eof||e.closing
                ?java.util.OptionalInt.empty():java.util.OptionalInt.of(e.liveness.latencyMillis());
    }


    void emitPreparedWorldAge(byte[] body)throws IOException{
        var e=activePreparedPlay();
        if(e!=null)e.emit(List.of(body));
    }

    boolean takeTicketRespawnRequest(){
        var e=activePreparedPlay();if(e==null)return false;
        boolean requested=e.session.ticketRespawnRequested;e.session.ticketRespawnRequested=false;return requested;
    }
    void tickPreparedDeath(int deathTime,Runnable removalEvent){
        var e=activePreparedPlay();
        if(e!=null&&e.session.sharedChunkBarrier())e.session.tickTicketedDeath(deathTime,removalEvent);
    }

    long selectorEntryOrder(){
        var e=activePreparedPlay();
        return e==null?0:e.session.selectorEntryOrder();
    }

    boolean preparedEntityInLevel(){
        var e=activePreparedPlay();
        return e!=null&&e.session.entityInLevel();
    }

    boolean wantsPreparedWorldPackets(){
        var e=activePreparedPlay();
        return e!=null&&e.session.wantsLiveWorldPackets();
    }

    /** Commit a prepared ticketed respawn on the same connection and entity ID. */
    @FunctionalInterface interface RespawnCommit {void finish(List<byte[]> packets)throws IOException;}

    boolean respawnTicketed(TicketedStockLevel target,AuthoritativeMovement.World collision,String dimension,
            calcite.game.Vec3 position,AuthoritativeMovement.Angles facing,List<byte[]> packets)throws IOException {
        return respawnTicketed(target,collision,dimension,position,facing,packets,null);
    }
    boolean respawnTicketed(TicketedStockLevel target,AuthoritativeMovement.World collision,String dimension,
            calcite.game.Vec3 position,AuthoritativeMovement.Angles facing,List<byte[]> packets,
            RespawnCommit commit)throws IOException {
        var e=activePreparedPlay();if(e==null)return false;
        var s=e.session;var before=s.motion.snapshot();
        if(s.ticketLevel==null||s.realm==null||before.profile().body().alive()
                ||!before.profile().posture().waitingForRespawn())return false;
        int id=s.motion.nextTeleportId();
        var source=target.view();
        try{
            // A completed respawn can remove the old body before its usual twentieth tick.
            if(s.sharedChunkBarrier())s.retireTicketedDeathView();
            var teleport=s.motion.respawn(collision,position,facing);
            if(teleport.id()!=id)throw new IllegalStateException("respawn teleport changed");
            e.latest=s.motion.snapshot();
            s.saved.carryAudit(source,dimension);
            s.carryTicketedView(target,source,e.latest,s.radius,s.readBudget,PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            s.realm=s.realm.arrive(dimension);
            e.clearChunkAckOwner();s.beginRealmWait(id,true);
            s.ticketRespawnRequested=false;
            if(s.punch!=null)s.punch.reset();
            // The old body accepted its replacement and the new saved realm
            // is attached. Only an admitted current-rule scalar owner may
            // commit its inventory/vitals at this cut before publication.
            if(commit!=null)commit.finish(packets);
            e.emit(packets);return true;
        }catch(IOException|RuntimeException failure){source.close();throw failure;}
    }

    private static boolean isStockDrop(byte[] body)throws ProtocolException {
        int action=calcite.wire.PlayBlockActionPackets.readAction(body).action();
        return action==calcite.game.PlayerDigging.Action.DROP_ALL_ITEMS.ordinal()
                ||action==calcite.game.PlayerDigging.Action.DROP_ITEM.ordinal();
    }

    PlayerChunkView.View locatorView(){
        var e=activePreparedPlay();return e==null?null:e.session.view.layout().orElse(null);
    }

    int preparedViewRadius(){
        var e=activePreparedPlay();
        return e==null?-1:e.session.radius;
    }

    boolean preparedViewContains(ChunkPos chunk){
        var e=activePreparedPlay();
        return e!=null&&e.session.view.sent(chunk);
    }

    /** Same already placed peer and existing sent FULL support. Cross-column
     * tickets move only on its accepted ordinary client acknowledgement. */
    boolean localStockRelativeMove(calcite.game.Vec3 by,calcite.game.BlockRaycast.Border border,
                                   java.util.function.Predicate<calcite.game.Aabb> peers){
        var e=activePreparedPlay();
        if(e==null)return false;
        var s=e.session;
        if(s.stockOwner==null||!s.sharedChunkBarrier()||!s.openChunkView()||!s.stockOwner.cleanForTransfer()
                ||s.stockOwner.tableOpen()||s.liveDigging==null||!s.liveDigging.idleForLocalRelativeMove()
                ||s.itemUse==null||!s.itemUse.idleForLocalRelativeMove())return false;
        var now=s.motion.snapshot();var placed=s.view.layout().orElse(null);
        if(placed==null||!s.view.sent(placed.center())||s.localRelativeAwaitingTicket
                ||!s.ticketLevel.ownsLocalRelativeStart(s.ticketEntity,now))return false;
        var prepared=StockLocalRelativeMove.prepare(now,by,placed.center(),s.ticketLevel,s.view::sent,border,peers);
        if(prepared.isEmpty())return false;
        var correction=s.motion.localRelativeHeld(prepared.orElseThrow());
        e.latest=s.motion.snapshot();
        if(!chunk(e.latest).equals(placed.center()))s.localRelativeAwaitingTicket=true;
        s.updateTicketedLocation(e.latest);
        try{e.emit(List.of(PlayMotionBinding.encodeTeleport(correction)));return true;}
        catch(IOException failed){e.stopInput(failed);return false;}
    }

    /** Existing stock Play only; the sender retains its real delivery
     * membership and no additional ticket or raw packet may be requested. */
    boolean queueStockChunkResends(List<ChunkPos> keys){
        var e=activePreparedPlay();
        if(e==null||e.session.stockOwner==null||!e.session.sharedChunkBarrier()
                ||!e.session.wantsLiveWorldPackets()||!e.session.openChunkView())return false;
        var admitted=e.session.view.requestResends(keys,chunk(e.latest));
        if(admitted==PlayerChunkView.ResendAdmission.WHOLE_VIEW){
            try{
                var inventory=new ArrayList<byte[]>();
                e.session.stockOwner.resendCurrentInventory(inventory::add);
                e.emit(inventory);
            }catch(IOException failure){e.stopInput(failure);return false;}
        }
        return admitted!=PlayerChunkView.ResendAdmission.REFUSED;
    }

    boolean preparedLightBorder(ChunkPos chunk) {
        var e=activePreparedPlay();
        return e!=null&&e.session.view.onTrackedBorder(chunk);
    }

    boolean preparedPeerInRange(double x,double z){
        var e=activePreparedPlay();
        if(e==null)return false;
        var position=e.session.motion.snapshot().position();
        double dx=position.x()-x,dz=position.z()-z;
        int range=Math.min(32,e.session.radius)*16;
        return dx*dx+dz*dz<=range*range&&e.session.view.sent(ChunkPos.containing(x,z));
    }

    /** A failed recipient never fails the source player or the shared world turn. */
    /** Unlike entity tracking, a payload in play does not wait for a dimension teleport ACK. */
    void emitPluginPayload(calcite.wire.ConfigurationPackets.CustomPayload payload){
        bindOwner();
        var e=lease.get();if(e==null||e.session==null||!e.canTrack())return;
        try{e.emit(List.of(calcite.wire.ConfigurationPackets.writeCustomPayload(PLAY,PacketRegistry.Direction.CLIENTBOUND,payload.channel(),payload.bytes())));}
        catch(IOException failed){e.stopInput(failed);}
    }

    boolean emitPreparedPeer(List<byte[]> bodies){
        var e=activePreparedPlay();
        if(e==null)return false;
        try{e.emit(bodies);return true;}
        catch(IOException saturated){e.stopInput(saturated);return false;}
    }

    boolean requestsTickTime() {
        var e=activePreparedPlay();
        return e!=null&&e.session.tickTimeRequested;
    }

    boolean emitPreparedSystemChat(List<byte[]> group) {
        var e=activePreparedPlay();
        return e!=null&&e.chatVisibility!=calcite.wire.ConfigurationPackets.ChatVisibility.HIDDEN&&emitPreparedPeer(group);
    }

    private static final int SYSTEM_CHAT=PacketRegistry.id(PLAY,PacketRegistry.Direction.CLIENTBOUND,"system_chat");
    private static void commandReplies(Exchange e,Optional<List<byte[]>> reply,TickOutput out)throws IOException {
        boolean hidden=e.chatVisibility==calcite.wire.ConfigurationPackets.ChatVisibility.HIDDEN;
        if(reply.isEmpty()){
            if(!hidden)out.add(new calcite.wire.PlayChatPresentation.SystemMessage(
                    new calcite.wire.TranslatableText("command.unknown.command").toNbt(),false).encode());
            return;
        }
        for(byte[] body:reply.orElseThrow()){
            if(hidden&&new PacketReader(body).varInt()==SYSTEM_CHAT&&!calcite.wire.PlayChatPresentation.decodeSystem(body).overlay())continue;
            out.add(body);
        }
    }

    private static Optional<String> preprocessCommand(PreparedWorldPlay.PeerCommand owner,String original)throws IOException {
        var edited=owner.preprocess(original);
        if(edited.isEmpty())return edited;
        String text=edited.orElseThrow();
        if(!text.equals(original)&&(text.trim().isEmpty()||text.length()>32767||
                text.chars().anyMatch(c->c<32||c==127||c==167)))return Optional.empty();
        return edited;
    }

    /** Only the current owner may resolve an expressly chosen tracking recipient. */
    public Optional<SwingViewer> swingViewer(){
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("Play swing viewer is owner only");
        var e=lease.get();
        return e!=null&&e.canTrack()?Optional.ofNullable(e.viewer):Optional.empty();
    }

    /** Request the verifier-bound reload on the active owner; arbitrary clients cannot initiate it. */
    boolean registryInFlight(){var e=lease.get();return e!=null&&!e.finished&&!e.eof&&!e.closing&&(e.reloadRequested||e.reconfiguring);}
    boolean canRequestRegistryReload(){
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("registry reload is owner only");
        var e=lease.get();
        if(e==null||!e.canTrack()||e.session==null||e.session.awaitingRealmAck>=0||e.session.vitals!=null||
                e.session.localEdit!=null||e.session.preparedOrdinaryOrb!=null||e.reload==null||
                e.reload.machine().phase()!=RegistryReconfiguration.Phase.NEW&&
                        !(e.session.ticketLevel!=null&&e.reload.world() instanceof PlayRegistryResume.TicketedWorld
                                &&e.reload.machine().canRearmSameStock(e.authenticated)))return false;
        if(e.session.ticketLevel!=null){
            var s=e.session;var snapshot=s.motion.snapshot();
            if(!(e.reload.world() instanceof PlayRegistryResume.TicketedWorld)||!e.reload.machine().preservesSavedVanilla(e.authenticated)
                    ||!s.ticketPlaced||s.ticketEntity!=e.reload.entityId()||!s.ticketLevel.owns(s.saved)
                    ||s.stockOwner==null||!s.stockOwner.scalarClosedInventory()||!snapshot.loaded()||snapshot.awaitingTeleport()
                    ||!snapshot.profile().body().alive()||snapshot.profile().posture().changingDimension()||snapshot.profile().posture().riding()
                    ||snapshot.profile().posture().sleeping()||e.chatSetup!=null||s.optionsSetup!=null)return false;
        }
        if(e.session.distance!=null&&e.session.inventory!=null)return false; // Fixed saved inventory has no replacement-view proof.
        if(e.session.distance!=null&&!e.session.distance.mayResume(e.authenticated,e.reload,e.session.motion.snapshot()))return false;
        return true;
    }
    public boolean requestRegistryReload(){
        if(!canRequestRegistryReload())return false;
        var e=lease.get();
        if(e.reload.machine().phase()==RegistryReconfiguration.Phase.COMPLETE)e.reload.machine().rearmSameStock(e.authenticated);
        e.reloadRequested=true;return true;
    }

    /** Snapshot of the world owner's explicitly selected realm, not a client's reported location. */
    public Optional<PlaySavedRealmTransfer.Anchor> currentSavedRealm(){
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("saved realm is owner only");
        var e=lease.get();
        return e==null||e.session==null?Optional.empty():Optional.ofNullable(e.session.realm);
    }

    /** Execute a host-authorized transfer at the coordinator barrier. No wire packet can initiate it. */
    public boolean transferSavedRealm(PlaySavedRealmTransfer requested)throws IOException {
        return transferRealm(requested,null,null);
    }

    /** Transfer between two shared ticket owners using the destination's live collision and view. */
    boolean transferTicketedRealm(PlaySavedRealmTransfer requested,TicketedStockLevel target,
                                  calcite.game.AuthoritativeMovement.World collision)throws IOException {
        return transferRealm(requested,Objects.requireNonNull(target),Objects.requireNonNull(collision));
    }

    void replaceTicketedBlocks(LiveBlockUseIngress blocks,LiveDiggingIngress digging) {
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("block input belongs to the world owner");
        var e=lease.get();
        if(e==null||e.session==null||e.session.ticketLevel==null)throw new IllegalStateException("ticketed Play is unavailable");
        if(e.session.liveDigging!=null)e.session.liveDigging.releaseAcknowledgement();
        if(e.session.blockUse!=null)blocks.inheritAcknowledgement(e.session.blockUse);
        e.session.blockUse=Objects.requireNonNull(blocks);
        e.session.liveDigging=Objects.requireNonNull(digging);
    }

    private boolean transferRealm(PlaySavedRealmTransfer requested,TicketedStockLevel target,
                                  calcite.game.AuthoritativeMovement.World collision)throws IOException {
        if(Thread.currentThread()!=owner.get())throw new IllegalStateException("saved realm transfer is owner only");
        Objects.requireNonNull(requested);
        var e=lease.get();
        if(e==null||!e.canTrack()||e.session==null||e.session.realm==null||
                (e.session.inventory!=null&&e.session.stockOwner==null)||
                e.session.vitals!=null||e.session.localEdit!=null||e.session.optionsSetup!=null||
                e.session.preparedOrdinaryOrb!=null||e.session.awaitingRealmAck>=0)return false;
        var s=e.session;var current=s.motion.snapshot();
          if(s.stockOwner!=null&&!s.stockOwner.cleanForTransfer())return false;
        if((s.ticketLevel!=null)!=(target!=null)||target!=null&&target==s.ticketLevel)return false;
        var prior=current.profile().abilities();var onto=requested.actor().abilities();var posture=current.profile().posture();
        if(!current.loaded()||current.awaitingTeleport()||!current.profile().body().alive()||
                posture.changingDimension()||posture.riding()||posture.sleeping()||posture.credits()||posture.waitingForRespawn()||
                !current.profile().mode().name().equals(requested.actor().mode().name())||
                prior.flying()!=onto.flying()||prior.mayFly()!=onto.mayFly()||prior.flyingSpeed()!=onto.flyingSpeed())return false;
        int nextId=s.motion.nextTeleportId();
        var output=requested.plan(e.authenticated,s.realm,nextId);
        // Precompute packets and validate identity before claiming any destination state.
        var nextView=requested.landing().view(requested.viewRadius());
        var nextRealm=s.realm.arrive(requested.landing().dimension());
        if((s.distance==null)!=(requested.targetDistance()==null))
            throw new ProtocolException("distance-enabled transfer needs both checked realm graphs");
        var arrived=s.distance==null?null:requested.targetDistance().arrival(s.distance,e.authenticated,requested,nextRealm);
        try {
            var teleport=s.motion.changeRealm(target==null?requested.landing().collision():collision,
                    requested.landing().position(),requested.facing());
            if(teleport.id()!=nextId)throw new IllegalStateException("saved realm teleport ID changed");
            e.latest=s.motion.snapshot();
            if(target==null)s.reenter(nextView,e.latest,arrived);
            else {
                var source=target.view();
                try {
                    s.saved.carryAudit(source,requested.landing().dimension());
                    s.carryTicketedView(target,source,e.latest,nextView.radius(),nextView.requestsPerTick(),nextView.bytesPerTick());
                }catch(RuntimeException failed){source.close();throw failed;}
            }
            if(arrived!=null){
                s.distance.close();s.distance=arrived;
                s.distance.enter(e.latest);
            }
            s.realm=nextRealm;
            e.clearChunkAckOwner();s.beginRealmWait(nextId,target!=null);
            var packets=s.stockOwner==null?output.packets():output.packetsWithLiveContent(s.inventory.cleanRealmContent());
            e.emit(packets);
            return true;
        }catch(IOException|RuntimeException failed){
            if(arrived!=null&&s.distance!=arrived)arrived.close();
            var io=failed instanceof IOException f?f:new IOException("could not publish saved realm transfer",failed);
            e.stopInput(io);finish(e,CloseReason.OWNER_FAILURE);throw io;
        }
    }

    /** Network-reader thread entry point, with an independent bounded writer. */
    public void run(Result authenticated,PacketChannel channel)throws IOException {
        run(authenticated,channel,null);
    }

    /** The optional machine must have been bound by this connection's verified reader before handing it off. */
    public void run(Result authenticated,PacketChannel channel,PlayRegistryResume reload)throws IOException {
        run(authenticated,channel,reload,null);
    }

    /** Binds only the signed adapter minted by this exact secure, authenticated Play conversation. */
    public void runWithSignedChat(Result authenticated,PacketChannel channel,AuthenticatedPlayChat adapter,
                                  PlaySignedChatAudience audience)throws IOException{
        if(!Objects.requireNonNull(adapter).boundToSecureConversation(authenticated))
            throw new ProtocolException("signed chat adapter belongs to another or nonsecure conversation");
        run(authenticated,channel,null,new ChatSetup(adapter,Objects.requireNonNull(audience)));
    }

    /** Direct prepared peers use the same stable Play reader as other admitted peers. */
    void runWithPreparedLatency(VerifiedFinish finish,PacketChannel channel)throws IOException {
        run(Objects.requireNonNull(finish).result(),channel,null,null);
    }

    private void run(Result authenticated,PacketChannel channel,PlayRegistryResume reload,ChatSetup chatSetup)throws IOException {
        if(Thread.currentThread()==owner.get())throw new IllegalStateException("world owner cannot run socket I/O");
        var e=new Exchange(Objects.requireNonNull(authenticated),Objects.requireNonNull(channel),inboundCount,outboundGroups,reload,chatSetup,
                packet->{if(Thread.currentThread()==owner.get()&&ownerOutputObserver!=null)ownerOutputObserver.accept(packet.clone());},globalIngress);
        if(stopped||!lease.compareAndSet(null,e))throw new IOException("Play transcript already stopped or occupied");
        if(stopped){lease.compareAndSet(e,null);throw new IOException("Play transcript stopped");}
        Thread writer=Thread.ofVirtual().name("calcite-play-transcript-writer").start(()->send(e));
        try{
            try{
                while(!e.eof){
                    byte[] p=channel.receive();
                    if(p==null||e.eof||e.finished||e.terminal!=null)break;
                    if(p.length==0)throw new ProtocolException("empty Play transcript packet");
                    if(p.length>PACKET_LIMIT){
                        if(e.reload!=null||p.length>65545||new PacketReader(p).varInt()!=CUSTOM_PAYLOAD)
                            throw new ProtocolException("Play transcript ingress limit exceeded");
                        // Only a valid common payload can exceed the ordinary packet budget.
                        e.mods.readPayload(PLAY,p);
                    }
                    CountDownLatch fence;
                    // The phase used to classify a receipt and the admission
                    // itself are linearized against StartConfiguration.
                    if(globalIngress!=null&&e.reload!=null)synchronized(globalIngress){fence=admitFrame(e,p);}
                    else fence=admitFrame(e,p);
                    if(fence!=null){
                        if(!fence.await(drainNanos,TimeUnit.NANOSECONDS))throw new IOException("registry phase acknowledgement not drained by owner");
                        e.phaseFence=null;
                    }
                }
            }catch(IOException io){
                if(!e.eof)e.reported.compareAndSet(null,io);
            }finally{e.eof=true;}
            if(!e.done.await(drainNanos,TimeUnit.NANOSECONDS))throw new IOException("world owner did not drain Play transcript");
            if(!writer.join(Duration.ofNanos(drainNanos)))throw new IOException("Play transcript writer did not drain");
            if(e.reported.get()!=null)throw e.reported.get();
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            var io=new InterruptedIOException("Play transcript connection interrupted");io.initCause(interrupted);throw io;
        }finally{
            // Leave an undrained owner exchange visible until the owner can dispose its state.
            e.transportLeft=true;
            if(e.finished)lease.compareAndSet(e,null);
            else e.stopInput(new IOException("Play transcript abandoned before owner drain"));
            if(writer.isAlive())writer.interrupt();
        }
    }
    private CountDownLatch admitFrame(Exchange e,byte[] p)throws IOException{
        boolean globallyOrdered=globalIngress!=null;
        var phase=e.reload==null?RegistryReconfiguration.Phase.NEW:e.reload.machine().phase();
        boolean stable=e.reload==null||globallyOrdered&&playPhase(phase);
        boolean configuring=globallyOrdered&&e.reload!=null&&configPhase(phase);
        int id=stable||configuring?new PacketReader(p).varInt():-1;
        if(stable&&(id==LATENCY||id==PONG)){
            if(e.reload==null){
                if(id==LATENCY)e.enqueue(List.of(latencyPong(p)));
                else ConnectionPackets.readPing(PLAY,PacketRegistry.Direction.SERVERBOUND,p);
                return null;
            }
            // The hot sender's transition uses this same cut; a
            // stale Play latency reply must not follow StartConfiguration.
            synchronized(globalIngress){
                if(playPhase(e.reload.machine().phase())){
                    if(id==LATENCY)e.enqueue(List.of(latencyPong(p)));
                    else ConnectionPackets.readPing(PLAY,PacketRegistry.Direction.SERVERBOUND,p);
                    return null;
                }
            }
        }
        // Phase interpretation is permitted only after the previous
        // switch ACK was committed by the original verified owner.
        byte[] body=p.clone();
        ReadPayload read=null;
        if(globallyOrdered&&globalReadTurns!=null&&e.chatSetup!=null&&stable&&id!=CHAT_SESSION&&
                (AuthenticatedPlayChat.supportsPacketId(id)||AuthenticatedPlayChat.supportsCommandPacketId(id)))
            read=new ReadPayload(body,id);
        else if(globalReadTurns!=null&&(stable&&id==CUSTOM_PAYLOAD||configuring&&id==CONFIG_CUSTOM_PAYLOAD)){
            try{
                var inboundPhase=configuring?MinecraftProtocol.State.CONFIGURATION:PLAY;
                var payload=e.mods.readPayload(inboundPhase,p);
                boolean ready=calcite.wire.ClientDebugDiagnostics.callbackReady(payload);
                if(ready||globallyOrdered)read=new ReadPayload(payload,inboundPhase,ready);
            }catch(ProtocolException deferred){/* original owner handles the rejection */}
        }
        CountDownLatch fence=globallyOrdered&&e.reload!=null&&phaseAcknowledgement(phase,p)?new CountDownLatch(1):null;
        if(fence!=null)e.phaseFence=fence;
        if(read!=null)e.pendingReads.incrementAndGet();
        var pending=read;
        Runnable callback=read==null?null:()->readPayloadTurn(e,pending);
        boolean validChunkAck=false;
        if(globallyOrdered&&stable&&id==CHUNK_ACK)
            try{calcite.wire.PlayWorldPackets.readBatchAcknowledged(body);validChunkAck=true;}catch(ProtocolException rejected){/* ordinary owner rejects malformed frame */}
        if(!(globallyOrdered?globalIngress.admit(e,body,read,fence,callback,globalReadTurns,validChunkAck):e.inbound.offer(read==null?body:new Ingress(0,body,read,null,0,false)))){
            if(read!=null)e.pendingReads.decrementAndGet();
            throw new ProtocolException("Play transcript ingress limit exceeded");
        }
        if(read!=null&&!globallyOrdered)globalReadTurns.accept(callback);
        return fence;
    }
    private static boolean phaseAcknowledgement(RegistryReconfiguration.Phase phase,byte[] packet){
        if(packet.length>5)return false;
        try{
            if(phase==RegistryReconfiguration.Phase.WAIT_PLAY_ACK)RegistryReconfiguration.readAck(packet);
            else if(configPhase(phase))ConfigurationPackets.readAcceptedFinish(packet);
            else return false;
            return true;
        }catch(ProtocolException rejected){return false;}
    }
    private static boolean playPhase(RegistryReconfiguration.Phase phase){
        return phase==RegistryReconfiguration.Phase.NEW||phase==RegistryReconfiguration.Phase.COMPLETE;
    }
    private static boolean configPhase(RegistryReconfiguration.Phase phase){
        return phase==RegistryReconfiguration.Phase.SYNCHRONIZING||phase==RegistryReconfiguration.Phase.WAIT_CONFIGURATION_ACK;
    }
    /** Invoke only the same bound callback on the global owner before
     * scheduled gameplay. Keep About acceptance at its original queue slot. */
    private void readPayloadTurn(Exchange e,ReadPayload read){
        if(Thread.currentThread()!=owner.get()&&owner.get()!=null)
            throw new IllegalStateException("Play read callback is world-owner only");
        if(e.finished||e.terminal!=null||e.reported.get()!=null||lease.get()!=e){completeRead(e,read);return;}
        if(e.session==null){
            // Opening the verified session occurs at its normal owner cut.
            // There is only one pending receipt per bounded ingress slot.
            globalReadTurns.accept(()->readPayloadTurn(e,read));return;
        }
        try{
            boolean configuring=read.phase==MinecraftProtocol.State.CONFIGURATION;
            if(e.reload!=null&&(configuring?!configPhase(e.reload.machine().phase()):!playPhase(e.reload.machine().phase())))return;
            if(read.chatBody!=null){
                if(e.chat==null||AuthenticatedPlayChat.supportsCommandPacketId(read.chatId)&&e.session.peerCommand==null)return;
                var output=new TickOutput();
                if(handleAuthenticatedChat(e,e.session,read.chatId,read.chatBody,output))e.emit(output.bodies);
                read.handled=true;return;
            }
            var callbacks=configuring?e.session.configurationChannels:e.session.playChannels;
            if(callbacks!=null&&read.callbackAllowed){
                var outbound=new ArrayList<byte[]>();
                for(var send:callbacks.received(read.payload.channel(),read.payload.bytes()))
                    outbound.add(calcite.wire.ConfigurationPackets.writeCustomPayload(read.phase,PacketRegistry.Direction.CLIENTBOUND,send.channel(),send.bytes()));
                if(configuring)e.enqueue(outbound);else e.emit(outbound);
                read.handled=true;
            }
            // Native schedule_about drops all other channels once their read
            // hook has run. They retain bounded admission until this turn,
            // then no longer consume scheduled gameplay slots.
            if(globalIngress!=null&&!read.about()&&read.receipt!=null){
                if(configuring)e.reload.machine().consumedReadPayload(read.payload);
                if(!e.removeIngress(read.receipt))throw new IllegalStateException("generic read receipt was not retained");
            }
        }catch(IOException failure){read.failure=failure;}
        catch(RuntimeException failure){read.failure=new IOException("Play registered payload callback failed",failure);}
        finally{completeRead(e,read);}
    }
    private static void completeRead(Exchange e,ReadPayload read){
        read.ready=true;e.pendingReads.decrementAndGet();
    }
    private static byte[] latencyPong(byte[] packet)throws ProtocolException {
        long token=ConnectionPackets.readLatency(PacketRegistry.Direction.SERVERBOUND,packet);
        return ConnectionPackets.latency(PacketRegistry.Direction.CLIENTBOUND,token);
    }
    private static void validateCookieBody(PacketReader reader)throws ProtocolException {
        // The packet ID differs by state but the resource key and optional byte array do not.
        var configBody=new PacketWriter().varInt(CONFIG_COOKIE_REPLY).raw(reader.rest(PACKET_LIMIT)).toByteArray();
        ConfigurationPackets.readCookieReply(configBody);
    }

    private void send(Exchange e){
        try{
            while((!e.finished&&e.terminal==null)||!e.outbound.isEmpty()){
                var group=e.outbound.poll(20,TimeUnit.MILLISECONDS);
                if(group!=null)try{
                    if(group.bodies instanceof SharedPlayPackets shared)e.channel.sendShared(shared);
                    else for(byte[] p:group.bodies)e.channel.send(p);
                }
                finally{e.outboundBytes.addAndGet(-group.bytes);}
            }
            var terminal=e.terminal;
            if(terminal!=null){
                for(byte[] preceding:terminal.preceding())e.channel.send(preceding);
                e.channel.send(terminal.body());
            }
        }catch(IOException io){e.stopInput(io);}
        catch(InterruptedException stop){Thread.currentThread().interrupt();}
    }

    private void bindOwner(){
        Thread t=Thread.currentThread();if(!owner.compareAndSet(null,t)&&owner.get()!=t)
            throw new IllegalStateException("Play transcript owner thread changed");
    }
    public void tick(long now){
        var turn=beginTick(now,Long.MAX_VALUE);
        while(drainOne(turn)){}
        endTick(turn);
    }

    /** One authoritative tick; time is recorded monotonic milliseconds. */
    TickTurn beginTick(long now,long cut){
        bindOwner();var e=lease.get();if(e==null||e.finished)return null;
        // Original close marks/rejects input this turn. Its next connection pass removes the player.
        if(e.terminal!=null){finish(e,e.terminal.reason());return null;}
        if(e.reported.get()!=null){
            finish(e,e.reported.get() instanceof ProtocolException?CloseReason.REJECTED_PACKET:CloseReason.TRANSPORT_FAILURE);
            return null;
        }
        try{
            if(e.session==null){
                if(e.eof&&e.inbound.isEmpty()){finish(e,CloseReason.PEER_EOF);return null;}
                if(!stockOpening(e.authenticated))return null;
                e.session=Objects.requireNonNull(host.open(e.authenticated));
                if(e.session.ordinaryHelp!=null&&(!e.session.ordinaryHelp.matches(e.authenticated)||e.reload!=null||e.chatSetup!=null))
                    throw new ProtocolException("ordinary help requires the same authenticated prepared exchange");
                if(e.session.savedRecipes!=null&&(!e.session.savedRecipes.matches(e.authenticated)||e.reload!=null&&!(e.reload.world() instanceof PlayRegistryResume.TicketedWorld&&e.session.savedRecipes.ticketed())))
                    throw new ProtocolException("saved recipes require the same stable authenticated exchange");
                e.latest=e.session.initial;
                if(e.session.preparedOrdinaryOrb!=null){
                    if(e.reload!=null||e.chatSetup!=null)throw new ProtocolException("saved orb requires its fixed prepared listener");
                    e.session.preparedOrdinaryOrb.verifyTrackingPeer(e.authenticated);
                }
                if(e.session.distance!=null)e.session.distance.enterInitial(e.latest,e.session.realm);
                e.viewer=new SwingViewer(e,Thread.currentThread());
                e.liveness=new ConnectionKeepAlive(now,e.authenticated.latencyMillis());
                // Capture and send the current committed board exactly once,
                // before any input, chunk publication or peer deltas.
                var scoreboardInitial=e.session.takeScoreboardJoin();
                if(!scoreboardInitial.isEmpty())e.emit(scoreboardInitial);
                // The pre-chunk tail already emitted the initial center field.
                e.session.view.track(new PlayerChunkView.View(chunk(e.session.initial),e.session.radius),e.session.initial.profile().body().alive());
                installClientOptions(e);
                installSignedChat(e);
                announcePlayChannels(e);
            }
            if(e.reloadRequested||e.reconfiguring){
                if(globalIngress==null){registryTick(e,now);return null;}
                boolean began=registryBegin(e,now);
                if(e.turn==null)e.turn=new TickTurn(e);
                return e.turn.resetRegistry(e.session,now,began&&readsComplete(e,cut));
            }
            var s=e.session;
            if(s.awaitingRealmAck>=0){
                if(s.realmAckBegan==Long.MIN_VALUE)s.realmAckBegan=now;
                else if(now-s.realmAckBegan>=ConnectionKeepAlive.PERIOD_MILLIS)throw new ProtocolException("saved realm teleport acknowledgement timed out");
            }
            // Native level tracking precedes the connection's doTick and is not a client ACK.
            if(s.preparedRegenerationTracker!=null&&e.canTrack()&&s.preparedRegenerationTracker.getAsBoolean()){
                var metadata=s.vitals.trackPreparedRegeneration();
                if(metadata.isPresent())e.emit(List.of(metadata.orElseThrow()));
            }
            var outputs=new TickOutput();s.motion.beginOwnerTick();
            if(e.chat!=null)e.chat.tick();
            if(s.liveDigging!=null)s.liveDigging.beginTick();
            if(s.blockUse!=null)s.blockUse.beginTick(outputs::add);
            if(s.digging!=null)s.digging.beginNetworkTick(outputs::add,s.view::sent);
            if(s.itemUse!=null)s.itemUse.beginTick(outputs::add);
            if(s.localEdit!=null)s.localEdit.beginPlayback(outputs::add,s.view::sent);
            if(e.turn==null)e.turn=new TickTurn(e);
            return e.turn.reset(s,outputs,now,readsComplete(e,cut));
        }catch(IOException|RuntimeException failed){
            playbackFailure(e,failed);return null;
        }
    }

    private boolean readsComplete(Exchange e,long cut){
        if(e.pendingReads.get()==0)return true;
        if(globalIngress==null)return false;
        for(var queued:e.inbound)if(queued instanceof Ingress in&&in.sequence()<=cut&&in.read()!=null&&!in.read().ready)return false;
        return true;
    }
    static final class TickTurn {
        private final Exchange e;
        private Session s;
        private TickOutput outputs;
        private long now;
        private boolean readCutComplete;
        private int consumed,ackConsumed;
        void consume(Object frame){if(frame instanceof Ingress in&&in.ackLane())ackConsumed++;else consumed++;}
        private boolean terminated,registry;
        TickTurn(Exchange e){this.e=e;}
        TickTurn reset(Session s,TickOutput outputs,long now,boolean readCutComplete){
            this.s=s;this.outputs=outputs;this.now=now;this.readCutComplete=readCutComplete;consumed=0;ackConsumed=0;terminated=false;registry=false;return this;
        }
        TickTurn resetRegistry(Session s,long now,boolean readCutComplete){
            reset(s,null,now,readCutComplete);registry=true;return this;
        }
        long headSequence(){
            if(terminated||e.finished||e.terminal!=null)return Long.MAX_VALUE;
            return e.inbound.peek() instanceof Ingress frame?frame.sequence():Long.MAX_VALUE;
        }
    }
    boolean canDrain(TickTurn t){
        if(t==null||t.terminated||!t.readCutComplete)return false;
        var first=t.e.inbound.peek();
        if(first instanceof Ingress in&&in.ackLane()){if(t.ackConsumed>=StockChunkAckCredits.MAX)return false;}
        else if(t.consumed>=inboundCount)return false;
        return !(first instanceof Ingress in)||in.read()==null||in.read().ready;
    }
    boolean drainOne(TickTurn t){
        if(!canDrain(t))return false;
        var e=t.e;var s=t.s;var outputs=t.outputs;long now=t.now;
        if(t.registry){
            var in=(Ingress)e.pollIngress();if(in==null)return false;
            t.consume(in);
            try{
                if(in.read()!=null&&in.read().failure!=null)throw in.read().failure;
                if(in.read()!=null&&in.read().phase==PLAY&&in.read().about()){
                    // Queued About was already decoded/read before transition;
                    // its state belongs to the fresh epoch, unlike old gameplay.
                    observePacket(in.body());
                    var machine=e.reload.machine();
                    if(!publishReloadStep(e,machine,machine.queuedAbout(in.read().payload))){t.terminated=true;return false;}
                }else if(!registryReceive(e,in.body(),now)){t.terminated=true;return false;}
                return true;
            }catch(IOException|RuntimeException failure){t.terminated=true;playbackFailure(e,failure);return false;}
            finally{if(in.phaseFence()!=null)in.phaseFence().countDown();}
        }
        try{
                var queued=e.inbound.peek();
                Ingress callback=queued instanceof Ingress ingress?ingress:null;
                if(callback!=null&&callback.read()!=null&&!callback.read().ready)return false;
                if(queued!=null)e.pollIngress();
                byte[] packet=callback==null?(byte[])queued:callback.body();
                if(packet==null&&e.replayInput!=null)packet=e.replayInput.get();
                if(packet==null)return false;
                t.consume(queued);
                observePacket(packet);
                if(callback!=null&&callback.read()!=null&&callback.read().chatBody!=null){
                    var read=callback.read();if(read.failure!=null)throw read.failure;
                    if(read.handled)return true; // already verified and routed in the shared read turn
                }
                int id=packet.length!=0&&packet[0]>=0 ? packet[0] : new PacketReader(packet).varInt();
                // A reload-capable connection has reached this branch only while in Play.
                if(id==LATENCY){
                    outputs.add(latencyPong(packet));
                    return true;
                }
                if(id==PONG){
                    ConnectionPackets.readPing(PLAY,PacketRegistry.Direction.SERVERBOUND,packet);
                    return true;
                }
                if(id==COOKIE_REPLY){
                    var cookie=new PacketReader(packet);
                    cookie.varInt();
                    validateCookieBody(cookie);
                    // This Play owner never requests cookies. Do not retain the key or payload.
                    endWithTranslation(e,outputs.bodies,UNEXPECTED_COOKIE,CloseReason.REJECTED_PACKET);
                    t.terminated=true;return false;
                }
                if(s.awaitingRealmAck>=0&&id!=KEEP_ALIVE){
                    // Old-world movement/batch replies may already be queued on the same TCP connection.
                    var reply=s.receiveWhileAwaitingRealm(id,packet,e.canTrack());
                    if(id==CHUNK_ACK)e.reconcileChunkAckOwner(s);
                    if(reply!=null){
                        apply(e,reply,outputs);
                        s.finishRealmWait(e.latest);
                    }
                    return true;
                }
                if(id==CHUNK_ACK){s.view.batchReceived(packet);e.reconcileChunkAckOwner(s);}
                else if(id==KEEP_ALIVE){
                    var d=PacketRegistry.Direction.SERVERBOUND;
                    if(!e.liveness.answer(ConnectionKeepAlive.challenge(PLAY,d,packet),now)){
                        moveView(e,e.latest,outputs);
                        endKeepAlive(e,outputs);t.terminated=true;return false;
                    }
                }else if(s.peerCommand!=null&&e.chat!=null&&AuthenticatedPlayChat.supportsCommandPacketId(id)){
                    if(!handleAuthenticatedChat(e,s,id,packet,outputs)){t.terminated=true;return false;}
                }else if(s.peerCommand!=null&&s.peerCommand.clientStateScreens()&&s.stockOwner!=null&&e.chat!=null
                        &&e.canTrack()&&calcite.wire.PlayGameRulePackets.supportsStateEdit(id)){
                    for(var body:s.peerCommand.clientStateScreen(calcite.wire.PlayGameRulePackets.decodeRequest(packet)))outputs.add(body);
                }else if(id==calcite.wire.PlayCommandSuggestions.REQUEST){
                    var request=calcite.wire.PlayCommandSuggestions.read(packet);
                    var response=s.peerCommand==null?calcite.wire.PlayCommandSuggestions.empty(request):
                            s.peerCommand.suggestions(request);
                    if(response.id()!=request.id()||response.start()+response.length()>request.command().length())
                        throw new ProtocolException("invalid owner command suggestion range");
                    outputs.add(response.encode());
                }else if(s.peerCommand!=null&&id==PreparedOrdinaryHelp.PACKET){
                    var inbound=calcite.wire.PlayChatPackets.readInbound(packet);
                    if(!(inbound instanceof calcite.wire.PlayChatPackets.Command command))throw new ProtocolException("expected unsigned command");
                    if(command.command().chars().anyMatch(c->c<32||c==127||c==167)){
                        endWithTranslation(e,outputs.bodies,"multiplayer.disconnect.illegal_characters",CloseReason.REJECTED_PACKET);t.terminated=true;return false;
                    }
                    var edited=preprocessCommand(s.peerCommand,command.command());
                    if(edited.isPresent())commandReplies(e,s.peerCommand.execute(edited.orElseThrow()),outputs);
                    if(e.chat!=null&&!e.chat.commandProcessed()){
                        endWithTranslation(e,outputs.bodies,"disconnect.spam",CloseReason.REJECTED_PACKET);t.terminated=true;return false;
                    }
                }else if(s.ordinaryHelp!=null&&id==PreparedOrdinaryHelp.PACKET){
                    String refusal=s.ordinaryHelp.receive(packet,e.chatVisibility,outputs::add);
                    if(refusal!=null){
                        endWithTranslation(e,outputs.bodies,refusal,CloseReason.REJECTED_PACKET);
                        t.terminated=true;return false;
                    }
                }else if(s.savedRecipes!=null&&PreparedSavedRecipeBook.supports(id)){
                    s.savedRecipes.receive(id,packet);
                }else if(e.chat!=null&&AuthenticatedPlayChat.supportsPacketId(id)){
                    if(!handleAuthenticatedChat(e,s,id,packet,outputs)){t.terminated=true;return false;}
                }else if(id==CLIENT_INFORMATION){
                    var information=calcite.wire.PlayClientInformationPacket.read(packet);
                    e.chatVisibility=information.chatVisibility();
                    if(e.chat!=null)e.chat.preferences(information);
                    if(s.appearance!=null){
                        byte[] delta=s.appearance.update(information);
                        if(delta!=null)outputs.add(delta);
                    }
                    var immediately=s.options==null?Optional.<PlayPlayerListPacket.Update>empty():s.options.accept(packet);
                    if(immediately.isPresent()){
                        var body=PlayPlayerListPacket.writeUpdate(immediately.orElseThrow());
                        outputs.add(body);
                        if(s.optionsMember!=null)s.optionsMember.hat(body);
                    }
                }else if(id==CUSTOM_PAYLOAD){
                    var read=callback==null?null:callback.read();
                    if(read!=null&&read.failure!=null)throw read.failure;
                    var message=read==null?e.mods.readPayload(PLAY,packet):read.payload;
                    boolean brand=message.channel().equals("minecraft:brand"),mods=message.channel().equals("minecraft:mod_list");
                    // The existing registered callback receives validated
                    // About payloads before native debug state is changed.
                    // This owner cut does not install or broaden any channel.
                    if((read==null||!read.handled)&&s.playChannels!=null&&calcite.wire.ClientDebugDiagnostics.callbackReady(message))
                        for(var send:s.playChannels.received(message.channel(),message.bytes()))
                            outputs.add(calcite.wire.ConfigurationPackets.writeCustomPayload(PLAY,PacketRegistry.Direction.CLIENTBOUND,send.channel(),send.bytes()));
                    try{
                        if(brand)e.brand.accept(message.bytes());
                        else if(mods)e.mods.append(message.bytes());
                    }catch(ProtocolException invalid){
                        calcite.wire.ClientDebugDiagnostics.report(message,invalid);
                        // Keep the peer-facing translation unchanged but retain
                        // the precise native cause for the world's close owner.
                        if(calcite.wire.ClientDebugDiagnostics.stateFailure(invalid))
                            endWithTranslation(e,outputs.bodies,"disconnect.packetError",CloseReason.REJECTED_PACKET,invalid);
                        else endWithTranslation(e,outputs.bodies,"disconnect.packetError",CloseReason.REJECTED_PACKET);
                        t.terminated=true;return false;
                    }
                }else if(id==RESOURCE_PACK){
                    var reply=calcite.wire.ConfigurationPackets.readResourcePackReply(PLAY,packet);
                    e.channel.localPackAnswered(reply);
                    if(s.resourcePackStatus!=null)s.resourcePackStatus.accept(reply);
                    if(reply.action()==calcite.wire.ConfigurationPackets.ResourcePackAction.DECLINED&&e.channel.resourcePackRequired()){
                        endWithTranslation(e,outputs.bodies,"multiplayer.requiredTexturePrompt.disconnect",CloseReason.REJECTED_PACKET);
                        t.terminated=true;return false;
                    }
                    if(s.commonEvents!=null)s.commonEvents.resourcePack(reply);
                }else if(id==CUSTOM_CLICK){
                    var action=calcite.wire.ConfigurationPackets.readCustomClickAction(PLAY,packet);
                    if(s.commonEvents!=null)s.commonEvents.customClick(action);
                }else if(id==calcite.wire.PlayTickDebugPackets.SUBSCRIPTION_REQUEST&&s.ticketLevel!=null){
                    s.tickTimeRequested=calcite.wire.PlayTickDebugPackets.requestsTickTime(packet);
                }else if(id==CLIENT_COMMAND&&(s.statistics!=null||s.stockOwner!=null||s.respawn!=null)){
                    var action=PlayRespawnPackets.readClientCommand(packet);
                    if(action==PlayRespawnPackets.ClientCommand.REQUEST_STATS&&s.statistics!=null)
                        outputs.add(PlayStatsPackets.writeAward(s.statistics.takeAward()));
                    else if(s.stockOwner!=null){
                        if(action==PlayRespawnPackets.ClientCommand.PERFORM_RESPAWN
                                &&!s.motion.snapshot().profile().body().alive())s.ticketRespawnRequested=true;
                    }else if(s.respawn!=null)respawn(e,packet,outputs);
                }
                else if(PlayMotionBinding.supports(id)){
                    var motionPacket=PlayMovementPackets.read(packet);
                    var reply=s.motion.receive(motionPacket);
                    apply(e,reply,outputs);
                    if(s.sharedChunkBarrier())s.acceptLocalRelativeTicket(motionPacket,reply);
                    if(s.sharedChunkBarrier()&&e.canTrack())
                        for(var body:s.trackAcceptedStockMovement(motionPacket,reply))outputs.add(body);
                }
                else if(id==PlayPlayerAbilitiesRequest.ID&&s.motion.ownsFlightInput())apply(e,s.motion.receiveFlightRequest(packet),outputs);
                else if(id==PlayHeldInputPackets.INPUT&&s.motion.ownsOnFootInput())apply(e,s.motion.receiveOnFootInput(packet),outputs);
                else if(s.gliding!=null&&id==LiveGliding.COMMAND)s.gliding.command(packet,s.motion,s.ticketLevel,outputs::add);
                else if(s.itemUse!=null&&id==calcite.wire.PlayItemUsePackets.ID){
                    s.itemUse.receive(packet,s.blockUse,outputs::add,s.view::sent);
                    if(s.gliding!=null)s.gliding.use(packet,s.motion,outputs::add);
                }
                else if(s.itemUse!=null&&s.itemUse.release(id,packet)){}
                else if(s.stockOwner!=null&&id==calcite.wire.PlayCreativeSlotPackets.CREATIVE_SLOT)
                    s.stockOwner.receiveCreative(packet,outputs::add);
                else if(s.stockOwner!=null&&id==calcite.wire.PlayContainerButtonPackets.ID)
                    s.stockOwner.receiveButton(id,packet,outputs::add);
                else if(s.stockOwner!=null&&id==calcite.wire.PlayContainerPackets.BUNDLE_SELECT_ID)
                    s.stockOwner.receiveInventory(id,packet,outputs::add);
                else if(s.inventory!=null&&PlayInventoryIngress.supports(id)) {
                    if(s.stockOwner!=null)s.stockOwner.receiveInventory(id,packet,outputs::add);
                    else s.inventory.receive(id,packet,outputs::add);
                }
                else if(s.blockUse!=null&&LiveBlockUseIngress.supports(id))s.blockUse.receive(packet,outputs::add,s.view::sent);
                else if(s.stockOwner!=null&&id==calcite.wire.PlayBlockActionPackets.ACTION_PACKET_ID
                        &&s.stockOwner.receiveHandSwap(packet,s.motion.snapshot(),s.itemUse==null?null:s.itemUse::stopUsing)){}
                else if(s.stockOwner!=null&&id==calcite.wire.PlayBlockActionPackets.ACTION_PACKET_ID
                        &&isStockDrop(packet)){
                    var request=calcite.wire.PlayBlockActionPackets.readAction(packet);
                    var motion=s.motion.snapshot();
                    if(motion.loaded()&&!motion.awaitingTeleport()&&motion.profile().body().alive())
                        s.stockOwner.dropHeld(request.action()==calcite.game.PlayerDigging.Action.DROP_ALL_ITEMS.ordinal());
                }
                else if(s.liveDigging!=null&&LiveDiggingIngress.supports(id))s.liveDigging.receive(packet,outputs::add,s.view::sent);
                  else if(s.stockOwner!=null&&id==PlayHeldInputPackets.CARRIED)
                      s.stockOwner.select(packet,s.motion.snapshot(),s.heldSelection,
                              s.itemUse==null?null:s.itemUse::stopUsingMainHand,outputs::add);
                  else if(s.punch!=null&&id==PlayHeldInputPackets.PUNCH)
                      s.punch.receive(packet,s.motion.snapshot().profile().body().alive());
                  else if(s.held!=null&&PlayHeldIngress.supports(id))s.held.receive(packet,outputs::add,e.viewer);
                else if(s.digging!=null&&s.digging.supports(id))s.digging.receive(id,packet,outputs::add,s.view::sent);
                else if(s.localEdit!=null&&s.localEdit.localSlotEnabled()&&id==PlayHeldInputPackets.CARRIED)
                    s.localEdit.receiveLocalSlot(e.authenticated,packet,outputs::add,s.view::sent);
                else if(s.localPeerPlacement&&id==PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID)
                    s.localEdit.receivePeerPlacement(packet,outputs::add,s.view::sent);
                else if(s.peerInput!=null&&calcite.wire.PlayPeerInteraction.supports(id))
                    s.peerInput.receive(calcite.wire.PlayPeerInteraction.read(packet));
                else throw new ProtocolException("unsupported Play transcript packet "+id);
            return true;
        }catch(IOException|RuntimeException failed){
            t.terminated=true;playbackFailure(e,failed);return false;
        }
    }
    void endTick(TickTurn t){
        if(t==null||t.terminated)return;
        var e=t.e;var s=t.s;var outputs=t.outputs;long now=t.now;
        if(t.registry){if(e.reconfiguring)try{registryEnd(e,now);}catch(IOException|RuntimeException failed){playbackFailure(e,failed);}return;}
        try{
            if(s.held!=null)s.held.tick();
            if(s.punch!=null)s.punch.tick();
            if(s.liveDigging!=null)s.liveDigging.tick(outputs::add,s.view::sent);
            if(s.itemUse!=null)s.itemUse.tick();
            if(s.digging!=null)s.digging.tickGameMode(outputs::add,s.view::sent);
            if(s.localEdit!=null)s.localEdit.applyStaged(outputs::add,s.view::sent);
            if(s.gliding!=null)s.gliding.tick(s.motion,s.ticketLevel,outputs::add);
            var end=s.motion.endOwnerTick(true);apply(e,end,outputs);
            s.updateTicketedLocation(end.snapshot());
            if(s.inventory!=null) {
                if(s.stockOwner!=null)s.stockOwner.tickCreative();
                if(s.stockOwner!=null&&s.stockOwner.tableOpen()){
                    if(!(e.eof&&e.reported.get()==null&&s.stockOwner.ownsCleanGuestLeaveCursor()))
                        s.stockOwner.broadcastTable(outputs::add);
                }else s.inventory.broadcast(outputs::add);
            }
            if(s.localEdit!=null)s.localEdit.broadcastStock(outputs::add);
            if(s.vitals!=null)s.vitals.tick(end.snapshot(),outputs::add);
            if(e.eof&&e.inbound.isEmpty()){e.emit(outputs.bodies);finish(e,CloseReason.PEER_EOF);return;}
            moveView(e,end.snapshot(),outputs);
            if(s.options!=null){
                var dirty=s.options.takeDirtyMetadata();
                if(dirty.isPresent())outputs.add(PlayEntityMetadata.write(dirty.orElseThrow()));
            }
            var alive=e.liveness.tick(now);
            if(alive.kind()==ConnectionKeepAlive.Kind.TIMEOUT){endKeepAlive(e,outputs);return;}
            // The Play listener's liveness follows gameplay outputs and precedes the regional chunk barrier.
            e.emit(outputs.bodies);
            if(alive.kind()==ConnectionKeepAlive.Kind.CHALLENGE)e.emit(List.of(ConnectionKeepAlive.packet(PLAY,PacketRegistry.Direction.CLIENTBOUND,alive.challenge())));
            if(!s.sharedChunkBarrier())sendReadyChunks(e,end.snapshot());
        }catch(IOException|RuntimeException failed){
            playbackFailure(e,failed);
        }
    }

    /** Stock cohorts send due batches once the shared peer/tracking turn has finished. */
    void sendPreparedChunksAtBarrier() {
        var e=activePreparedPlay();
        if(e==null||!e.session.sharedChunkBarrier()||!e.session.wantsLiveWorldPackets())return;
        try{sendReadyChunks(e,e.session.motion.snapshot());}
        catch(IOException|RuntimeException failed){playbackFailure(e,failed);}
    }

    private static void sendReadyChunks(Exchange e,AuthoritativeMovement.Snapshot snapshot)throws IOException {
        var s=e.session;
        // A saved-realm handoff waits for this realm's teleport ack before opening its chunk window.
        if(!s.openChunkView())return;
        if(s.sharedChunkBarrier())s.saved.pumpStock(s.view,s.readBudget);
        else s.saved.pump(s.view,s.readBudget);
        if(s.sharedChunkBarrier()&&!e.canTrack())return;
        if(s.orb!=null)e.emit(s.orb.observe(snapshot,s.view));
        if(s.sharedChunkBarrier())sendStockChunkBatches(s.view,chunk(snapshot),e::canTrack,batch->{
            if(e.ingressOrder!=null)synchronized(e.ingressOrder){
                // The reader cannot reserve ACK credit until this exact batch's
                // transport admission succeeds. Unaccepted batches issue no credit.
                e.reconcileChunkAckOwner(s);
                e.emit(batch.packets());
                if(e.chunkAckCredits.active())e.chunkAckCredits.accepted(s.view.unacknowledged()+1);
            }else e.emit(batch.packets());
            s.saved.acceptedBatch(batch.chunks());
        });
        else for(var batch:s.view.next(chunk(snapshot),false))e.emit(batch.packets());
    }

    private static final class RecipientRetired extends IOException {
        private static final long serialVersionUID=1L;
    }
    /** A socket EOF can withdraw its recipient while a ready batch is being encoded. The
     * transport has not accepted that batch, so leave credits and columns pending and let
     * the normal owner close/detach path capture the player's save. Genuine egress errors
     * are not mistaken for recipient withdrawal. */
    static void sendStockChunkBatches(PlayerChunkView view,ChunkPos center,
            java.util.function.BooleanSupplier active,PlayerChunkView.BatchSink accepted)throws IOException {
        if(!active.getAsBoolean())return;
        try{view.sendNext(center,false,batch->{
            if(!active.getAsBoolean())throw new RecipientRetired();
            accepted.accept(batch);
        });}catch(RecipientRetired withdrawn){/* no unaccepted send credit or artificial owner failure */}
    }

    private void playbackFailure(Exchange e,Exception failed) {
        e.stopInput(failed instanceof IOException io?io:new IOException("owner could not process Play",failed));
        finish(e,failed instanceof ProtocolException?CloseReason.REJECTED_PACKET:CloseReason.OWNER_FAILURE);
    }
    private static void installClientOptions(Exchange e)throws ProtocolException{
        var setup=e.session.optionsSetup;
        if(setup==null)return;
        if(setup.verified()!=e.authenticated||e.reload!=null)
            throw new ProtocolException("Play client options require this authenticated result and a stable view");
        var options=e.authenticated.clientInformation();
        UUID id=e.authenticated.profile().id();
        e.session.options=new PlayClientOptions(options,setup.joined().entityId(),Optional.of(id),e.session.view,
                setup.forcedView()>0?options.viewDistance():-1);
        if(setup.audience()!=null)e.session.optionsMember=setup.audience().join(id,e::canTrack,body->{
            // Reliable tab projection: if a remote lease is slow, retire it without failing the sender.
            try{e.emit(List.of(body));}
            catch(IOException saturated){e.stopInput(saturated);}
        });
    }

    /** Reuse the single authenticated chat and permission-aware command
     * route in both native read and scheduled session-update turns. No
     * certificate, signature, sender or authorization checks are duplicated. */
    private boolean handleAuthenticatedChat(Exchange e,Session s,int id,byte[] packet,TickOutput outputs)throws IOException{
        if(AuthenticatedPlayChat.supportsCommandPacketId(id)){
            var decision=e.chat.routeCommand(packet,s.peerCommand.permission(),s.peerCommand::commandRegistryNames);
            if(decision instanceof AuthenticatedPlayChat.Close close){
                endWithTranslation(e,outputs.bodies,close.translationKey(),CloseReason.REJECTED_PACKET);return false;
            }
            if(decision instanceof AuthenticatedPlayChat.Notice notice){
                outputs.add(PlaySignedChatAudience.notice(notice.translationKey()));
            }else if(decision instanceof AuthenticatedPlayChat.CommandAccepted command){
                var edited=preprocessCommand(s.peerCommand,command.command());
                if(edited.isPresent()){
                    String text=edited.orElseThrow();
                    if(text.equals(command.command()))commandReplies(e,s.peerCommand.executeValidated(command),outputs);
                    else {
                        var unsigned=e.chat.validateRewrittenCommand(text,s.peerCommand.permission(),s.peerCommand::commandRegistryNames);
                        if(unsigned instanceof AuthenticatedPlayChat.Notice notice)
                            outputs.add(PlaySignedChatAudience.notice(notice.translationKey()));
                        else if(unsigned instanceof AuthenticatedPlayChat.CommandAccepted)
                            commandReplies(e,s.peerCommand.execute(text),outputs);
                        else throw new ProtocolException("unexpected rewritten command validation");
                    }
                }
            }else throw new ProtocolException("unexpected command routing result");
            if(!e.chat.commandProcessed()){
                endWithTranslation(e,outputs.bodies,"disconnect.spam",CloseReason.REJECTED_PACKET);return false;
            }
        }else{
            var step=e.chat.receive(packet);
            for(var body:step.packets())outputs.add(body);
            if(step.terminal().isPresent()){
                endWithTranslation(e,outputs.bodies,step.terminal().orElseThrow(),CloseReason.REJECTED_PACKET);
                return false;
            }
        }
        return true;
    }
    private static void installSignedChat(Exchange e)throws ProtocolException{
        if(e.chatSetup==null)return;
        e.chat=e.chatSetup.audience().join(e.authenticated,e.chatSetup.adapter(),e::canTrack,(body,terminal)->{
            try{
                if(terminal.isPresent())endWithTranslation(e,List.of(body),terminal.orElseThrow(),CloseReason.REJECTED_PACKET);
                else e.emit(List.of(body));
            }catch(IOException rejected){e.stopInput(rejected);}
        });
    }

    private static void endKeepAlive(Exchange e,TickOutput preceding)throws IOException {
        endWithTranslation(e,preceding.bodies,ConnectionKeepAlive.TIMEOUT_TRANSLATION,CloseReason.KEEP_ALIVE_FAILED);
    }

    private static void endWithTranslation(Exchange e,List<byte[]> preceding,String key,CloseReason why)throws IOException {
        endWithTranslation(e,preceding,key,why,new ProtocolException(key));
    }
    private static void endWithTranslation(Exchange e,List<byte[]> preceding,String key,CloseReason why,ProtocolException failure)throws IOException {
        byte[] body=disconnectTranslation(key);
        try{e.emit(preceding);}
        catch(IOException saturated){failure.addSuppressed(saturated);} // Existing queue still drains.
        e.reported.compareAndSet(null,failure);
        e.terminal=new Terminal(body,why);
        e.stopInput(null);
    }

    private static byte[] disconnectTranslation(String key)throws IOException {
        return ConnectionPackets.disconnect(PLAY,
                new NbtCodec.CompoundTag(Map.of("translate",new NbtCodec.StringTag(key))));
    }

    private void respawn(Exchange e,byte[] packet,TickOutput outputs)throws IOException{
        if(calcite.wire.PlayRespawnPackets.readClientCommand(packet)!=calcite.wire.PlayRespawnPackets.ClientCommand.PERFORM_RESPAWN)
            throw new ProtocolException("only ordinary respawn is supported on this saved route");
        var s=e.session;var before=s.motion.snapshot();
        if(s.didRespawn||before.profile().body().alive())return;
        if(before.profile().mode()!=AuthoritativeMovement.Mode.SURVIVAL||!before.profile().posture().waitingForRespawn()||
                before.profile().posture().credits())throw new ProtocolException("not an ordinary dead survival player");
        var request=s.respawn;var landing=request.target().landing();var warp=s.motion.nextTeleportId();
        var packets=request.packets(e.authenticated,s.realm,before,warp);
        boolean same=s.realm.dimension().equals(landing.dimension());
        boolean anchor=request.target().anchor().isPresent();
        if(anchor&&(same||s.distance==null||request.targetDistance().members()!=0))
            throw new ProtocolException("anchor respawn requires an exclusive cross-world saved owner");
        if(same&&s.distance==null)throw new ProtocolException("same-realm saved respawn requires the existing checked distance graph");
        var next=s.realm.arrive(landing.dimension());var nextView=landing.view(request.viewRadius());
        var arrived=s.distance==null?null:same?
                request.targetDistance().rebirth(s.distance,e.authenticated,landing,s.realm,next,request.viewRadius()):
                request.targetDistance().arrival(s.distance,e.authenticated,landing,s.realm,next,request.viewRadius(),
                        AuthoritativeMovement.Mode.SURVIVAL.name());
        try{
            // Original PlayerList consumes a construction ID for the new entity but publishes its former ID.
            int drawn=request.reserveConstructionEntity().getAsInt();
            if(drawn<0||drawn==s.realm.entity())throw new IllegalStateException("invalid reserved respawn construction ID");
            var collision=landing.collision();
            if(anchor){request.target().commitAnchor(e.authenticated);s.anchorLive=true;}
            var placed=s.motion.respawn(collision,landing.position(),request.target().facing());
            if(placed.id()!=warp)throw new IllegalStateException("saved respawn teleport ID changed");
            e.latest=s.motion.snapshot();
            s.reenter(nextView,e.latest,arrived,same);
            if(arrived!=null){s.distance.close();s.distance=arrived;s.distance.enter(e.latest);}
            s.realm=next;s.didRespawn=true;e.clearChunkAckOwner();s.beginRealmWait(warp,same);
            for(var p:packets)outputs.add(p);
            if(anchor)outputs.add(request.depleteSound().orElseThrow());
            outputs.add(calcite.wire.PlayRespawnPackets.writeHealth(new calcite.wire.PlayRespawnPackets.Health(20,20,5)));
        }catch(IOException|RuntimeException failed){
            if(arrived!=null&&s.distance!=arrived)arrived.close();
            throw failed;
        }
    }

    private static void announcePlayChannels(Exchange e)throws IOException{
        if(e.session.playChannels==null)return;
        var names=e.session.playChannels.names();
        if(!names.isEmpty())e.emit(List.of(calcite.wire.ConfigurationPackets.writeCustomPayload(PLAY,PacketRegistry.Direction.CLIENTBOUND,
                "minecraft:register",String.join("\0",names).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    }

    private void registryTick(Exchange e,long now)throws IOException{
        registryBegin(e,now);
        for(int i=0;i<inboundCount;i++){
            var packet=(byte[])e.inbound.poll();if(packet==null)break;
            if(!registryReceive(e,packet,now))return;
        }
        registryEnd(e,now);
    }
    private boolean registryBegin(Exchange e,long now)throws IOException{
        if(!e.reloadRequested)return true;
        if(globalIngress==null){beginRegistryNow(e,now);return true;}
        synchronized(globalIngress){
            // Every callback read before StartConfiguration must finish in old
            // PLAY. Leave its queued About state for the new tick/epoch.
            if(e.pendingReads.get()!=0)return false;
            beginRegistryNow(e,now);return true;
        }
    }
    private static void beginRegistryNow(Exchange e,long now)throws IOException{
        e.clearChunkAckOwner();e.reloadRequested=false;e.reconfiguring=true;
        // The old client sender and its reads retire; membership and its world graph do not.
        if(e.session.distance!=null)e.session.saved.close();
        e.enqueue(e.reload.machine().begin(now,e.liveness.latencyMillis()).packets());
    }
    private boolean registryReceive(Exchange e,byte[] packet,long now)throws IOException{
            var plan=e.reload;var machine=plan.machine();
            observePacket(packet);
            if(machine.phase()==RegistryReconfiguration.Phase.WAIT_PLAY_ACK){
                // CAL-3091 leaving_pack_answered: only the ordinary old PLAY
                // resource reply may update the carried optional offer. All
                // other old bodies are still dropped with the original budget;
                // no plugin callback or required-pack policy runs here.
                try{
                    if(new PacketReader(packet).varInt()==RESOURCE_PACK)
                        e.channel.localPackAnswered(calcite.wire.ConfigurationPackets.readResourcePackReply(PLAY,packet));
                }catch(ProtocolException malformed){/* old-state malformed reply is ignored */}
            }else{
                int packId=PacketRegistry.id(calcite.wire.MinecraftProtocol.State.CONFIGURATION,
                        PacketRegistry.Direction.SERVERBOUND,"resource_pack");
                if(new PacketReader(packet).varInt()==packId){
                    var reply=calcite.wire.ConfigurationPackets.readResourcePackReply(
                            calcite.wire.MinecraftProtocol.State.CONFIGURATION,packet);
                    e.channel.localPackAnswered(reply);
                    if(e.session.registryPackStatus!=null)e.session.registryPackStatus.received(reply);
                    else if(e.session.resourcePackStatus!=null)e.session.resourcePackStatus.accept(reply);
                    if(e.session.commonEvents!=null)e.session.commonEvents.resourcePack(reply);
                }
            }
            var step=machine.receive(packet,now);
            if(!publishReloadStep(e,machine,step))return false;
            if(step.resume().isEmpty())return true;
            var resumed=step.resume().orElseThrow().connection();
            if(!e.authenticated.profile().equals(resumed.profile()))throw new ProtocolException("registry resume changed identity");
            var s=e.session;
            var retained=s.motion.snapshot();
            var state=Objects.requireNonNull(plan.world().snapshot(resumed,retained));
            var next=s.distance==null?state.view():s.distance.resumeView(e.authenticated,plan,state,retained);
            byte[] inventory=s.stockOwner!=null?s.stockOwner.contentPacket():s.inventory==null?null:s.inventory.cleanRegistryContent();
            byte[] teleport=s.motion.resynchronizeRegistry();
            e.latest=s.motion.snapshot();
            var output=plan.packets(resumed,state,e.latest,teleport,inventory);
            if(plan.world() instanceof PlayRegistryResume.TicketedWorld)s.resetStockRegistry(next,e.latest);
            else s.reenter(next,e.latest,s.distance);
            var pairs=s.orb==null?List.<byte[]>of():s.orb.resume(e.latest,s.view);
            e.emit(output.withPairings(pairs));
            e.authenticated=resumed;e.chatVisibility=resumed.clientInformation().chatVisibility();
            e.brand=new calcite.wire.ClientBrand(resumed.clientBrand(),machine.clientBrandSeen());
            e.liveness=new ConnectionKeepAlive(now,resumed.latencyMillis());e.reconfiguring=false;
            announcePlayChannels(e);
            return false; // Preserve any pipelined new-Play body for the next ordinary owner tick.
    }
    private void registryEnd(Exchange e,long now)throws IOException{
        var machine=e.reload.machine();
        if(e.eof&&e.inbound.isEmpty()){finish(e,CloseReason.PEER_EOF);return;}
        if(!publishReloadStep(e,machine,machine.tick(now)))return;
        if(e.session.orb!=null)e.session.orb.whileConfiguring(e.latest,e.session.view);
    }

    private static boolean publishReloadStep(Exchange e,RegistryReconfiguration machine,RegistryReconfiguration.Step step)throws IOException{
        if(step.closeKey().isEmpty()){e.enqueue(step.packets());return true;}
        String key=step.closeKey().orElseThrow();
        var reason=ConnectionKeepAlive.TIMEOUT_TRANSLATION.equals(key)?CloseReason.KEEP_ALIVE_FAILED:CloseReason.REJECTED_PACKET;
        e.reported.compareAndSet(null,machine.debugFailure().orElseGet(()->new ProtocolException(key)));
        e.terminal=new Terminal(step.packets().getLast(),reason);
        e.stopInput(null);
        return false;
    }

    private static void apply(Exchange e,PlayMotionBinding.Reply reply,TickOutput outputs)throws IOException{
        if(e.session.vitals!=null)e.session.vitals.checkPose(reply.snapshot());
        if(e.session.localEdit!=null)e.session.localEdit.checkCenter(reply.snapshot());
        e.latest=reply.snapshot();
        if(e.session.distance!=null)e.session.distance.moved(e.latest);
        e.session.observed.accepted(e.authenticated,reply);
        if(reply.disconnectKey()!=null)throw new ProtocolException(reply.disconnectKey());
        byte[] correction=reply.correctionPacket();if(correction!=null)outputs.add(correction);
    }
    private static ChunkPos chunk(AuthoritativeMovement.Snapshot pos){return ChunkPos.containing(pos.position().x(),pos.position().z());}
    private static void moveView(Exchange e,AuthoritativeMovement.Snapshot snapshot,TickOutput outputs)throws IOException{
        var s=e.session;
        if(!s.openChunkView())return;
        if(s.sharedChunkBarrier()&&e.canTrack())s.saved.takeStockReady(s.view);
        for(var packet:s.trackView(snapshot).packets())outputs.add(packet);
    }
    private void finish(Exchange e, CloseReason reason){finish(e,reason,null);}

    private void finish(Exchange e, CloseReason reason, Terminal farewell){
        if(e.finished||e.closing)return;
        e.closing=true;
        try{
            if(e.reconfiguring&&e.reload.machine().phase()!=RegistryReconfiguration.Phase.COMPLETE)
                try{e.reload.machine().abort();}
                catch(RuntimeException abandoned){e.reported.compareAndSet(null,new IOException("registry resume scope closed",abandoned));}
            if(e.chat!=null)e.chat.close();
            if(e.session!=null){
                if(reason==CloseReason.REJECTED_PACKET)calcite.wire.ClientDebugDiagnostics.lost(e.authenticated.profile().name(),e.reported.get());
                // A full, still-held dead guest cursor cannot be returned after
                // detach. Give its exact body owner one last settlement cut even
                // on terminal ingress failure, never an alive departure grant.
                boolean fullDead=e.session.stockOwner!=null&&e.session.stockOwner.fullGuestDeathPending();
                if((fullDead||(reason==CloseReason.PEER_EOF||reason==CloseReason.OWNER_SHUTDOWN&&farewell!=null)
                        &&e.reported.get()==null)&&!e.reconfiguring)
                    try{host.closing(e.authenticated,new CloseInfo(reason,e.latest,Optional.ofNullable(e.reported.get()),Optional.ofNullable(e.session.realm)),
                            e.session.selectorEntryOrder(),e.session.ticketPlaced);}
                    catch(IOException|RuntimeException failure){e.reported.compareAndSet(null,failure instanceof IOException io?io:new IOException("Play owner pre-detach callback failed",failure));}
                try{e.session.close();}
                catch(RuntimeException failure){e.reported.compareAndSet(null,new IOException("Play resource close failed",failure));}
                try{host.closed(e.authenticated,new CloseInfo(reason,e.latest,Optional.ofNullable(e.reported.get()),Optional.ofNullable(e.session.realm)));}
                catch(IOException | RuntimeException failure){
                    e.reported.compareAndSet(null,failure instanceof IOException io?io:new IOException("Play owner close callback failed",failure));
                }
            }
        }finally{
            // Make the farewell visible only after the owner has captured the disconnect snapshot.
            try{
                if(farewell!=null&&e.reported.get()==null){
                    if(stockOpeningTape!=null&&e.outputObserver!=null){
                        for(var body:farewell.preceding())e.outputObserver.accept(body);
                        e.outputObserver.accept(farewell.body());
                    }
                    e.terminal=farewell;
                }
            }finally{e.finished=true;var fence=e.phaseFence;if(fence!=null)fence.countDown();e.done.countDown();if(e.transportLeft)lease.compareAndSet(e,null);}
        }
    }
    /** Stop admitting connections and drain/cancel disk, view and owner state on the owner thread. */
    public void shutdownOnCoordinator(){shutdownOnCoordinator(false);}

    boolean canReceiveShutdown(){
        bindOwner();
        var e=lease.get();return e!=null&&e.session!=null&&e.canTrack();
    }

    void shutdownOnCoordinator(boolean serverStop){shutdownOnCoordinator(serverStop,List.of());}

    void shutdownOnCoordinator(boolean serverStop,List<byte[]> departures){
        bindOwner();stopped=true;
        var e=lease.get();if(e==null||e.finished)return;
        Terminal farewell=null;
        if(serverStop&&e.session!=null&&e.canTrack()){
            try{
                var preceding=e.chatVisibility==ConfigurationPackets.ChatVisibility.HIDDEN?List.<byte[]>of():List.copyOf(departures);
                farewell=new Terminal(disconnectTranslation("multiplayer.disconnect.server_shutdown"),CloseReason.OWNER_SHUTDOWN,preceding);
            }catch(IOException malformed){e.stopInput(malformed);}
        }
        e.stopInput(null);finish(e,e.terminal!=null?e.terminal.reason():CloseReason.OWNER_SHUTDOWN,farewell);
    }
}
