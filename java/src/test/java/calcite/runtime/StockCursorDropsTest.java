package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class StockCursorDropsTest {
    public static void main(String[] args) throws Exception {
        var player = new UUID(5, 27);
        var handoff = new StockCursorDrops(player, 1);
        var stack = StockItemData.fromSaved(new CompoundTag(Map.of("id", new StringTag("minecraft:paper")))).stack();
        require(stack != null && !handoff.offer(null) && !handoff.offer(new Stack(stack.item(), 65, stack.patch())),
                "outside handoff rejects nonstock or over-limit material");
        require(handoff.offer(stack) && !handoff.offer(stack) && handoff.pending() == 1, "full handoff must not overwrite stock");
        handoff.closeForOffers();
        require(!handoff.offer(stack) && handoff.pending() == 1, "close must never discard prior accepted stock");
        try (var other = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                other.submit(handoff::drain).get(8, TimeUnit.SECONDS);
                throw new AssertionError("foreign thread gained stock-hand-off ownership");
            } catch (ExecutionException rejected) {
                require(rejected.getCause() instanceof IllegalStateException, "expected owner thread fence");
            }
        }
        var accepted = handoff.drain();
        require(accepted.size() == 1 && accepted.getFirst().thrower().equals(player)
                && accepted.getFirst().item().equals(StockItemData.toSaved(stack)), "drain keeps exact admitted owner stock");
        require(handoff.pending() == 0 && !handoff.offer(stack) && handoff.drain().isEmpty(),
                "empty closed handoff never reopens or emits twice");
        System.out.println("Stock cursor drop handoff: trusted thread, exact queue bounds, no close loss, authoritative drain.");
    }

    private static void require(boolean value, String why) { if (!value) throw new AssertionError(why); }
}
