package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.Mining;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerBlockUse.View;
import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockPos;
import calcite.world.SavedLightingWorld;
import calcite.world.VanillaWorldRegistries;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Explicit isolated unpowered oak fence-gate use over an editable saved cohort. */
public final class SavedOakGateUse {
    private static final String[] FACINGS = {"south", "west", "north", "east"};
    private static final int[][] STATES = new int[4][2];
    private static final Map<Integer, Gate> GATES;
    private static final int STONE;
    static {
        var states = VanillaWorldRegistries.v26_4_1().blockStates();
        STONE = states.decode(new StringTag("minecraft:stone"));
        var table = new HashMap<Integer, Gate>();
        for (int facing = 0; facing < FACINGS.length; facing++) {
            for (int open = 0; open < 2; open++) {
                var name = new CompoundTag(Map.of("id", new StringTag("minecraft:oak_fence_gate"), "properties",
                        new CompoundTag(Map.of("facing", new StringTag(FACINGS[facing]), "open", new StringTag(open == 0 ? "false" : "true"),
                                "powered", new StringTag("false"), "in_wall", new StringTag("false")))));
                int state = states.decode(name);
                STATES[facing][open] = state;
                if (table.put(state, new Gate(facing, open != 0)) != null)
                    throw new IllegalStateException("pinned oak gate state registry overlap");
            }
        }
        GATES = Map.copyOf(table);
    }

    private record Gate(int facing, boolean open) {}
    /** Ordinary predicted sound, at the block's middle and only for other listeners. */
    public record Sound(String name, float volume, float pitch, int excludedEntity) {}
    /** Exact game event intent and the admitted actor, not dispatch to any world event subscriber. */
    public record Event(String name, UUID actor) {}
    public record Toggle(SavedLightingWorld.Edit edit, Sound sound, Event event) {}

    private final Thread owner = Thread.currentThread();
    private final SavedLightingWorld world;
    private final UUID actor;
    private final int entity, dimension;
    private final PlayerInventory<Stack> inventory;
    private final Set<BlockPos> gates;
    private final Predicate<BlockPos> clearOfOtherPlayers;
    private final RandomGenerator random;
    private int selected;

    public SavedOakGateUse(SavedLightingWorld world, UUID verifiedActor, int entity, int dimension,
                           PlayerInventory<Stack> inventory, int selected, Set<BlockPos> editableGates,
                           Predicate<BlockPos> clearOfOtherPlayers, RandomGenerator ownerRandom) {
        this.world = Objects.requireNonNull(world);
        this.actor = Objects.requireNonNull(verifiedActor);
        this.inventory = Objects.requireNonNull(inventory);
        this.clearOfOtherPlayers = Objects.requireNonNull(clearOfOtherPlayers);
        this.random = Objects.requireNonNull(ownerRandom);
        if (entity <= 0 || dimension < 0 || !validSlot(selected) || editableGates.isEmpty() || editableGates.size() > 64)
            throw new IllegalArgumentException("bad saved gate owner configuration");
        this.entity = entity;
        this.dimension = dimension;
        this.selected = selected;
        this.gates = Set.copyOf(editableGates);
    }

    public boolean select(int selected) {
        checkOwner();
        if (!validSlot(selected)) return false;
        this.selected = selected;
        return true;
    }

    public Stack held(Hand hand) {
        checkOwner();
        return hand == Hand.MAIN ? inventory.selected(selected) : inventory.worn(PlayerInventory.Equipment.OFFHAND);
    }

    /** Called by the admitted owner from the empty-hand block-use fallback. Yaw is the live owner's view. */
    public Optional<Toggle> use(UUID authenticated, Interaction<Stack> click, View live, float yaw) {
        checkOwner();
        if (!actor.equals(authenticated) || click.player().mode() != Mode.SURVIVAL || live.mode() != Mode.SURVIVAL
                || !live.loaded() || live.awaiting() || live.dimension() != dimension || click.hit().dimension() != dimension
                || click.hit().hand() != Hand.MAIN || click.suppressed() || click.held() != null || click.offhand() != null
                || held(Hand.MAIN) != null || held(Hand.OFF) != null || !(Math.abs(yaw) <= 360)
                || !(live.blockRange() > 0 && live.blockRange() <= 6) || !(live.scale() > 0 && live.scale() <= 2)
                || !Mining.blockInReach(click.hit().pos(), live.feet(), live.pose(), live.scale(), live.blockRange(), 1))
            return Optional.empty();
        var p = new BlockPos(click.hit().pos().x(), click.hit().pos().y(), click.hit().pos().z());
        if (!gates.contains(p)) return Optional.empty();
        Gate before = GATES.get(click.state());
        if (before == null || !isolatedGate(p, click.state())) return Optional.empty();
        if (before.open && (!clearOfOtherPlayers.test(p) || live.pose().box(live.feet(), live.scale()).intersects(
                new Aabb(p.x(), p.y(), p.z(), p.x()+1, p.y()+1.5, p.z()+1)))) return Optional.empty();
        // Re-read after the owner's occupancy check, and before touching the world or RNG.
        if (held(Hand.MAIN) != null || held(Hand.OFF) != null || !isolatedGate(p, click.state())) return Optional.empty();
        int looking = ((int)Math.floor((double)yaw / 90.0 + 0.5)) & 3;
        int facing = !before.open && ((looking + 2) & 3) == before.facing ? looking : before.facing;
        final Optional<SavedLightingWorld.Edit> changed;
        try { changed = world.replaceBlock(p, STATES[facing][before.open ? 0 : 1]); }
        catch (IllegalArgumentException outsideEditableScope) { return Optional.empty(); }
        if (changed.isEmpty()) return Optional.empty();
        String direction = before.open ? "close" : "open";
        float pitch = random.nextFloat() * 0.1f + 0.9f;
        return Optional.of(new Toggle(changed.get(),new Sound("minecraft:block.fence_gate." + direction, 1f, pitch, entity),
                new Event("minecraft:block_" + direction, actor)));
    }

    private boolean isolatedGate(BlockPos p, int before) {
        try {
            if (world.blockState(p) != before || world.blockState(new BlockPos(p.x(),p.y()-2,p.z())) != 0) return false;
            for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
                if (x == 0 && y == 0 && z == 0) continue;
                int expect = x == 0 && y == -1 && z == 0 ? STONE : 0;
                if (world.blockState(new BlockPos(p.x()+x,p.y()+y,p.z()+z)) != expect) return false;
            }
            return true;
        } catch (IllegalArgumentException outsideCohort) { return false; }
    }
    private static boolean validSlot(int slot) { return slot >= 0 && slot < PlayerInventory.HOTBAR_SLOTS; }
    private void checkOwner() { if (Thread.currentThread() != owner) throw new IllegalStateException("saved gate owner thread"); }
}
