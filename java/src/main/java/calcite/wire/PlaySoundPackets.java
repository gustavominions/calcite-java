package calcite.wire;

import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 positional, entity, and stop-sound effects; no playback, distance, or audience policy. */
public final class PlaySoundPackets {
    private static final int SOUND = id(CLIENTBOUND, "sound");
    private static final int ENTITY = id(CLIENTBOUND, "sound_entity");
    private static final int STOP = id(CLIENTBOUND, "stop_sound");

    private PlaySoundPackets() {}

    /** Protocol 779 sound-source IDs, in order (singular command names may differ). */
    public enum Source { MASTER, MUSIC, RECORDS, WEATHER, BLOCKS, HOSTILE, NEUTRAL, PLAYERS, AMBIENT, VOICE, UI }
    private static final Source[] SOURCES = Source.values();

    public sealed interface Holder permits Registered, Direct {}
    /** Zero-based sound_event ID in the connection registry, not the ID+1 wire discriminator. */
    public record Registered(int registryId) implements Holder {
        public Registered {
            if (registryId < 0 || registryId == Integer.MAX_VALUE)
                throw new IllegalArgumentException("sound registry ID cannot be encoded as a positive VarInt + 1");
        }
    }
    /** Absence of a fixed range means the classic volume-dependent range. */
    public record Direct(String name, Optional<Float> fixedRange) implements Holder {
        public Direct { Objects.requireNonNull(name); Objects.requireNonNull(fixedRange); }
    }

    /** Raw signed eighth-block units, retained even at the representational extremes. */
    public record Position(int eighthX, int eighthY, int eighthZ) {
        /** The original narrows toward zero and saturates; it does not floor negatives. */
        public static Position fromBlocks(double x, double y, double z) {
            return new Position((int)(x * 8.0), (int)(y * 8.0), (int)(z * 8.0));
        }
        public double x() { return eighthX / 8.0; }
        public double y() { return eighthY / 8.0; }
        public double z() { return eighthZ / 8.0; }
    }

    public sealed interface Packet permits At, FromEntity, Stop {
        byte[] encode() throws ProtocolException;
    }
    public record At(Holder holder, Source source, Position position, float volume, float pitch, long seed) implements Packet {
        public At {
            Objects.requireNonNull(holder); Objects.requireNonNull(source); Objects.requireNonNull(position);
        }
        @Override public byte[] encode() throws ProtocolException {
            var w = new PacketWriter(32).varInt(SOUND);
            writeHolder(w, holder);
            w.varInt(source.ordinal()).i32(position.eighthX()).i32(position.eighthY()).i32(position.eighthZ());
            return finish(w.f32(volume).f32(pitch).i64(seed));
        }
    }
    public record FromEntity(Holder holder, Source source, int entity, float volume, float pitch, long seed) implements Packet {
        public FromEntity { Objects.requireNonNull(holder); Objects.requireNonNull(source); }
        @Override public byte[] encode() throws ProtocolException {
            var w = new PacketWriter(24).varInt(ENTITY);
            writeHolder(w, holder);
            return finish(w.varInt(source.ordinal()).varInt(entity).f32(volume).f32(pitch).i64(seed));
        }
    }
    /** Absence in both fields stops all sounds; each field independently narrows that filter. */
    public record Stop(Optional<Source> source, Optional<String> name) implements Packet {
        public Stop { Objects.requireNonNull(source); Objects.requireNonNull(name); }
        @Override public byte[] encode() throws ProtocolException {
            int flags = (source.isPresent() ? 1 : 0) | (name.isPresent() ? 2 : 0);
            var w = new PacketWriter(24).varInt(STOP).u8(flags);
            if (source.isPresent()) w.varInt(source.orElseThrow().ordinal());
            if (name.isPresent()) w.string(checkedName(name.orElseThrow()), MAX_STRING);
            return finish(w);
        }
    }

    public static Packet decode(byte[] bytes) throws ProtocolException {
        var r = reader(bytes);
        int id = r.varInt();
        Packet packet;
        if (id == SOUND || id == ENTITY) {
            Holder holder = readHolder(r);
            Source source = source(r.varInt());
            if (id == SOUND) {
                var position = new Position(r.i32(), r.i32(), r.i32());
                packet = new At(holder, source, position, r.f32(), r.f32(), r.i64());
            } else {
                packet = new FromEntity(holder, source, r.varInt(), r.f32(), r.f32(), r.i64());
            }
        } else if (id == STOP) {
            int flags = r.u8();
            if ((flags & ~3) != 0) throw new ProtocolException("unknown stop-sound flags");
            var source = (flags & 1) != 0 ? Optional.of(SOURCES[r.ordinal(SOURCES.length)]) : Optional.<Source>empty();
            var name = (flags & 2) != 0 ? Optional.of(checkedName(r.string(MAX_STRING))) : Optional.<String>empty();
            packet = new Stop(source, name);
        } else {
            throw new ProtocolException("not a Play sound packet: " + id);
        }
        r.finish();
        return packet;
    }

    private static Source source(int id) throws ProtocolException {
        if (id < 0 || id >= SOURCES.length) throw new ProtocolException("unknown sound source " + id);
        return SOURCES[id];
    }
    private static void writeHolder(PacketWriter w, Holder holder) throws ProtocolException {
        switch (holder) {
            case Registered r -> w.varInt(r.registryId() + 1);
            case Direct d -> {
                w.varInt(0).string(checkedName(d.name()), MAX_STRING).bool(d.fixedRange().isPresent());
                if (d.fixedRange().isPresent()) w.f32(d.fixedRange().orElseThrow());
            }
        }
    }
    private static Holder readHolder(PacketReader r) throws ProtocolException {
        int wireId = r.varInt();
        if (wireId < 0) throw new ProtocolException("negative sound holder discriminator");
        if (wireId != 0) return new Registered(wireId - 1);
        String name = checkedName(r.string(MAX_STRING));
        return new Direct(name, r.bool() ? Optional.of(r.f32()) : Optional.empty());
    }
    private static String checkedName(String raw) throws ProtocolException {
        if (raw.length() > MAX_STRING) throw new ProtocolException("sound identifier exceeds wire string limit");
        String normalized = ConfigurationPackets.id(raw);
        if (normalized.length() > MAX_STRING) throw new ProtocolException("sound identifier exceeds wire string limit");
        return normalized;
    }
}
