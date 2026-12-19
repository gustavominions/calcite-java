package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerEffects;
import calcite.game.PlayerHurt;
import calcite.game.PlayerStatus;
import calcite.game.PreparedRegeneration;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityMetadata.Decimal;
import calcite.wire.PlayEntityMetadata.EntityEffectParticles;
import calcite.wire.PlayEntityMetadata.Field;
import calcite.wire.PlayEntityMetadata.Flag;
import calcite.wire.PlayMobEffectPackets;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/** Verified saved-player vitals for the idle peaceful Play scope. */
public final class PlayPlayerStatus {
    private static final float MAX_HEALTH = 20F;
    private static final int HEALTH_METADATA_SLOT = 9;
    private final PlaySavedRealmTransfer.Anchor admission;
    private final Vec3 feet;
    private final Vitals state;
    private final Consumer<PlayerEffects.Changed<Void>> criteria;
    private Thread owner;

    public PlayPlayerStatus(PlaySavedRealmTransfer.Anchor admission, Vec3 feet, CompoundTag saved, boolean regenerates)
            throws ProtocolException {
        this(admission, feet, saved, regenerates, null);
    }

    private PlayPlayerStatus(PlaySavedRealmTransfer.Anchor admission, Vec3 feet, CompoundTag saved, boolean regenerates,
                            Consumer<PlayerEffects.Changed<Void>> criteria) throws ProtocolException {
        this.admission = Objects.requireNonNull(admission);
        this.feet = Objects.requireNonNull(feet);
        this.criteria = criteria;
        state = new Vitals(saved, regenerates, criteria != null);
    }

    /** Only the explicit prepared owner may provide the effect notices' observer. */
    public static PlayPlayerStatus preparedRegeneration(PlaySavedRealmTransfer.Anchor admission, Vec3 feet,
            CompoundTag saved, boolean regenerates, Consumer<PlayerEffects.Changed<Void>> criteria)
            throws ProtocolException {
        return new PlayPlayerStatus(admission, feet, saved, regenerates, Objects.requireNonNull(criteria));
    }

    boolean hasPreparedRegeneration() { return criteria != null; }

    PlayerEffectPresentation.Snapshot initialEffects(PlaySavedRealmTransfer.Anchor anchor) throws ProtocolException {
        if (owner != null || admission != anchor)
            throw new ProtocolException("initial effects require the exact staged placement");
        return state.effects();
    }

    Optional<byte[]> trackPreparedRegeneration() throws IOException {
        checkOwner(admission);
        if (!hasPreparedRegeneration())
            throw new ProtocolException("prepared tracker requires admitted regeneration");
        var fields = state.takeTrackedMetadata();
        return fields.isEmpty() ? Optional.empty()
                : Optional.of(PlayEntityMetadata.write(new PlayEntityMetadata.Update(admission.entity(), fields)));
    }

    /** Base effect events precede the resulting health and XP observations, not tracker metadata. */
    record PlayerTurn(List<PlayerEffects.Event<Void>> effects, Optional<PlayRespawnPackets.Health> health,
                      Optional<PlayRespawnPackets.Experience> experience) {
        PlayerTurn { effects = List.copyOf(effects); }
    }

    @FunctionalInterface
    private interface EffectNotice {
        void tell(PlayerEffects.Event<Void> event) throws ProtocolException;
    }

    /** Shared mutable vitals for one player; accepting effects here does not bind a Play admission. */
    static final class Vitals {
        private final boolean regenerates;
        private final PlayerStatus vitals;
        private final PlayerHurt hurt;
        private final PreparedRegeneration regeneration;
        private int ticks;
        private boolean showedEffectParticles, ambientEffects;

        Vitals(CompoundTag saved, boolean regenerates, boolean withRegeneration) throws ProtocolException {
            this.regenerates = regenerates;
            vitals = PlayerStatus.read(saved, MAX_HEALTH);
            hurt = PlayerHurt.read(saved, vitals);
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
        PlayerTurn tickPlayer() throws ProtocolException {
            return tickPlayer(event -> {});
        }

        private PlayerTurn tickPlayer(EffectNotice tellEffect) throws ProtocolException {
            hurt.tick();
            var events = regeneration == null ? List.<PlayerEffects.Event<Void>>of() : regeneration.tickPlayer();
            for (var event : events) tellEffect.tell(event);
            vitals.tickRegeneration(++ticks, true, regenerates, MAX_HEALTH);
            if (vitals.tickFood(0, regenerates, MAX_HEALTH))
                throw new ProtocolException("starvation is outside the saved peaceful vitals scope");
            return new PlayerTurn(events, vitals.pollHealth(false), vitals.pollExperience());
        }

        /** Native tell_effects precedes food, health and XP, without consuming the later tracker assignments. */
        void sendPlayerTurn(int entity, Consumer<byte[]> send, Consumer<PlayerEffects.Changed<Void>> criteria)
                throws ProtocolException {
            var turn = tickPlayer(event -> {
                switch (event) {
                    case PlayerEffects.Updated<Void> updated -> {
                        var effect = updated.effect();
                        var now = effect.now();
                        int flags = (now.ambient() ? 1 : 0) | (now.visible() ? 2 : 0) | (now.showIcon() ? 4 : 0);
                        send.accept(PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(entity, effect.kind().id(),
                                now.amplifier(), now.duration(), flags)));
                    }
                    case PlayerEffects.Removed<Void> removed ->
                        send.accept(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(entity, removed.kind().id())));
                    case PlayerEffects.Changed<Void> changed -> criteria.accept(changed);
                    default -> throw new ProtocolException("unexpected effect event in prepared regeneration");
                }
            });
            turn.health().ifPresent(health -> send.accept(PlayRespawnPackets.writeHealth(health)));
            turn.experience().ifPresent(xp -> send.accept(PlayRespawnPackets.writeExperience(xp)));
        }

        /** Observe only during the level's eligible tracker phase, separately from doTick. */
        List<Field> takeTrackedMetadata() {
            var health = vitals.takeTrackedHealth();
            var assignments = regeneration == null ? List.<Field>of() : regeneration.takeDirtyMetadataAssignments();
            if (health.isEmpty() && assignments.isEmpty()) return List.of();
            var changed = new ArrayList<Field>(3);
            if (health.isPresent()) changed.add(new Field(HEALTH_METADATA_SLOT, new Decimal((float) health.getAsDouble())));
            for (var field : assignments) {
                switch (field.value()) {
                    case EntityEffectParticles particles -> {
                        var present = particles.argb().isPresent();
                        // A nonempty coloured option is a new instance even at the same ARGB.
                        if (present || showedEffectParticles) changed.add(field);
                        showedEffectParticles = present;
                    }
                    case Flag ambient -> {
                        if (ambient.value() != ambientEffects) changed.add(field);
                        ambientEffects = ambient.value();
                    }
                    default -> throw new AssertionError("not an effect metadata assignment");
                }
            }
            return List.copyOf(changed);
        }

        PlayerEffectPresentation.Snapshot effects() throws ProtocolException {
            if (regeneration == null) throw new ProtocolException("no player effect state was admitted");
            return regeneration.presentation();
        }

        CompoundTag saved(CompoundTag retained) {
            var updated = hurt.write(vitals.write(retained));
            return regeneration == null ? updated : regeneration.writeEffects(updated);
        }

        PlayerHurt.Result hurt(float amount, boolean bypassCooldown, float maxAbsorption,
                               float exhaustion, PlayerHurt.Reduction reduction) {
            return hurt.apply(amount, bypassCooldown, maxAbsorption, exhaustion, reduction);
        }

        Optional<PlayRespawnPackets.Health> pollHealth() { return vitals.pollHealth(false); }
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
        state.sendPlayerTurn(admission.entity(), send, criteria != null ? criteria : changed -> {
            throw new AssertionError("stationary vitals do not admit active effects");
        });
    }

    public CompoundTag saved(PlaySavedRealmTransfer.Anchor anchor, CompoundTag retained) throws ProtocolException {
        checkOwner(anchor);
        return state.saved(retained);
    }

    /** Apply owner-authorized incoming damage. The level owns source validation, death and tracker events. */
    public PlayerHurt.Result hurt(PlaySavedRealmTransfer.Anchor anchor, float amount, boolean bypassCooldown,
                                  float maxAbsorption, float exhaustion, PlayerHurt.Reduction reduction,
                                  Consumer<byte[]> send) throws ProtocolException {
        checkOwner(anchor);
        var result = state.hurt(amount, bypassCooldown, maxAbsorption, exhaustion, reduction);
        if (result.accepted()) state.pollHealth().ifPresent(health -> send.accept(PlayRespawnPackets.writeHealth(health)));
        return result;
    }

    private void checkOwner(PlaySavedRealmTransfer.Anchor anchor) throws ProtocolException {
        if (owner != Thread.currentThread() || anchor != admission)
            throw new ProtocolException("player vitals must stay with their admitted owner");
    }
}
