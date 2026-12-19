package calcite.plugin;

import calcite.runtime.RegionScheduler;
import calcite.wire.LoginPackets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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

    public record Net(long liveConnection, int protocolState) {
        public Net {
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
        private Region(long region, long world, boolean singleOwner) {
            this.region = region; this.world = world; this.singleOwner = singleOwner;
        }

        /** For a trusted single-owner server whose world and region ownership are already settled. */
        public static Region forOwner(long region, long world) {
            if (!new CalciteV1.Handle(world).isKind(CalciteV1WorldView.WORLD_KIND))
                throw new IllegalArgumentException("not a world handle");
            return new Region(region, world, true);
        }

        public static Region forTurn(RegionScheduler.Turn<?> turn, CalciteV1ChunkView.World world) {
            boolean ownsWorld = turn.layout().regions().stream().anyMatch(
                    r -> r.id() == turn.actor() && r.dim() == world.dimension());
            if (!ownsWorld) throw new IllegalArgumentException("not a region actor for this world");
            return new Region(turn.actor(), world.handle(), false);
        }

        long world() { return world; }
        boolean singleOwner() { return singleOwner; }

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
