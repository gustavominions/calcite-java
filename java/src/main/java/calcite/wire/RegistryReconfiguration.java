package calcite.wire;

import calcite.runtime.ConnectionKeepAlive;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/**
 * Opt-in same-connection registry reload, not a new login or a new player.
 * This boundary stops at the acknowledgement. Owners must replace the client's state themselves.
 */
public final class RegistryReconfiguration {
    private static final int START=PlayPacketSupport.id(CLIENTBOUND,"start_configuration");
    private static final int ACK=PlayPacketSupport.id(SERVERBOUND,"configuration_acknowledged");
    private static final int BETWEEN_STATES_BUDGET=64;

    public enum Phase { NEW, WAIT_PLAY_ACK, SYNCHRONIZING, WAIT_CONFIGURATION_ACK, COMPLETE, FAILED }

    /** The old identity, most recent settings, and known-pack result, with no synthetic spawn. */
    public record Resume(LoginConfigurationSession.Result connection) {}

    /** Ordered packet bodies; resume and terminal response are mutually exclusive. */
    public record Step(List<byte[]> packets,Optional<Resume> resume,Optional<String> closeKey) {
        public Step {
            packets=List.copyOf(packets);
            Objects.requireNonNull(resume); Objects.requireNonNull(closeKey);
            if(resume.isPresent() && closeKey.isPresent()) throw new IllegalArgumentException("cannot close and resume");
        }
    }

    private final AtomicReference<Thread> owner=new AtomicReference<>();
    private final BooleanSupplier alive;
    private LoginConfigurationSession.Result original;
    private final List<ConfigurationPackets.KnownPack> knownPacks;
    // Private references to immutable, pre-encoded Configuration bodies. Each outbound step copies
    // just the bodies it actually hands to a writer, so a caller cannot corrupt future admissions.
    private final byte[] offer,tags;
    private final List<byte[]> compact, full;
    private final boolean packRequired;
    private final LoginConfigurationSession.ModListReceiver mods;
    private final PinnedVanillaRegistrySnapshot unchangedVanilla;
    private volatile Phase phase=Phase.NEW;
    private Resume committed;
    private ConfigurationPackets.ClientInformation information;
    private ClientBrand brand;
    private boolean repeatSameStock;
    private ProtocolException debugFailure;
    /** Exact native diagnostic for an About state failure in this leg. */
    public Optional<ProtocolException> debugFailure(){return Optional.ofNullable(debugFailure);}

    private boolean accepted;
    private int seen;
    private ConnectionKeepAlive keepAlive;
    private static final Step IDLE=new Step(List.of(),Optional.empty(),Optional.empty());

    RegistryReconfiguration(LoginConfigurationSession.Result original,List<ConfigurationPackets.KnownPack> knownPacks,
                            byte[] offer,List<byte[]> compact,List<byte[]> full,byte[] tags,boolean packRequired,
                            BooleanSupplier alive) {
        this(original,knownPacks,offer,compact,full,tags,packRequired,alive,null,LoginConfigurationSession.ModListReceiver.fresh());
    }
    RegistryReconfiguration(LoginConfigurationSession.Result original,List<ConfigurationPackets.KnownPack> knownPacks,
                            byte[] offer,List<byte[]> compact,List<byte[]> full,byte[] tags,boolean packRequired,
                            BooleanSupplier alive,PinnedVanillaRegistrySnapshot unchangedVanilla,LoginConfigurationSession.ModListReceiver mods) {
        this.mods=Objects.requireNonNull(mods);
        this.original=original; this.knownPacks=knownPacks; this.offer=offer; this.compact=compact;
        this.full=full; this.tags=tags; this.packRequired=packRequired;this.alive=alive;this.unchangedVanilla=unchangedVanilla;
        this.information=original.clientInformation(); this.brand=new ClientBrand(Optional.empty(),false);
    }

    /** Strict typed encoders for each side of the otherwise-empty Play transition. */
    public static byte[] startPacket() { return new PacketWriter(2).varInt(START).toByteArray(); }
    public static byte[] ackPacket() { return new PacketWriter(2).varInt(ACK).toByteArray(); }
    public static void readStart(byte[] p) throws ProtocolException { PlayPacketSupport.expect(p,START).finish(); }
    public static void readAck(byte[] p) throws ProtocolException { PlayPacketSupport.expect(p,ACK).finish(); }

    public Phase phase() { return phase; }
    /** Whether this registry leg accepted a fresh brand, independently of retained metadata. */
    public boolean clientBrandSeen(){return brand.seen();}
    /** Policy to apply once this registry configuration has resumed Play. */
    public boolean resourcePackRequired() { return packRequired; }
    /** The ordinary ActivePlayChannel binder retains its one-shot machine.
     * Only VerifiedPlay's unprojected, same-stock binder grants repeated legs. */
    void allowRepeatSameStock(){
        if(unchangedVanilla==null||phase!=Phase.NEW||owner.get()!=null)
            throw new IllegalStateException("not a new verified stock registry machine");
        repeatSameStock=true;
    }
    public boolean canRearmSameStock(LoginConfigurationSession.Result active){
        return repeatSameStock&&phase==Phase.COMPLETE&&committed!=null
                &&committed.connection()==active&&alive.getAsBoolean();
    }
    public void rearmSameStock(LoginConfigurationSession.Result active){
        claim();
        if(!canRearmSameStock(active))throw new IllegalStateException("registry leg does not own the active verified result");
        original=active;committed=null;information=active.clientInformation();
        brand=new ClientBrand(Optional.empty(),false);debugFailure=null;accepted=false;seen=0;keepAlive=null;
        phase=Phase.NEW;
    }
    void requireCompletedStockOwner(){
        claim();
        if(!repeatSameStock||phase!=Phase.COMPLETE)throw new IllegalStateException("not a completed stock registry leg");
    }
    /** No registry index changed, and this ticket belongs to this exact active Play admission object. */
    public boolean preservesSavedVanilla(LoginConfigurationSession.Result admitted){
        return unchangedVanilla!=null&&alive.getAsBoolean()&&(original==admitted||canRearmSameStock(admitted));
    }
    public OptionalInt savedVanillaDimensionType(String type){
        return unchangedVanilla==null?OptionalInt.empty():unchangedVanilla.networkId("minecraft:dimension_type",type);
    }
    LoginConfigurationSession.Result completedConnection() {
        if(phase!=Phase.COMPLETE) throw new IllegalStateException("registry reload has not completed");
        return committed.connection();
    }

    /** The owner must stop sending ordinary Play packets once it queues this body. */
    public Step begin(){return begin(System.nanoTime()/1_000_000L,original.latencyMillis());}
    /** The active Play owner supplies its rolling latency and recorded monotonic time. */
    public Step begin(long now,int latency) {
        claim();
        if(phase!=Phase.NEW) throw new IllegalStateException("registry reload already started");
        keepAlive=new ConnectionKeepAlive(now,latency);
        keepAlive.reconfigure(now);
        // CAL-3047 resets client debug metadata when StartConfiguration is sent.
        mods.reset();
        phase=Phase.WAIT_PLAY_ACK;
        return packets(List.of(startPacket()));
    }

    /** Close or time out an unfinished handoff without ever delivering a resume capability. */
    public void abort() {
        claim();
        if(phase!=Phase.COMPLETE) phase=Phase.FAILED;
    }

    /** The receiver's protocol can still be Play, but outbound became CONFIG on StartConfiguration. */
    public Step tick(long now)throws IOException{
        claim();
        if(phase==Phase.NEW||phase==Phase.COMPLETE||phase==Phase.FAILED)
            throw new IllegalStateException("registry reload is not awaiting input");
        var timer=keepAlive.tick(now);
        return switch(timer.kind()){
            case NONE -> IDLE;
            case CHALLENGE -> packets(List.of(ConnectionPackets.keepAlive(CONFIGURATION,CLIENTBOUND,timer.challenge())));
            case TIMEOUT -> close(ConnectionKeepAlive.TIMEOUT_TRANSLATION);
        };
    }

    public Step receive(byte[] body)throws IOException{return receive(body,System.nanoTime()/1_000_000L);}
    public Step receive(byte[] body,long now) throws IOException {
        claim();
        if(phase==Phase.NEW || phase==Phase.COMPLETE || phase==Phase.FAILED)
            throw new IllegalStateException("registry reload is not awaiting inbound packets");
        try {
            if(++seen>BETWEEN_STATES_BUDGET) throw new ProtocolException("registry reload packet budget exceeded");
            var peek=PlayPacketSupport.reader(body);
            int id=peek.varInt();
            if(phase==Phase.WAIT_PLAY_ACK) {
                // Old Play packets can already be queued on the client. Drop their whole bodies
                // while waiting; a malformed ACK cannot change the protocol state.
                if(id!=ACK) return packets(List.of());
                peek.finish();
                keepAlive.openListener(now);
                phase=Phase.SYNCHRONIZING;
                return packets(List.of(offer.clone()));
            }
            return configure(PacketRegistry.name(CONFIGURATION,SERVERBOUND,id),body,now);
        } catch(IOException | RuntimeException failed) {
            phase=Phase.FAILED;
            throw failed;
        }
    }

    private Step configure(String packet,byte[] body,long now) throws IOException {
        switch(packet) {
            case "select_known_packs" -> {
                var reply=ConfigurationPackets.readKnownPacks(SERVERBOUND,body);
                if(phase==Phase.WAIT_CONFIGURATION_ACK) return packets(List.of());
                accepted=knownPacks.equals(reply);
                var source=accepted?compact:full;
                var out=new ArrayList<byte[]>(source.size()+2);
                for(var p:source) out.add(p.clone());
                out.add(tags.clone());
                out.add(ConfigurationPackets.finish());
                keepAlive.configurationFinished(now);
                phase=Phase.WAIT_CONFIGURATION_ACK;
                return packets(out);
            }
            case "finish_configuration" -> {
                ConfigurationPackets.readAcceptedFinish(body);
                if(phase!=Phase.WAIT_CONFIGURATION_ACK) throw new ProtocolException("configuration finished before registry synchronization");
                var kept=new LoginConfigurationSession.Result(original.profile(),information,brand.value(),accepted,original.forwardedAddress(),keepAlive.latencyMillis());
                committed=new Resume(kept);
                phase=Phase.COMPLETE;
                return new Step(List.of(),Optional.of(committed),Optional.empty());
            }
            case "client_information" -> information=ConfigurationPackets.readClientInformation(body);
            case "pong" -> ConfigurationPackets.readPong(body);
            case "custom_click_action" -> ConfigurationPackets.readCustomClickAction(body);
            case "custom_payload" -> {
                return clientAbout(mods.readPayload(CONFIGURATION,body));
            }
            case "cookie_response" -> {
                ConfigurationPackets.readCookieReply(body);
                return close("multiplayer.disconnect.unexpected_query_response");
            }
            case "keep_alive" -> {
                if(!keepAlive.answer(ConfigurationPackets.readKeepAliveReply(body),now))
                    return close(ConnectionKeepAlive.TIMEOUT_TRANSLATION);
            }
            case "resource_pack" -> {
                var response=ConfigurationPackets.readResourcePackReply(body);
                if(packRequired && response.action()==ConfigurationPackets.ResourcePackAction.DECLINED)
                    return close("multiplayer.requiredTexturePrompt.disconnect");
            }
            case "accept_code_of_conduct" -> {
                ConfigurationPackets.readAcceptedCodeOfConduct(body);
                throw new ProtocolException("registry reload has no code of conduct task");
            }
            default -> throw new ProtocolException("unsupported reload packet "+packet);
        }
        return packets(List.of());
    }

    /** CAL-3047's About is not a fast Play packet: metadata decoded before
     * StartConfiguration remains scheduled even though ordinary old Play is retired.
     * This never parses a late old-state body and uses the fresh debug epoch. */
    public Step queuedAbout(ConfigurationPackets.CustomPayload message)throws IOException{
        claim();
        if(phase==Phase.NEW||phase==Phase.COMPLETE||phase==Phase.FAILED||!about(message))
            throw new IllegalStateException("not a pending registry About receipt");
        return clientAbout(message);
    }
    /** An already read generic CONFIG payload has no scheduled state, but
     * still consumes the original bounded registry input budget. */
    public void consumedReadPayload(ConfigurationPackets.CustomPayload message)throws ProtocolException{
        claim();
        if(phase!=Phase.SYNCHRONIZING&&phase!=Phase.WAIT_CONFIGURATION_ACK||about(message))
            throw new IllegalStateException("not a generic verified CONFIG read receipt");
        if(++seen>BETWEEN_STATES_BUDGET){phase=Phase.FAILED;throw new ProtocolException("registry reload packet budget exceeded");}
    }
    private static boolean about(ConfigurationPackets.CustomPayload message){
        return message.channel().equals("minecraft:brand")||message.channel().equals("minecraft:mod_list");
    }
    private Step clientAbout(ConfigurationPackets.CustomPayload message)throws IOException{
        if(message.channel().equals("minecraft:brand")) {
            try{brand.accept(message.bytes());}
            catch(ProtocolException invalid){ClientDebugDiagnostics.report(message,invalid);
                if(ClientDebugDiagnostics.stateFailure(invalid))debugFailure=invalid;
                return close("disconnect.packetError");}
        }else if(message.channel().equals("minecraft:mod_list")){
            try{mods.append(message.bytes());}
            catch(ProtocolException invalid){ClientDebugDiagnostics.report(message,invalid);
                if(ClientDebugDiagnostics.stateFailure(invalid))debugFailure=invalid;
                return close("disconnect.packetError");}
        }
        return packets(List.of());
    }
    private Step close(String key) throws IOException {
        phase=Phase.FAILED;
        var reason=new NbtCodec.CompoundTag(java.util.Map.of("translate",new NbtCodec.StringTag(key)));
        return new Step(List.of(ConnectionPackets.disconnect(CONFIGURATION,reason)),Optional.empty(),Optional.of(key));
    }

    private static Step packets(List<byte[]> p) { return new Step(p,Optional.empty(),Optional.empty()); }

    private void claim() {
        if(!alive.getAsBoolean()) throw new IllegalStateException("not an active authenticated Play conversation");
        Thread current=Thread.currentThread();
        if(owner.get()!=current && !owner.compareAndSet(null,current))
            throw new IllegalStateException("registry reload belongs to one Play owner thread");
    }
}
