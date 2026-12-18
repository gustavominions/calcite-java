package calcite.game;

import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayJoinPackets;
import calcite.wire.ProtocolException;
import java.util.Objects;

/** Authenticated owner adapter; only dispatches the three held-input Play packet bodies. */
public final class PlayHeldInputBinding<S> {
    private final PlayerHeldInput<S> owner;

    public PlayHeldInputBinding(PlayerHeldInput<S> owner) { this.owner = Objects.requireNonNull(owner); }

    public void receive(byte[] body) throws ProtocolException {
        switch (PlayHeldInputPackets.read(body)) {
            case PlayHeldInputPackets.Carried p -> owner.select(p.slot());
            case PlayHeldInputPackets.Input p -> owner.input(p.flags());
            case PlayHeldInputPackets.Punch p -> owner.punch();
        }
    }

    public static byte[] heldSlot(int slot) { return PlayJoinPackets.writeHeldSlot(slot); }

    public static byte[] swing(int entity, Hand hand, PlayerHeldInput.Animation animation) {
        return PlayHeldInputPackets.writeSwing(new PlayHeldInputPackets.SwingAnimation(entity, hand.ordinal(),
                animation.kind().ordinal(), animation.duration()));
    }
}
