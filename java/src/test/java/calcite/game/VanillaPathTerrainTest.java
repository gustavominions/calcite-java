package calcite.game;

import calcite.game.WalkNodeEvaluator.Type;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class VanillaPathTerrainTest {
    public static void main(String[] args) throws IOException {
        var states = VanillaPathTerrain.States.builtin();
        var shapes = MovementShapeCatalog.builtin();
        equal(37_840, states.size(), "pinned vanilla state count");
        equal(37_840, shapes.stateCount(), "path and movement tables use same palette");
        equal(Type.OPEN, states.type(0), "air");
        equal(Type.BLOCKED, states.type(1), "stone");
        staticTypes(states, shapes);
        cacheAndFloors(states, shapes);
        mobPath(states, shapes);
    }

    // Upstream src/test/paths.calx::static_types, with source states selected by their exact vanilla type.
    private static void staticTypes(VanillaPathTerrain.States states, MovementShapeCatalog shapes) {
        var set = new HashMap<BlockPos, Integer>();
        int water = first(states, Type.WATER), lava = first(states, Type.LAVA), damaging = first(states, Type.DAMAGING),
                cautious = first(states, Type.DAMAGE_CAUTIOUS), fire = first(states, Type.FIRE),
                snow = first(states, Type.POWDER_SNOW), trapdoor = first(states, Type.DROP_DOWN), fence = first(states, Type.FENCE);
        set.put(pos(11, 0, 0), water);
        set.put(pos(21, 0, 0), lava);
        set.put(pos(31, 1, 1), damaging);
        set.put(pos(41, -1, 0), cautious);
        set.put(pos(49, 0, 0), damaging);
        set.put(pos(51, 0, 0), water);
        set.put(pos(59, 0, 0), water);
        set.put(pos(61, 0, 0), damaging);
        set.put(pos(70, -1, 0), 0);
        set.put(pos(80, -1, 0), fire);
        set.put(pos(90, -1, 0), snow);
        set.put(pos(100, -1, 0), trapdoor);
        set.put(pos(110, -1, 0), fence);
        set.put(pos(120, -64, 0), 0);
        var level = new VanillaPathTerrain(p -> set.getOrDefault(p, p.y() < 0 ? 1 : 0), -64, states, shapes);
        Type[] expected = {Type.WALKABLE, Type.WATER_BORDER, Type.FIRE_IN_NEIGHBOR, Type.DAMAGING_IN_NEIGHBOR,
                Type.DAMAGE_CAUTIOUS, Type.DAMAGING_IN_NEIGHBOR, Type.WATER_BORDER, Type.OPEN,
                Type.FIRE, Type.ON_TOP_OF_POWDER_SNOW, Type.ON_TOP_OF_DROP_DOWN, Type.WALKABLE, Type.OPEN};
        for (int i = 0; i < expected.length; i++) {
            equal(expected[i], level.at(pos(i * 10, i == 12 ? -64 : 0, 0)), "static case " + i);
        }
        equal(Type.WATER, level.at(pos(11, 0, 0)), "non-open state is not reclassified");
    }

    // Upstream src/test/paths.calx::cached and src/test/path_finder.calx's floor heights.
    private static void cacheAndFloors(VanillaPathTerrain.States states, MovementShapeCatalog shapes) {
        BlockPos changed = pos(5, 0, 5);
        var set = new HashMap<BlockPos, Integer>();
        set.put(changed, 1);
        var terrain = new VanillaPathTerrain(new VanillaPathTerrain.Level() {
            @Override public int state(BlockPos p) { return set.getOrDefault(p, p.y() < 0 ? 1 : 0); }
            @Override public List<Aabb> shape(BlockPos p, int state, MovementShapeCatalog movement) {
                if (p.equals(pos(2, 0, 0))) return List.of(new Aabb(0, 0, 0, 1, .5, 1));
                if (p.equals(pos(4, -1, 0))) return List.of();
                return VanillaPathTerrain.Level.super.shape(p, state, movement);
            }
        }, -64, states, shapes);
        equal(Type.BLOCKED, terrain.raw(changed), "stone cached");
        set.put(changed, 0);
        equal(Type.BLOCKED, terrain.raw(changed), "raw cache survives world changes");
        terrain.invalidate(changed.offset(0, 1, 0));
        equal(Type.BLOCKED, terrain.at(changed), "unrelated invalidation");
        terrain.invalidate(changed);
        equal(Type.OPEN, terrain.raw(changed), "raw refreshed");
        equal(Type.WALKABLE, terrain.at(changed), "air over ground");
        equal(0D, terrain.floor(pos(0, 0, 0)), "full block floor");
        equal(.5D, terrain.floor(pos(2, 1, 0)), "live collision shape slab floor");
        equal(-1D, terrain.floor(pos(4, 0, 0)), "air's bottom");
    }

    private static void mobPath(VanillaPathTerrain.States states, MovementShapeCatalog shapes) {
        int door = first(states, Type.DOOR_WOOD_CLOSED);
        int rail = first(states, Type.RAIL);
        var world = new VanillaPathTerrain(p -> {
            if (p.equals(pos(10, 0, 0))) return door;
            if (p.equals(pos(11, 0, 0))) return rail;
            return p.y() < 0 ? 1 : 0;
        }, -64, states, shapes);
        var position = new Vec3(.5, 0, .5);
        var mob = new VanillaPathTerrain.Mob(position, .6F, 1.95F, true, true, false, Map.of());
        WalkNodeEvaluator.Terrain types = world.forMob(mob);
        equal(Type.WALKABLE, types.at(pos(0, 0, 0)), "mob box walkable");
        equal(Type.WALKABLE_DOOR, types.at(pos(10, 0, 0)), "mob opens closed wood door");
        equal(Type.UNPASSABLE_RAIL, types.at(pos(11, 0, 0)), "off-rail mob will not cross rail");
        var seeker = new WalkNodeEvaluator.Seeker(position, new Aabb(.2, 0, .2, .8, 1.95, .8),
                .6F, 1.95F, .6F, 3, -64, false, false, false);
        var walking = new WalkNodeEvaluator(types, seeker, Map.of());
        var route = MobPathSearch.find(walking.candidate(pos(0, 0, 0)), List.of(pos(6, 0, 0)), walking,
                new MobPathSearch.Limits(32, 1, 256, 1, false, false)).orElseThrow();
        equal(true, route.reached(), "full classifier-evaluator-search path");
        equal(List.of(pos(0, 0, 0), pos(1, 0, 0), pos(2, 0, 0), pos(3, 0, 0), pos(4, 0, 0), pos(5, 0, 0)),
                route.nodes().stream().map(MobPathSearch.Node::pos).toList(), "upstream straight path through full pipeline");
    }

    private static BlockPos pos(int x, int y, int z) { return new BlockPos(x, y, z); }

    private static int first(VanillaPathTerrain.States states, Type type) {
        for (int i = 0; i < states.size(); i++) if (states.type(i) == type) return i;
        throw new AssertionError("no state of type " + type);
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
