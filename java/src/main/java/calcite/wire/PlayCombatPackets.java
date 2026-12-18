package calcite.wire;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Five clientbound 779 combat presentation packets. No game damage calculation or execution. */
public final class PlayCombatPackets {
    private static final int DAMAGE = id(CLIENTBOUND, "damage_event");
    private static final int HURT = id(CLIENTBOUND, "hurt_animation");
    private static final int END = id(CLIENTBOUND, "player_combat_end");
    private static final int ENTER = id(CLIENTBOUND, "player_combat_enter");
    private static final int KILL = id(CLIENTBOUND, "player_combat_kill");

    private PlayCombatPackets() {}

    public sealed interface Packet permits Damage, HurtAnimation, EnterCombat, EndCombat, DeathScreen {
        byte[] encode() throws IOException;
    }
    public record Position(double x, double y, double z) {}

    /**
     * The type is the synchronized damage_type registry ID, not a built-in enum.
     * Cause and direct remain separate and both survive an explicit position on the wire.
     */
    public record Damage(int entity, int damageType, OptionalInt cause, OptionalInt direct,
                         Optional<Position> sourcePosition) implements Packet {
        public Damage {
            if (damageType < 0) throw new IllegalArgumentException("negative damage-type network ID");
            requireReference(cause);
            requireReference(direct);
            Objects.requireNonNull(sourcePosition);
        }
        @Override public byte[] encode() throws ProtocolException {
            var w = new PacketWriter(44).varInt(DAMAGE).varInt(entity).varInt(damageType)
                    .varInt(wireReference(cause)).varInt(wireReference(direct)).bool(sourcePosition.isPresent());
            if (sourcePosition.isPresent()) {
                var p = sourcePosition.orElseThrow();
                w.f64(p.x()).f64(p.y()).f64(p.z());
            }
            return finish(w);
        }
    }
    public record HurtAnimation(int entity, float yaw) implements Packet {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(10).varInt(HURT).varInt(entity).f32(yaw));
        }
    }
    public enum EnterCombat implements Packet {
        INSTANCE;
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(1).varInt(ENTER));
        }
    }
    public record EndCombat(int duration) implements Packet {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(6).varInt(END).varInt(duration));
        }
    }
    public record DeathScreen(int player, NbtCodec.Tag message) implements Packet {
        public DeathScreen {
            if (!isComponent(message)) throw new IllegalArgumentException("not a death-screen text component root");
        }
        @Override public byte[] encode() throws IOException {
            return finish(new PacketWriter().varInt(KILL).varInt(player).raw(NbtCodec.writeNetwork(message)));
        }
    }

    public static Packet decode(byte[] body) throws IOException {
        var r = reader(body);
        int id = r.varInt();
        Packet out;
        if (id == DAMAGE) {
            int entity = r.varInt();
            int damageType = r.varInt();
            if (damageType < 0) throw new ProtocolException("negative damage-type network ID");
            var cause = readReference(r);
            var direct = readReference(r);
            var position = r.bool() ? Optional.of(new Position(r.f64(), r.f64(), r.f64())) : Optional.<Position>empty();
            out = new Damage(entity, damageType, cause, direct, position);
        } else if (id == HURT) out = new HurtAnimation(r.varInt(), r.f32());
        else if (id == ENTER) out = EnterCombat.INSTANCE;
        else if (id == END) out = new EndCombat(r.varInt());
        else if (id == KILL) {
            int player = r.varInt();
            var message = NbtCodec.readNetwork(r, NbtCodec.DEFAULT_LIMITS);
            if (!isComponent(message)) throw new ProtocolException("not a death-screen text component root");
            out = new DeathScreen(player, message);
        } else throw new ProtocolException("not a combat presentation packet: " + id);
        r.finish();
        return out;
    }

    private static boolean isComponent(NbtCodec.Tag tag) {
        return tag instanceof NbtCodec.StringTag || tag instanceof NbtCodec.ListTag
                || tag instanceof NbtCodec.CompoundTag;
    }
    private static OptionalInt readReference(PacketReader r) throws ProtocolException {
        int wire = r.varInt();
        if (wire < 0) throw new ProtocolException("negative combat entity discriminator");
        return wire == 0 ? OptionalInt.empty() : OptionalInt.of(wire - 1);
    }
    private static int wireReference(OptionalInt id) { return id.isPresent() ? id.getAsInt() + 1 : 0; }
    private static void requireReference(OptionalInt id) {
        Objects.requireNonNull(id);
        if (id.isPresent() && (id.getAsInt() < 0 || id.getAsInt() == Integer.MAX_VALUE))
            throw new IllegalArgumentException("combat entity reference exceeds the positive ID+1 wire domain");
    }
}
