package calcite.game;

import calcite.game.AuthoritativeMovement.Angles;
import calcite.game.AuthoritativeMovement.Outcome;
import calcite.game.AuthoritativeMovement.Rules;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import calcite.wire.ProtocolException;
import java.util.List;
import java.util.Objects;

public final class PlayMotionBindingTest {
    public static void main(String[] args) throws ProtocolException {
        var start = new Vec3(.5, -60, .5);
        var zeroAngle = new Angles(0, 0);
        var state = new AuthoritativeMovement(new MovementCollisionWorld(new MovementCollisionWorld.Geometry() {
            @Override public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot player, Aabb area, MovementCollisionWorld.Query query) {
                return List.of();
            }
            @Override public boolean isAir(AuthoritativeMovement.Snapshot player, BlockPos pos) { return true; }
        }), start, zeroAngle);
        var binding = new PlayMotionBinding(state, () -> Rules.DEFAULT, () -> true);
        checkSupported("accept_teleportation", true);
        checkSupported("move_player_pos", true);
        checkSupported("move_player_pos_rot", true);
        checkSupported("move_player_rot", true);
        checkSupported("move_player_status_only", true);
        checkSupported("client_tick_end", true);
        checkSupported("player_loaded", true);
        checkSupported("move_vehicle", false);
        checkSupported("keep_alive", false);

        var fresh = state.teleport(start, zeroAngle);
        var first = PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(fresh));
        equal(new PlayJoinBootstrap.PlayerPosition(1, .5, -60, .5, 0, 0, 0, 0, 0, 0), first, "join position packet");
        var ack = binding.receive(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(first.teleportId(),
                .5, -60, .5, 0, 0)));
        equal(Outcome.ACCEPTED, ack.result().outcome(), "binary teleport acknowledgement");
        equal(null, ack.correctionPacket(), "ack has no correction");
        binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        binding.beginOwnerTick();
        binding.endOwnerTick(true);
        binding.beginOwnerTick();

        var accepted = binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(1.5, -60, .5, 25, 0, 1)));
        equal(Outcome.ACCEPTED, accepted.result().outcome(), "binary movement reaches owner");
        equal(new Vec3(1.5, -60, .5), accepted.snapshot().position(), "owner position updated");
        equal(new Angles(25, 0), accepted.snapshot().facing(), "owner angle updated");
        equal(true, accepted.snapshot().physics().onGround(), "owner learns flags");
        binding.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
        binding.endOwnerTick(true);
        binding.beginOwnerTick();

        var denied = binding.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(1.5, -30, .5, 0)));
        equal(Outcome.TOO_QUICK, denied.result().outcome(), "binary speed gate");
        var correction = PlayJoinBootstrap.readPosition(denied.correctionPacket());
        equal(new PlayJoinBootstrap.PlayerPosition(2, 1.5, -60, .5, 0, 0, 0, 25, 0, 0), correction, "correction encodes old accepted position");
        equal(null, denied.disconnectKey(), "resynchronizes instead of disconnecting");
    }

    private static void checkSupported(String name, boolean work) {
        int id = PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.SERVERBOUND, name);
        equal(work, PlayMotionBinding.supports(id), name);
    }

    private static void equal(Object expected, Object actual, String item) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(item + ": expected " + expected + ", got " + actual);
    }
}
