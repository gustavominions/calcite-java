package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.LoginPackets;
import calcite.wire.ConfigurationPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Trusted read-only per-invocation binding for admission, region state and departure. */
public final class CalciteV1AdmissionView {
    static final int CONNECTION_KIND = 9;
    public static final long CURRENT_CONNECTION = 0x0900_0000_0000_0000L;
    public static final int PLAY = 4;
    static final int OUT_OF_REGION = -11;

    public record Location(long world, double x, double y, double z, float yaw, float pitch) {
        byte[] bytes() {
            return ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).putLong(world)
                    .putLong(Double.doubleToRawLongBits(x)).putLong(Double.doubleToRawLongBits(y)).putLong(Double.doubleToRawLongBits(z))
                    .putInt(Float.floatToRawIntBits(yaw)).putInt(Float.floatToRawIntBits(pitch)).array();
        }
    }

    /** Immutable facts from the direct online configuration leg, after login options were applied. */
    public record ConfigurationPeer(int protocol, String host, String typedHost, int port,
                                    String peerIp, int peerPort, int compressionThreshold) {
        public ConfigurationPeer {
            Objects.requireNonNull(host); Objects.requireNonNull(typedHost); Objects.requireNonNull(peerIp);
        }
    }

    /** Opaque plugin bytes owned by one socket, never by a UUID, address, or reconnect. */
    public static final class ConnectionState implements AutoCloseable {
        private final long handle;
        private Map<String,byte[]> values;
        private ArrayList<ConfigurationPackets.CustomPayload> outgoing;
        private int outgoingState;
        private java.util.HashSet<String> clientChannels;
        private boolean closed;
        private static final byte[] EMPTY = new byte[0];

        public ConnectionState(long handle) {
            var h=new CalciteV1.Handle(handle);
            if (!h.isKind(CONNECTION_KIND)||h.generation()==0) throw new IllegalArgumentException("not a live connection");
            this.handle=handle;
        }
        synchronized boolean live(){return !closed;}
        synchronized byte[] get(String plugin){return closed?null:values==null?EMPTY:values.getOrDefault(plugin,EMPTY);}
        synchronized void commit(String plugin,byte[] owned){
            if(closed)return;
            if(owned.length==0){if(values!=null)values.remove(plugin);}
            else{if(values==null)values=new HashMap<>();values.put(plugin,owned);}
        }
        synchronized void publishPayloads(int stage,List<ConfigurationPackets.CustomPayload> sends){
            if(closed)return;
            if(outgoing==null||outgoingState!=stage){outgoingState=stage;outgoing=new ArrayList<>(sends);}
            else outgoing.addAll(sends);
        }
        /** The connection worker takes its committed sends before advancing the configuration task. */
        public List<ConfigurationPackets.CustomPayload> takeConfigurationSends(){return takePayloads(3);}
        public synchronized List<ConfigurationPackets.CustomPayload> takePayloads(int stage){
            if(outgoing==null)return List.of();
            var batch=outgoing;outgoing=null;
            return outgoingState==stage?batch:List.of();
        }
        /** Client-advertised channels survive configuration on this same socket, not reconnects. */
        public synchronized void clientChannels(boolean add,byte[] payload){
            if(closed || (!add&&clientChannels==null))return;
            for(int start=0,i=0;i<=payload.length;i++){
                if(i<payload.length&&payload[i]!=0)continue;
                int size=i-start;int first=start;start=i+1;
                if(size==0||size>128)continue;
                String name;
                try{name=ConfigurationPackets.id(new String(payload,first,size,java.nio.charset.StandardCharsets.UTF_8));}
                catch(calcite.wire.ProtocolException invalid){continue;}
                if(name.length()>128)continue;
                if(!add){clientChannels.remove(name);continue;}
                if(clientChannels==null)clientChannels=new java.util.HashSet<>();
                if(clientChannels.size()==256)break;
                clientChannels.add(name);
            }
        }
        public synchronized boolean announced(String name){return !closed&&clientChannels!=null&&clientChannels.contains(name);}
        @Override public synchronized void close(){closed=true;values=null;outgoing=null;clientChannels=null;}
    }

    public record Net(long liveConnection, int protocolState, ConfigurationPeer peer,ConnectionState state,CalciteV1ConfigurationChannels channels) {
        public Net(long liveConnection,int protocolState,ConfigurationPeer peer,ConnectionState state){this(liveConnection,protocolState,peer,state,null);}
        public Net withChannels(CalciteV1ConfigurationChannels table){return new Net(liveConnection,protocolState,peer,state,Objects.requireNonNull(table));}
        public Net(long liveConnection, int protocolState, ConfigurationPeer peer) { this(liveConnection, protocolState, peer,null); }
        public Net(long liveConnection, int protocolState) { this(liveConnection, protocolState, null); }
        public Net inPlay(){return new Net(liveConnection,PLAY,peer,state);}
        public Net withState(ConnectionState state){return new Net(liveConnection,protocolState,peer,Objects.requireNonNull(state));}

        public static Net directConfiguration(long handle, MinecraftProtocol.HandshakeInfo handshake,
                                              InetSocketAddress peer, int compressionThreshold) {
            var details = handshake.details();
            return new Net(handle, MinecraftProtocol.State.CONFIGURATION.ordinal(), new ConfigurationPeer(
                    handshake.protocolVersion(), details.host(), details.typedHost(), details.port(),
                    peer.getAddress().getHostAddress(), peer.getPort(), compressionThreshold));
        }

        byte[] infoBytes() throws IOException {
            // The native snapshot uses java's hash-map traversal, not insertion order.
            var m = new HashMap<String,NbtCodec.Tag>();
            m.put("handle", new NbtCodec.LongTag(liveConnection));
            m.put("protocol", new NbtCodec.IntTag(peer == null ? 0 : peer.protocol()));
            m.put("server_protocol", new NbtCodec.IntTag(peer == null ? 0 : MinecraftProtocol.PROTOCOL_VERSION));
            m.put("server_version", new NbtCodec.StringTag(peer == null ? "" : MinecraftProtocol.VERSION_NAME));
            m.put("state", new NbtCodec.IntTag(protocolState));
            m.put("online_mode", new NbtCodec.ByteTag((byte)(peer == null ? 0 : 1)));
            m.put("velocity_forwarding", new NbtCodec.ByteTag((byte)0));
            m.put("compression_threshold", new NbtCodec.IntTag(peer == null ? -1 : peer.compressionThreshold()));
            m.put("encrypted", new NbtCodec.ByteTag((byte)(peer == null ? 0 : 1)));
            m.put("compressed", new NbtCodec.ByteTag((byte)(peer != null && peer.compressionThreshold() >= 0 ? 1 : 0)));
            m.put("translated", new NbtCodec.ByteTag((byte)0));
            m.put("host", new NbtCodec.StringTag(peer == null ? "" : peer.host()));
            m.put("typed_host", new NbtCodec.StringTag(peer == null ? "" : peer.typedHost()));
            m.put("port", new NbtCodec.IntTag(peer == null ? 0 : peer.port()));
            m.put("peer_ip", new NbtCodec.StringTag(peer == null ? "" : peer.peerIp()));
            m.put("peer_port", new NbtCodec.IntTag(peer == null ? 0 : peer.peerPort()));
            return NbtCodec.writeNetwork(new NbtCodec.CompoundTag(m));
        }

        public Net {
            if(channels!=null&&protocolState!=PLAY&&protocolState!=MinecraftProtocol.State.CONFIGURATION.ordinal())
                throw new IllegalArgumentException("custom channel table outside configuration or play");
            if (state!=null&&(state.handle!=liveConnection||(protocolState!=PLAY&&protocolState!=MinecraftProtocol.State.CONFIGURATION.ordinal())))
                throw new IllegalArgumentException("connection state does not belong to this configuration peer");
            if (peer != null && protocolState != PLAY && protocolState != MinecraftProtocol.State.CONFIGURATION.ordinal())
                throw new IllegalArgumentException("direct peer snapshot outside configuration or play");
            if (!new CalciteV1.Handle(liveConnection).isKind(CONNECTION_KIND))
                throw new IllegalArgumentException("not a connection handle");
        }

        /** Uses an already accepted profile. This operation does not validate or authenticate it. */
        public CalciteV1PlayerView.Identity configuringPeer(LoginPackets.Profile admittedProfile) {
            Objects.requireNonNull(admittedProfile);
            return new CalciteV1PlayerView.Identity(playerHandle(), admittedProfile.name(), admittedProfile.id());
        }

        long playerHandle() { return kindOf(liveConnection, CalciteV1PlayerView.PLAYER_KIND); }
    }

    public static final class Region {
        private final long region;
        private final long world;
        private final boolean singleOwner;
        private final int dimension;
        private final calcite.runtime.RegionLayout.Snapshot layout;
        private Region(long region,long world,boolean singleOwner,int dimension,calcite.runtime.RegionLayout.Snapshot layout) {
            this.region = region; this.world = world; this.singleOwner = singleOwner;this.dimension=dimension;this.layout=layout;
        }

        /** For a trusted single-owner server whose world and region ownership are already settled. */
        public static Region forOwner(long region, long world) {
            if (!new CalciteV1.Handle(world).isKind(CalciteV1WorldView.WORLD_KIND))
                throw new IllegalArgumentException("not a world handle");
            return new Region(region, world, true,0,null);
        }

        public static Region forTurn(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world) {
            boolean ownsWorld = turn.layout().regions().stream().anyMatch(
                    r -> r.id() == turn.actor() && r.dim() == world.dimension());
            if (!ownsWorld) throw new IllegalArgumentException("not a region actor for this world");
            return new Region(turn.actor(), world.handle(), false,world.dimension(),turn.layout());
        }

        long world() { return world; }
        long id() { return region; }
        boolean singleOwner() { return singleOwner; }
        boolean ownsPoint(long raw,double x,double z) {
            return world==raw && (singleOwner || layout.owner(dimension,(int)Math.floor(x)>>4,(int)Math.floor(z)>>4)==region);
        }

        boolean owns(CalciteV1PlayerView.Player player) {
            return region == player.region() && world == player.world();
        }
        boolean owns(CalciteV1PlayerView.EntityLoan entity) {
            return region == entity.region() && world == entity.world();
        }
    }

    private final Region region;
    private final Net net;

    public CalciteV1AdmissionView(Region region, Net net) { this.region = region; this.net = net; }

    boolean owns(CalciteV1PlayerView.Player player) { return region != null && region.owns(player); }
    boolean owns(CalciteV1PlayerView.EntityLoan entity) { return region != null && region.owns(entity); }
    Region region() { return region; }
    Net net() { return net; }

    static long kindOf(long raw, int newKind) {
        var handle = new CalciteV1.Handle(raw);
        return CalciteV1.Handle.make(newKind, handle.index(), handle.generation()).raw();
    }
}
