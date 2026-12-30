package calcite.runtime;

import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.game.PlayerAttack;
import calcite.game.PlayerHurt;
import calcite.game.Vec3;
import calcite.wire.PlayPeerInteraction;
import calcite.wire.ProtocolException;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/** Player combat on the shared dimension owner. Target lookup never trusts a client position. */
public final class LivePlayerCombat {
    public record Attributes(double speed, float damage, float enchantedDelta, float smashBonus,
                             PlayerAttack.Range range, PlayerAttack.Conditions conditions, double eyeHeight) {
        public Attributes { Objects.requireNonNull(range); Objects.requireNonNull(conditions); }
    }
    public interface Fighter {
        int entity();
        Snapshot motion();
        boolean alive();
        /** Includes dimension, game rules, team and PvP permissions. */
        boolean mayHarm(Fighter target) throws java.io.IOException;
        Attributes attackAttributes();
        PlayerHurt.Result hurt(float damage) throws ProtocolException;
        default PlayerHurt.Result hurt(Fighter source,float damage)throws ProtocolException{return hurt(damage);}
        /** Apply knockback, publish hurt animation and handle death using the target's owner. */
        void damaged(Fighter source, PlayerAttack.Swing swing, PlayerHurt.Result result) throws ProtocolException;
        /** Observation from the same admitted current target, not the client or incoming damage. */
        default float health(){return Float.NaN;}
        default void swung(Fighter target, PlayerAttack.Swing swing) throws java.io.IOException {}
        default void swung(Fighter target,PlayerAttack.Swing swing,float dealt)throws java.io.IOException{swung(target,swing);}
        default void missed(Fighter target,PlayerAttack.Swing swing)throws java.io.IOException{}
    }
    private final Thread owner = Thread.currentThread();
    private final Fighter player;
    private final IntFunction<Optional<Fighter>> targets;
    private final PlayerAttack attack = new PlayerAttack();

    public LivePlayerCombat(Fighter player, IntFunction<Optional<Fighter>> targets) {
        this.player = Objects.requireNonNull(player);
        this.targets = Objects.requireNonNull(targets);
    }
    public void tick() { check(); attack.tick(); }
    public void reset() { check(); attack.reset(); }
    Optional<PlayerAttack.Swing> swingResident(calcite.game.Aabb box,float enchantmentBonus) {
        check();
        var source=player.motion();var mode=source.profile().mode();
        if(!player.alive()||!source.loaded()||source.awaitingTeleport()||
                mode==calcite.game.AuthoritativeMovement.Mode.SPECTATOR)return Optional.empty();
        var a=player.attackAttributes();var feet=source.position();
        if(!PlayerAttack.inRange(new Vec3(feet.x(),feet.y()+a.eyeHeight(),feet.z()),box,a.range()))return Optional.empty();
        return attack.swing(a.speed(),a.damage(),a.enchantedDelta()+enchantmentBonus,a.smashBonus(),a.conditions());
    }
    /** Relative direction used by the clientbound hurt animation. */
    public static float hurtYaw(Snapshot source, Snapshot target) {
        double dx = source.position().x() - target.position().x();
        double dz = source.position().z() - target.position().z();
        return (float)(Math.toDegrees(Math.atan2(dz, dx)) - target.facing().yaw());
    }
    /** The interaction has passed the plugin cancellation gate on this same owner. */
    public boolean interact(PlayPeerInteraction.Request request) throws java.io.IOException {
        check();
        if (request.kind() != PlayPeerInteraction.Kind.ATTACK || request.entity() == player.entity()) return false;
        var found = targets.apply(request.entity());
        if (found.isEmpty()) return false;
        var target = found.orElseThrow();
        var source = player.motion();
        if (!player.alive() || !target.alive() || !source.loaded() || source.awaitingTeleport()
                ||source.profile().mode()==calcite.game.AuthoritativeMovement.Mode.SPECTATOR||!player.mayHarm(target))
            return false;
        var a = player.attackAttributes();
        Vec3 feet = source.position();
        var eyes = new Vec3(feet.x(), feet.y() + a.eyeHeight(), feet.z());
        if (!PlayerAttack.inRange(eyes, target.motion().box(), a.range())) return false;
        var swing = attack.swing(a.speed(), a.damage(), a.enchantedDelta(), a.smashBonus(), a.conditions());
        if (swing.isEmpty()) return false;
        var hit = swing.orElseThrow();
        float oldHealth=target.health();
        var result = target.hurt(player,hit.damage());
        if (result.accepted()) {
            target.damaged(player, hit, result);
            player.swung(target,hit,oldHealth-target.health());
        }else player.missed(target,hit);
        return result.accepted();
    }
    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("combat belongs to its dimension owner");
    }

    /** A target backed by the admitted player's actual vitals and its own packet sink. */
    public static PlayerHurt.Result hurtPlayer(PlayPlayerStatus status, PlaySavedRealmTransfer.Anchor anchor,
            float damage, float maxAbsorption, float exhaustion, PlayerHurt.Reduction reduction,
            Consumer<byte[]> targetPackets) throws ProtocolException {
        return status.hurt(anchor, damage, false, maxAbsorption, exhaustion, reduction, targetPackets);
    }
}
