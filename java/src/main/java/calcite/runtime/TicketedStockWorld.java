package calcite.runtime;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldStart;
import calcite.world.StockWorldGeneration;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** One dimension's ticket graph and scheduled work under the cohort's world lease. */
public final class TicketedStockWorld implements PreparedCohortService.TicketedWorld {
    @FunctionalInterface public interface HookFactory {
        TicketedStockSimulation.Hooks open(TicketedStockWorld owner) throws IOException;
    }

    public record Spec(String dimension, CompoundTag settings, SavedChunkTicks ticks,
                       TicketedStockChunks.Generate generation, HookFactory hooks,
                       int view, int simulation, boolean sky, int workers, int workPerTick,
                       BooleanSupplier runsNormally, LongConsumer dueFunctions) {
        /** Bind the storage comparison, generator and skylight to the same saved settings. */
        public Spec(StockWorldGeneration generation,SavedChunkTicks ticks,HookFactory hooks,
                    int view,int simulation,int workers,int workPerTick,BooleanSupplier runsNormally,
                    LongConsumer dueFunctions) {
            this(generation.dimension(),generation.settings(),ticks,generation,hooks,view,simulation,
                    generation.sky(),workers,workPerTick,runsNormally,dueFunctions);
        }
        public Spec {
            Objects.requireNonNull(dimension); Objects.requireNonNull(settings); Objects.requireNonNull(ticks);
            Objects.requireNonNull(generation); Objects.requireNonNull(hooks);
            Objects.requireNonNull(runsNormally); Objects.requireNonNull(dueFunctions);
            if (!dimension.equals("minecraft:overworld")) throw new IllegalArgumentException("cohort requires the Overworld");
            if (workers < 1 || workers > 64 || workPerTick < 1) throw new IllegalArgumentException("invalid world work limits");
        }
    }

    private final Thread owner = Thread.currentThread();
    private final Spec spec;
    private final ExecutorService workers;
    private final TicketedStockLevel level;
    private final TicketedStockSimulation simulation;
    private final boolean advanceTime;
    private boolean closed;

    public TicketedStockWorld(SavedWorldStart world, Spec spec) throws IOException {
        this.spec = Objects.requireNonNull(spec);
        var clock = world.localClockStart();
        advanceTime = clock.advanceTime();
        var storage = world.openStockChunkStorage(spec.dimension(), spec.settings(), spec.ticks(), FreshStockLighting::project);
        workers = Executors.newFixedThreadPool(spec.workers(), Thread.ofPlatform().name("calcite-stock-worker-", 0).factory());
        try {
            level = new TicketedStockLevel(spec.view(), spec.simulation(), storage, spec.generation(), workers,
                    spec.sky(), spec.ticks(), this::gameTime);
            simulation = new TicketedStockSimulation(level, clock.metadata(), clock.clocks(), spec.hooks().open(this));
        } catch (IOException | RuntimeException failure) {
            workers.shutdown();
            throw failure;
        }
    }

    private long gameTime() { return simulation == null ? 0 : simulation.gameTime(); }
    @Override public TicketedStockLevel level() { return level; }
    public TicketedStockSimulation simulation() { check(); return simulation; }

    @Override public void tick() throws IOException {
        check();
        simulation.tick(spec.runsNormally().getAsBoolean(), advanceTime, spec.workPerTick(), spec.dueFunctions());
    }

    private void check() {
        if (Thread.currentThread() != owner || closed) throw new IllegalStateException("ticketed world owner scope");
    }

    @Override public void close() throws IOException {
        check();
        try {
            simulation.close();
        } finally {
            try { level.close(); }
            finally {
                closed = true;
                workers.shutdown();
                boolean interrupted = false;
                try {
                    while (!workers.isTerminated()) {
                        try { workers.awaitTermination(1, TimeUnit.SECONDS); }
                        catch (InterruptedException stop) { interrupted = true; }
                    }
                } finally { if (interrupted) Thread.currentThread().interrupt(); }
            }
        }
    }
}
