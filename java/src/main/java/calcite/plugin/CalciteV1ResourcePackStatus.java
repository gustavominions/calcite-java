package calcite.plugin;

import calcite.wire.ConfigurationPackets;
import calcite.wire.ConfigurationPackets.ResourcePackAction;
import calcite.wire.ConfigurationPackets.ResourcePackReply;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Read-only ABI v1 resource-pack status on its owning connection or player's region. */
public final class CalciteV1ResourcePackStatus {
    public static final int EVENT = 57;
    private static final int CONFIGURATION = 3;
    private static final int PLAY_REPLY=PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.SERVERBOUND,"resource_pack");
    private static final ResourcePackAction[] PACK_ACTIONS=ResourcePackAction.values();

    private CalciteV1ResourcePackStatus() {}

    @FunctionalInterface public interface Listener {
        int deliver(CalciteV1Core core,CalciteV1.ContextToken token,long target,int inputLength);
    }

    public record Delivery(long target,int status,List<CalciteV1Core.Log> logs) {
        public Delivery { logs=List.copyOf(logs); }
    }

    /**
     * The decoded reply is also available for the live owner's existing pack policy. Plugin
     * results are observations only and must not replace it or the required-pack decision.
     */
    public static final class Ingress {
        private final ResourcePackReply reply;
        private final Notice notice;
        private Ingress(ResourcePackReply reply,Notice notice){this.reply=reply;this.notice=notice;}
        public ResourcePackReply reply(){return reply;}
        public Notice notice(){return notice;}
    }

    public static boolean acceptsPlayPacket(int packetId){return packetId==PLAY_REPLY;}

    /** Decode one packet on the existing verified player's owner, before applying pack policy. */
    public static Ingress receivePlay(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,
                                      long subject,byte[] body)throws ProtocolException {
        // Packet IDs belong to the current state. The configuration helper would reject this
        // Play ID, although both replies have the same UUID/action body.
        var reader=new PacketReader(body);
        if(!acceptsPlayPacket(reader.varInt()))throw new ProtocolException("expected a Play resource pack reply");
        var id=reader.uuid();
        int action=reader.varInt();
        reader.finish();
        if(action<0||action>=PACK_ACTIONS.length)throw new ProtocolException("unknown resource pack action");
        var reply=new ResourcePackReply(id,PACK_ACTIONS[action]);
        return new Ingress(reply,play(region,players,subject,reply));
    }

    /** Decode one packet without taking ownership of the configuration state machine. */
    public static Ingress receiveConfiguration(CalciteV1AdmissionView.Net connection,byte[] body)
            throws ProtocolException {
        var reply=ConfigurationPackets.readResourcePackReply(body);
        return new Ingress(reply,configuration(connection,reply));
    }

    /** The connection is already bound to this input by its configuration owner. */
    public static Notice configuration(CalciteV1AdmissionView.Net connection,ResourcePackReply reply) {
        Objects.requireNonNull(connection);
        if(connection.protocolState()!=CONFIGURATION||connection.liveConnection()==CalciteV1AdmissionView.CURRENT_CONNECTION)
            throw new IllegalArgumentException("resource-pack status requires a live configuration connection");
        return new Notice(CalciteV1.Scope.NET,new CalciteV1AdmissionView(null,connection),null,
                frame(reply,connection.liveConnection(),0));
    }

    /** The reply belongs to this live, already admitted player, not to a connection handle. */
    public static Notice play(CalciteV1AdmissionView.Region region,CalciteV1PlayerView players,long subject,
                              ResourcePackReply reply) {
        var player=Objects.requireNonNull(players).session(CalciteV1.Scope.REGION.code(),subject);
        if(player==null||player.departing()||!Objects.requireNonNull(region).owns(player))
            throw new IllegalArgumentException("resource-pack status player is outside this region");
        return new Notice(CalciteV1.Scope.REGION,new CalciteV1AdmissionView(region,null),players,
                frame(reply,0,subject));
    }

    /** A synchronous owner snapshot; the caller must not retain it past this dispatch. */
    public static final class Notice {
        private final Thread owner=Thread.currentThread();
        private final CalciteV1.Scope scope;
        private final CalciteV1AdmissionView admission;
        private final CalciteV1PlayerView players;
        private final byte[] frame;
        private boolean delivering;

        private Notice(CalciteV1.Scope scope,CalciteV1AdmissionView admission,CalciteV1PlayerView players,byte[] frame) {
            this.scope=scope;
            this.admission=admission;
            this.players=players;
            this.frame=frame;
        }

        public CalciteV1.Scope scope() { return scope; }
        public byte[] encoded() { return frame.clone(); }

        /** Lend one subscription that the caller's host has already committed and activated. */
        public Delivery deliver(CalciteV1EventRegistration.Plan committed,CalciteV1JoinQuit.Priority priority,
                                CalciteV1.Invocation invocation,Listener listener) {
            if(Thread.currentThread()!=owner||delivering)
                throw new IllegalStateException("foreign thread or reentrant resource-pack notice");
            var token=Objects.requireNonNull(invocation).token();
            if(token.raw()==0||token.inLoad()||token.scope()!=scope.code())
                throw new IllegalArgumentException("resource-pack status has the wrong invocation scope");
            int subscriptions=Objects.requireNonNull(committed).eventMasks().getOrDefault((long)EVENT,0);
            long target=CalciteV1EventRegistration.target(EVENT,Objects.requireNonNull(priority),subscriptions);
            Objects.requireNonNull(listener);
            var event=new CalciteV1Core.EventState(){
                @Override public byte[] input(){return frame.clone();}
                @Override public int set(String field,byte[] memory,long pointer,long length){
                    return switch(field){
                        case "connection","player","pack","action" -> -10;
                        default -> -9;
                    };
                }
            };
            delivering=true;
            try(var core=new CalciteV1Core(invocation,committed.plugin(),frame,new byte[0],null,null,null,
                    players,admission,false,event)){
                int status=listener.deliver(core,token,target,frame.length);
                core.finishConnectionState(status>=0);
                return new Delivery(target,status,core.logs());
            }finally{delivering=false;}
        }
    }

    static byte[] frame(ResourcePackReply reply,long connection,long player) {
        int action=switch(Objects.requireNonNull(reply).action()){
            case SUCCESSFULLY_LOADED -> 0;
            case DECLINED -> 1;
            case FAILED_DOWNLOAD -> 2;
            case ACCEPTED -> 3;
            case DOWNLOADED -> 4;
            case INVALID_URL -> 5;
            case FAILED_RELOAD -> 6;
            case DISCARDED -> 7;
        };
        // Preserve the native JavaHashMap traversal, with exactly one owning handle.
        var fields=new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("action",new NbtCodec.IntTag(action));
        if(connection!=0)fields.put("connection",new NbtCodec.LongTag(connection));
        fields.put("pack",new NbtCodec.StringTag(reply.id().toString()));
        if(player!=0)fields.put("player",new NbtCodec.LongTag(player));
        try{return NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
        catch(IOException impossible){throw new IllegalStateException("bounded resource-pack status frame",impossible);}
    }
}
