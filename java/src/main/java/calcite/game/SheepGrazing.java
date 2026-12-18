package calcite.game;

// Port of pinned Calcite world.mob and server.level, distributed under MIT.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.function.IntUnaryOperator;

/** A sheep's EatBlockGoal, with any resulting terrain edit left to the caller. */
public final class SheepGrazing {
    private static final int EAT_EVENT = 10;

    public interface Terrain {
        boolean edible(BlockPos block);
        boolean grassBlock(BlockPos block);
    }

    public enum Change { NONE, BREAK_WITHOUT_DROPS, GRASS_TO_DIRT }
    public record Start(int entityEvent, boolean stopNavigation) {}
    public record Meal(BlockPos food, Vec3 eatGameEvent, Change change, byte wool, boolean reachedAdultAge) {}

    private int ticks;

    /** One goal activation roll before any terrain checks, even where there is no food. */
    public boolean canStart(BlockPos at, Terrain terrain, boolean baby, IntUnaryOperator nextInt) {
        return nextInt.applyAsInt(delay(baby ? 50 : 1000)) == 0
                && (terrain.edible(at) || terrain.grassBlock(at.offset(0, -1, 0)));
    }

    public Start start() {
        ticks = delay(40);
        return new Start(EAT_EVENT, true);
    }

    public boolean continuing() { return ticks > 0; }
    public int remaining() { return ticks; }
    public void stop() { ticks = 0; }

    /** One goal step, not an ordinary server tick; vanilla runs this goal at half rate. */
    public Meal tick(BlockPos at, Vec3 feet, Terrain terrain, boolean mobGriefing, byte wool, AnimalGrowth growth) {
        ticks = Math.max(ticks - 1, 0);
        if (ticks != delay(4)) return null;
        boolean whole = terrain.edible(at);
        BlockPos food = whole ? at : at.offset(0, -1, 0);
        if (!whole && !terrain.grassBlock(food)) return null;
        // The eat event and regrowth still happen when the terrain edit is forbidden.
        Change change = !mobGriefing ? Change.NONE : whole ? Change.BREAK_WITHOUT_DROPS : Change.GRASS_TO_DIRT;
        return new Meal(food, feet, change, (byte) (wool & ~16), growth.advanceFromGrass());
    }

    private static int delay(int ticks) { return (ticks + 1) / 2; }
}
