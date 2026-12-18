package calcite.game;

import calcite.game.FlowingFluid.Cell;
import calcite.game.FlowingFluid.Direction;
import calcite.game.FlowingFluid.Liquid;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FlowingFluidTest {
    private static final int WATER = 1, LAVA = 2, AIR = 0, STONE = 1;
    private static final int CANDLE = 51, CAMPFIRE = 52, WET = 100, UNLIT = 200;
    private static final BlockPos CENTER = new BlockPos(0, 1, 0);

    public static void main(String[] args) {
        waterfall();
        slopesAndSources();
        lavaContact();
        routedRules();
        extinguishing();
    }

    private static void waterfall() {
        var world = new Fixture();
        BlockPos up = Direction.UP.move(CENTER);
        world.setRaw(up, world.legacyLiquidState(WATER, 0));
        FlowingFluid.tick(world, WATER, up);
        equal(new Liquid(WATER, 8, false), world.liquid(world.state(CENTER)), "falling amount");
        equal(8, world.liquid(world.state(CENTER)).legacyLevel(), "falling legacy level");
        equal(AIR, world.state(Direction.NORTH.move(up)), "downward flow takes precedence");
        FlowingFluid.tick(world, WATER, CENTER);
        equal(new Liquid(WATER, 7, false), world.liquid(world.state(Direction.NORTH.move(CENTER))), "spread when blocked below");
        world.setRaw(up, AIR);
        world.setRaw(Direction.NORTH.move(CENTER), AIR);
        world.setRaw(Direction.SOUTH.move(CENTER), AIR);
        world.setRaw(Direction.EAST.move(CENTER), AIR);
        world.setRaw(Direction.WEST.move(CENTER), AIR);
        FlowingFluid.tick(world, WATER, CENTER);
        equal(AIR, world.state(CENTER), "dries without supply");
    }

    private static void slopesAndSources() {
        var world = new Fixture();
        world.setRaw(CENTER, world.legacyLiquidState(WATER, 0));
        BlockPos east = Direction.EAST.move(CENTER);
        world.setRaw(Direction.DOWN.move(east), AIR);
        FlowingFluid.tick(world, WATER, CENTER);
        equal(new Liquid(WATER, 7, false), world.liquid(world.state(east)), "find nearest drop");
        equal(AIR, world.state(Direction.SOUTH.move(CENTER)), "closer drop suppresses other directions");

        var pool = new Fixture();
        pool.setRaw(CENTER, pool.legacyLiquidState(WATER, 1));
        pool.setRaw(Direction.NORTH.move(CENTER), pool.legacyLiquidState(WATER, 0));
        pool.setRaw(Direction.SOUTH.move(CENTER), pool.legacyLiquidState(WATER, 0));
        FlowingFluid.tick(pool, WATER, CENTER);
        equal(new Liquid(WATER, 8, true), pool.liquid(pool.state(CENTER)), "source conversion");
        equal(List.of("schedule:1:5"), pool.effects, "water reschedule");
    }

    private static void lavaContact() {
        var world = new Fixture();
        BlockPos above = Direction.UP.move(CENTER);
        world.setRaw(CENTER, world.legacyLiquidState(WATER, 0));
        world.setRaw(above, world.legacyLiquidState(LAVA, 0));
        FlowingFluid.tick(world, LAVA, above);
        equal(STONE, world.state(CENTER), "lava on water creates stone");
        equal(List.of("event:1501:0"), world.effects, "stone fizzes");

        var slow = new Fixture();
        slow.setRaw(CENTER, slow.legacyLiquidState(LAVA, 6));
        slow.setRaw(Direction.NORTH.move(CENTER), slow.legacyLiquidState(LAVA, 0));
        FlowingFluid.tick(slow, LAVA, CENTER);
        equal(new Liquid(LAVA, 6, false), slow.liquid(slow.state(CENTER)), "slow lava attenuation");
        equal(List.of("schedule:2:120"), slow.effects, "rising lava delay");
    }

    private static void routedRules() {
        var world = new Fixture();
        int water = world.legacyLiquidState(WATER, 1);
        world.setRaw(CENTER, water);
        FlowingFluid.tick(world, WATER, CENTER, new FlowingFluid.Rules() {
            @Override public FlowingFluid.Decision tick(Cell here, Liquid old) { return FlowingFluid.Decision.Builtin.KEEP; }
        });
        equal(water, world.state(CENTER), "plugin preserves state");
        world.setRaw(CENTER, world.legacyLiquidState(WATER, 0));
        List<Direction> seen = new ArrayList<>();
        FlowingFluid.tick(world, WATER, CENTER, new FlowingFluid.Rules() {
            @Override public boolean spread(Cell from, Cell to, Liquid liquid, Direction direction) {
                seen.add(direction);
                return false;
            }
        });
        equal(List.of(Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST), seen, "enum order of side writes");
        equal(AIR, world.state(Direction.NORTH.move(CENTER)), "plugin veto prevents write");
    }

    private static void extinguishing() {
        var fixture = new Fixture();
        fixture.setRaw(CENTER, CANDLE);
        FlowingFluid.placeLiquid(fixture, CENTER, CANDLE, new Liquid(WATER, 8, true));
        equal(CANDLE + WET + UNLIT, fixture.state(CENTER), "candle waterlogged and extinguished");
        equal(11, fixture.lastFlags, "candle special flags");
        equal(List.of("sound:block.candle.extinguish", "block-change", "default:1"), fixture.effects, "candle side effects");

        var fire = new Fixture();
        fire.setRaw(CENTER, CAMPFIRE);
        FlowingFluid.placeLiquid(fire, CENTER, CAMPFIRE, new Liquid(WATER, 8, true));
        equal(CAMPFIRE + WET + UNLIT, fire.state(CENTER), "campfire waterlogged and extinguished");
        equal(3, fire.lastFlags, "campfire update all");
        equal(List.of("sound:entity.generic.extinguish_fire", "block-change", "default:1"), fire.effects, "campfire side effects");
    }

    private static final class Fixture implements FlowingFluid.World {
        private final Map<BlockPos, Integer> blocks = new HashMap<>();
        private final List<String> effects = new ArrayList<>();
        private int lastFlags;
        @Override public int emptyFluid() { return 0; }
        @Override public int waterFluid() { return WATER; }
        @Override public int lavaFluid() { return LAVA; }
        @Override public int airState() { return AIR; }
        @Override public int stoneState() { return STONE; }
        @Override public int state(BlockPos pos) { return blocks.getOrDefault(pos, pos.y() <= 0 ? STONE : AIR); }
        @Override public Liquid liquid(int state) {
            if (state >= 10 && state < 19) return readLiquid(state - 10, WATER);
            if (state >= 30 && state < 39) return readLiquid(state - 30, LAVA);
            return new Liquid(0, 0, false);
        }
        private Liquid readLiquid(int level, int fluid) { return new Liquid(fluid, level >= 8 ? 8 : 8 - level, level == 0); }
        @Override public int legacyLiquidState(int fluid, int level) { return fluid == 0 ? AIR : (fluid == WATER ? 10 : 30) + level; }
        @Override public boolean passesWall(Direction direction, BlockPos pos, int here, int there) { return there != STONE && here != STONE; }
        @Override public boolean holdsFluid(int state) { return state != STONE; }
        @Override public boolean solid(int state) { return state == STONE; }
        @Override public boolean waterType(int id) { return id == WATER; }
        @Override public boolean fastLava() { return false; }
        @Override public boolean convertsToSource(boolean lava) { return !lava; }
        @Override public int nextInt(int bound) { return 1; }
        @Override public boolean fixedContainer(int state) { return false; }
        @Override public boolean liquidContainer(int state) { return waterloggable(state); }
        @Override public boolean waterloggable(int state) { return candle(state) || campfire(state); }
        @Override public boolean barrier(int state) { return false; }
        @Override public boolean doubleSlab(int state) { return false; }
        @Override public boolean liquidBlock(int state) { return liquid(state).id() != 0; }
        @Override public boolean air(int state) { return state == AIR; }
        @Override public boolean waterlogged(int state) { return state % UNLIT >= WET; }
        @Override public boolean lit(int state) { return state < UNLIT; }
        @Override public boolean campfire(int state) { return state % WET == CAMPFIRE; }
        @Override public boolean candle(int state) { return state % WET == CANDLE; }
        @Override public boolean driedGhast(int state) { return false; }
        @Override public int withWaterlogged(int state) { return state + WET; }
        @Override public int withoutLit(int state) { return state + UNLIT; }
        @Override public void set(BlockPos pos, int state, int flags, int limit) {
            equal(512, limit, "update limit");
            lastFlags = flags;
            setRaw(pos, state);
        }
        private void setRaw(BlockPos pos, int state) { blocks.put(pos, state); }
        @Override public void schedule(BlockPos pos, int fluid, int delay) { effects.add("schedule:" + fluid + ":" + delay); }
        @Override public void scheduleDefault(BlockPos pos, int fluid) { effects.add("default:" + fluid); }
        @Override public void destroyWithDrops(BlockPos pos, int limit) { effects.add("drops"); }
        @Override public void event(BlockPos pos, int id, int data) { effects.add("event:" + id + ":" + data); }
        @Override public void sound(BlockPos pos, String id) { effects.add("sound:" + id); }
        @Override public void blockChanged(BlockPos pos) { effects.add("block-change"); }
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
