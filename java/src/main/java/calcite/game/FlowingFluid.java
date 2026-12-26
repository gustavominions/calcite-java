package calcite.game;

import java.util.Arrays;
import java.util.Objects;

/**
 * Fluid tick algorithm translated from world/flowing.calx. The caller supplies live reads,
 * block facts and side effects; this type does not supply a registry or own chunks.
 */
public final class FlowingFluid {
    public static final int UPDATE_ALL = 3, UPDATE_LIMIT = 512, LAVA_FIZZ = 1501;
    private static final int NO_SLOPE = 1000;
    private static final Direction[] SCAN = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final Direction[] SPREAD_ORDER = {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};

    public enum Direction {
        DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1), WEST(-1, 0, 0), EAST(1, 0, 0);
        private final int dx, dy, dz;
        Direction(int dx, int dy, int dz) { this.dx = dx; this.dy = dy; this.dz = dz; }
        public BlockPos move(BlockPos p) { return p.offset(dx, dy, dz); }
        public Direction opposite() {
            return switch (this) {
                case DOWN -> UP; case UP -> DOWN; case NORTH -> SOUTH;
                case SOUTH -> NORTH; case WEST -> EAST; case EAST -> WEST;
            };
        }
    }

    public record Liquid(int id, int amount, boolean source) {
        public boolean falling() { return !source && amount == 8; }
        public int legacyLevel() { return source ? 0 : 8 - Math.min(amount, 8) + (falling() ? 8 : 0); }
    }

    public record Cell(BlockPos position, int state) {}

    public record Settings(int dropOff, int slope, int delay, boolean converts) {
        public Settings {
            // Bounds apply to the Java API's custom routing; vanilla settings are at most four.
            if (slope < 0 || slope > 12) throw new IllegalArgumentException("fluid slope out of bounds");
        }
    }

    public sealed interface Decision {
        enum Builtin implements Decision { VANILLA, KEEP }
        record Override(Settings settings) implements Decision {
            public Override { Objects.requireNonNull(settings); }
        }
    }

    public interface Rules {
        default Decision tick(Cell here, Liquid liquid) { return Decision.Builtin.VANILLA; }
        default boolean spread(Cell from, Cell to, Liquid liquid, Direction direction) { return true; }
    }

    public interface World {
        int emptyFluid();
        int waterFluid();
        int lavaFluid();
        int airState();
        int stoneState();
        int state(BlockPos pos);
        Liquid liquid(int state);
        int legacyLiquidState(int fluid, int level);
        boolean passesWall(Direction direction, BlockPos from, int here, int there);
        boolean holdsFluid(int state);
        boolean solid(int state);
        boolean waterType(int fluid);
        boolean fastLava();
        boolean convertsToSource(boolean lava);
        int nextInt(int bound);
        boolean fixedContainer(int state);
        boolean liquidContainer(int state);
        boolean waterloggable(int state);
        boolean barrier(int state);
        boolean doubleSlab(int state);
        boolean liquidBlock(int state);
        boolean air(int state);
        boolean waterlogged(int state);
        boolean lit(int state);
        boolean campfire(int state);
        boolean candle(int state);
        boolean driedGhast(int state);
        int withWaterlogged(int state);
        int withoutLit(int state);
        void set(BlockPos pos, int state, int flags, int updateLimit);
        void schedule(BlockPos pos, int fluid, int delay);
        void scheduleDefault(BlockPos pos, int fluid);
        void destroyWithDrops(BlockPos pos, int limit);
        default boolean displace(BlockPos pos,int state,int limit) {
            destroyWithDrops(pos,limit);
            set(pos,state,UPDATE_ALL,limit);
            return true;
        }
        void event(BlockPos pos, int id, int data);
        void sound(BlockPos pos, String id);
        void blockChanged(BlockPos pos);
        /** Exact source-water lit campfire path (sound and event before state). */
        default void douseSourceCampfire(BlockPos pos,int before,int wetUnlit){
            sound(pos,"entity.generic.extinguish_fire");
            blockChanged(pos);
            set(pos,wetUnlit,UPDATE_ALL,UPDATE_LIMIT);
            scheduleDefault(pos,waterFluid());
        }
        /** Exact source-water lit candle path; live stock may retain its
         * sound, source event and water scheduling with the committed cell. */
        default void douseSourceCandle(BlockPos pos,int before,int wetUnlit){
            set(pos,wetUnlit,11,UPDATE_LIMIT);
            sound(pos,"block.candle.extinguish");
            blockChanged(pos);
            scheduleDefault(pos,waterFluid());
        }
    }

    private static final Rules VANILLA_RULES = new Rules() {};

    private final World world;
    private final Rules rules;
    private final int fluid;
    private final boolean lava;
    private final Settings settings;

    private FlowingFluid(World world, Rules rules, int fluid, Settings settings) {
        this.world = world;
        this.rules = rules;
        this.fluid = fluid;
        this.lava = fluid == world.lavaFluid();
        this.settings = settings;
    }

    public static void tick(World world, int fluid, BlockPos pos) { tick(world, fluid, pos, VANILLA_RULES); }

    public static void tick(World world, int fluid, BlockPos pos, Rules rules) {
        int state = world.state(pos);
        Liquid current = world.liquid(state);
        if (fluid == world.emptyFluid() || current.id() != fluid) return;
        boolean lava = fluid == world.lavaFluid(), fast = lava && world.fastLava(), slow = lava && !fast;
        var settings = new Settings(slow ? 2 : 1, slow ? 2 : 4, fast ? 10 : lava ? 30 : 5,
                world.convertsToSource(lava));
        Decision decision = rules.tick(new Cell(pos, state), current);
        if (decision == Decision.Builtin.KEEP) return;
        if (decision instanceof Decision.Override override) settings = override.settings();
        new FlowingFluid(world, rules, fluid, settings).run(pos, state, current);
    }

    private void run(BlockPos pos, int state, Liquid current) {
        if (!current.source()) {
            Liquid fluidNow = newLiquid(pos, state);
            int delay = delay(pos, current, fluidNow);
            if (fluidNow.id() == world.emptyFluid()) {
                current = fluidNow;
                state = world.airState();
                set(pos, state);
            } else if (!fluidNow.equals(current)) {
                current = fluidNow;
                state = world.legacyLiquidState(fluidNow.id(), fluidNow.legacyLevel());
                set(pos, state);
                world.schedule(pos, fluidNow.id(), delay);
            }
        }
        spread(pos, state, current);
    }

    private int delay(BlockPos pos, Liquid old, Liquid next) {
        if (!lava || old.id() == world.emptyFluid() || next.id() == world.emptyFluid()
                || old.falling() || next.falling()) return settings.delay();
        Liquid above = world.liquid(world.state(Direction.UP.move(pos)));
        if (above.id() != fluid && next.amount() > old.amount() && world.nextInt(4) != 0) return settings.delay() * 4;
        return settings.delay();
    }

    private boolean sameSource(Liquid liquid) { return liquid.id() == fluid && liquid.source(); }
    private Liquid falling() { return new Liquid(fluid, 8, false); }

    private Liquid newLiquid(BlockPos pos, int state) {
        int most = 0, sources = 0;
        for (Direction direction : SCAN) {
            int there = world.state(direction.move(pos));
            Liquid side = world.liquid(there);
            if (side.id() != fluid || !world.passesWall(direction, pos, state, there)) continue;
            if (side.source()) sources++;
            most = Math.max(most, side.amount());
        }
        if (sources >= 2 && settings.converts()) {
            int below = world.state(Direction.DOWN.move(pos));
            if (world.solid(below) || sameSource(world.liquid(below))) return new Liquid(fluid, 8, true);
        }
        int above = world.state(Direction.UP.move(pos));
        Liquid over = world.liquid(above);
        if (over.id() != world.emptyFluid() && over.id() == fluid && world.passesWall(Direction.UP, pos, state, above)) return falling();
        int amount = most - settings.dropOff();
        return amount <= 0 ? new Liquid(world.emptyFluid(), 0, false) : new Liquid(fluid, amount, false);
    }

    private void spread(BlockPos pos, int state, Liquid here) {
        if (here.id() == world.emptyFluid()) return;
        BlockPos belowPos = Direction.DOWN.move(pos);
        int below = world.state(belowPos);
        Liquid under = world.liquid(below);
        if (maybePass(pos, state, Direction.DOWN, below, under)) {
            Liquid next = newLiquid(belowPos, below);
            if (replace(under, belowPos, next, Direction.DOWN) && holds(below, next)) {
                if (rules.spread(new Cell(pos, state), new Cell(belowPos, below), next, Direction.DOWN)) {
                    spreadTo(belowPos, below, Direction.DOWN, next);
                }
                int sources = 0;
                for (Direction side : SCAN) if (sameSource(world.liquid(world.state(side.move(pos))))) sources++;
                if (sources >= 3) spreadSides(pos, state, here);
                return;
            }
        }
        if (here.source() || !waterHole(pos, state, below)) spreadSides(pos, state, here);
    }

    private void spreadSides(BlockPos pos, int state, Liquid liquid) {
        int sideAmount = liquid.falling() ? 7 : liquid.amount() - settings.dropOff();
        if (sideAmount <= 0) return;
        var picked = new Liquid[4];
        int best = NO_SLOPE;
        for (Direction d : SCAN) {
            BlockPos target = d.move(pos);
            int there = world.state(target);
            Liquid old = world.liquid(there);
            if (!maybePass(pos, state, d, there, old)) continue;
            Liquid next = newLiquid(target, there);
            if (!holds(there, next)) continue;
            int distance = isHole(target, there) ? 0 : slopeDistance(target, there, 1, d.opposite());
            if (distance < best) Arrays.fill(picked, null);
            if (distance <= best) {
                if (replace(old, target, next, d)) picked[d.ordinal() - Direction.NORTH.ordinal()] = next;
                best = distance;
            }
        }
        for (Direction d : SPREAD_ORDER) {
            Liquid next = picked[d.ordinal() - Direction.NORTH.ordinal()];
            if (next == null) continue;
            BlockPos target = d.move(pos);
            int stateNow = world.state(target);
            if (rules.spread(new Cell(pos, state), new Cell(target, stateNow), next, d)) {
                spreadTo(target, stateNow, d, next);
            }
        }
    }

    private int slopeDistance(BlockPos pos, int state, int depth, Direction from) {
        int best = NO_SLOPE;
        for (Direction d : SCAN) {
            if (d == from) continue;
            BlockPos target = d.move(pos);
            int there = world.state(target);
            if (!maybePass(pos, state, d, there, world.liquid(there)) || !holds(there, falling())) continue;
            if (isHole(target, there)) return depth;
            if (depth < settings.slope()) best = Math.min(best, slopeDistance(target, there, depth + 1, d.opposite()));
        }
        return best;
    }

    private boolean isHole(BlockPos pos, int state) {
        return waterHole(pos, state, world.state(Direction.DOWN.move(pos)));
    }

    private boolean waterHole(BlockPos pos, int state, int below) {
        return world.passesWall(Direction.DOWN, pos, state, below)
                && (world.liquid(below).id() == fluid || (world.holdsFluid(below) && holds(below, falling())));
    }

    private boolean maybePass(BlockPos pos, int state, Direction d, int there, Liquid old) {
        return !sameSource(old) && world.holdsFluid(there) && world.passesWall(d, pos, state, there);
    }

    private boolean holds(int state, Liquid liquid) {
        if (world.fixedContainer(state)) return false;
        if (!world.waterloggable(state)) return true;
        return !world.barrier(state) && !world.doubleSlab(state) && liquid.id() == world.waterFluid() && liquid.source();
    }

    private boolean replace(Liquid old, BlockPos pos, Liquid liquid, Direction d) {
        if (old.id() == world.emptyFluid()) return true;
        boolean water = world.waterType(liquid.id());
        if (old.id() == world.waterFluid()) return d == Direction.DOWN && !water;
        if (!water) return false;
        int above = world.liquid(world.state(Direction.UP.move(pos))).id();
        return above == world.lavaFluid() || old.amount() >= 4;
    }

    private void spreadTo(BlockPos pos, int state, Direction direction, Liquid liquid) {
        if (lava && direction == Direction.DOWN && world.waterType(world.liquid(state).id())) {
            if (world.liquidBlock(state)) set(pos, world.stoneState());
            world.event(pos, LAVA_FIZZ, 0);
            return;
        }
        if (world.liquidContainer(state) || world.waterloggable(state)) {
            placeLiquid(world, pos, state, liquid);
            return;
        }
        if (!world.air(state)) {
            if (lava) world.event(pos, LAVA_FIZZ, 0);
            world.displace(pos,world.legacyLiquidState(liquid.id(),liquid.legacyLevel()),UPDATE_LIMIT);
            return;
        }
        set(pos, world.legacyLiquidState(liquid.id(), liquid.legacyLevel()));
    }

    private void set(BlockPos pos, int state) { world.set(pos, state, UPDATE_ALL, UPDATE_LIMIT); }

    public static void placeLiquid(World world, BlockPos pos, int state, Liquid liquid) {
        if (world.fixedContainer(state) || world.doubleSlab(state) || world.waterlogged(state)
                || liquid.id() != world.waterFluid() || !liquid.source()) return;
        int wet = world.withWaterlogged(state);
        if (world.campfire(state)) {
            if (world.lit(state)) {
                world.douseSourceCampfire(pos,state,world.withoutLit(wet));
                return;
            }
            world.set(pos, world.withoutLit(wet), UPDATE_ALL, UPDATE_LIMIT);
        } else if (world.candle(state) && world.lit(state)) {
            world.douseSourceCandle(pos,state,world.withoutLit(wet));
            return;
        } else {
            world.set(pos, wet, UPDATE_ALL, UPDATE_LIMIT);
            if (world.driedGhast(state)) {
                world.scheduleDefault(pos, world.waterFluid());
                world.sound(pos, "block.dried_ghast.place_in_water");
                return;
            }
        }
        world.scheduleDefault(pos, world.waterFluid());
    }
}
