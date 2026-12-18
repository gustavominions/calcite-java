package calcite.game;

import calcite.game.MobPathSearch.Candidate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Walking/ascent, descent and diagonal acceptance from world/path_finder.calx.
 * Terrain supplies the already mob-classified path type, floor and collision facts.
 */
public final class WalkNodeEvaluator implements MobPathSearch.Neighbors {
    public enum Type {
        BLOCKED(-1), OPEN(0), WALKABLE(0), WALKABLE_DOOR(0), DROP_DOWN(0), POWDER_SNOW(-1),
        ON_TOP_OF_POWDER_SNOW(0), FENCE(-1), LAVA(-1), WATER(8), WATER_BORDER(8), RAIL(0),
        UNPASSABLE_RAIL(-1), FIRE_IN_NEIGHBOR(8), FIRE(16), DAMAGING_IN_NEIGHBOR(8), DAMAGING(-1),
        DOOR_OPEN(0), DOOR_WOOD_CLOSED(-1), DOOR_IRON_CLOSED(-1), BREACH(4), LEAVES(-1), STICKY(8),
        AVOID_IN_AIR(0), DAMAGE_CAUTIOUS(0), ON_TOP_OF_DROP_DOWN(0), BIG_MOBS_CLOSE_TO_DANGER(4);
        private final float defaultMalus;
        Type(float m) { defaultMalus = m; }
        public float defaultMalus() { return defaultMalus; }
        boolean partial() { return this == FENCE || this == DOOR_WOOD_CLOSED || this == DOOR_IRON_CLOSED; }
    }

    public record Seeker(Vec3 feet, Aabb box, float width, float height, float step, int maxFall, int minY,
                         boolean amphibious, boolean floats, boolean walksOverFences) {
        public Seeker {
            Objects.requireNonNull(feet);
            Objects.requireNonNull(box);
            if (!Float.isFinite(width) || !Float.isFinite(height) || !Float.isFinite(step)
                    || width <= 0 || height <= 0 || step < 0 || step > 16 || maxFall < 0) {
                throw new IllegalArgumentException("invalid navigator dimensions");
            }
        }
    }

    public interface Terrain {
        Type at(BlockPos pos);
        double floor(BlockPos pos);
        default boolean collides(Aabb box) { return false; }
    }

    private record Node(BlockPos pos, Type type, float malus, boolean closed) {
        Candidate read() { return new Candidate(pos, type.ordinal(), malus); }
    }

    private static final int[] X = {0, 1, 0, -1, 0, 0};
    private static final int[] Z = {-1, 0, 1, 0, 0, 0};
    private final Terrain world;
    private final Seeker mob;
    private final Map<Type, Float> maluses;
    private final double jumpHeight;

    public WalkNodeEvaluator(Terrain world, Seeker mob, Map<Type, Float> overrides) {
        this.world = Objects.requireNonNull(world);
        this.mob = Objects.requireNonNull(mob);
        var costs = new EnumMap<Type, Float>(Type.class);
        for (Type type : Type.values()) costs.put(type, type.defaultMalus());
        if (mob.amphibious()) {
            costs.put(Type.WATER, 0F);
            costs.put(Type.WALKABLE, 6F);
            costs.put(Type.WATER_BORDER, 4F);
        }
        costs.putAll(overrides);
        for (float cost : costs.values()) if (!Float.isFinite(cost)) throw new IllegalArgumentException("nonfinite path malus");
        maluses = Map.copyOf(costs);
        jumpHeight = Math.max(mob.step(), 1.125);
    }

    public Candidate candidate(BlockPos p) {
        var t = world.at(p);
        return new Candidate(p, t.ordinal(), cost(t));
    }

    @Override
    public List<Candidate> of(BlockPos from) {
        List<Candidate> out = new ArrayList<>(10);
        Type here = world.at(from);
        Type above = world.at(from.offset(0, 1, 0));
        int jump = cost(above) >= 0 && here != Type.STICKY ? (int) Math.floor(Math.max(mob.step(), 1)) : 0;
        double height = world.floor(from);
        boolean acceptsNegative = cost(here) < 0;
        Node[] sides = new Node[4];
        for (int d = 0; d < 4; d++) {
            var n = accepted(from.offset(X[d], 0, Z[d]), jump, height, d, here);
            sides[d] = n;
            if (canEnter(n, acceptsNegative)) out.add(n.read());
        }
        for (int d = 0; d < 4; d++) {
            int second = (d + 1) & 3;
            if (!diagonalBetween(from, sides[d], sides[second])) continue;
            var n = accepted(from.offset(X[d] + X[second], 0, Z[d] + Z[second]), jump, height, d, here);
            if (canEnter(n, false) && n.type() != Type.WALKABLE_DOOR) out.add(n.read());
        }
        if (mob.amphibious()) {
            var up = accepted(from.offset(0, 1, 0), Math.max(jump - 1, 0), height, 4, here);
            var down = accepted(from.offset(0, -1, 0), jump, height, 5, here);
            if (canEnter(up, acceptsNegative) && up.type() == Type.WATER) out.add(up.read());
            if (canEnter(down, acceptsNegative) && down.type() == Type.WATER && here != Type.DROP_DOWN) out.add(down.read());
        }
        return List.copyOf(out);
    }

    private static boolean canEnter(Node n, boolean acceptsNegative) {
        return n != null && !n.closed() && (n.malus() >= 0 || acceptsNegative);
    }

    private boolean diagonalBetween(BlockPos from, Node a, Node b) {
        if (a == null || b == null || a.pos().y() > from.y() || b.pos().y() > from.y()) return false;
        if (a.type() == Type.WALKABLE_DOOR || b.type() == Type.WALKABLE_DOOR) return false;
        if (mob.width() > 1 && (a.malus() > 0 || b.malus() > 0)) return false;
        boolean posts = a.type() == Type.FENCE && b.type() == Type.FENCE && mob.width() < .5F;
        return (a.pos().y() < from.y() || a.malus() >= 0 || posts) && (b.pos().y() < from.y() || b.malus() >= 0 || posts);
    }

    private Node accepted(BlockPos at, int jump, double height, int direction, Type current) {
        if (world.floor(at) - height > jumpHeight) return null;
        Type type = world.at(at);
        float malus = cost(type);
        Node best = malus >= 0 ? new Node(at, type, malus, false) : null;
        if (current.partial() && best != null && !reaches(at)) best = null;
        if (type == Type.WALKABLE || (mob.amphibious() && type == Type.WATER)) return best;
        if ((best == null || best.malus() < 0) && jump > 0 && (type != Type.FENCE || mob.walksOverFences())
                && type != Type.UNPASSABLE_RAIL && type != Type.DROP_DOWN && type != Type.POWDER_SNOW) {
            return jumpOn(at, jump, height, direction, current);
        }
        if (type == Type.WATER && !mob.amphibious() && !mob.floats()) return belowWater(at, best);
        if (type == Type.OPEN) return groundBelow(at);
        if (type.partial() && best == null) return new Node(at, type, type.defaultMalus(), true);
        return best;
    }

    private Node jumpOn(BlockPos at, int jump, double height, int direction, Type current) {
        Node above = accepted(at.offset(0, 1, 0), jump - 1, height, direction, current);
        if (above == null || mob.width() >= 1 || (above.type() != Type.OPEN && above.type() != Type.WALKABLE)) return above;
        BlockPos lastUp = at.offset(-X[direction], 1, -Z[direction]);
        double cx = lastUp.x() + .5, cz = lastUp.z() + .5, w = mob.width() / 2.0;
        double low = world.floor(lastUp) + .001, high = mob.height() + world.floor(above.pos()) - .002;
        return world.collides(new Aabb(cx - w, low, cz - w, cx + w, high, cz + w)) ? null : above;
    }

    private Node belowWater(BlockPos at, Node best) {
        for (BlockPos below = at.offset(0, -1, 0); below.y() > mob.minY(); below = below.offset(0, -1, 0)) {
            if (world.at(below) != Type.WATER) return best;
            best = new Node(below, Type.WATER, Math.max(cost(Type.WATER), 0), false);
        }
        return best;
    }

    private Node groundBelow(BlockPos at) {
        for (BlockPos below = at.offset(0, -1, 0); below.y() >= mob.minY(); below = below.offset(0, -1, 0)) {
            if (at.y() - below.y() > mob.maxFall()) return new Node(below, Type.BLOCKED, -1, false);
            Type t = world.at(below);
            if (t == Type.OPEN) continue;
            float m = cost(t);
            return m >= 0 ? new Node(below, t, m, false) : new Node(below, Type.BLOCKED, -1, false);
        }
        return new Node(at, Type.BLOCKED, -1, false);
    }

    private boolean reaches(BlockPos target) {
        Aabb b = mob.box();
        Vec3 pos = mob.feet();
        double xs = b.maxX() - b.minX(), ys = b.maxY() - b.minY(), zs = b.maxZ() - b.minZ();
        double dx = target.x() - pos.x() + xs / 2, dy = target.y() - pos.y() + ys / 2, dz = target.z() - pos.z() + zs / 2;
        double size = (xs + ys + zs) / 3;
        int steps = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / size);
        if (steps <= 0) return true;
        if (size <= 0 || steps > 4096) return false;
        double scale = 1F / steps;
        dx *= scale;
        dy *= scale;
        dz *= scale;
        for (int i = 0; i < steps; i++) {
            b = b.move(dx, dy, dz);
            if (world.collides(b)) return false;
        }
        return true;
    }

    private float cost(Type type) { return maluses.get(type); }
}
