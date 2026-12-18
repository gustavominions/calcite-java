package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.Mining;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerBlockUse.View;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockPos;
import calcite.world.SavedLightingWorld;
import calcite.world.VanillaWorldRegistries;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Opt-in ordinary isolated north-facing floor lever, with no neighboring redstone receivers. */
public final class SavedFloorLeverUse {
    private static final int STONE = VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private static final int OFF = state(false), ON = state(true);

    /** This sound includes the clicking player. There is no server-side source entity for the event. */
    public record Sound(String name, float volume, float pitch, boolean includesActor) {}
    public record Toggle(SavedLightingWorld.Edit edit, Sound sound, String actorlessEvent, List<BlockPos> noticeOrigins) {
        public Toggle { noticeOrigins = List.copyOf(noticeOrigins); }
    }

    private final Thread owner = Thread.currentThread();
    private final SavedLightingWorld world;
    private final UUID actor;
    private final int dimension;
    private final Set<BlockPos> allowed;
    private final Function<Hand, Stack> trustedHeld;

    public SavedFloorLeverUse(SavedLightingWorld world, UUID verifiedActor, int dimension,
                              Set<BlockPos> editableLevers, Function<Hand, Stack> trustedHeld) {
        this.world = Objects.requireNonNull(world);
        this.actor = Objects.requireNonNull(verifiedActor);
        this.trustedHeld = Objects.requireNonNull(trustedHeld);
        if (dimension < 0 || editableLevers.isEmpty() || editableLevers.size() > 64)
            throw new IllegalArgumentException("bad saved lever owner configuration");
        this.dimension = dimension;
        allowed = Set.copyOf(editableLevers);
    }

    /** Called from the admitted player's empty-hand block fallback, with their current owner view. */
    public Optional<Toggle> use(UUID authenticated, Interaction<Stack> click, View live) {
        if (Thread.currentThread() != owner) throw new IllegalStateException("saved lever owner thread");
        if (!actor.equals(authenticated) || click.player().mode() != Mode.SURVIVAL || live.mode() != Mode.SURVIVAL
                || !live.loaded() || live.awaiting() || live.dimension() != dimension || click.hit().dimension() != dimension
                || click.hit().hand() != Hand.MAIN || click.suppressed() || click.held() != null || click.offhand() != null
                || trustedHeld.apply(Hand.MAIN) != null || trustedHeld.apply(Hand.OFF) != null
                || !(live.blockRange() > 0 && live.blockRange() <= 6) || !(live.scale() > 0 && live.scale() <= 2)
                || !Mining.blockInReach(click.hit().pos(), live.feet(), live.pose(), live.scale(), live.blockRange(), 1))
            return Optional.empty();
        var p = new BlockPos(click.hit().pos().x(), click.hit().pos().y(), click.hit().pos().z());
        int before = click.state();
        if (!allowed.contains(p) || (before != OFF && before != ON) || !noReceivers(p, before)) return Optional.empty();
        boolean powered = before == OFF;
        final Optional<SavedLightingWorld.Edit> committed;
        try { committed = world.replaceBlock(p, powered ? ON : OFF); }
        catch (IllegalArgumentException outsideEditableScope) { return Optional.empty(); }
        if (committed.isEmpty()) return Optional.empty();
        return Optional.of(new Toggle(committed.get(), new Sound("minecraft:block.lever.click", .3f, powered ? .6f : .5f, true),
                powered ? "minecraft:block_activate" : "minecraft:block_deactivate",
                List.of(p, new BlockPos(p.x(), p.y()-1, p.z()))));
    }

    private boolean noReceivers(BlockPos p, int before) {
        try {
            if (world.blockState(p) != before) return false;
            // Include the floor support's neighbors; no possible receiver is scheduled by either notice origin.
            for (int y=-2;y<=1;y++) for (int z=-2;z<=2;z++) for (int x=-2;x<=2;x++) {
                if (x==0 && y==0 && z==0) continue;
                int expected=x==0 && y==-1 && z==0 ? STONE : 0;
                if (world.blockState(new BlockPos(p.x()+x,p.y()+y,p.z()+z)) != expected) return false;
            }
            return true;
        } catch (IllegalArgumentException outsideCohort) { return false; }
    }

    private static int state(boolean powered) {
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:lever"),"properties",new CompoundTag(Map.of(
                        "face",new StringTag("floor"),"facing",new StringTag("north"),
                        "powered",new StringTag(Boolean.toString(powered)))))));
    }
}
