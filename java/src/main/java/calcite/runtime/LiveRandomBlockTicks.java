package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.VanillaRandomBlockTick;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Applies selected random block ticks to the ticketed level. */
final class LiveRandomBlockTicks {
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final boolean sky;
    private Predicate<BlockPos> rainingAt = pos -> false;
    private IntSupplier skyDarken = () -> 0;
    private Consumer<BlockPos> pushUp = pos -> {};

    LiveRandomBlockTicks(TicketedStockLevel level, LivePlayWorld world, LiveFluidWorld fluids, boolean sky) {
        this.level = Objects.requireNonNull(level);
        this.world = Objects.requireNonNull(world);
        this.fluids = Objects.requireNonNull(fluids);
        this.sky = sky;
    }

    void environment(Predicate<BlockPos> rainingAt, IntSupplier skyDarken, Consumer<BlockPos> pushUp) {
        this.rainingAt = Objects.requireNonNull(rainingAt);
        this.skyDarken = Objects.requireNonNull(skyDarken);
        this.pushUp = Objects.requireNonNull(pushUp);
    }

    void tick(BlockPos pos, RandomGenerator random) {
        var current = world.state(pos);
        if (current.isEmpty()) return;
        int before = current.getAsInt();
        var at = new calcite.world.BlockPos(pos.x(), pos.y(), pos.z());
        var result = VanillaRandomBlockTick.tick(before, at,
                p -> world.state(new BlockPos(p.x(), p.y(), p.z())).orElse(0),
                s -> fluids.liquid(s).id() == fluids.waterFluid(),
                () -> rainingAt.test(pos.offset(0, 1, 0)),
                () -> Math.max(level.light(pos, false), sky ? Math.max(0, level.light(pos, true) - skyDarken.getAsInt()) : 0),
                random::nextInt);
        if (result.flags() == 0) return;
        if (result.turnToDirt()) pushUp.accept(pos);
        try {
            if (world.replace(pos, result.state(), result.flags()).isPresent() && result.turnToDirt())
                fluids.waterGameEvent(pos, "block_change", result.state());
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
}
