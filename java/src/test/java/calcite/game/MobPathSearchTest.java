package calcite.game;

import calcite.game.MobPathSearch.Candidate;
import calcite.game.MobPathSearch.Limits;
import calcite.game.MobPathSearch.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class MobPathSearchTest {
    private static final int WALKABLE = 2;
    private static final Limits LIMIT = new Limits(32, 1, 256, 1, false, false);

    public static void main(String[] args) {
        var flat = ground(Map.of());
        var straight = MobPathSearch.find(node(0, 0, 0), List.of(pos(6, 0, 0)), flat, LIMIT).orElseThrow();
        path(straight, true, 1, pos(6, 0, 0), pos(0, 0, 0), pos(1, 0, 0), pos(2, 0, 0), pos(3, 0, 0), pos(4, 0, 0), pos(5, 0, 0));
        equal(true, straight.debug().isEmpty(), "no debug requested");

        var debug = MobPathSearch.find(node(0, 0, 0), List.of(pos(6, 0, 0)), flat,
                new Limits(32, 1, 256, 1, false, true)).orElseThrow().debug().orElseThrow();
        equal(List.of(pos(0, 0, 0), pos(1, 0, 0), pos(2, 0, 0), pos(3, 0, 0), pos(4, 0, 0)),
                debug.closed().stream().map(MobPathSearch.Node::pos).toList(), "upstream debug closed order");
        equal(false, debug.open().isEmpty(), "debug records remaining heap");
        equal(true, debug.open().stream().noneMatch(MobPathSearch.Node::closed), "heap only open nodes");

        var raised = MobPathSearch.find(node(0, 0, 0), List.of(pos(6, 0, 0)), ground(Map.of(pos(3, 0, 0), 1)), LIMIT).orElseThrow();
        path(raised, true, 1, pos(6, 0, 0), pos(0, 0, 0), pos(1, 0, 0), pos(2, 0, 0), pos(3, 1, 0), pos(4, 0, 0), pos(5, 0, 0));

        var pillar = MobPathSearch.find(node(0, 3, 0), List.of(pos(4, 0, 0)), ground(Map.of(pos(0, 0, 0), 3), 3), LIMIT).orElseThrow();
        path(pillar, true, 1, pos(4, 0, 0), pos(0, 3, 0), pos(1, 0, 0), pos(2, 0, 0), pos(3, 0, 0));

        var ties = MobPathSearch.find(node(0, 0, 0), List.of(pos(0, 1, 2), pos(0, 4, 2)), flat,
                new Limits(16, 10, 256, 1, false, false)).orElseThrow();
        path(ties, true, 6, pos(0, 4, 2), pos(0, 0, 0));

        var partial = MobPathSearch.find(node(0, 0, 0), List.of(pos(6, 0, 0)), flat,
                new Limits(2, 1, 256, 1, false, false)).orElseThrow();
        path(partial, false, 5, pos(6, 0, 0), pos(0, 0, 0), pos(1, 0, 0));
        var thin = walking(new WalkNodeEvaluator.Terrain() {
            @Override public WalkNodeEvaluator.Type at(BlockPos p) {
                return p.equals(pos(0, 0, -1)) || p.equals(pos(1, 0, 0))
                        ? WalkNodeEvaluator.Type.FENCE : WalkNodeEvaluator.Type.WALKABLE;
            }
            @Override public double floor(BlockPos p) { return 0; }
        }, .4F, 0);
        equal(true, thin.of(pos(0, 0, 0)).stream().anyMatch(n -> n.pos().equals(pos(1, 0, -1))), "thin mob can path between fence posts");
        equal(false, thin.of(pos(0, 0, 0)).stream().anyMatch(n -> n.pos().equals(pos(1, 0, 0))), "thin mob cannot cross fence post");

        var capped = MobPathSearch.find(node(0, 0, 0), List.of(pos(6, 0, 0)), flat,
                new Limits(32, 1, 1, 1, false, false)).orElseThrow();
        path(capped, false, 6, pos(6, 0, 0), pos(0, 0, 0));
    }

    private static WalkNodeEvaluator ground(Map<BlockPos, Integer> floor) {
        return ground(floor, 0);
    }

    /** Synthetic flat/step/pillar geometry using the translated walk evaluator. */
    private static WalkNodeEvaluator ground(Map<BlockPos, Integer> floor, int startY) {
        return walking(new WalkNodeEvaluator.Terrain() {
            private int ground(BlockPos p) { return floor.getOrDefault(pos(p.x(), 0, p.z()), 0); }
            @Override public WalkNodeEvaluator.Type at(BlockPos p) {
                int y = ground(p);
                return p.y() < y ? WalkNodeEvaluator.Type.BLOCKED
                        : p.y() == y ? WalkNodeEvaluator.Type.WALKABLE : WalkNodeEvaluator.Type.OPEN;
            }
            @Override public double floor(BlockPos p) { return p.y() <= ground(p) + 1 ? p.y() : p.y() - 1; }
        }, .6F, startY);
    }

    private static WalkNodeEvaluator walking(WalkNodeEvaluator.Terrain terrain, float width, int y) {
        double half = width / 2.0;
        var center = new Vec3(.5, y, .5);
        var box = new Aabb(.5 - half, y, .5 - half, .5 + half, y + 1.95, .5 + half);
        var mob = new WalkNodeEvaluator.Seeker(center, box, width, 1.95F, .6F, 3, -64, false, false, false);
        return new WalkNodeEvaluator(terrain, mob, Map.of());
    }

    private static Candidate node(int x, int y, int z) { return new Candidate(pos(x, y, z), WALKABLE, 0); }
    private static BlockPos pos(int x, int y, int z) { return new BlockPos(x, y, z); }

    private static void path(Path path, boolean reached, float distance, BlockPos target, BlockPos... expected) {
        equal(reached, path.reached(), "reach flag");
        equal(distance, path.distance(), "Manhattan distance remaining");
        equal(target, path.target(), "selected target");
        equal(List.of(expected), path.nodes().stream().map(MobPathSearch.Node::pos).toList(), "path");
    }

    private static void equal(Object expected, Object got, String context) {
        if (!Objects.equals(expected, got)) throw new AssertionError(context + ": expected " + expected + ", got " + got);
    }
}
