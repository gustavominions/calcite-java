package calcite.wire;

import java.io.IOException;
import calcite.wire.MinecraftProtocol.State;
import calcite.wire.PacketRegistry.Direction;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.expect;

/** Small liveness packets sharing wire layout across configuration and active Play. */
public final class ConnectionPackets {
    private ConnectionPackets() {}
    private static final int[][] KEEPALIVE=ids("keep_alive","keep_alive");
    private static final int[][] PING=ids("ping","pong");
    private static final int[][] LATENCY=ids("pong_response","ping_request");
    private static final int[][] DISCONNECT=ids("disconnect","");

    public static byte[] keepAlive(State state,Direction direction,long challenge) {
        return new PacketWriter(10).varInt(id(KEEPALIVE,state,direction)).i64(challenge).toByteArray();
    }
    public static long readKeepAlive(State state,Direction direction,byte[] p) throws ProtocolException {
        var r=expect(p,id(KEEPALIVE,state,direction)); long v=r.i64(); r.finish(); return v;
    }
    public static byte[] ping(State state,Direction direction,int token) {
        return new PacketWriter(6).varInt(id(PING,state,direction)).i32(token).toByteArray();
    }
    public static int readPing(State state,Direction direction,byte[] p) throws ProtocolException {
        var r=expect(p,id(PING,state,direction)); int v=r.i32(); r.finish(); return v;
    }
    /** The Play round trip of ping_request/pong_response is separate from ping/pong and is 64-bit. */
    public static byte[] latency(Direction direction,long token) {
        return new PacketWriter(10).varInt(id(LATENCY,State.PLAY,direction)).i64(token).toByteArray();
    }
    public static long readLatency(Direction direction,byte[] p) throws ProtocolException {
        var r=expect(p,id(LATENCY,State.PLAY,direction)); long v=r.i64(); r.finish(); return v;
    }
    public static byte[] disconnect(State state,NbtCodec.Tag reason) throws IOException {
        return PlayPacketSupport.finish(new PacketWriter().varInt(id(DISCONNECT,state,CLIENTBOUND)).raw(NbtCodec.writeNetwork(reason)));
    }
    public static NbtCodec.Tag readDisconnect(State state,byte[] p) throws IOException {
        var r=expect(p,id(DISCONNECT,state,CLIENTBOUND)); var v=NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS); r.finish(); return v;
    }
    private static int[][] ids(String client,String server) {
        return new int[][]{
                {PacketRegistry.id(State.CONFIGURATION,CLIENTBOUND,client),PacketRegistry.id(State.CONFIGURATION,SERVERBOUND,server)},
                {PacketRegistry.id(State.PLAY,CLIENTBOUND,client),PacketRegistry.id(State.PLAY,SERVERBOUND,server)}
        };
    }
    private static int id(int[][] ids,State state,Direction direction) {
        int row=switch(state) {
            case CONFIGURATION -> 0;
            case PLAY -> 1;
            default -> throw new IllegalArgumentException("not Configuration or Play: "+state);
        };
        int result=ids[row][switch(direction) { case CLIENTBOUND -> 0; case SERVERBOUND -> 1; }];
        if(result<0) throw new IllegalArgumentException("not a packet in this state and direction");
        return result;
    }
}
