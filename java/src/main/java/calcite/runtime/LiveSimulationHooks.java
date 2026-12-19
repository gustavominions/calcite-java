package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Owned;
import calcite.world.LiveChunkEditor;
import calcite.world.SavedChunkTicks;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Connect scheduled block and fluid work to a live ticketed dimension. */
public final class LiveSimulationHooks implements TicketedStockSimulation.Hooks {
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    private final LiveBlockUpdates blocks;
    private final SavedChunkTicks codec;
    private final LiveBlockUpdates.BlockIds ids;
    private final IntUnaryOperator fluidFamily;
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();

    public LiveSimulationHooks(TicketedStockWorld dimension, boolean sky, MovementShapeCatalog shapes,
            SavedChunkTicks codec, LiveBlockUpdates.BlockIds ids, IntUnaryOperator fluidFamily,
            int water, int lava, boolean fastLava, boolean waterSources, boolean lavaSources,
            RandomGenerator random, LiveFluidWorld.Effects effects, Consumer<LiveChunkEditor.Edit> published) {
        this.codec = Objects.requireNonNull(codec); this.ids = Objects.requireNonNull(ids);
        this.fluidFamily = Objects.requireNonNull(fluidFamily);
        Objects.requireNonNull(published);
        world = new LivePlayWorld(dimension, sky, edit -> publish(published, edit));
        fluids = new LiveFluidWorld(world, shapes, effects, random, water, lava, fastLava, waterSources, lavaSources);
        blocks = new LiveBlockUpdates(world, ids, fluids, 65536);
    }
    private void publish(Consumer<LiveChunkEditor.Edit> published, LiveChunkEditor.Edit edit) {
        int flags = world.updateFlags();
        if ((flags & 2) != 0) published.accept(edit);
        blocks.changed(edit, flags);
    }
    public LivePlayWorld world() { return world; }
    public LiveBlockUpdates blocks() { return blocks; }

    @Override public void beginTick() throws IOException { world.flush(); }

    @Override public void block(Owned owned) {
        var tick = owned.tick();
        var state = world.state(tick.position());
        if (state.isEmpty()) return;
        String text = registry.commandText(state.getAsInt());
        int bracket = text.indexOf('[');
        String name = bracket < 0 ? text : text.substring(0, bracket);
        if (ids.id(name) == tick.kind()) blocks.tick(tick.kind(), tick.position());
    }
    @Override public void fluid(Owned owned) {
        var tick = owned.tick();
        if (world.state(tick.position()).isEmpty()) return;
        int family = fluidFamily.applyAsInt(tick.kind());
        if (family != 0) calcite.game.FlowingFluid.tick(fluids, family, tick.position());
    }
    @Override public void save(BlockPos.ChunkPos chunk, SavedChunkTicks.Queues queues, long gameTime) throws IOException {
        world.saveTicks(chunk, queues, gameTime, codec);
    }
}
