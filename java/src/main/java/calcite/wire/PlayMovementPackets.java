package calcite.wire;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned play movement wire layout. Authoritative collision and numeric rules belong to gameplay. */
public final class PlayMovementPackets {
    private static final int ACCEPT = id(SERVERBOUND,"accept_teleportation");
    private static final int POS = id(SERVERBOUND,"move_player_pos"), POS_ROT = id(SERVERBOUND,"move_player_pos_rot");
    private static final int ROT = id(SERVERBOUND,"move_player_rot"), STATUS = id(SERVERBOUND,"move_player_status_only");
    private static final int END = id(SERVERBOUND,"client_tick_end"), LOADED = id(SERVERBOUND,"player_loaded");

    private static final VarHandle LONG_BE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle INT_BE = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);

    private PlayMovementPackets() {}
    public sealed interface Inbound permits TeleportAccepted, Movement, TickEnd, PlayerLoaded {}
    public sealed interface Movement extends Inbound permits Position, PositionRotation, Rotation, StatusOnly {
        int flags();
        default boolean onGround() { return (flags() & 1) != 0; }
        default boolean horizontalCollision() { return (flags() & 2) != 0; }
    }
    public record TeleportAccepted(int teleportId, double x, double y, double z, float yaw, float pitch) implements Inbound {}
    public record Position(double x, double y, double z, int flags) implements Movement {}
    public record PositionRotation(double x, double y, double z, float yaw, float pitch, int flags) implements Movement {}
    public record Rotation(float yaw, float pitch, int flags) implements Movement {}
    public record StatusOnly(int flags) implements Movement {}
    public record TickEnd() implements Inbound {}
    public record PlayerLoaded() implements Inbound {}

    public static Inbound read(byte[] body) throws ProtocolException {
        // Only the five canonical one-byte IDs with their exact body sizes bypass the reader.
        int first = body.length == 0 ? -1 : body[0];
        if (first == POS && body.length == 26)
            return new Position(f64(body,1),f64(body,9),f64(body,17),body[25]&255);
        if (first == POS_ROT && body.length == 34)
            return new PositionRotation(f64(body,1),f64(body,9),f64(body,17),f32(body,25),f32(body,29),body[33]&255);
        if (first == ROT && body.length == 10) return new Rotation(f32(body,1),f32(body,5),body[9]&255);
        if (first == STATUS && body.length == 2) return new StatusOnly(body[1]&255);
        if (first == END && body.length == 1) return new TickEnd();

        var r = reader(body);
        int id = r.varInt();
        Inbound v;
        if (id == ACCEPT) v = new TeleportAccepted(r.varInt(),r.f64(),r.f64(),r.f64(),r.f32(),r.f32());
        else if (id == POS) v = new Position(r.f64(),r.f64(),r.f64(),r.u8());
        else if (id == POS_ROT) v = new PositionRotation(r.f64(),r.f64(),r.f64(),r.f32(),r.f32(),r.u8());
        else if (id == ROT) v = new Rotation(r.f32(),r.f32(),r.u8());
        else if (id == STATUS) v = new StatusOnly(r.u8());
        else if (id == END) v = new TickEnd();
        else if (id == LOADED) v = new PlayerLoaded();
        else throw new ProtocolException("Not a supported serverbound movement packet: " + id);
        r.finish();
        return v;
    }
    private static double f64(byte[] body,int offset){return Double.longBitsToDouble((long)LONG_BE.get(body,offset));}
    private static float f32(byte[] body,int offset){return Float.intBitsToFloat((int)INT_BE.get(body,offset));}

    public static byte[] write(Inbound v) {
        var w = new PacketWriter(40);
        switch (v) {
            case TeleportAccepted p -> w.varInt(ACCEPT).varInt(p.teleportId()).f64(p.x()).f64(p.y()).f64(p.z()).f32(p.yaw()).f32(p.pitch());
            case Position p -> w.varInt(POS).f64(p.x()).f64(p.y()).f64(p.z()).u8(p.flags());
            case PositionRotation p -> w.varInt(POS_ROT).f64(p.x()).f64(p.y()).f64(p.z()).f32(p.yaw()).f32(p.pitch()).u8(p.flags());
            case Rotation p -> w.varInt(ROT).f32(p.yaw()).f32(p.pitch()).u8(p.flags());
            case StatusOnly p -> w.varInt(STATUS).u8(p.flags());
            case TickEnd ignored -> w.varInt(END);
            case PlayerLoaded ignored -> w.varInt(LOADED);
        }
        return w.toByteArray();
    }
}
