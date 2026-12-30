package calcite.runtime;

import calcite.game.PlayMotionBinding;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerItemUse;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.ProtocolException;
import java.util.Objects;
import java.util.function.Consumer;

/** One owner-thread use lifecycle. Prediction acknowledgements share the digging route when present. */
final class PlayItemUseIngress {
    private final Thread owner = Thread.currentThread();
    private final PlayerItemUse<?> use;
    private final PlayerItemUse.World<?> world;
    private final PlayMotionBinding motion;
    private final PlayDigIngress digging;
    private int pending = -1;
    private boolean attached;

    PlayItemUseIngress(PlayerItemUse.World<?> world, PlayMotionBinding motion, PlayDigIngress digging) {
        this.world = Objects.requireNonNull(world);
        this.use = new PlayerItemUse<>(world);
        if(world instanceof LiveStockItemUseWorld live)live.bindTimedDriver(use);
        this.motion = Objects.requireNonNull(motion);
        this.digging = digging;
    }

    void attach() {
        if (Thread.currentThread() != owner || attached) throw new IllegalStateException("item use owner already attached");
        attached = true;
    }

    private void check() {
        if (Thread.currentThread() != owner || !attached) throw new IllegalStateException("item use owner scope");
    }

    void beginTick(Consumer<byte[]> out) {
        check();
        if (pending >= 0) { out.accept(calcite.game.PlayDiggingBinding.ack(pending)); pending = -1; }
    }

    void receive(byte[] body,LiveBlockUseIngress blocks,Consumer<byte[]> send,
                 java.util.function.Predicate<calcite.world.ChunkPos> visible) throws ProtocolException {
        check();
        var packet = PlayItemUsePackets.read(body);
        if (packet.hand() < 0 || packet.hand() > 1) throw new ProtocolException("invalid use-item hand");
        var current = motion.snapshot();
        if (!current.loaded() || packet.sequence() < 0) return;
        if (digging != null) digging.acknowledgeUse(packet.sequence());
        else pending = Math.max(pending, packet.sequence());
        if (!current.profile().body().alive() || current.awaitingTeleport()) return;
        Hand hand = packet.hand() == 1 ? Hand.OFF : Hand.MAIN;
        if (world.held(hand) == null) return;
        motion.useItemRotation(packet.yaw(), packet.pitch());
        boolean sneaking=motion.onFootInput().map(PlayMotionBinding.OnFootInput::shift).orElse(false);
        if(world instanceof LiveStockItemUseWorld live&&live.listensForDirectUse()){
            var held=live.held(hand);
            // The existing consumable owner keeps the charged group with that
            // particular timed use. A second hand request must not overwrite it.
            if(live.timedUse(held)!=null||live.consumable(held)!=null){use.start(hand,sneaking);return;}
            if(live.inertDirectUse(held)||blocks!=null&&blocks.supportsAirUse(hand,held)){
                var admission=live.beforeDirectUse(hand,held,sneaking);
                if(!admission.proceed())return;
                if(blocks!=null)blocks.bucketInAir(hand,motion.snapshot(),send,visible,admission.chargedGroup());
                return;
            }
        }
        if(blocks!=null&&blocks.bucketInAir(hand,motion.snapshot(),send,visible))return;
        use.start(hand,sneaking);
    }

    boolean release(int id, byte[] body) throws ProtocolException {
        check();
        if (id != PlayBlockActionPackets.ACTION_PACKET_ID) return false;
        int action = PlayBlockActionPackets.readAction(body).action();
        if (action != 6 && action != 7) return false;
        use.release();
        return true;
    }

    boolean idleForLocalRelativeMove(){check();return !use.active()&&pending<0;}
    void stopUsing() { check(); use.stop(); }
    void stopUsingMainHand() { check(); if(use.hand()==Hand.MAIN)use.stop(); }

    /** This route owns the player's cooldown clock for the bound session. */
    void tick() {
        check();
        // Native LivingEntity updatingUsingItem precedes Player.tick's
        // cooldown clock. The new non-consuming stock owner can finish on
        // the same tick its horn cooldown expires.
        boolean timed=use.timedActive();
        if(!timed)tickCooldowns();
        if(use.active()) {
            var profile=motion.snapshot().profile();
            if(!profile.body().alive()||world.spectator())use.stop();
            else use.tick();
        }
        if(timed)tickCooldowns();
    }
    private void tickCooldowns(){for(String group:world.cooldowns().tick())world.cooldownEnded(group);}
    void close() { check(); use.stop(); attached = false; }
}
