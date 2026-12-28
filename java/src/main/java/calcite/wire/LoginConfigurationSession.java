package calcite.wire;

import calcite.runtime.ConnectionKeepAlive;
import calcite.world.SyncedBiomeView;
import calcite.world.SyncedDamageView;
import calcite.world.SyncedDimensionView;
import calcite.world.SyncedRegistryIds;
import calcite.world.StockChunkBlockView;

import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;

/**
 * Pinned server transcript from Login Hello through the configuration acknowledgement.
 * No socket is opened here. The upstream handshake and transport deadlines belong to the caller.
 * The default run method does not admit a player to a world or start serving Play.
 */
public final class LoginConfigurationSession {
    private static final int INBOUND_MAX = 128 * 1024;
    private static final TcpFrameCodec PRE_AUTH =
            new TcpFrameCodec(TcpFrameCodec.DISABLED, INBOUND_MAX, INBOUND_MAX);
    private static final int QUERY_FRAME_MAX = LoginPackets.MAX_QUERY_PAYLOAD + 1 + 5;
    private static final TcpFrameCodec QUERY_FRAME =
            new TcpFrameCodec(TcpFrameCodec.DISABLED, QUERY_FRAME_MAX, QUERY_FRAME_MAX);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SERVER_ID = "server";
    private static final int CONFIGURATION_PACKETS_MAX = 32;
    private final SessionVerifier verifier;
    private final VelocityForwarding forwarding;
    private final Configuration configuration;
    private final UUID serverSessionId;
    private final int compressionThreshold;
    private final boolean verifyAddress;
    @FunctionalInterface public interface ResourcePackObserver {
        void received(ConfigurationPackets.ResourcePackReply reply) throws IOException;
        /** Same already bound callback, when the scheduled packet owns the world turn. */
        default ConfigurationReadReceipt ownerReceipt(ConfigurationPackets.ResourcePackReply reply){return null;}
    }
    @FunctionalInterface public interface ConfigurationStartObserver {
        void started(LoginPackets.Profile profile) throws IOException;
    }
    /** Existing verified cohort FIFO: work is consumed by the owner at its
     * next configuration-event tick cut. Standalone transports have no such owner. */
    @FunctionalInterface public interface ConfigurationDebugTurns {
        void schedule(Runnable work)throws IOException;
    }
    /** A verified owner may pair the already permitted read callback with
     * its scheduled About state at one global receipt position. */
    @FunctionalInterface public interface OrderedConfigurationDebugTurns extends ConfigurationDebugTurns {
        void schedule(Runnable read,Runnable work)throws IOException;
        @Override default void schedule(Runnable work)throws IOException{schedule(null,work);}
    }
    @FunctionalInterface public interface ConfigurationReadReceipt {void run()throws IOException;}
    private ConfigurationDebugTurns debugTurns;
    public void observeConfigurationDebugTurns(ConfigurationDebugTurns turns){debugTurns=Objects.requireNonNull(turns);}
    public interface ConfigurationChannelObserver {
        List<String> channelNames() throws IOException;
        void received(String name,byte[] payload) throws IOException;
        /** Only an already bound world owner may provide this callback receipt. */
        default ConfigurationReadReceipt readReceipt(String name,byte[] payload){return null;}
        default boolean supportsDeferred(){return false;}
        /** A nonnull sink belongs only to this authenticated configuration leg. */
        default void deferred(java.util.function.Consumer<ConfigurationPackets.CustomPayload> sink){}
        default void clientChannels(boolean add,byte[] bytes){}
        default List<ConfigurationPackets.CustomPayload> takeSends(){return List.of();}
    }
    @FunctionalInterface public interface ModListReceiver {
        void append(byte[] bytes)throws ProtocolException;
        default void reset(){}
        /** Only the authenticated live receiver opts into typed metadata beyond the raw channel cap. */
        default ConfigurationPackets.CustomPayload readPayload(MinecraftProtocol.State phase,byte[] packet)throws ProtocolException{
            return ConfigurationPackets.readCustomPayload(phase,SERVERBOUND,packet);
        }
        static ModListReceiver fresh(){
            var state=new ClientDebugInfo();
            return new ModListReceiver(){
                public void append(byte[] bytes)throws ProtocolException{state.append(bytes);}
                public void reset(){state.reset();}
            };
        }
    }
    private ConfigurationChannelObserver channelObserver;
    public void observeConfigurationChannels(ConfigurationChannelObserver observer){channelObserver=Objects.requireNonNull(observer);}
    private ConfigurationStartObserver startObserver;
    private ConfigurationStartObserver beforeConfiguration;
    /** Direct service may hold a verified LOGIN acknowledgement while an existing listener is configuring. */
    public void beforeVerifiedConfiguration(ConfigurationStartObserver wait){beforeConfiguration=Objects.requireNonNull(wait);}
    public void observeConfigurationStart(ConfigurationStartObserver observer){startObserver=Objects.requireNonNull(observer);}
    private ResourcePackObserver resourcePackObserver = reply -> {};

    /** Bind before running this connection. Reports precede required-pack policy. */
    public void observeResourcePacks(ResourcePackObserver observer) {
        resourcePackObserver = Objects.requireNonNull(observer);
    }

    /**
     * Profiles must come from an authoritative verifier for production use, not the UUID claimed
     * in Login Hello. Empty means no authenticated join for this transcript, not an offline login.
     */
    @FunctionalInterface
    public interface SessionVerifier {
        Optional<LoginPackets.Profile> verify(String loginName, String digest, InetAddress address)
                throws IOException;
    }

    public record RegistryValue(String name, NbtCodec.Tag data, ConfigurationPackets.KnownPack origin) {
        public RegistryValue {
            Objects.requireNonNull(name);
            Objects.requireNonNull(data, "full registry entry data must be available");
        }
    }

    public record Registry(String id, List<RegistryValue> entries) {
        public Registry { entries = List.copyOf(entries); }
    }

    public record Result(LoginPackets.Profile profile, ConfigurationPackets.ClientInformation clientInformation,
                         Optional<String> clientBrand, boolean acceptedAllKnownPacks,
                         Optional<VelocityForwarding.Address> forwardedAddress,int latencyMillis) {
        public Result(LoginPackets.Profile profile,ConfigurationPackets.ClientInformation information,
                      Optional<String> brand,boolean known,Optional<VelocityForwarding.Address> forwardedAddress){
            this(profile,information,brand,known,forwardedAddress,0);
        }
        public Result(LoginPackets.Profile profile, ConfigurationPackets.ClientInformation information,
                      Optional<String> clientBrand, boolean acceptedAllKnownPacks) {
            this(profile, information, clientBrand, acceptedAllKnownPacks, Optional.empty());
        }
    }

    /** Text from an operator-owned localized conduct policy. No policy is loaded automatically. */
    public record Conduct(String language, String text) {
        public Conduct {
            language = Objects.requireNonNull(language).toLowerCase(Locale.ROOT);
            text = normalizeConduct(Objects.requireNonNull(text));
            if (text.length() > 32767) throw new IllegalArgumentException("code of conduct exceeds 32767 UTF-16 units");
        }
    }
    private static String normalizeConduct(String text) {
        text = text.replace("\r\n","\n").replace('\r','\n');
        if (text.endsWith("\n")) text = text.substring(0,text.length()-1);
        StringBuilder result = new StringBuilder(text.length());
        for (int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if (c=='§' && i+1<text.length()) {
                char next=text.charAt(i+1); int lower=next | 32;
                if (next>='0'&&next<='9'||lower>='a'&&lower<='f'||lower>='k'&&lower<='o'||lower=='r') {
                    i++; continue;
                }
            }
            result.append(c);
        }
        return result.toString();
    }

    /** Typed immutable configuration data, validated and encoded once instead of on each login. */
    public static final class Configuration {
        private static final long MAX_TOTAL_REGISTRY_BYTES = 64L * 1024 * 1024;
        private final List<ConfigurationPackets.KnownPack> offeredPacks;
        private final List<byte[]> opening, knownRegistryPackets, fullRegistryPackets;
        private final byte[] tags, linksInPlay;
        private final List<Conduct> conduct;
        private final boolean resourcePackRequired;
        private final byte[] resourcePack, resourcePackInPlay;
        private LocalPluginPack localPack;
        private final PinnedVanillaRegistrySnapshot checkedVanilla;
        private final boolean biomeIdsBound,blockTagsBound;
        private final SyncedDamageView damageIds;
        private final SyncedDimensionView dimensionIds;

        public Configuration(String brand, List<String> features, List<ConfigurationPackets.KnownPack> offeredPacks,
                             List<Registry> registries, List<ConfigurationPackets.RegistryTags> tags) throws IOException {
            this(brand, features, offeredPacks, registries, tags, List.of());
        }

        public Configuration(String brand, List<String> features, List<ConfigurationPackets.KnownPack> offeredPacks,
                             List<Registry> registries, List<ConfigurationPackets.RegistryTags> tags,
                             List<Conduct> conduct) throws IOException {
            this(brand,features,offeredPacks,registries,tags,conduct,Optional.empty());
        }

        public Configuration(String brand,List<String> features,List<ConfigurationPackets.KnownPack> offeredPacks,
                             List<Registry> registries,List<ConfigurationPackets.RegistryTags> tags,List<Conduct> conduct,
                             Optional<ConfigurationPackets.ResourcePackOffer> resourcePack) throws IOException {
            this(brand, features, offeredPacks, registries, tags, conduct, resourcePack, List.of());
        }

        public Configuration(String brand, List<String> features, List<ConfigurationPackets.KnownPack> offeredPacks,
                             List<Registry> registries, List<ConfigurationPackets.RegistryTags> tags, List<Conduct> conduct,
                             Optional<ConfigurationPackets.ResourcePackOffer> resourcePack, List<ServerLinkPackets.Link> serverLinks)
                throws IOException {
            this.checkedVanilla=null;biomeIdsBound=false;blockTagsBound=false;damageIds=null;dimensionIds=null;
            this.resourcePackRequired=resourcePack.isPresent() && resourcePack.get().required();
            this.resourcePack=resourcePack.isPresent()?ConfigurationPackets.writeResourcePackOffer(resourcePack.get()):null;
            this.resourcePackInPlay=resourcePack.isPresent()?ConfigurationPackets.writeResourcePackOffer(PLAY,resourcePack.get()):null;
            this.conduct = List.copyOf(conduct);
            var languages = new HashSet<String>();
            for (var c : this.conduct) if (!languages.add(c.language())) throw new IllegalArgumentException("duplicate conduct language");
            this.offeredPacks = List.copyOf(offeredPacks);
            var links = List.copyOf(serverLinks);
            opening = opening(brand, features, ConfigurationPackets.writeKnownPacks(CLIENTBOUND, this.offeredPacks), links);
            linksInPlay = ServerLinkPackets.write(PLAY, links);
            Set<ConfigurationPackets.KnownPack> offered = Set.copyOf(this.offeredPacks);
            if (offered.size() != this.offeredPacks.size()) throw new IllegalArgumentException("duplicate offered pack");
            var reduced = new ArrayList<byte[]>();
            var full = new ArrayList<byte[]>();
            long total = 0;
            for (Registry registry : List.copyOf(registries)) {
                var complete = new ArrayList<ConfigurationPackets.RegistryEntry>();
                var known = new ArrayList<ConfigurationPackets.RegistryEntry>();
                for (RegistryValue entry : registry.entries()) {
                    var value = new ConfigurationPackets.RegistryEntry(entry.name(), entry.data());
                    complete.add(value);
                    known.add(entry.origin() != null && offered.contains(entry.origin())
                            ? new ConfigurationPackets.RegistryEntry(entry.name(), null) : value);
                }
                byte[] fullPacket = ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(registry.id(), complete));
                byte[] knownPacket = complete.equals(known) ? fullPacket :
                        ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(registry.id(), known));
                total += fullPacket.length + (fullPacket == knownPacket ? 0 : knownPacket.length);
                if (total > MAX_TOTAL_REGISTRY_BYTES) throw new ProtocolException("configuration registries over budget");
                full.add(fullPacket);
                reduced.add(knownPacket);
            }
            knownRegistryPackets = List.copyOf(reduced);
            fullRegistryPackets = List.copyOf(full);
            this.tags = ConfigurationPackets.writeTags(tags);
        }

        /**
         * Build only from a locally generated, verified 26.4.1 snapshot. This does not
         * enable an online listener or provide inventory, commands, or world data.
         */
        public static Configuration fromPinnedVanilla(PinnedVanillaRegistrySnapshot snapshot,String brand) throws IOException {
            return fromPinnedVanilla(snapshot, brand, List.of());
        }

        public static Configuration fromPinnedVanilla(PinnedVanillaRegistrySnapshot snapshot, String brand,
                                                       List<ServerLinkPackets.Link> serverLinks) throws IOException {
            return new Configuration(Objects.requireNonNull(snapshot), brand, serverLinks);
        }

        private Configuration(PinnedVanillaRegistrySnapshot snapshot, String brand, List<ServerLinkPackets.Link> serverLinks)
                throws IOException {
            checkedVanilla=snapshot.verifiedExport()?snapshot:null;biomeIdsBound=false;blockTagsBound=false;damageIds=null;dimensionIds=null;
            offeredPacks=snapshot.knownPacks();
            var links = List.copyOf(serverLinks);
            opening = opening(brand, List.of("minecraft:vanilla"), snapshot.offerPacket(), links);
            linksInPlay = ServerLinkPackets.write(PLAY, links);
            knownRegistryPackets=snapshot.compactPackets();
            fullRegistryPackets=snapshot.fullPackets();
            tags=snapshot.tagPacket();
            conduct=List.of();
            resourcePackRequired=false;
            resourcePack=null;
            resourcePackInPlay=null;
        }

        private Configuration(Configuration base,List<Conduct> conduct,
                Optional<ConfigurationPackets.ResourcePackOffer> pack,List<ServerLinkPackets.Link> links)throws IOException {
            checkedVanilla=base.checkedVanilla;biomeIdsBound=base.biomeIdsBound;blockTagsBound=base.blockTagsBound;damageIds=base.damageIds;dimensionIds=base.dimensionIds;
            offeredPacks=base.offeredPacks;
            knownRegistryPackets=base.knownRegistryPackets;
            fullRegistryPackets=base.fullRegistryPackets;
            tags=base.tags;
            this.conduct=List.copyOf(conduct);
            var languages=new HashSet<String>();
            for(var code:this.conduct)if(!languages.add(code.language()))
                throw new IllegalArgumentException("duplicate conduct language");
            resourcePackRequired=pack.isPresent()&&pack.orElseThrow().required();
            resourcePack=pack.isPresent()?ConfigurationPackets.writeResourcePackOffer(pack.orElseThrow()):null;
            resourcePackInPlay=pack.isPresent()?ConfigurationPackets.writeResourcePackOffer(PLAY,pack.orElseThrow()):null;
            var start=new ArrayList<byte[]>();
            start.add(base.opening.getFirst());
            if(!links.isEmpty())start.add(ServerLinkPackets.write(CONFIGURATION,links));
            start.add(base.opening.get(base.opening.size()-2));
            start.add(base.opening.getLast());
            opening=List.copyOf(start);
            linksInPlay=ServerLinkPackets.write(PLAY,links);
        }

        /** Apply operator settings while retaining the same verified registry data. */
        public Configuration withServerOptions(List<Conduct> conduct,
                Optional<ConfigurationPackets.ResourcePackOffer> pack,List<ServerLinkPackets.Link> links)throws IOException {
            return new Configuration(this,conduct,pack,List.copyOf(links));
        }

        public record BiomeRecipient(Configuration configuration,SyncedBiomeView view) {}

        /** Explicit per-recipient choice, never an implicit change to a shared server configuration. */
        public BiomeRecipient withBiomeIds(int packEntries,Map<Integer,Integer> server,
                                          SyncedBiomeView.Connection mode,Map<Integer,Integer> connection)throws IOException {
            if(biomeIdsBound)throw new IllegalStateException("start from the unprojected server configuration");
            int index=registryIndex("minecraft:worldgen/biome");
            var view=SyncedBiomeView.fromSource(packEntries,fullRegistryPackets.get(index),server,mode,connection);
            var full=new ArrayList<>(fullRegistryPackets);
            var compact=new ArrayList<>(knownRegistryPackets);
            full.set(index,view.registryPacket(full.get(index)));
            compact.set(index,view.registryPacket(compact.get(index)));
            return new BiomeRecipient(new Configuration(this,List.copyOf(compact),List.copyOf(full),
                    view.tagPacket(CONFIGURATION,tags),true,blockTagsBound,damageIds,dimensionIds),view);
        }

        private int registryIndex(String name)throws IOException {
            int index=-1;
            for(int i=0;i<fullRegistryPackets.size();i++) {
                var r=new PacketReader(fullRegistryPackets.get(i));r.varInt();
                if(!ConfigurationPackets.id(r.string(32767)).equals(name))continue;
                if(index!=-1)throw new ProtocolException("duplicate registry "+name);
                index=i;
            }
            if(index<0)throw new ProtocolException("missing registry "+name);
            return index;
        }

        public record DamageRecipient(Configuration configuration,SyncedDamageView view) {}
        public DamageRecipient withDamageTypeIds(Map<Integer,Integer> server,SyncedRegistryIds.Connection mode,
                                                  Map<Integer,Integer> connection)throws IOException {
            if(damageIds!=null)throw new IllegalStateException("start from the unprojected damage type registry");
            int index=registryIndex("minecraft:damage_type");
            var view=new SyncedDamageView(fullRegistryPackets.get(index),server,mode,connection);
            var full=new ArrayList<>(fullRegistryPackets);var compact=new ArrayList<>(knownRegistryPackets);
            full.set(index,view.registryPacket(full.get(index)));compact.set(index,view.registryPacket(compact.get(index)));
            return new DamageRecipient(new Configuration(this,List.copyOf(compact),List.copyOf(full),
                    view.tagPacket(CONFIGURATION,tags),biomeIdsBound,blockTagsBound,view,dimensionIds),view);
        }

        /** The same layout follows this configuration through both the Play prefix and the live transport. */
        public Configuration withDimensionTypeIds(Map<Integer,Integer> server,SyncedRegistryIds.Connection mode,
                                                   Map<Integer,Integer> connection)throws IOException {
            if(dimensionIds!=null)throw new IllegalStateException("start from the unprojected dimension type registry");
            int index=registryIndex("minecraft:dimension_type");
            var view=new SyncedDimensionView(fullRegistryPackets.get(index),server,mode,connection);
            var full=new ArrayList<>(fullRegistryPackets);var compact=new ArrayList<>(knownRegistryPackets);
            full.set(index,view.registryPacket(full.get(index)));compact.set(index,view.registryPacket(compact.get(index)));
            return new Configuration(this,List.copyOf(compact),List.copyOf(full),view.tagPacket(CONFIGURATION,tags),
                    biomeIdsBound,blockTagsBound,damageIds,view);
        }

        /** Omit custom block types from tag membership for an explicitly selected vanilla representation. */
        public Configuration withStockBlockTags(StockChunkBlockView view)throws ProtocolException {
            if(blockTagsBound)throw new IllegalStateException("block tags already projected");
            byte[] projected=view.configurationBlockTags(tags);
            return projected==tags?this:new Configuration(this,knownRegistryPackets,fullRegistryPackets,projected,biomeIdsBound,true,damageIds,dimensionIds);
        }

        private Configuration(Configuration base,List<byte[]> compact,List<byte[]> full,byte[] tags,boolean biomes,boolean blocks,SyncedDamageView damage,SyncedDimensionView dimensions) {
            biomeIdsBound=biomes;blockTagsBound=blocks;damageIds=damage;dimensionIds=dimensions;checkedVanilla=null; // a projected recipient must not enter the unmodified pinned-registry fast path
            offeredPacks=base.offeredPacks;opening=base.opening;linksInPlay=base.linksInPlay;conduct=base.conduct;
            resourcePackRequired=base.resourcePackRequired;resourcePack=base.resourcePack;resourcePackInPlay=base.resourcePackInPlay;
            knownRegistryPackets=compact;fullRegistryPackets=full;this.tags=tags;
        }

        /** Explicit local artifact owner; ordinary remote/configured packs retain their existing path. */
        public Configuration withLocalPluginPack(LocalPluginPack owner)throws IOException{
            if(localPack!=null||resourcePack!=null)throw new IllegalStateException("existing pack configuration");
            return new Configuration(this,Objects.requireNonNull(owner),owner.currentOffer());
        }
        private Configuration(Configuration base,LocalPluginPack owner,Optional<ConfigurationPackets.ResourcePackOffer> pack)throws IOException{
            checkedVanilla=base.checkedVanilla;biomeIdsBound=base.biomeIdsBound;blockTagsBound=base.blockTagsBound;
            damageIds=base.damageIds;dimensionIds=base.dimensionIds;offeredPacks=base.offeredPacks;opening=base.opening;
            linksInPlay=base.linksInPlay;conduct=base.conduct;knownRegistryPackets=base.knownRegistryPackets;fullRegistryPackets=base.fullRegistryPackets;tags=base.tags;
            resourcePackRequired=false;resourcePack=pack.isPresent()?ConfigurationPackets.writeResourcePackOffer(pack.orElseThrow()):null;
            resourcePackInPlay=pack.isPresent()?ConfigurationPackets.writeResourcePackOffer(PLAY,pack.orElseThrow()):null;
            localPack=owner;
        }
        private Configuration currentLocalPack()throws IOException{
            return localPack==null?this:new Configuration(this,localPack,localPack.currentOffer());
        }
        private boolean sameBoundStock(Configuration base){
            return base==this||base!=null&&localPack!=null&&base.localPack==localPack&&base.checkedVanilla==checkedVanilla
                    &&base.knownRegistryPackets==knownRegistryPackets&&base.tags==tags&&base.opening==opening;
        }
        private record LocalPackAdvance(Configuration configuration,List<byte[]> packets){}
        private LocalPackAdvance advanceLocalPack(LocalPluginPack.PeerLease peer)throws IOException{
            if(localPack==null)return new LocalPackAdvance(this,List.of());
            var previous=resourcePack==null?Optional.<ConfigurationPackets.ResourcePackOffer>empty():Optional.of(ConfigurationPackets.readResourcePackOffer(resourcePack));
            // Offer bytes and new baseline belong to the same atomic artifact snapshot.
            var transition=localPack.refreshPackets(previous,peer);
            return new LocalPackAdvance(new Configuration(this,localPack,transition.current()),transition.packets());
        }
        private PlayIds playIds(){return dimensionIds==null&&damageIds==null?null:new PlayIds(dimensionIds,damageIds);}
        /** Empty local asset offers change no registry or admitted session. */
        public boolean supportsEmptyLocalPackPublication(){return localPack!=null;}
        public boolean supportsSameStockReload(){return checkedVanilla!=null&&!biomeIdsBound&&!blockTagsBound&&damageIds==null
                &&dimensionIds==null&&(resourcePack==null||localPack!=null)&&conduct.isEmpty();}
        public boolean resourcePackRequired(){return resourcePackRequired;}

        private static List<byte[]> opening(String brand, List<String> features, byte[] packOffer,
                                            List<ServerLinkPackets.Link> links) throws IOException {
            var packets = new ArrayList<byte[]>(4);
            packets.add(ConfigurationPackets.writeBrand(CLIENTBOUND, brand));
            if (!links.isEmpty()) packets.add(ServerLinkPackets.write(CONFIGURATION, links));
            packets.add(ConfigurationPackets.writeEnabledFeatures(features));
            packets.add(packOffer);
            return List.copyOf(packets);
        }

        /** Explicit Play refresh, also carrying an empty list when there are no links. */
        public byte[] serverLinksInPlay() { return linksInPlay.clone(); }

        /** Play packets for a resumed session: remove previous packs before offering the current one. */
        public List<byte[]> resourcePackRefreshInPlay() {
            byte[] pop = ConfigurationPackets.writeResourcePackPop(PLAY, Optional.empty());
            return resourcePackInPlay == null ? List.of(pop) : List.of(pop, resourcePackInPlay.clone());
        }

        private RegistryReconfiguration reload(Result original,boolean previousPinned,java.util.function.BooleanSupplier alive,ModListReceiver mods) {
            return new RegistryReconfiguration(original,offeredPacks,opening.getLast(),knownRegistryPackets,
                    fullRegistryPackets,tags,resourcePackRequired,alive,previousPinned?checkedVanilla:null,mods);
        }
    }

    private void finishConfiguration(Channel channel, PreparedScope prepared, Result current) throws IOException {
        endDeferred(channel); // The join reservation/finish switch may no longer accept configuration sends.
        if(prepared.prepareOffThread()){
            var inbox=new ConfigurationInbox();
            channel.deferred=inbox;
            prepared.start(current,()->inbox.ready(()->{
                prepared.checkPreparation();
                sendConfigurationFinish(channel);
            }));
        }else{
            prepared.prepare(current);
            sendConfigurationFinish(channel);
        }
    }

    private static void sendConfigurationFinish(Channel channel)throws IOException{
        channel.alive.configurationFinished(monotonicMillis());
        channel.send(ConfigurationPackets.finish());
        channel.sentFinish=true;
    }

    public LoginConfigurationSession(SessionVerifier verifier, Configuration configuration, UUID serverSessionId,
                                     int compressionThreshold, boolean verifyAddress) {
        this(Objects.requireNonNull(verifier), null, configuration, serverSessionId, compressionThreshold, verifyAddress);
    }

    /** Use only for a caller-owned connection from a trusted Velocity backend leg. */
    public static LoginConfigurationSession forVelocity(String secret, Configuration configuration, UUID serverSessionId,
                                                         int compressionThreshold) {
        return new LoginConfigurationSession(null, new VelocityForwarding(secret), configuration,
                serverSessionId, compressionThreshold, false);
    }

    private LoginConfigurationSession(SessionVerifier verifier, VelocityForwarding forwarding,
                                      Configuration configuration, UUID serverSessionId,
                                      int compressionThreshold, boolean verifyAddress) {
        this.verifier = verifier;
        this.forwarding = forwarding;
        this.configuration = Objects.requireNonNull(configuration);
        this.serverSessionId = Objects.requireNonNull(serverSessionId);
        if (compressionThreshold < TcpFrameCodec.DISABLED) throw new IllegalArgumentException("invalid compression threshold");
        this.compressionThreshold = compressionThreshold;
        this.verifyAddress = verifyAddress;
    }

    boolean usesDirectVerifier() { return verifier != null; }
    /** Read-only declared stock preview may only use the exact existing direct
     * verifier/address check and original untouched vanilla registry export. */
    public boolean matchesDeclaredStockPreview(PinnedVanillaRegistrySnapshot snapshot){
        return verifier!=null&&verifyAddress&&snapshot!=null&&snapshot.pristineVerifiedExport()
                &&configuration.checkedVanilla==snapshot&&configuration.supportsSameStockReload()
                &&configuration.localPack==null&&configuration.resourcePack==null
                &&startObserver==null&&beforeConfiguration==null&&channelObserver==null;
    }


    /** Call once per connection, after validation of the fresh version-779 LOGIN handshake. */
    public Result run(InputStream input, OutputStream output, InetAddress peer) throws IOException {
        return runInternal(input, output, peer, null, null, null, null);
    }

    /** A server-owned source of join data. Called only after authenticated configuration is acknowledged. */
    @FunctionalInterface
    public interface PlayPrefixSource {
        PlayJoinPackets.Prefix forPlayer(Result authenticated) throws IOException;
    }

    /**
     * Opt-in seam: carry the negotiated encryption and compression into the first four Play packets.
     * The caller supplies the actual world state. This is not a completed join or a Play listener.
     * The original run method still emits no Play packets.
     */
    public Result runWithPlayPrefix(InputStream input, OutputStream output, InetAddress peer,
                                    PlayPrefixSource source) throws IOException {
        return runInternal(input, output, peer, Objects.requireNonNull(source), null, null, null);
    }

    /** Supply a spawn preparation handle after registry sync, before the server sends configuration finish. */
    @FunctionalInterface
    public interface SpawnPreparation {
        PreparedSpawn prepare(Result authenticated) throws IOException;
        /** True only for preparations that support waiting off the socket thread and cancellation by interrupt. */
        default boolean prepareOffThread(){return false;}
    }

    public interface PreparedSpawn extends AutoCloseable {
        /** Called only after a valid client acknowledgement. The final client options may differ from the prepare snapshot. */
        PlayJoinBootstrap.Bootstrap admit(Result authenticated) throws IOException;
        /** Optional next part of a fresh join through inventory, still excluding chunk delivery. */
        default Optional<PlayPreChunkJoin> preChunkTail(Result authenticated) throws IOException { return Optional.empty(); }
        /** Optional stock inventory selected by the authenticated, already-admitted world owner. */
        default Optional<PlayContainerPackets.ContentUpdate<ScalarItemStacks.Stack>> preChunkStockInventory(Result authenticated)
                throws IOException { return Optional.empty(); }
        /** Release an unadmitted reservation or transient resources. Called after both success and failure. */
        @Override void close() throws IOException;
    }

    /** A preparation use that has already passed this session's existing verifier. */
    public static final class VerifiedPreparation {
        private final Result result;
        private final boolean acceptedDirectLoopback;
        private VerifiedPreparation(Result result,boolean acceptedDirectLoopback) { this.result=result;this.acceptedDirectLoopback=acceptedDirectLoopback; }
        public Result result() { return result; }
        /** True only on the actual socket-owned local listener path, never
         * on a caller-selected peer address or an externally built Result. */
        public boolean acceptedDirectLoopback(){return acceptedDirectLoopback;}
    }

    /** This exact prepared session's options after the actual Finished Configuration ACK. */
    public static final class VerifiedFinish {
        private final VerifiedPreparation preparation;
        private final Result result;
        private VerifiedFinish(VerifiedPreparation preparation,Result result) {
            this.preparation=preparation;this.result=result;
        }
        public VerifiedPreparation preparation() { return preparation; }
        public Result result() { return result; }
    }

    /** Use with the existing session entry point, never by passing a locally constructed Result. */
    public abstract static class VerifiedSpawnPreparation implements SpawnPreparation {
        @Override public final PreparedSpawn prepare(Result result)throws IOException {
            throw new ProtocolException("prepared owner requires a verifier-bound session");
        }
        protected abstract VerifiedPreparedSpawn prepareVerified(VerifiedPreparation preparation)throws IOException;
    }

    public interface VerifiedPreparedSpawn extends AutoCloseable {
        PlayJoinBootstrap.Bootstrap admit(VerifiedFinish finish)throws IOException;
        Optional<PlayPreChunkJoin> preChunkTail(VerifiedFinish finish)throws IOException;
        default Optional<PlayContainerPackets.ContentUpdate<ScalarItemStacks.Stack>> preChunkStockInventory(
                VerifiedFinish finish)throws IOException { return Optional.empty(); }
        default void runPlay(VerifiedPlay play)throws IOException {
            throw new ProtocolException("prepared spawn does not support active Play");
        }
        @Override void close()throws IOException;
    }

    /** Opt into the verifier-gated Play bootstrap and, if supplied, the pre-chunk tail. Does not run active Play. */
    public Result runWithPlayBootstrap(InputStream input, OutputStream output, InetAddress peer,
                                      SpawnPreparation preparation) throws IOException {
        return runInternal(input, output, peer, null, Objects.requireNonNull(preparation), null, null);
    }

    /** Scoped Play transport: one reader on the callback thread and one exclusive writer. */
    public interface ActivePlayChannel {
        /** Read one bounded decrypted/decompressed body. Null means the stream closed cleanly. */
        byte[] receive() throws IOException;
        /** The first caller claims the exclusive write side. No implicit writer transfer. */
        void send(byte[] body) throws IOException;
        default void sendShared(SharedPlayPackets bodies)throws IOException {for(byte[] body:bodies)send(body);}
        /** Create the owner-confined adapter once from this verifier-bound connection, if desired. */
        default AuthenticatedPlayChat bindChat(List<PublicKey> trustedCertificateKeys) {
            throw new IllegalStateException("not a verified Play transport");
        }
        /** The same connection's mod properties survive listener changes, but never reconnects. */
        default ModListReceiver modList(){return ModListReceiver.fresh();}
        /** Bind an explicit owner-thread registry reload after the real authenticated Play handoff. */
        default RegistryReconfiguration bindRegistryReload(Configuration updated) {
            throw new IllegalStateException("not a verified Play transport");
        }
    }

    @FunctionalInterface public interface PlayConversation {
        void run(Result authenticated, ActivePlayChannel channel) throws IOException;
    }

    /**
     * Explicit opt-in handoff after the complete pre-chunk sequence; no listening socket is opened.
     * The caller owns socket lifetime, deadlines and world/gameplay admission. A separate writer
     * must finish before a healthy callback returns; on failure the caller closes the socket.
     */
    public Result runWithPlayConversation(InputStream input, OutputStream output, InetAddress peer,
                                         SpawnPreparation preparation, PlayConversation play) throws IOException {
        return runInternal(input,output,peer,null,Objects.requireNonNull(preparation),Objects.requireNonNull(play),null);
    }

    @FunctionalInterface public interface StopPlayRead {
        /** Promptly end pending and future reads across threads; leave the writer open to drain. */
        void stopReading() throws IOException;
        /** Release the login read deadline once Play liveness takes over. */
        default void beginPlay() throws IOException {}
    }

    /** Only this verifier's committed preparation gets the private post-prelude reader/writer. */
    public static final class VerifiedPlay {
        private final VerifiedFinish finish;
        private final ScopedPlayChannel channel;
        private final StopPlayRead stop;
        private final AtomicBoolean readStopped=new AtomicBoolean();
        private VerifiedPlay(VerifiedFinish finish,ScopedPlayChannel channel,StopPlayRead stop) {
            this.finish=finish;this.channel=channel;this.stop=stop;
        }
        public VerifiedFinish finish() { return finish; }
        public boolean resourcePackRequired() { return channel.resourcePackRequired(); }
        public ModListReceiver modList(){return channel.modList();}
        /** Bind chat to this verified Play conversation before transferring reader ownership. */
        public AuthenticatedPlayChat bindChat(List<PublicKey> trustedCertificateKeys) {
            return channel.bindChat(trustedCertificateKeys);
        }
        /** Only an unprojected stock configuration may be replayed, unchanged, for this admission. */
        public RegistryReconfiguration bindSameStockRegistry(Configuration original){
            if(channel.secureChat||channel.stockConfiguration==null||!channel.stockConfiguration.sameBoundStock(original)||!channel.stockConfiguration.supportsSameStockReload())
                throw new IllegalStateException("not the admitted unmodified vanilla registry");
            var machine=channel.bindRegistryReload(channel.stockConfiguration);
            machine.allowRepeatSameStock();return machine;
        }
        /** Advance the actual verified listener's previous stock offer only
         * on a completed owner leg. A failed egress closes this connection;
         * it can never use a partially published baseline for a later leg. */
        public List<byte[]> pendingLocalPackPackets()throws IOException{
            var machine=channel.reload;
            if(machine==null)throw new IllegalStateException("no verified stock registry leg");
            machine.requireCompletedStockOwner();
            var advance=channel.stockConfiguration.advanceLocalPack(channel.channel.localPackPeer);
            channel.stockConfiguration=advance.configuration();
            return advance.packets();
        }
        /** Only this admitted peer's optional local pack receipt can change. */
        public void localPackAnswered(ConfigurationPackets.ResourcePackReply reply){
            if(channel.ended)throw new IllegalStateException("verified Play conversation ended");
            channel.channel.localPackAnswered(reply);
        }
        public byte[] receive() throws IOException { return channel.receive(); }
        public void send(byte[] body) throws IOException { channel.send(body); }
        public void sendShared(SharedPlayPackets bodies) throws IOException { channel.sendShared(bodies); }
        public void stopReading() throws IOException {
            if (!channel.ended&&readStopped.compareAndSet(false,true)) stop.stopReading();
        }
    }

    /** A separate opt-in; the caller drives the prepared owner and owns transport deadlines and disposal. */
    public Result runWithPreparedPlay(InputStream input,OutputStream output,InetAddress peer,
                                      VerifiedSpawnPreparation preparation,StopPlayRead stopReading)throws IOException {
        return runInternal(input,output,peer,null,Objects.requireNonNull(preparation),null,Objects.requireNonNull(stopReading));
    }

    /**
     * Takes an accepted loopback socket after the validated LOGIN handshake, read without buffering ahead.
     * The socket must have a finite read timeout. The caller drives the owner and can close the socket on deadline.
     * This does not open a listener.
     */
    public Result runWithPreparedLoopback(Socket accepted,VerifiedSpawnPreparation preparation)throws IOException {
        return runWithPreparedConnection(accepted,preparation,true,()->{});
    }

    /** The explicitly bound cohort listener owns this directly verified connection. */
    Result runWithPreparedConnection(Socket accepted,VerifiedSpawnPreparation preparation,boolean loopbackOnly,Runnable joined)throws IOException {
        try(var transport=PreparedLoopbackTransport.claim(accepted,loopbackOnly)) {
            return runInternal(transport.input(),transport.output(),transport.peer(),null,Objects.requireNonNull(preparation),null,new StopPlayRead() {
                @Override public void beginPlay()throws IOException { transport.beginPlay(); joined.run(); }
                @Override public void stopReading()throws IOException { transport.stopReading(); }
            },loopbackOnly&&forwarding==null);
        }
    }

    /** One outbound registry layout for the prelude and all writers of the same verified connection. */
    record PlayIds(SyncedDimensionView dimensions,SyncedDamageView damage) {
        byte[] project(byte[] raw)throws IOException {
            byte[] mapped=dimensions==null?raw:dimensions.play(raw);
            return damage==null?mapped:damage.play(mapped);
        }
        List<byte[]> project(List<byte[]> bodies)throws IOException {
            ArrayList<byte[]> changed=null;
            for(int i=0;i<bodies.size();i++){
                byte[] raw=bodies.get(i),mapped=project(raw);
                if(raw!=mapped&&changed==null)changed=new ArrayList<>(bodies.subList(0,i));
                if(changed!=null)changed.add(mapped);
            }
            return changed==null?bodies:changed;
        }
    }

    private static final class ScopedPlayChannel implements ActivePlayChannel {
        private final Channel channel;
        private final Thread reader = Thread.currentThread();
        private final AtomicReference<Thread> writer = new AtomicReference<>();
        private volatile boolean ended;
        private final Result authenticated;
        private final boolean secureChat;
        private final boolean resourcePackRequired;
        private volatile RegistryReconfiguration reload;
        private boolean chatBound,pinned;
        private record RegistryPhase(PlayIds before,PlayIds after,RegistryReconfiguration reload) {
            private static final int START=PlayPacketSupport.id(CLIENTBOUND,"start_configuration");
            PlayIds active(){return reload==null||reload.phase()==RegistryReconfiguration.Phase.COMPLETE?after:before;}
            boolean switching(){return reload!=null&&reload.phase()!=RegistryReconfiguration.Phase.NEW&&reload.phase()!=RegistryReconfiguration.Phase.COMPLETE;}
            void control(byte[] raw)throws ProtocolException {
                int id=new PacketReader(raw).varInt();
                if(reload.phase()==RegistryReconfiguration.Phase.WAIT_PLAY_ACK&&id==START)return;
                String name=PacketRegistry.name(CONFIGURATION,CLIENTBOUND,id);
                // These are the only control bodies emitted by RegistryReconfiguration. Their IDs can overlap Play.
                switch(name){
                    case "select_known_packs","registry_data","update_tags","finish_configuration","keep_alive","disconnect" -> {}
                    default -> throw new ProtocolException("unexpected frame during registry configuration");
                }
            }
            byte[] project(byte[] raw)throws IOException {
                if(switching()){control(raw);return raw;}
                var ids=active();return ids==null?raw:ids.project(raw);
            }
            List<byte[]> project(List<byte[]> bodies)throws IOException {
                if(switching()){for(var raw:bodies)control(raw);return bodies;}
                var ids=active();return ids==null?bodies:ids.project(bodies);
            }
        }
        private volatile RegistryPhase registryPhase;
        private Configuration stockConfiguration;
        private ScopedPlayChannel(Channel channel,Result authenticated,boolean secureChat,boolean verifiedVanilla,boolean resourcePackRequired,PlayIds ids) {
            this.channel=channel;this.authenticated=authenticated;this.secureChat=secureChat;this.pinned=verifiedVanilla;
            registryPhase=ids==null?null:new RegistryPhase(null,ids,null);
            this.resourcePackRequired=resourcePackRequired;
        }
        private boolean resourcePackRequired() {
            var current=reload;
            return current!=null && current.phase()==RegistryReconfiguration.Phase.COMPLETE
                    ?current.resourcePackRequired():resourcePackRequired;
        }
        @Override public AuthenticatedPlayChat bindChat(List<PublicKey> trustedCertificateKeys) {
            if (Thread.currentThread()!=reader || ended || chatBound) {
                throw new IllegalStateException("chat can be bound once by the active authenticated Play conversation");
            }
            var result = new AuthenticatedPlayChat(authenticated,secureChat,trustedCertificateKeys,()->!ended);
            chatBound=true;
            return result;
        }
        @Override public ModListReceiver modList(){
            return new ModListReceiver(){
                // Stateless wire validation may run on the sole reader or
                // owner. Actual mod state still belongs to append/reset.
                public ConfigurationPackets.CustomPayload readPayload(MinecraftProtocol.State phase,byte[] packet)throws ProtocolException{
                    return ConfigurationPackets.readVerifiedCustomPayload(phase,packet);
                }
                public void append(byte[] bytes)throws ProtocolException{
                    if(ended)throw new IllegalStateException("Play conversation has ended");
                    channel.debugInfo.append(bytes);
                }
                public void reset(){
                    if(ended)throw new IllegalStateException("Play conversation has ended");
                    channel.debugInfo.reset();
                }
            };
        }
        @Override public RegistryReconfiguration bindRegistryReload(Configuration updated) {
            if (Thread.currentThread()!=reader || ended ||
                    reload!=null && reload.phase()!=RegistryReconfiguration.Phase.COMPLETE)
                throw new IllegalStateException("registry reload already pending or outside authenticated Play");
            Result previous=reload==null?authenticated:reload.completedConnection();
            var previousIds=registryPhase==null?null:registryPhase.active();
            var nextIds=Objects.requireNonNull(updated).playIds();
            reload=Objects.requireNonNull(updated).reload(previous,pinned,()->!ended,modList());
            registryPhase=previousIds==null&&nextIds==null?null:new RegistryPhase(previousIds,nextIds,reload);
            pinned=updated.checkedVanilla!=null;
            return reload;
        }
        @Override public byte[] receive() throws IOException {
            if (Thread.currentThread()!=reader || ended)
                throw new IllegalStateException("Play channel receive is outside its owning conversation");
            return channel.inbound.read(channel.input);
        }
        @Override public void send(byte[] body) throws IOException {
            claimWriter();
            var phase=registryPhase;
            if(phase!=null)body=phase.project(body);
            channel.send(body);
        }
        @Override public void sendShared(SharedPlayPackets bodies) throws IOException {
            claimWriter();
            var phase=registryPhase;
            if(phase!=null) {
                var mapped=phase.project(bodies);
                if(mapped!=bodies){for(var packet:mapped)channel.send(packet);return;}
            }
            bodies.writeTo(channel.outbound, channel.output);
        }
        private void claimWriter() {
            var caller=Thread.currentThread();
            if (ended || writer.get()!=caller && !writer.compareAndSet(null,caller))
                throw new IllegalStateException("Play channel send is outside its owning writer");
            if (ended) throw new IllegalStateException("Play conversation has ended");
        }
    }

    static final class PreparedScope implements AutoCloseable {
        private Configuration admittedConfiguration;
        private final SpawnPreparation preparation;
        private final boolean acceptedDirectLoopback;
        private PreparedSpawn spawn;
        private Thread worker;
        private Throwable failure;
        boolean prepareOffThread(){return preparation!=null&&preparation.prepareOffThread();}
        void start(Result result,Runnable ready){
            if(worker!=null)throw new IllegalStateException("spawn preparation already started");
            worker=Thread.ofVirtual().name("calcite-config-spawn").start(()->{
                try{prepare(result);}
                catch(Throwable stopped){failure=stopped;}
                finally{ready.run();}
            });
        }
        void checkPreparation()throws IOException{
            if(failure instanceof IOException io)throw io;
            if(failure instanceof RuntimeException unexpected)throw unexpected;
            if(failure instanceof Error error)throw error;
            if(spawn==null)throw new IOException("missing prepared spawn");
        }
        PreparedScope(SpawnPreparation preparation,boolean acceptedDirectLoopback) { this.preparation = preparation;this.acceptedDirectLoopback=acceptedDirectLoopback; }
        void prepare(Result result) throws IOException {
            if (preparation instanceof VerifiedSpawnPreparation verified) {
                var receipt=new VerifiedPreparation(result,acceptedDirectLoopback&&result.forwardedAddress().isEmpty());
                var handle=Objects.requireNonNull(verified.prepareVerified(receipt), "missing verified prepared spawn");
                spawn=new VerifiedScope(receipt,handle);
            }else if (preparation != null) spawn = Objects.requireNonNull(preparation.prepare(result), "missing prepared spawn");
        }
        PreparedSpawn handle() { return spawn; }
        void stopPreparation() {
            if(worker!=null){
                worker.interrupt();
                boolean interrupted=false;
                while(worker.isAlive())try{worker.join();}catch(InterruptedException stop){interrupted=true;}
                if(interrupted)Thread.currentThread().interrupt();
            }
        }
        @Override public void close() throws IOException { if (spawn != null) spawn.close(); }

        private void completePlay(Channel channel,Result result,PlayPrefixSource source,PlayConversation play,
                                  StopPlayRead stopReading,boolean online,boolean pinned,boolean resourcePackRequired,PlayIds ids)throws IOException {
            if(stopReading!=null&&!(spawn instanceof VerifiedScope))
                throw new ProtocolException("active prepared Play requires a verified spawn");
            List<byte[]> bodies = List.of();
            boolean secureChat = false;
            if (spawn != null) {
                var bootstrap = Objects.requireNonNull(spawn.admit(result));
                if (online) requireOnline(bootstrap.prefix());
                secureChat = bootstrap.prefix().login().enforcesSecureChat();
                bodies = bootstrap.encode();
                var tail = Objects.requireNonNull(spawn.preChunkTail(result));
                var stock = Objects.requireNonNull(spawn.preChunkStockInventory(result));
                if (tail.isEmpty() && stock.isPresent()) throw new ProtocolException("stock inventory requires a complete pre-chunk tail");
                if ((play!=null||stopReading!=null) && tail.isEmpty())
                    throw new ProtocolException("active Play requires the complete pre-chunk tail");
                if (tail.isPresent()) {
                    var all = new ArrayList<>(bodies);
                    all.addAll(tail.get().encode(result.profile(), bootstrap.prefix().login().entityId(), stock.orElse(null)));
                    bodies = List.copyOf(all);
                }
            } else if (source != null) {
                var prefix = Objects.requireNonNull(source.forPlayer(result));
                if (online) requireOnline(prefix);
                bodies = prefix.encode();
            }
            if(ids!=null)bodies=ids.project(bodies);
            for (byte[] packet : bodies) channel.send(packet);
            if (play!=null||stopReading!=null) {
                var scoped = new ScopedPlayChannel(channel,result,secureChat,pinned,resourcePackRequired,ids);
                scoped.stockConfiguration=admittedConfiguration;
                try {
                    if (stopReading!=null) {
                        stopReading.beginPlay();
                        ((VerifiedScope)spawn).runPlay(result,scoped,stopReading);
                    }
                    else play.run(result,scoped);
                }
                finally { scoped.ended=true; }
            }
        }
    }

    private static final class VerifiedScope implements PreparedSpawn {
        private final VerifiedPreparation receipt;
        private final VerifiedPreparedSpawn handle;
        private VerifiedFinish acknowledged;
        private boolean closed;
        VerifiedScope(VerifiedPreparation receipt,VerifiedPreparedSpawn handle) {
            this.receipt=receipt;this.handle=handle;
        }
        @Override public PlayJoinBootstrap.Bootstrap admit(Result finalOptions)throws IOException {
            var result=receipt.result();
            if(closed||acknowledged!=null||!result.profile().equals(finalOptions.profile())||
                    !result.forwardedAddress().equals(finalOptions.forwardedAddress()))
                throw new ProtocolException("configuration ACK belongs to a different verified preparation");
            acknowledged=new VerifiedFinish(receipt,finalOptions);
            return handle.admit(acknowledged);
        }
        private VerifiedFinish finish(Result current)throws ProtocolException {
            if(closed||acknowledged==null||acknowledged.result()!=current)
                throw new ProtocolException("join presentation requires the acknowledged options");
            return acknowledged;
        }
        @Override public Optional<PlayPreChunkJoin> preChunkTail(Result result)throws IOException {
            return handle.preChunkTail(finish(result));
        }
        @Override public Optional<PlayContainerPackets.ContentUpdate<ScalarItemStacks.Stack>> preChunkStockInventory(Result result)throws IOException {
            return handle.preChunkStockInventory(finish(result));
        }
        void runPlay(Result result,ScopedPlayChannel channel,StopPlayRead stop)throws IOException {
            handle.runPlay(new VerifiedPlay(finish(result),channel,stop));
        }
        @Override public void close()throws IOException {
            if(!closed){closed=true;handle.close();}
        }
    }

    private Result runInternal(InputStream input, OutputStream output, InetAddress peer, PlayPrefixSource source,
                               SpawnPreparation preparation, PlayConversation play, StopPlayRead stopReading)
            throws IOException {
        return runInternal(input,output,peer,source,preparation,play,stopReading,false);
    }
    private Result runInternal(InputStream input,OutputStream output,InetAddress peer,PlayPrefixSource source,
            SpawnPreparation preparation,PlayConversation play,StopPlayRead stopReading,boolean acceptedDirectLoopback)throws IOException {
        Channel channel = new Channel(input, output);
        var hello = LoginPackets.readHello(channel.receive());
        String name = hello.name();
        if (!validName(name)) throw new ProtocolException("invalid login username");
        LoginPackets.Profile profile;
        Optional<VelocityForwarding.Address> address;
        if (forwarding == null) {
            profile = authenticate(channel, name, peer);
            address = Optional.empty();
        } else {
            var forwarded = forwarded(channel);
            profile = forwarded.profile();
            address = Optional.of(forwarded.address());
        }
        if (compressionThreshold != TcpFrameCodec.DISABLED) {
            channel.send(LoginPackets.writeCompression(compressionThreshold));
        }
        channel.send(LoginPackets.writeFinished(new LoginPackets.Finished(profile, serverSessionId,
                compressionThreshold == TcpFrameCodec.DISABLED ? 0 : LoginPackets.COMPRESSION)));
        LoginPackets.readLoginAcknowledged(channel.receive());
        if (compressionThreshold != TcpFrameCodec.DISABLED) channel.compress(compressionThreshold);
        try (var prepared = new PreparedScope(preparation,acceptedDirectLoopback)) {
            if(beforeConfiguration!=null)beforeConfiguration.started(profile);
            Configuration admitted=configuration.currentLocalPack();
            if(admitted.localPack!=null)channel.localPackPeer=admitted.localPack.openPeer(profile.id());
            prepared.admittedConfiguration=admitted;
            Result result = configure(channel, profile, prepared, address,admitted);
            prepared.completePlay(channel,result,source,play,stopReading,forwarding==null,admitted.checkedVanilla!=null,
                    admitted.resourcePackRequired(),admitted.playIds());
            return result;
        }finally{if(channel.localPackPeer!=null)channel.localPackPeer.close();}
    }

    private LoginPackets.Profile authenticate(Channel channel, String name, InetAddress peer) throws IOException {
        try {
            var serverKey = SessionCrypto.generateKey();
            long salt = RANDOM.nextLong();
            channel.send(LoginPackets.writeServerKey(new LoginPackets.ServerKey(salt, SERVER_ID,
                    serverKey.getPublic().getEncoded(), true)));
            var response = LoginPackets.readClientKey(channel.receive());
            var keys = SessionCrypto.derive(MinecraftProtocol.PROTOCOL_VERSION, salt, true, true,
                    serverKey, SERVER_ID, response.publicKey(), name);
            if (!keys.verifyIntegrity(response.signature())) throw new ProtocolException("login key integrity check failed");

            Optional<LoginPackets.Profile> verified;
            try {
                verified = verifier.verify(name, keys.authenticationDigest(), verifyAddress ? Objects.requireNonNull(peer) : null);
            } catch (IOException unavailable) {
                channel.send(LoginPackets.writeDisconnect("Authentication service unavailable."));
                throw unavailable;
            }
            if (verified.isEmpty() || !verified.get().name().equalsIgnoreCase(name) || !validName(verified.get().name())) {
                channel.send(LoginPackets.writeDisconnect("Failed to verify username."));
                throw new ProtocolException("Mojang session was not verified");
            }
            channel.send(LoginPackets.writeApplyOptions(LoginPackets.ENCRYPTION));
            LoginPackets.readOptionsApplied(channel.receive());
            channel.encrypt(keys);
            return verified.get();
        } catch (GeneralSecurityException invalidKey) {
            throw new ProtocolException("login key exchange failed", invalidKey);
        }
    }

    private VelocityForwarding.Forwarded forwarded(Channel channel) throws IOException {
        int transactionId = RANDOM.nextInt();
        channel.send(forwarding.request(transactionId));
        byte[] body = channel.receive(QUERY_FRAME);
        var reader = new PacketReader(body);
        int expected = PacketRegistry.id(MinecraftProtocol.State.LOGIN, SERVERBOUND, "custom_query_answer");
        if (reader.varInt() != expected) {
            channel.send(LoginPackets.unexpectedQueryResponse());
            throw new ProtocolException("unexpected login packet while waiting for Velocity");
        }
        var answer = LoginPackets.readCustomQueryAnswer(body);
        if (answer.transactionId() != transactionId) {
            channel.send(LoginPackets.unexpectedQueryResponse());
            throw new ProtocolException("unexpected Velocity query transaction");
        }
        try {
            var profile = forwarding.read(answer.payload());
            channel.outbound = TcpFrameCodec.uncompressed();
            return profile;
        } catch (ProtocolException rejected) {
            channel.send(LoginPackets.writeDisconnect(rejected.getMessage()));
            throw rejected;
        }
    }

    private static void requireOnline(PlayJoinPackets.Prefix prefix) throws ProtocolException {
        if (!prefix.login().onlineMode()) throw new ProtocolException("authenticated Play login must advertise online mode");
    }

    static boolean validName(String name) {
        return !name.isEmpty() && name.length() <= 16 && name.chars().allMatch(c -> c > 32 && c < 127);
    }

    private void flushConfigurationSends(Channel channel)throws IOException{
        if(channelObserver==null)return;
        for(var send:channelObserver.takeSends())
            channel.send(ConfigurationPackets.writeCustomPayload(CLIENTBOUND,send.channel(),send.bytes()));
    }

    private Result configure(Channel channel, LoginPackets.Profile profile, PreparedScope prepared,
                             Optional<VelocityForwarding.Address> address,Configuration configuration) throws IOException {
        try{return configurationLoop(channel,profile,prepared,address,configuration);}
        finally{
            if(channel.about!=null)channel.about.close();
            try{endDeferred(channel);}finally{prepared.stopPreparation();}
        }
    }
    private static long monotonicMillis(){return System.nanoTime()/1_000_000L;}
    private static long checkHeartbeat(Channel channel)throws IOException{
        long now=monotonicMillis();
        var decision=channel.alive.tick(now);
        if(decision.kind()==ConnectionKeepAlive.Kind.TIMEOUT){
            disconnect(channel,ConnectionKeepAlive.TIMEOUT_TRANSLATION);
            throw new ProtocolException("configuration keepalive timed out");
        }
        if(decision.kind()==ConnectionKeepAlive.Kind.CHALLENGE)
            channel.send(ConnectionPackets.keepAlive(CONFIGURATION,CLIENTBOUND,decision.challenge()));
        return Math.max(1,channel.alive.millisUntilCheck(now));
    }
    private void endDeferred(Channel channel){
        if(channel.deferred==null)return;
        var old=channel.deferred;channel.deferred=null;old.close();
        if(channel.postsBound){channel.postsBound=false;channelObserver.deferred(null);}
    }
    private Result configurationLoop(Channel channel,LoginPackets.Profile profile,PreparedScope prepared,
                                     Optional<VelocityForwarding.Address> address,Configuration configuration)throws IOException{
        channel.alive=new ConnectionKeepAlive(monotonicMillis());
        channel.deferred=new ConfigurationInbox();
        int offer=configuration.opening.size()-1;
        for(int i=0;i<offer;i++)channel.send(configuration.opening.get(i));
        Set<String> channels=Set.of();
        if(channelObserver!=null){
            var names=channelObserver.channelNames();
            channels=Set.copyOf(names);
            if(!channels.isEmpty())channel.send(ConfigurationPackets.writeCustomPayload(CLIENTBOUND,"minecraft:register",
                    String.join("\0",names).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        if(!channels.isEmpty()&&channelObserver.supportsDeferred()){
            channel.postsBound=true;
            channelObserver.deferred(channel.deferred::offer);
        }
        if(startObserver!=null){
            startObserver.started(profile);
            flushConfigurationSends(channel);
        }
        channel.send(configuration.opening.get(offer));
        ConfigurationPackets.ClientInformation information = ConfigurationPackets.ClientInformation.defaults();
        var brand = new ClientBrand(Optional.empty(),false);
        var about=new ConfigurationAbout(channel,brand,debugTurns);channel.about=about;
        var tasks=new ConfigurationTasks(configuration);
        for (int i = 0; i < CONFIGURATION_PACKETS_MAX; i++) {
            // The join reservation retired the old post sink, but the finish ACK still has a deadline.
            if(channel.deferred==null)channel.deferred=new ConfigurationInbox();
            byte[] packet;
            try{
                packet=channel.deferred.receive(channel::receive,
                        payload->channel.send(ConfigurationPackets.writeCustomPayload(CLIENTBOUND,payload.channel(),payload.bytes())),
                        ()->checkHeartbeat(channel));
            }catch(java.net.SocketTimeoutException deadline){
                // An operator's socket deadline can coincide with the native response deadline.
                disconnect(channel,ConnectionKeepAlive.TIMEOUT_TRANSLATION);
                throw new ProtocolException("configuration keepalive timed out",deadline);
            }
            about.drain(false);
            String name = PacketRegistry.name(CONFIGURATION, SERVERBOUND, new PacketReader(packet).varInt());
            switch (name) {
                case "client_information" -> information = ConfigurationPackets.readClientInformation(packet);
                case "custom_payload" -> {
                    var message = debugTurns==null?ConfigurationPackets.readCustomPayload(SERVERBOUND,packet)
                            :ConfigurationPackets.readVerifiedCustomPayload(CONFIGURATION,packet);
                    boolean debug=message.channel().equals("minecraft:brand")||message.channel().equals("minecraft:mod_list");
                    // Native read callback and scheduled About are one admission,
                    // but the sole socket writer still performs all CONFIG sends.
                    if(debug&&debugTurns instanceof OrderedConfigurationDebugTurns
                            &&channels.contains(message.channel())&&ClientDebugDiagnostics.callbackReady(message)){
                        var read=channelObserver.readReceipt(message.channel(),message.bytes());
                        if(read!=null){about.submit(message,read);flushConfigurationSends(channel);break;}
                    }
                    // Standalone compatibility retains its direct validation.
                    if(debug&&debugTurns==null)about.submit(message);
                    if(channelObserver!=null && (message.channel().equals("minecraft:register")||message.channel().equals("minecraft:unregister"))){
                        channelObserver.clientChannels(message.channel().equals("minecraft:register"),message.bytes());
                    }else if(channels.contains(message.channel())&&ClientDebugDiagnostics.callbackReady(message)){
                        channelObserver.received(message.channel(),message.bytes());
                        flushConfigurationSends(channel);
                    }
                    // CAL-3047: the existing registered channel callback is
                    // already delivered before the native about work is queued.
                    if(debug&&debugTurns!=null)about.submit(message);
                }
                case "pong" -> ConfigurationPackets.readPong(packet);
                case "custom_click_action" -> {
                    ConfigurationPackets.readCustomClickAction(packet);
                    about.task(()->null); // native server-thread task; no additional hook is granted
                }
                case "cookie_response" -> {
                    ConfigurationPackets.readCookieReply(packet);
                    disconnect(channel,"multiplayer.disconnect.unexpected_query_response");
                    throw new ProtocolException("unexpected configuration cookie reply");
                }
                case "keep_alive" -> {
                    if(!channel.alive.answer(ConfigurationPackets.readKeepAliveReply(packet),monotonicMillis())){
                        disconnect(channel,ConnectionKeepAlive.TIMEOUT_TRANSLATION);
                        throw new ProtocolException("unexpected keepalive reply");
                    }
                }
                case "accept_code_of_conduct" -> {
                    ConfigurationPackets.readAcceptedCodeOfConduct(packet);
                    boolean pack=about.task(tasks::conduct);
                    if(pack)channel.sendResourcePack(configuration);
                    else {about.drain(true);finishConfiguration(channel,prepared,new Result(profile,information,brand.value(),tasks.accepted,address,channel.alive.latencyMillis()));}
                }
                case "resource_pack" -> {
                    var reply = ConfigurationPackets.readResourcePackReply(packet);
                    var receipt=debugTurns instanceof OrderedConfigurationDebugTurns?resourcePackObserver.ownerReceipt(reply):null;
                    if(receipt==null){channel.localPackAnswered(reply);resourcePackObserver.received(reply);}
                    var decision=about.task(()->{
                        if(receipt!=null){channel.localPackAnswered(reply);receipt.run();}
                        return tasks.pack(reply);
                    });
                    flushConfigurationSends(channel);
                    if(decision==ConfigurationTasks.PackDecision.REJECT){
                        disconnect(channel,"multiplayer.requiredTexturePrompt.disconnect");
                        throw new ProtocolException("required resource pack declined");
                    }
                    if(decision==ConfigurationTasks.PackDecision.FINISH){about.drain(true);
                        finishConfiguration(channel,prepared,new Result(profile,information,brand.value(),tasks.accepted,address,channel.alive.latencyMillis()));}
                }
                case "select_known_packs" -> {
                    var reply=ConfigurationPackets.readKnownPacks(SERVERBOUND,packet);
                    var decision=about.task(()->tasks.packs(reply));
                    for(byte[] registry:tasks.accepted?configuration.knownRegistryPackets:configuration.fullRegistryPackets)channel.send(registry);
                    channel.send(configuration.tags);
                    if(decision==ConfigurationTasks.PacksDecision.CONDUCT)
                        channel.send(ConfigurationPackets.writeCodeOfConduct(codeFor(configuration.conduct,information.language())));
                    else if(decision==ConfigurationTasks.PacksDecision.PACK)channel.sendResourcePack(configuration);
                    else if(decision==ConfigurationTasks.PacksDecision.FINISH){about.drain(true);
                        finishConfiguration(channel,prepared,new Result(profile,information,brand.value(),tasks.accepted,address,channel.alive.latencyMillis()));}
                }
                case "finish_configuration" -> {
                    ConfigurationPackets.readAcceptedFinish(packet);
                    // Preserve the previously checked JoinWorld preparation gate.
                    if(!about.task(()->channel.sentFinish))continue;
                    about.drain(true);
                    return new Result(profile,information,brand.value(),tasks.accepted,address,channel.alive.latencyMillis());
                }
                default -> throw new ProtocolException("unsupported configuration packet " + name);
            }
        }
        throw new ProtocolException("configuration packet budget exceeded");
    }

    /** CONFIG's five native scheduled packet types make state decisions on
     * the same owner as gameplay. I/O and asynchronous spawn preparation
     * stay on the original verified connection's writer. */
    private static final class ConfigurationTasks {
        enum PacksDecision { REPEAT,CONDUCT,PACK,FINISH }
        enum PackDecision { KEEP,REJECT,FINISH }
        final Configuration configuration;
        boolean accepted,replied,awaitingConduct,awaitingPack;
        ConfigurationTasks(Configuration configuration){this.configuration=configuration;}
        PacksDecision packs(List<ConfigurationPackets.KnownPack> reply){
            accepted=configuration.offeredPacks.equals(reply);
            if(replied)return PacksDecision.REPEAT;
            replied=true;
            if(!configuration.conduct.isEmpty()){awaitingConduct=true;return PacksDecision.CONDUCT;}
            if(configuration.resourcePack!=null){awaitingPack=true;return PacksDecision.PACK;}
            return PacksDecision.FINISH;
        }
        boolean conduct()throws ProtocolException{
            if(!awaitingConduct)throw new ProtocolException("unexpected code of conduct acknowledgement");
            awaitingConduct=false;
            return awaitingPack=configuration.resourcePack!=null;
        }
        PackDecision pack(ConfigurationPackets.ResourcePackReply reply){
            if(reply.action()==ConfigurationPackets.ResourcePackAction.DECLINED&&configuration.resourcePackRequired)return PackDecision.REJECT;
            if(awaitingPack&&reply.action().isTerminal()){awaitingPack=false;return PackDecision.FINISH;}
            return PackDecision.KEEP;
        }
    }
    static String codeFor(List<Conduct> codes,String language) {
        String key=language.toLowerCase(Locale.ROOT);
        for (var code : codes) if (code.language().equals(key)) return code.text();
        for (var code : codes) if (code.language().equals("en_us")) return code.text();
        return codes.getFirst().text();
    }
    private static void disconnect(Channel channel,String key) throws IOException {
        channel.send(ConfigurationPackets.writeDisconnect(new NbtCodec.CompoundTag(
                Map.of("translate",new NbtCodec.StringTag(key)))));
    }

    /** One configuration leg's bounded pending About work. The existing
     * configuration frame/input budget also bounds this FIFO. Only the owner
     * executes debug state changes; only the original socket writer sends errors. */
    private static final class ConfigurationAbout {
        private final Channel channel;
        private final ClientBrand brand;
        private final ConfigurationDebugTurns turns;
        private final ArrayDeque<CompletableFuture<ProtocolException>> pending=new ArrayDeque<>();
        private final AtomicReference<ProtocolException> failed=new AtomicReference<>();
        private volatile boolean closed;
        ConfigurationAbout(Channel channel,ClientBrand brand,ConfigurationDebugTurns turns){
            this.channel=channel;this.brand=brand;this.turns=turns;
        }
        private void accept(ConfigurationPackets.CustomPayload payload)throws ProtocolException{
            try{
                if(payload.channel().equals("minecraft:brand"))brand.accept(payload.bytes());
                else channel.debugInfo.append(payload.bytes());
            }catch(ProtocolException invalid){
                ClientDebugDiagnostics.report(payload,invalid);throw invalid;
            }
        }
        void submit(ConfigurationPackets.CustomPayload payload)throws IOException{submit(payload,null);}
        void submit(ConfigurationPackets.CustomPayload payload,ConfigurationReadReceipt read)throws IOException{
            if(turns==null){
                try{accept(payload);}catch(ProtocolException invalid){disconnect(channel,"disconnect.packetError");throw invalid;}
                return;
            }
            var done=new CompletableFuture<ProtocolException>();pending.addLast(done);
            var inbox=channel.deferred;
            var readDone=read==null?null:new CompletableFuture<Void>();
            Runnable accept=()->{
                if(closed||done.isCancelled()||readDone!=null&&readDone.isCompletedExceptionally())return;
                var invalid=failed.get();
                if(invalid==null){
                    try{accept(payload);}
                    catch(ProtocolException rejected){failed.compareAndSet(null,rejected);invalid=failed.get();}
                    catch(RuntimeException unexpected){
                        done.completeExceptionally(unexpected);inbox.ready(()->drain(false));return;
                    }
                }
                done.complete(invalid);
                if(invalid!=null)inbox.ready(()->drain(false));
            };
            if(readDone==null){turns.schedule(accept);return;}
            ((OrderedConfigurationDebugTurns)turns).schedule(()->{
                if(closed||readDone.isCancelled()){readDone.cancel(false);return;}
                try{read.run();readDone.complete(null);}
                catch(Throwable error){readDone.completeExceptionally(error);}
            },accept);
            try{readDone.get(10,TimeUnit.SECONDS);}
            catch(InterruptedException interrupted){readDone.cancel(false);Thread.currentThread().interrupt();throw new IOException("configuration callback interrupted",interrupted);}
            catch(ExecutionException|TimeoutException error){readDone.cancel(false);throw new IOException("configuration callback failed",error);}
        }
        /** A decoded CONFIG task is admitted before any state change or socket
         * reply. Earlier About failure suppresses it like the native closing
         * connection check. No owner turn performs blocking transport I/O. */
        <T> T task(java.util.concurrent.Callable<T> work)throws IOException{
            if(!(turns instanceof OrderedConfigurationDebugTurns)){
                // Ownerless and legacy fixture adapters retain their original
                // packet and writer behavior.
                try{return work.call();}
                catch(IOException|RuntimeException failed){throw failed;}
                catch(Exception failed){throw new IOException("configuration task failed",failed);}
            }
            var done=new CompletableFuture<T>();
            turns.schedule(()->{
                if(closed||done.isCancelled())return;
                if(failed.get()!=null){done.complete(null);return;}
                try{done.complete(work.call());}catch(Throwable invalid){done.completeExceptionally(invalid);}
            });
            try{
                var result=done.get(10,TimeUnit.SECONDS);
                drain(true);
                return result;
            }catch(InterruptedException interrupted){
                done.cancel(false);Thread.currentThread().interrupt();throw new IOException("configuration task interrupted",interrupted);
            }catch(TimeoutException timeout){done.cancel(false);throw new IOException("configuration task timed out",timeout);}
            catch(ExecutionException rejected){
                drain(true);var cause=rejected.getCause();
                if(cause instanceof IOException io)throw io;
                if(cause instanceof RuntimeException runtime)throw runtime;
                throw new IOException("configuration task failed",cause);
            }
        }
        /** At preparation/finish only, join all previous About work so
         * immutable verifier-bound metadata and the existing mod state agree. */
        void drain(boolean await)throws IOException{
            while(!pending.isEmpty()){
                var next=pending.getFirst();
                if(!await&&!next.isDone())return;
                ProtocolException invalid;
                try{invalid=next.get(10,TimeUnit.SECONDS);}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("configuration debug turn interrupted",interrupted);}
                catch(ExecutionException|TimeoutException error){throw new IOException("configuration debug turn failed",error);}
                pending.removeFirst();
                if(invalid!=null){disconnect(channel,"disconnect.packetError");throw invalid;}
            }
        }
        void close(){closed=true;for(var next:pending)next.cancel(false);pending.clear();}
    }
    private static final class Channel {
        private final ClientDebugInfo debugInfo=new ClientDebugInfo();
        private LocalPluginPack.PeerLease localPackPeer;
        private void localPackAnswered(ConfigurationPackets.ResourcePackReply reply){if(localPackPeer!=null)localPackPeer.answer(reply);}
        private void sendResourcePack(Configuration configuration)throws IOException{
            send(configuration.resourcePack);
            if(localPackPeer!=null)localPackPeer.offered(ConfigurationPackets.readResourcePackOffer(configuration.resourcePack));
        }
        private ConfigurationAbout about;
        private ConfigurationInbox deferred;
        private ConnectionKeepAlive alive;
        private boolean postsBound,sentFinish;
        private InputStream input;
        private OutputStream output;
        private TcpFrameCodec inbound = PRE_AUTH, outbound = PRE_AUTH;

        private Channel(InputStream input, OutputStream output) {
            this.input = Objects.requireNonNull(input);
            this.output = Objects.requireNonNull(output);
        }
        private byte[] receive() throws IOException { return receive(inbound); }
        private byte[] receive(TcpFrameCodec frames) throws IOException {
            byte[] packet = frames.read(input);
            if (packet == null) throw new EOFException("connection closed during login/configuration");
            return packet;
        }
        private void send(byte[] packet) throws IOException {
            outbound.write(output, packet);
            output.flush();
        }
        private void encrypt(SessionCrypto.Keys keys) throws GeneralSecurityException {
            input = new CipherInputStream(input, keys.cipher(false, false));
            output = new CipherOutputStream(output, keys.cipher(true, true));
            outbound = TcpFrameCodec.uncompressed();
        }
        private void compress(int threshold) {
            inbound = new TcpFrameCodec(threshold, INBOUND_MAX, INBOUND_MAX);
            outbound = new TcpFrameCodec(threshold);
        }
    }
}
