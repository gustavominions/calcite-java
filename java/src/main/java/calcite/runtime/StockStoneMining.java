package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.Mining;
import calcite.game.PlayerDigging;
import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockPos;
import calcite.world.SavedLightingWorld;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Optional survival owner for a fixed saved stone cohort: current plain iron pickaxe,
 * non-final durability, and an exact queued one-cobblestone loot receipt. No entity is spawned.
 */
public final class StockStoneMining {
    private static final int STONE_TYPE = 1;
    private static final int STATE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private static final int PICK = StockItemData.id("minecraft:iron_pickaxe");
    private static final int COBBLE = StockItemData.id("minecraft:cobblestone");
    private static final Mining.Tool IRON_ON_STONE = new Mining.Tool(
            List.of(new Mining.Rule(block -> block == STONE_TYPE, 6f, true)), 1f, 1, true);
    private static final ScalarItemStacks ITEMS = ScalarItemStacks.builtin();

    public record Drop(UUID miner, BlockPos source, CompoundTag item) {
        public Drop { Objects.requireNonNull(miner); Objects.requireNonNull(source); Objects.requireNonNull(item); }
    }

    private final Thread owner = Thread.currentThread();
    private final UUID miner;
    private final PlayerInventory<Stack> inventory;
    private final SavedLightingWorld world;
    private final Mining.Blocks blocks;
    private final Set<BlockPos> allowed;
    private final int entity, dimension;
    private final int capacity;
    private final CompoundTag cobble;
    private final ArrayDeque<Drop> rewards = new ArrayDeque<>();
    private int selected;
    private boolean closed;

    /**
     * Construct only after ordinary block drops and this bounded editable cohort have been
     * explicitly approved by the level owner. Other modes, rules, blocks and tools stay outside.
     */
    public StockStoneMining(UUID verifiedMiner, int entity, int dimension, PlayerInventory<Stack> inventory, int selected,
                            SavedLightingWorld world, Mining.Blocks blocks, Set<BlockPos> allowStone,
                            int rewardCapacity) throws ProtocolException {
        this.miner = Objects.requireNonNull(verifiedMiner);
        this.entity = entity;
        this.dimension = dimension;
        this.inventory = Objects.requireNonNull(inventory);
        this.world = Objects.requireNonNull(world);
        this.blocks = Objects.requireNonNull(blocks);
        if (entity <= 0 || dimension < 0 || !validSlot(selected) || rewardCapacity < 1 || rewardCapacity > 64)
            throw new IllegalArgumentException("invalid scoped stock mining owner bounds");
        if (allowStone.isEmpty() || allowStone.size() > 64)
            throw new IllegalArgumentException("invalid scoped stone target count");
        this.allowed = Set.copyOf(allowStone);
        this.capacity = rewardCapacity;
        this.selected = selected;
        this.cobble = Objects.requireNonNull(StockItemData.toSaved(new Stack(COBBLE, 1, List.of())));
    }

    public boolean select(int slot) {
        checkOwner();
        if (!validSlot(slot)) return false;
        selected = slot;
        return true;
    }

    public int selected() { checkOwner(); return selected; }

    /** Feed the existing PlayerDigging timer from the current allowed ordinary held tool. */
    public Mining.Tool tool() {
        checkOwner();
        return damage(inventory.selected(selected)) < 0 ? null : IRON_ON_STONE;
    }

    /** Null outside the chosen cohort or for an unexpected non-stone block. */
    public PlayerDigging.Cell cell(BlockPos position) {
        checkOwner();
        if (!allowed.contains(position)) return null;
        final int state;
        try { state = world.blockState(position); }
        catch (IllegalArgumentException unavailable) { return null; }
        if (state == 0) return new PlayerDigging.Cell(0, 0, 0, true, false);
        return state == STATE ? new PlayerDigging.Cell(STATE, STONE_TYPE, blocks.hardness(STONE_TYPE), false, false) : null;
    }

    /** Called from the admitted PlayerDigging.World.breakBlock, after the original progress gate. */
    public Optional<SavedLightingWorld.Edit> commit(PlayerDigging.Target target) {
        checkOwner();
        if (closed || rewards.size() >= capacity) return Optional.empty();
        var player = target.player();
        if (player.entity() != entity || player.dimension() != dimension || player.mode() != Mode.SURVIVAL || player.instabuild() || !player.clientLoaded() || !player.mayBuild()
                || !target.correctTool() || !target.equipment().itemsReady() || target.equipment().tool() != IRON_ON_STONE
                || !(player.range() > 0 && player.range() <= 6) || !(player.scale() > 0 && player.scale() <= 2)
                || !Mining.blockInReach(target.block(), player.feet(), player.pose(), player.scale(), player.range(), 1))
            return Optional.empty();
        var at = new BlockPos(target.block().x(), target.block().y(), target.block().z());
        var current = cell(at);
        if (current == null || current.air() || !current.equals(target.state())) return Optional.empty();
        int slot = selected;
        var pick = inventory.selected(slot);
        int prior = damage(pick);
        if (prior < 0) return Optional.empty();
        var worn = new Stack(PICK, 1, List.of(new Change(Component.DAMAGE, new NumberValue(prior + 1))));
        final Optional<SavedLightingWorld.Edit> changed;
        try { changed = world.replaceBlock(at, 0); }
        catch (IllegalArgumentException unavailable) { return Optional.empty(); }
        if (changed.isEmpty()) return Optional.empty();
        inventory.setMenuSlot(36 + slot, worn);
        rewards.addLast(new Drop(miner, at, cobble));
        return changed;
    }

    public void closeForBreaks() { checkOwner(); closed = true; }

    /** The owning level takes already-accepted receipts; closing never discards pending stock. */
    public List<Drop> drainDrops() {
        checkOwner();
        var copy = List.copyOf(rewards);
        rewards.clear();
        return copy;
    }

    private static int damage(Stack stack) {
        if (stack == null || stack.item() != PICK || stack.count() != 1) return -1;
        if (!stack.patch().isEmpty() && (stack.patch().size() != 1 || stack.patch().getFirst().component() != Component.DAMAGE
                || !(stack.patch().getFirst().value() instanceof NumberValue))) return -1;
        if (!(ITEMS.effective(stack, Component.MAX_DAMAGE) instanceof NumberValue limit)
                || !(ITEMS.effective(stack, Component.DAMAGE) instanceof NumberValue prior)
                || prior.value() < 0 || prior.value() >= limit.value() - 1) return -1;
        return prior.value();
    }
    private void checkOwner() { if (Thread.currentThread() != owner) throw new IllegalStateException("stock stone mining owner thread"); }
    private static boolean validSlot(int slot) { return slot >= 0 && slot < PlayerInventory.HOTBAR_SLOTS; }
}
