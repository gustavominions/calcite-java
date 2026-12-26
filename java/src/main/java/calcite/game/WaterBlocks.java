package calcite.game;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.random.RandomGenerator;

/** Sponge uptake and cracking ice behavior from world/water_blocks.calx. */
public final class WaterBlocks {
    private WaterBlocks() {}

    public enum Kind { OTHER, WATER, BUBBLE_COLUMN, WATERLOGGED, BARRIER, AQUATIC, SPONGE, WET_SPONGE, FROSTED_ICE, BRITTLE_ICE }

    /**
     * The adapter owns block state encoding, notifications and effects. Scheduling and
     * hasScheduled compare block types, ignoring state properties such as age. Classify
     * barriers separately from ordinary waterlogged blocks.
     */
    public interface World {
        int state(BlockPos pos);
        Kind kind(int state);
        boolean containsWater(int state);
        boolean waterSource(int state);
        int air();
        int water();
        int sponge();
        int wetSponge();
        int withWaterlogged(int state, boolean wet);
        int age(int state);
        int withAge(int state, int age);
        void set(BlockPos pos, int state, int flags, int limit);
        boolean canSurvive(int state, BlockPos pos);
        void destroy(BlockPos pos, boolean drops);
        void dropResources(BlockPos pos, int state);
        void remove(BlockPos pos);
        void neighborChanged(BlockPos pos, int sourceState);
        boolean evaporates(BlockPos pos);
        boolean end();
        int blockLight(BlockPos pos);
        int localBrightness(BlockPos pos);
        int lightDampening(int state);
        void schedule(BlockPos pos, int state, int delay);
        boolean hasScheduled(BlockPos pos, int state);
        void event(BlockPos pos, int event, int data);
        void gameEvent(BlockPos pos, String event, int state);
        void sound(BlockPos pos, String sound, float volume, float pitch);
        /** Native scheduled primary age increment: flags 2, old-state block_change, then delay draw. */
        default void frostedAgeTick(BlockPos pos,int before,RandomGenerator random){
            set(pos,withAge(before,age(before)+1),2,LIMIT);
            gameEvent(pos,"block_change",before);
            schedule(pos,before,random.nextInt(20,41));
        }
    }

    private record Visit(BlockPos pos, int depth) {}
    private static final FlowingFluid.Direction[] DIRECTIONS = FlowingFluid.Direction.values();
    private static final int LIMIT = 512;

    /** Run on sponge placement or neighbor change. */
    public static boolean absorb(World world, BlockPos origin) {
        var queue = new ArrayDeque<Visit>();
        var seen = new HashSet<BlockPos>();
        queue.add(new Visit(origin, 0));
        int count = 0;
        while (!queue.isEmpty()) {
            Visit visit = queue.removeFirst();
            if (!seen.add(visit.pos())) continue;
            if (!visit.pos().equals(origin) && !takeWater(world, visit.pos())) continue;
            if (++count >= 65) break;
            if (visit.depth() >= 6) continue;
            for (var dir : DIRECTIONS) queue.addLast(new Visit(dir.move(visit.pos()), visit.depth() + 1));
        }
        if (count <= 1) return false;
        world.set(origin, world.wetSponge(), 2, LIMIT);
        world.sound(origin, "block.sponge.absorb", 1, 1);
        return true;
    }

    private static boolean takeWater(World world, BlockPos pos) {
        int state = world.state(pos);
        if (!world.containsWater(state)) return false;
        switch (world.kind(state)) {
            case WATER -> world.set(pos, world.air(), world.waterSource(state) ? 11 : 3, LIMIT);
            case BUBBLE_COLUMN -> world.set(pos, world.air(), 11, LIMIT);
            case WATERLOGGED -> {
                world.set(pos, world.withWaterlogged(state, false), 3, LIMIT);
                if (!world.canSurvive(state, pos)) world.destroy(pos, true);
            }
            case AQUATIC -> {
                world.dropResources(pos, state);
                world.set(pos, world.air(), 3, LIMIT);
            }
            default -> { return false; }
        }
        return true;
    }

    public static void wetSpongePlaced(World world, BlockPos pos, RandomGenerator random) {
        if (!world.evaporates(pos)) return;
        world.set(pos, world.sponge(), 3, LIMIT);
        world.event(pos, 2009, 0);
        world.sound(pos, "block.wet_sponge.dries", 1, (1 + random.nextFloat() * .2f) * .7f);
    }

    public static void frostedPlaced(World world, BlockPos pos, int state, RandomGenerator random) {
        world.schedule(pos, state, random.nextInt(60, 121));
    }

    public static void frostedNeighborChanged(World world, BlockPos pos, int state, Kind source) {
        if (source == Kind.FROSTED_ICE && fewerNeighbors(world, pos, Kind.FROSTED_ICE, 2)) melt(world, pos, state);
    }

    public static void frostedTick(World world, BlockPos pos, int state, RandomGenerator random) {
        boolean ready = random.nextInt(3) == 0 || fewerNeighbors(world, pos, Kind.FROSTED_ICE, 4);
        if (ready) {
            int light = world.end() ? world.blockLight(pos) : world.localBrightness(pos);
            ready = light > 11 - world.age(state) - world.lightDampening(state);
        }
        if(ready&&world.age(state)<3){
            world.frostedAgeTick(pos,state,random);
            return;
        }
        if (ready && slightlyMelt(world, pos, state, false)) {
            for (var dir : DIRECTIONS) {
                BlockPos beside = dir.move(pos);
                int other = world.state(beside);
                if (world.kind(other) == Kind.FROSTED_ICE && !slightlyMelt(world, beside, other, false))
                    world.schedule(beside, other, random.nextInt(20, 41));
            }
            return;
        }
        world.schedule(pos, state, random.nextInt(20, 41));
    }

    private static boolean fewerNeighbors(World world, BlockPos pos, Kind kind, int limit) {
        int count = 0;
        for (var dir : DIRECTIONS) if (world.kind(world.state(dir.move(pos))) == kind && ++count >= limit) return false;
        return true;
    }

    private static void melt(World world, BlockPos pos, int state) {
        world.gameEvent(pos, "block_destroy", state);
        if (world.evaporates(pos)) world.remove(pos);
        else {
            int water = world.water();
            world.set(pos, water, 3, LIMIT);
            world.neighborChanged(pos, water);
        }
    }

    private static boolean slightlyMelt(World world, BlockPos pos, int state, boolean brittle) {
        int age = world.age(state);
        if (age < 3) {
            world.set(pos, world.withAge(state, age + 1), 2, LIMIT);
            if (brittle) {
                world.sound(pos, "block.brittle_ice.crack", 1, 1);
                if (age == 0) world.event(pos, 2014, state);
            }
            world.gameEvent(pos, "block_change", state);
            return false;
        }
        if (brittle) world.destroy(pos, false);
        else melt(world, pos, state);
        return true;
    }

    /** Called after the caller checks the stepping entity's eligibility. */
    public static void brittleStep(World world, BlockPos pos, int state) {
        if (world.hasScheduled(pos, state)) return;
        if (slightlyMelt(world, pos, state, true)) {
            for (var dir : DIRECTIONS) {
                BlockPos beside = dir.move(pos);
                int other = world.state(beside);
                if (world.kind(other) == Kind.BRITTLE_ICE && !slightlyMelt(world, beside, other, true))
                    world.schedule(beside, other, 24);
            }
        }
        world.schedule(pos, state, 24);
    }
}
