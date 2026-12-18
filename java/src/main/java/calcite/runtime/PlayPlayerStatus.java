package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerStatus;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.ProtocolException;
import java.util.Objects;
import java.util.function.Consumer;

/** Verified saved-player vitals for the idle peaceful Play scope. */
public final class PlayPlayerStatus {
    private static final float MAX_HEALTH = 20F;
    private final PlaySavedRealmTransfer.Anchor admission;
    private final Vec3 feet;
    private final boolean regenerates;
    private final PlayerStatus vitals;
    private Thread owner;
    private int ticks;

    public PlayPlayerStatus(PlaySavedRealmTransfer.Anchor admission, Vec3 feet, CompoundTag saved, boolean regenerates)
            throws ProtocolException {
        this.admission = Objects.requireNonNull(admission);
        this.feet = Objects.requireNonNull(feet);
        this.regenerates = regenerates;
        vitals = PlayerStatus.read(saved, MAX_HEALTH);
        if (!(vitals.health() > 0F) || vitals.food() < 1 || vitals.food() > 20
                || !Float.isFinite(vitals.saturation()) || vitals.saturation() < 0F || vitals.saturation() > 20F
                || !Float.isFinite(vitals.exhaustion()) || vitals.exhaustion() < 0F || vitals.exhaustion() > 40F
                || vitals.foodTimer() < 0 || vitals.foodTimer() >= 80 || vitals.air() != 300 || vitals.frozen() != 0
                || vitals.absorption() != 0F || !Float.isFinite(vitals.experience().progress()))
            throw new ProtocolException("saved peaceful vitals are outside the documented stationary scope");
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
        vitals.tickRegeneration(++ticks, true, regenerates, MAX_HEALTH);
        if (vitals.tickFood(0, regenerates, MAX_HEALTH))
            throw new ProtocolException("starvation is outside the saved peaceful vitals scope");
        vitals.pollHealth(false).ifPresent(health -> send.accept(PlayRespawnPackets.writeHealth(health)));
        vitals.pollExperience().ifPresent(xp -> send.accept(PlayRespawnPackets.writeExperience(xp)));
    }

    public CompoundTag saved(PlaySavedRealmTransfer.Anchor anchor, CompoundTag retained) throws ProtocolException {
        checkOwner(anchor);
        return vitals.write(retained);
    }

    private void checkOwner(PlaySavedRealmTransfer.Anchor anchor) throws ProtocolException {
        if (owner != Thread.currentThread() || anchor != admission)
            throw new ProtocolException("player vitals must stay with their admitted owner");
    }
}
