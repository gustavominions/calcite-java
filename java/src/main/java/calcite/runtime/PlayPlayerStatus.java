package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerEffects;
import calcite.game.PlayerStatus;
import calcite.game.PreparedRegeneration;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.ProtocolException;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Verified saved-player vitals for the idle peaceful Play scope. */
public final class PlayPlayerStatus {
    private static final float MAX_HEALTH = 20F;
    private final PlaySavedRealmTransfer.Anchor admission;
    private final Vec3 feet;
    private final Vitals state;
    private Thread owner;

    public PlayPlayerStatus(PlaySavedRealmTransfer.Anchor admission, Vec3 feet, CompoundTag saved, boolean regenerates)
            throws ProtocolException {
        this.admission = Objects.requireNonNull(admission);
        this.feet = Objects.requireNonNull(feet);
        state = new Vitals(saved, regenerates, false);
    }

    /** Shared mutable vitals for one player; accepting effects here does not bind a Play admission. */
    static final class Vitals {
        private final boolean regenerates;
        private final PlayerStatus vitals;
        private final PreparedRegeneration regeneration;
        private int ticks;

        Vitals(CompoundTag saved, boolean regenerates, boolean withRegeneration) throws ProtocolException {
            this.regenerates = regenerates;
            vitals = PlayerStatus.read(saved, MAX_HEALTH);
            if (!(vitals.health() > 0F) || vitals.food() < 1 || vitals.food() > 20
                    || !Float.isFinite(vitals.saturation()) || vitals.saturation() < 0F || vitals.saturation() > 20F
                    || !Float.isFinite(vitals.exhaustion()) || vitals.exhaustion() < 0F || vitals.exhaustion() > 40F
                    || vitals.foodTimer() < 0 || vitals.foodTimer() >= 80 || vitals.air() != 300 || vitals.frozen() != 0
                    || vitals.absorption() != 0F || !Float.isFinite(vitals.experience().progress()))
                throw new ProtocolException("saved peaceful vitals are outside the documented stationary scope");
            try {
                regeneration = withRegeneration ? PreparedRegeneration.read(saved, vitals) : null;
            } catch (IllegalArgumentException outsideScope) {
                throw new ProtocolException(outsideScope.getMessage());
            }
        }

        // Called only for a player's actual doTick, even if the world is frozen.
        List<PlayerEffects.Event<Void>> tickPlayer() throws ProtocolException {
            var events = regeneration == null ? List.<PlayerEffects.Event<Void>>of() : regeneration.tickPlayer();
            vitals.tickRegeneration(++ticks, true, regenerates, MAX_HEALTH);
            if (vitals.tickFood(0, regenerates, MAX_HEALTH))
                throw new ProtocolException("starvation is outside the saved peaceful vitals scope");
            return events;
        }

        PlayerEffectPresentation.Snapshot effects() throws ProtocolException {
            if (regeneration == null) throw new ProtocolException("no player effect state was admitted");
            return regeneration.presentation();
        }

        CompoundTag saved(CompoundTag retained) {
            var updated = vitals.write(retained);
            return regeneration == null ? updated : regeneration.writeEffects(updated);
        }
    }

    void attach(PlaySavedRealmTransfer.Anchor anchor, AuthoritativeMovement.Snapshot initial) throws ProtocolException {
        if (owner != null || admission != anchor) throw new ProtocolException("player vitals belong to a different admission");
        checkPose(initial);
        owner = Thread.currentThread();
    }

    void checkPose(AuthoritativeMovement.Snapshot snapshot) throws ProtocolException {
        if (!snapshot.position().equals(feet) || !snapshot.profile().equals(AuthoritativeMovement.Profile.SURVIVAL))
            throw new ProtocolException("saved peaceful vitals require stationary ordinary survival");
    }

    void tick(AuthoritativeMovement.Snapshot snapshot, Consumer<byte[]> send) throws ProtocolException {
        checkOwner(admission);
        checkPose(snapshot);
        // doTick runs for admitted survival, not just after the motion load/teleport acknowledgements
        state.tickPlayer();
        state.vitals.pollHealth(false).ifPresent(health -> send.accept(PlayRespawnPackets.writeHealth(health)));
        state.vitals.pollExperience().ifPresent(xp -> send.accept(PlayRespawnPackets.writeExperience(xp)));
    }

    public CompoundTag saved(PlaySavedRealmTransfer.Anchor anchor, CompoundTag retained) throws ProtocolException {
        checkOwner(anchor);
        return state.saved(retained);
    }

    private void checkOwner(PlaySavedRealmTransfer.Anchor anchor) throws ProtocolException {
        if (owner != Thread.currentThread() || anchor != admission)
            throw new ProtocolException("player vitals must stay with their admitted owner");
    }
}
