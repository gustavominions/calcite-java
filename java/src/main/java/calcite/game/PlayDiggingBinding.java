package calcite.game;

import calcite.wire.PlayBlockActionPackets;
import calcite.wire.ProtocolException;
import java.util.Objects;

/** Owner-thread link from authenticated Play packet bodies into the digging action controller. */
public final class PlayDiggingBinding {
    private static final PlayerDigging.Action[] ACTIONS = PlayerDigging.Action.values();
    private final PlayerDigging digging;

    public PlayDiggingBinding(PlayerDigging digging) { this.digging = Objects.requireNonNull(digging); }
    public static boolean supports(int packetId) { return packetId == PlayBlockActionPackets.ACTION_PACKET_ID; }

    public PlayerDigging.Result receive(byte[] body) throws ProtocolException {
        return receive(PlayBlockActionPackets.readAction(body));
    }

    public PlayerDigging.Result receive(PlayBlockActionPackets.PlayerAction packet) throws ProtocolException {
        if (packet.action() < 0 || packet.action() >= ACTIONS.length) throw new ProtocolException("invalid player action");
        return digging.receive(new PlayerDigging.Request(ACTIONS[packet.action()], BlockPos.unpack(packet.packedPosition()),
                packet.direction(), packet.sequence()));
    }

    public void beginNetworkTick() { digging.beginNetworkTick(); }
    public void tickGameMode() { digging.tickGameMode(); }

    /** These are packet bodies; the owner queues them to the audience before framing or encrypting. */
    public static byte[] ack(int sequence) { return PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Ack(sequence)); }
    public static byte[] blockUpdate(BlockPos pos, int visibleState) {
        return PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(pos.pack(), visibleState));
    }
    public static byte[] destruction(int entity, BlockPos pos, int stage) {
        return PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Destruction(entity, pos.pack(), stage & 255));
    }
    public static byte[] levelEvent(int kind, BlockPos pos, int data, boolean global) {
        return PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.LevelEvent(kind, pos.pack(), data, global));
    }
}
