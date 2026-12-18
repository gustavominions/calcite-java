package calcite.wire;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Calcite's UUID-backed 779 locator-bar packets; it does not choose a link or compute its angle. */
public final class PlayWaypointPackets {
    private static final int PACKET_ID=id(CLIENTBOUND,"waypoint");
    private PlayWaypointPackets() {}

    public enum Operation { TRACK, UNTRACK, UPDATE }
    public record Icon(String style,OptionalInt rgb) {
        public static final Icon DEFAULT=new Icon("minecraft:default",OptionalInt.empty());
        public Icon {
            Objects.requireNonNull(style);Objects.requireNonNull(rgb);
            if(rgb.isPresent()&&(rgb.getAsInt()<0||rgb.getAsInt()>0xffffff))
                throw new IllegalArgumentException("waypoint color outside 24-bit RGB");
        }
    }
    public sealed interface Location permits Block,Chunk,Azimuth {}
    /** Wire uses three signed VarInts, not a packed BlockPos. */
    public record Block(int x,int y,int z) implements Location {}
    public record Chunk(int x,int z) implements Location {}
    public record Azimuth(float radians) implements Location {
        public Azimuth {
            if(!Float.isFinite(radians))throw new IllegalArgumentException("non-finite waypoint angle");
        }
    }

    public record Waypoint(Operation operation,UUID source,Icon icon,Optional<Location> where) {
        public Waypoint {
            Objects.requireNonNull(operation);Objects.requireNonNull(source);
            Objects.requireNonNull(icon);Objects.requireNonNull(where);
            if(operation==Operation.UNTRACK?where.isPresent()||!icon.equals(Icon.DEFAULT):where.isEmpty())
                throw new IllegalArgumentException("invalid waypoint operation, icon and location combination");
        }
        public static Waypoint track(UUID uuid,Icon icon,Location at){
            return new Waypoint(Operation.TRACK,uuid,icon,Optional.of(at));
        }
        public static Waypoint update(UUID uuid,Icon icon,Location at){
            return new Waypoint(Operation.UPDATE,uuid,icon,Optional.of(at));
        }
        public static Waypoint untrack(UUID uuid){
            return new Waypoint(Operation.UNTRACK,uuid,Icon.DEFAULT,Optional.empty());
        }
    }

    public static byte[] write(Waypoint waypoint)throws ProtocolException {
        var w=new PacketWriter(40).varInt(PACKET_ID).varInt(waypoint.operation().ordinal()).bool(true).uuid(waypoint.source());
        w.string(style(waypoint.icon().style()),MAX_STRING);
        var rgb=waypoint.icon().rgb();
        w.bool(rgb.isPresent());
        if(rgb.isPresent()){
            int c=rgb.getAsInt();
            w.u8(c>>>16).u8(c>>>8&255).u8(c&255);
        }
        if(waypoint.where().isEmpty())w.varInt(0);
        else switch(waypoint.where().orElseThrow()){
            case Block p -> w.varInt(1).varInt(p.x()).varInt(p.y()).varInt(p.z());
            case Chunk p -> w.varInt(2).varInt(p.x()).varInt(p.z());
            case Azimuth p -> w.varInt(3).f32(p.radians());
        }
        return finish(w);
    }

    private static String style(String value)throws ProtocolException {
        if(value.length()>MAX_STRING)throw new ProtocolException("waypoint style exceeds wire string limit");
        String canonical=ConfigurationPackets.id(value);
        if(canonical.length()>MAX_STRING)throw new ProtocolException("canonical waypoint style exceeds wire string limit");
        return canonical;
    }

    public static Waypoint read(byte[] body)throws ProtocolException {
        var r=expect(body,PACKET_ID);
        var op=switch(r.varInt()){
            case 0 -> Operation.TRACK;
            case 1 -> Operation.UNTRACK;
            case 2 -> Operation.UPDATE;
            default -> throw new ProtocolException("unknown waypoint operation");
        };
        if(!r.bool())throw new ProtocolException("Calcite UUID-only waypoint path does not accept string identifiers");
        UUID source=r.uuid();
        var style=style(r.string(MAX_STRING));
        var rgb=r.bool()?OptionalInt.of(r.u8()<<16|r.u8()<<8|r.u8()):OptionalInt.empty();
        var where=switch(r.varInt()){
            case 0 -> Optional.<Location>empty();
            case 1 -> Optional.<Location>of(new Block(r.varInt(),r.varInt(),r.varInt()));
            case 2 -> Optional.<Location>of(new Chunk(r.varInt(),r.varInt()));
            case 3 -> {
                float angle=r.f32();
                if(!Float.isFinite(angle))throw new ProtocolException("non-finite waypoint angle");
                yield Optional.<Location>of(new Azimuth(angle));
            }
            default -> throw new ProtocolException("unknown waypoint location type");
        };
        r.finish();
        var icon=new Icon(style,rgb);
        if(op==Operation.UNTRACK?where.isPresent()||!icon.equals(Icon.DEFAULT):where.isEmpty())
            throw new ProtocolException("non-canonical Calcite waypoint operation or empty icon");
        return new Waypoint(op,source,icon,where);
    }
}
