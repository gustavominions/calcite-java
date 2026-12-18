package calcite.runtime;

import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.ProtocolException;
import calcite.world.PreparedOverworldTick;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Periodic game-age update for an owner of an already prepared world. */
public final class PlayWorldAgeSync {
    private PlayWorldAgeSync() {}

    /** Call in the successful global phase before the level increments game time. */
    public static Optional<byte[]> packet(long serverTick, PreparedOverworldTick world) throws ProtocolException {
        Objects.requireNonNull(world);
        if (serverTick % 20 != 0) return Optional.empty();
        // Periodic time sync has no world clock entries, unlike join and explicit clock updates.
        return Optional.of(PlayLevelInfoPackets.writeTime(new PlayLevelInfoPackets.Time(world.gameTime(), List.of())));
    }
}
