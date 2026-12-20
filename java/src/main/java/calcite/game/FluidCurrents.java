package calcite.game;

import calcite.game.FlowingFluid.Direction;
import calcite.game.FlowingFluid.Liquid;

/** Entity immersion, fluid vectors and current impulses from world/currents.calx. */
public final class FluidCurrents {
    private static final double EPSILON = 1.0E-5F, MIN_PUSH = 0.0045000000000000005;
    private static final Vec3 ZERO = new Vec3(0, 0, 0);
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private FluidCurrents() {}

    public interface Blocks {
        int emptyFluid();
        int state(BlockPos pos);
        Liquid fluid(int state);
        boolean loaded(int chunkX, int chunkZ, int minY);
        boolean hasFluidSections(int chunkX, int chunkZ, int minY, int maxY);
        boolean water(int fluid);
        boolean lava(int fluid);
        boolean swimmable(int fluid);
        boolean fluidFlowBlocker(int state);
        boolean ice(int state);
        boolean sturdy(int state, BlockPos pos, Direction face);
    }

    public record Eyes(int x, double y, int z) {}

    public record Current(Vec3 sum, int count) {
        public Vec3 impulse(double scale, boolean player) {
            if (count == 0 || squareLength(sum) < EPSILON) return ZERO;
            Vec3 direction = player ? multiply(sum, 1.0 / count) : normalize(sum);
            return multiply(direction, scale);
        }
        public Vec3 push(double scale, boolean player, Vec3 velocity) {
            return applyImpulses(impulse(scale, player), velocity);
        }
    }

    public record Immersion(boolean any, double waterDepth, double lavaDepth, boolean waterEyes,
                            boolean lavaEyes, boolean swimmable, boolean swimmableEyes, Current waterCurrent, Current lavaCurrent) {}

    private static final Current STILL = new Current(ZERO, 0);
    private static final Immersion DRY = new Immersion(false, 0, 0, false, false, false, false, STILL, STILL);

    private static final class Accumulator {
        private double x, y, z, height;
        private int count;
        private void add(double depth, Vec3 flow) {
            height = max(depth, height);
            double scale = height < .4 ? height : 1;
            x += flow.x() * scale;
            y += flow.y() * scale;
            z += flow.z() * scale;
            count++;
        }
        private Current done() { return new Current(new Vec3(x, y, z), count); }
    }

    public static Immersion at(Blocks world, Aabb box, boolean still, Eyes eyes) {
        return at(world, box, box.deflate(.001), still, eyes);
    }

    public static Immersion at(Blocks world, Aabb box, Aabb inner, boolean still, Eyes eyes) {
        int x0 = (int) Math.floor(inner.minX()), y0 = (int) Math.floor(inner.minY()), z0 = (int) Math.floor(inner.minZ());
        int x1 = (int) Math.ceil(inner.maxX()) - 1, y1 = (int) Math.ceil(inner.maxY()) - 1, z1 = (int) Math.ceil(inner.maxZ()) - 1;
        boolean sections = false;
        for (int cz = (z0 - 1) >> 4; cz <= (z1 + 1) >> 4; cz++) {
            for (int cx = (x0 - 1) >> 4; cx <= (x1 + 1) >> 4; cx++) {
                if (!world.loaded(cx, cz, y0)) return DRY;
                sections = sections || world.hasFluidSections(cx, cz, y0, y1);
            }
        }
        if (!sections) return DRY;
        var waters = new Accumulator();
        var lavas = new Accumulator();
        double waterDepth = 0, lavaDepth = 0;
        boolean any = false, waterEyes = false, lavaEyes = false, swimmable = false, swimEyes = false;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    var pos = new BlockPos(x, y, z);
                    Liquid l = world.fluid(world.state(pos));
                    if (l.id() == world.emptyFluid()) continue;
                    double top = y + (double) height(world, pos, l);
                    if (top < inner.minY()) continue;
                    any = true;
                    boolean water = world.water(l.id()), lava = world.lava(l.id()), swim = world.swimmable(l.id());
                    if (eyes != null && eyes.x() == x && eyes.z() == z && eyes.y() >= y
                            && eyes.y() <= y + (double) cameraHeight(world, pos, l)) {
                        waterEyes |= water;
                        lavaEyes |= lava;
                        swimEyes |= swim;
                        swimEyes |= swim;
                    }
                    double depth = top - box.minY();
                    if (water) waterDepth = max(depth, waterDepth);
                    if (lava) lavaDepth = max(depth, lavaDepth);
                    swimmable |= swim;
                    if (!still && (water || lava)) {
                        Vec3 flow = flow(world, pos, l);
                        if (water) waters.add(waterDepth, flow);
                        else lavas.add(lavaDepth, flow);
                    }
                }
            }
        }
        return new Immersion(any, waterDepth, lavaDepth, waterEyes, lavaEyes, swimmable, swimEyes,
                waters.done(), lavas.done());
    }

    public static float height(Blocks world, BlockPos pos, Liquid liquid) {
        Liquid above = world.fluid(world.state(Direction.UP.move(pos)));
        return liquid.id() == above.id() ? 1 : ownHeight(world, liquid);
    }

    public static float cameraHeight(Blocks world, BlockPos pos, Liquid liquid) {
        BlockPos up = Direction.UP.move(pos);
        if (liquid.source() && world.sturdy(world.state(up), up, Direction.DOWN)) return 1;
        return height(world, pos, liquid);
    }

    public static Vec3 flow(Blocks world, BlockPos pos, Liquid liquid) {
        float mine = ownHeight(world, liquid);
        double x = 0, y = 0, z = 0;
        for (Direction d : SIDES) {
            BlockPos next = d.move(pos);
            int there = world.state(next);
            Liquid side = world.fluid(there);
            if (!affects(world, liquid, side)) continue;
            float nh = ownHeight(world, side);
            float distance = 0;
            if (nh == 0) {
                if (!world.fluidFlowBlocker(there)) {
                    Liquid below = world.fluid(world.state(Direction.DOWN.move(next)));
                    if (affects(world, liquid, below)) {
                        nh = ownHeight(world, below);
                        if (nh > 0) distance = mine - (nh - .8888889F);
                    }
                }
            } else if (nh > 0) {
                distance = mine - nh;
            }
            if (distance != 0) {
                x += (float) (next.x() - pos.x()) * distance;
                z += (float) (next.z() - pos.z()) * distance;
            }
        }
        if (liquid.falling()) {
            for (Direction d : SIDES) {
                BlockPos beside = d.move(pos);
                if (!solidFace(world, liquid, beside, d) && !solidFace(world, liquid, Direction.UP.move(beside), d)) continue;
                Vec3 flat = normalize(new Vec3(x, y, z));
                x = flat.x() + 0;
                y = flat.y() - 6;
                z = flat.z() + 0;
                break;
            }
        }
        return normalize(new Vec3(x, y, z));
    }

    private static boolean solidFace(Blocks world, Liquid l, BlockPos pos, Direction face) {
        int state = world.state(pos);
        return l.id() != world.fluid(state).id() && !world.ice(state) && world.sturdy(state, pos, face);
    }

    private static boolean affects(Blocks world, Liquid liquid, Liquid other) {
        return other.id() == world.emptyFluid() || other.id() == liquid.id();
    }

    private static float ownHeight(Blocks world, Liquid l) { return l.id() == world.emptyFluid() ? 0 : l.amount() / 9F; }

    public static Vec3 applyImpulses(Vec3 impulse, Vec3 velocity) {
        double len = Math.sqrt(squareLength(impulse));
        double hx = velocity.x() + impulse.x(), hz = velocity.z() + impulse.z();
        if (hx * hx + hz * hz < 9.0E-6 && len > EPSILON && len < MIN_PUSH) {
            impulse = multiply(normalize(impulse), MIN_PUSH);
        }
        return new Vec3(velocity.x() + impulse.x(), velocity.y() + impulse.y(), velocity.z() + impulse.z());
    }

    public static Vec3 normalize(Vec3 v) {
        double d = Math.sqrt(squareLength(v));
        return d < EPSILON ? ZERO : new Vec3(v.x() / d, v.y() / d, v.z() / d);
    }

    private static Vec3 multiply(Vec3 v, double n) { return new Vec3(v.x() * n, v.y() * n, v.z() * n); }
    private static double squareLength(Vec3 v) { return v.x()*v.x() + v.y()*v.y() + v.z()*v.z(); }
    private static double max(double a, double b) { return a > b ? a : b; }
}
