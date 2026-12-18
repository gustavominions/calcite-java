package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/**
 * Eleven contiguous packets in the clean fresh-join case, through server_data. Optional plugin,
 * scoreboard, tab-list and subsequent world state packets require their owning services.
 */
public final class PlayJoinBootstrap {
    private static final int EVENT = id(CLIENTBOUND,"entity_event"), POSITION = id(CLIENTBOUND,"player_position");
    private static final int DATA = id(CLIENTBOUND,"server_data");
    private PlayJoinBootstrap() {}

    public record EntityEvent(int entityId, byte event) {}
    public record PlayerPosition(int teleportId, double x, double y, double z, double dx, double dy, double dz,
                                 float yaw, float pitch, int relativeFlags) {}
    public record ServerData(NbtCodec.Tag motd, Optional<byte[]> icon) {
        public ServerData {
            Objects.requireNonNull(motd);
            icon = icon.map(bytes -> {
                if (bytes.length > MAX_PAYLOAD) throw new IllegalArgumentException("server icon exceeds wire budget");
                return bytes.clone();
            });
        }
        @Override public Optional<byte[]> icon() { return icon.map(byte[]::clone); }
    }
    public record Bootstrap(PlayJoinPackets.Prefix prefix, PlayRecipePackets.Update recipes, EntityEvent permissions,
                            CommandTreePacket.Tree commands, PlayRecipePackets.BookSettings bookSettings,
                            PlayRecipePackets.BookAdd book, PlayerPosition position, ServerData data) {
        public Bootstrap {
            Objects.requireNonNull(prefix); Objects.requireNonNull(recipes); Objects.requireNonNull(permissions);
            Objects.requireNonNull(commands); Objects.requireNonNull(bookSettings); Objects.requireNonNull(book);
            Objects.requireNonNull(position); Objects.requireNonNull(data);
            if (prefix.login().entityId() != permissions.entityId()) throw new IllegalArgumentException("permission event is for a different entity");
        }
        public List<byte[]> encode() throws IOException {
            var packets = new ArrayList<byte[]>(11);
            packets.addAll(prefix.encode());
            packets.add(PlayRecipePackets.writeUpdate(recipes));
            packets.add(writeEntityEvent(permissions));
            packets.add(CommandTreePacket.write(commands));
            packets.add(PlayRecipePackets.writeBookSettings(bookSettings));
            packets.add(PlayRecipePackets.writeBookAdd(book));
            packets.add(writePosition(position));
            packets.add(writeServerData(data));
            return List.copyOf(packets);
        }
    }
    public static byte[] writeEntityEvent(EntityEvent value) {
        return new PacketWriter(6).varInt(EVENT).i32(value.entityId()).u8(Byte.toUnsignedInt(value.event())).toByteArray();
    }
    public static EntityEvent readEntityEvent(byte[] body) throws ProtocolException {
        var r = expect(body,EVENT);
        var value = new EntityEvent(r.i32(),(byte)r.u8());
        r.finish(); return value;
    }
    public static byte[] writePosition(PlayerPosition v) {
        return new PacketWriter(66).varInt(POSITION).varInt(v.teleportId()).f64(v.x()).f64(v.y()).f64(v.z())
                .f64(v.dx()).f64(v.dy()).f64(v.dz()).f32(v.yaw()).f32(v.pitch()).i32(v.relativeFlags()).toByteArray();
    }
    public static PlayerPosition readPosition(byte[] p) throws ProtocolException {
        var r = expect(p,POSITION);
        var value = new PlayerPosition(r.varInt(),r.f64(),r.f64(),r.f64(),r.f64(),r.f64(),r.f64(),r.f32(),r.f32(),r.i32());
        r.finish(); return value;
    }
    public static byte[] writeServerData(ServerData value) throws IOException {
        var w = new PacketWriter().varInt(DATA).raw(NbtCodec.writeNetwork(value.motd())).bool(value.icon.isPresent());
        if (value.icon.isPresent()) w.byteArray(value.icon.get(),MAX_PAYLOAD);
        return finish(w);
    }
    public static ServerData readServerData(byte[] body) throws IOException {
        var r = expect(body,DATA); var motd = NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
        var icon = r.bool() ? Optional.of(r.byteArray(MAX_PAYLOAD)) : Optional.<byte[]>empty();
        r.finish(); return new ServerData(motd,icon);
    }
}
