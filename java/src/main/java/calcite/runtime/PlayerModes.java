package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.wire.PlayJoinPackets;

/** Conversion between the saved Play game mode and the movement owner. */
public final class PlayerModes {
    private PlayerModes() {}

    public static PlayJoinPackets.GameMode fromMovement(AuthoritativeMovement.Mode mode) {
        return switch(mode) {
            case SURVIVAL -> PlayJoinPackets.GameMode.SURVIVAL;
            case CREATIVE -> PlayJoinPackets.GameMode.CREATIVE;
            case ADVENTURE -> PlayJoinPackets.GameMode.ADVENTURE;
            case SPECTATOR -> PlayJoinPackets.GameMode.SPECTATOR;
        };
    }

    static AuthoritativeMovement.Mode toMovement(PlayJoinPackets.GameMode mode) {
        return switch(mode) {
            case SURVIVAL -> AuthoritativeMovement.Mode.SURVIVAL;
            case CREATIVE -> AuthoritativeMovement.Mode.CREATIVE;
            case ADVENTURE -> AuthoritativeMovement.Mode.ADVENTURE;
            case SPECTATOR -> AuthoritativeMovement.Mode.SPECTATOR;
        };
    }
}
