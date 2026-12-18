package calcite.runtime;

// Level order and time boundary from pinned Calcite server/network.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SavedScheduledFunctions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.LongConsumer;

/** Owner-only order for detached level callbacks and the server's one game-time value. */
public final class WholeLevelTicks {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String END = "minecraft:the_end";
    private static final String NETHER = "minecraft:the_nether";

    public record Level(String id, boolean active) {
        public Level { Objects.requireNonNull(id); }
    }

    public record Turn(Level level, long gameTime, boolean runsNormally) {}

    public interface Work {
        void beforeTime(Turn turn);
        void timeAdvanced(long gameTime);
        void afterTime(Turn turn);
    }

    private long gameTime;

    public WholeLevelTicks(long gameTime) { this.gameTime = gameTime; }
    public long gameTime() { return gameTime; }

    /** Active levels in the pinned server order; custom levels retain their registry order. */
    public static List<Level> order(List<Level> registered) {
        if (registered.isEmpty()) return List.of();
        if (!OVERWORLD.equals(registered.getFirst().id())) throw new IllegalArgumentException("overworld must be first");
        var ids = new HashSet<String>();
        var ordered = new ArrayList<Level>();
        var custom = new ArrayList<Level>();
        Level end = null, nether = null;
        for (var level : registered) {
            if (!ids.add(level.id())) throw new IllegalArgumentException("duplicate level " + level.id());
            if (!level.active()) continue;
            switch (level.id()) {
                case OVERWORLD -> ordered.add(level);
                case END -> end = level;
                case NETHER -> nether = level;
                default -> custom.add(level);
            }
        }
        if (end != null) ordered.add(end);
        if (nether != null) ordered.add(nether);
        ordered.addAll(custom);
        return List.copyOf(ordered);
    }

    /** Called only for an accepted world phase. A frozen tick still visits levels without advancing time. */
    public void tick(List<Level> registered, boolean runsNormally, Work work) {
        tick(registered, runsNormally, work, ignored -> {});
    }

    /** Drain saved references after publishing shared time, but before the Overworld's later work. */
    public void tick(List<Level> registered, boolean runsNormally, Work work, SavedScheduledFunctions scheduled,
                     BiConsumer<Long, SavedScheduledFunctions.Callback> dueFunction) {
        Objects.requireNonNull(scheduled);
        Objects.requireNonNull(dueFunction);
        tick(registered, runsNormally, work, now -> scheduled.runDue(now, callback -> dueFunction.accept(now, callback)));
    }

    private void tick(List<Level> registered, boolean runsNormally, Work work, LongConsumer dueFunctions) {
        for (var level : order(registered)) {
            work.beforeTime(new Turn(level, gameTime, runsNormally));
            if (runsNormally && OVERWORLD.equals(level.id())) {
                long now = ++gameTime;
                work.timeAdvanced(now);
                dueFunctions.accept(now);
            }
            work.afterTime(new Turn(level, gameTime, runsNormally));
        }
    }
}
