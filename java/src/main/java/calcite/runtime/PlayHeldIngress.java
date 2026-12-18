package calcite.runtime;

import calcite.game.PlayHeldInputBinding;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput;
import calcite.game.PlayerInventory;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.ProtocolException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

/** Session-owned held input. The host supplies authoritative held stacks and same-owner tracking recipients. */
public final class PlayHeldIngress {
    public interface Effects {
        void correctSelected(int slot);
        void swing(int entity, Hand hand, PlayerHeldInput.Animation animation, boolean selfAlso);
    }

    private static final int VIEWER_LIMIT = 64;
    private final Thread owner = Thread.currentThread();
    private final int entityId;
    private final IntFunction<List<BoundedPlayTranscript.SwingViewer>> tracking;
    private final PlayHeldInputBinding<?> binding;
    private final PlayerHeldInput<?> held;
    private Consumer<byte[]> local;
    private BoundedPlayTranscript.SwingViewer source;
    private boolean attached, effectEmitted;

    public <S> PlayHeldIngress(int entityId, Function<Effects, PlayerHeldInput<S>> install,
                              IntFunction<List<BoundedPlayTranscript.SwingViewer>> tracking) {
        this.entityId = entityId;
        this.tracking = Objects.requireNonNull(tracking);
        PlayerHeldInput<S> player = Objects.requireNonNull(Objects.requireNonNull(install).apply(new Effects() {
            @Override public void correctSelected(int slot) { correction(slot); }
            @Override public void swing(int entity, Hand hand, PlayerHeldInput.Animation animation, boolean selfAlso) {
                animation(entity, hand, animation, selfAlso);
            }
        }));
        held = player;
        binding = new PlayHeldInputBinding<>(player);
    }

    static boolean supports(int id) {
        return id == PlayHeldInputPackets.CARRIED || id == PlayHeldInputPackets.INPUT || id == PlayHeldInputPackets.PUNCH;
    }

    void attach() {
        if (Thread.currentThread() != owner || attached) throw new IllegalStateException("held route already attached or wrong owner");
        attached = true;
    }

    void receive(byte[] body, Consumer<byte[]> out, BoundedPlayTranscript.SwingViewer from) throws ProtocolException {
        checkOwner();
        Objects.requireNonNull(from);
        local = Objects.requireNonNull(out);
        source = from;
        effectEmitted = false;
        try { binding.receive(body); }
        finally { local = null; source = null; }
    }

    void tick() {
        checkOwner();
        held.baseTickSwing();
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner || !attached || local != null) throw new IllegalStateException("held input owner scope");
    }

    private void checkOutput() {
        if (Thread.currentThread() != owner || local == null) throw new IllegalStateException("held output owner scope");
        if (effectEmitted) throw new IllegalStateException("too many outputs from one held input");
        effectEmitted = true;
    }

    private void correction(int slot) {
        checkOutput();
        if (slot < 0 || slot >= PlayerInventory.HOTBAR_SLOTS) throw new IllegalStateException("invalid authoritative selected slot");
        local.accept(PlayHeldInputBinding.heldSlot(slot));
    }

    private void animation(int entity, Hand hand, PlayerHeldInput.Animation animation, boolean selfAlso) {
        checkOutput();
        if (entity != entityId) throw new IllegalStateException("held route emitted a different player");
        byte[] body = PlayHeldInputBinding.swing(entity, hand, animation);
        if (selfAlso) local.accept(body);
        var viewers = Objects.requireNonNull(tracking.apply(entity));
        if (viewers.isEmpty()) return;
        var seen = new HashSet<BoundedPlayTranscript.SwingViewer>();
        int requested = 0;
        for (var viewer : viewers) {
            if (requested++ == VIEWER_LIMIT) break;
            if (viewer != null && viewer != source && seen.add(viewer)) viewer.offer(body);
        }
    }
}
