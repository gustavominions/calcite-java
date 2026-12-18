package calcite.wire;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.expect;
import static calcite.wire.PlayPacketSupport.id;
import static calcite.wire.PlayPacketSupport.reader;

/** Pinned Minecraft 26.4.1 Play block-action and prediction-correction packet bodies. */
public final class PlayBlockActionPackets {
    public static final int ACTION_PACKET_ID = id(SERVERBOUND, "player_action");
    private static final int ACK = id(CLIENTBOUND, "block_changed_ack");
    private static final int DESTRUCTION = id(CLIENTBOUND, "block_destruction");
    private static final int UPDATE = id(CLIENTBOUND, "block_update");
    private static final int EVENT = id(CLIENTBOUND, "level_event");

    private PlayBlockActionPackets() {}

    /** Direction and sequence stay raw; server ownership code decides how to interpret them. */
    public record PlayerAction(int action, long packedPosition, int direction, int sequence) {}

    public sealed interface ServerPacket permits Ack, Destruction, Update, LevelEvent {}
    public record Ack(int sequence) implements ServerPacket {}
    public record Destruction(int entityId, long packedPosition, int unsignedStage) implements ServerPacket {}
    public record Update(long packedPosition, int stateId) implements ServerPacket {}
    public record LevelEvent(int kind, long packedPosition, int data, boolean global) implements ServerPacket {}

    public static PlayerAction readAction(byte[] body) throws ProtocolException {
        var r = expect(body, ACTION_PACKET_ID);
        int action = r.varInt();
        if (action < 0 || action >= 10) throw new ProtocolException("Player action index " + action + " out of bounds for length 10");
        var actionPacket = new PlayerAction(action, r.i64(), r.u8(), r.varInt());
        r.finish();
        return actionPacket;
    }

    public static byte[] writeAction(PlayerAction packet) {
        if (packet.action() < 0 || packet.action() >= 10) throw new IllegalArgumentException("player action out of range");
        return new PacketWriter(20).varInt(ACTION_PACKET_ID).varInt(packet.action()).i64(packet.packedPosition())
                .u8(packet.direction()).varInt(packet.sequence()).toByteArray();
    }

    /** Dispatch among these four response packets, not the whole Play registry. */
    public static ServerPacket readResponse(byte[] body) throws ProtocolException {
        var r = reader(body);
        int id = r.varInt();
        ServerPacket packet;
        if (id == ACK) packet = new Ack(r.varInt());
        else if (id == DESTRUCTION) packet = new Destruction(r.varInt(), r.i64(), r.u8());
        else if (id == UPDATE) packet = new Update(r.i64(), r.varInt());
        else if (id == EVENT) packet = new LevelEvent(r.i32(), r.i64(), r.i32(), r.bool());
        else throw new ProtocolException("Not a block action response packet: " + id);
        r.finish();
        return packet;
    }

    public static byte[] writeResponse(ServerPacket packet) {
        var w = new PacketWriter(19);
        switch (packet) {
            case Ack p -> w.varInt(ACK).varInt(p.sequence());
            case Destruction p -> w.varInt(DESTRUCTION).varInt(p.entityId()).i64(p.packedPosition()).u8(p.unsignedStage());
            case Update p -> w.varInt(UPDATE).i64(p.packedPosition()).varInt(p.stateId());
            case LevelEvent p -> w.varInt(EVENT).i32(p.kind()).i64(p.packedPosition()).i32(p.data()).bool(p.global());
        }
        return w.toByteArray();
    }
}
