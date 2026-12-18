package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Explicit owner-thread handoff for already-owned ordinary survival cursor stock.
 * A receipt is the predicted ordinary player throw, not a spawned entity or pickup permission.
 * No default owner installs this queue.
 */
public final class StockCursorDrops {
    private final Thread owner = Thread.currentThread();
    private final UUID player;
    private final int capacity;
    private final ArrayDeque<Drop> pending = new ArrayDeque<>();
    private boolean closed;

    /** Trusted UUID from the admitted owner, never a client prediction. */
    public StockCursorDrops(UUID verifiedPlayer, int capacity) {
        player = Objects.requireNonNull(verifiedPlayer);
        if (capacity < 1 || capacity > 64) throw new IllegalArgumentException("ordinary stock drop capacity");
        this.capacity = capacity;
    }

    /** Predicted ordinary throw, by this admitted player, with its complete nonempty stock ItemStack.CODEC value. */
    public record Drop(UUID thrower, CompoundTag item) {
        public Drop { Objects.requireNonNull(thrower); Objects.requireNonNull(item); }
    }

    /** Only success allows the owner to decrement that same cursor in the same owner step. */
    public boolean offer(Stack authoritativeStack) {
        checkOwner();
        if (closed || pending.size() == capacity || authoritativeStack == null) return false;
        try {
            StockPlayerSlots.ordinary(authoritativeStack);
            var saved = StockItemData.toSaved(authoritativeStack);
            if (saved == null) return false;
            pending.addLast(new Drop(player, saved));
            return true;
        } catch (ProtocolException unsupported) {
            return false;
        }
    }

    /**
     * Closing stops acceptance without discarding accepted stock. The owner must take all
     * remaining receipts before releasing its world/session. This is not the entity spawn path.
     */
    public void closeForOffers() { checkOwner(); closed = true; }

    public List<Drop> drain() {
        checkOwner();
        var taken = List.copyOf(pending);
        pending.clear();
        return taken;
    }

    public int pending() { checkOwner(); return pending.size(); }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("ordinary stock drop owner thread");
    }
}
