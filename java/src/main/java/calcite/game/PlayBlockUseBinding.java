package calcite.game;

import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ProtocolException;
import java.util.Objects;

/** Owner-thread binding for a decoded Play body, not a production listener or world owner. */
public final class PlayBlockUseBinding<S, P> {
    private final PlayerBlockUse<S, P> owner;

    public PlayBlockUseBinding(PlayerBlockUse<S, P> owner) { this.owner = Objects.requireNonNull(owner); }

    public PlayerBlockUse.Result receive(byte[] body) throws ProtocolException {
        var packet = PlayBlockUsePackets.read(body);
        return owner.receive(new PlayerBlockUse.Request(packet.hand(), BlockPos.unpack(packet.packedPosition()),
                packet.direction(), packet.x(), packet.y(), packet.z(), packet.inside(), packet.border(),
                packet.sequence()));
    }
}
