package calcite.game;

import calcite.game.BlockRaycast.Border;
import calcite.game.BlockRaycast.FluidMode;
import calcite.game.BlockRaycast.Hit;
import calcite.game.BlockRaycast.ShapeKind;
import calcite.game.FlowingFluid.Direction;
import java.util.List;
import java.util.Objects;

public final class BlockRaycastTest {
    private static final BlockPos BLOCK = new BlockPos(2, 0, 0);
    private static final List<Aabb> WHOLE = List.of(new Aabb(0, 0, 0, 1, 1, 1));
    private static final List<Aabb> SLAB = List.of(new Aabb(0, 0, 0, 1, .5, 1));

    public static void main(String[] args) {
        faces();
        border();
        path();
    }

    // Geometry expectations taken from the pinned upstream src/test/arrow.calx.
    private static void faces() {
        var top = BlockRaycast.shape(WHOLE, new Vec3(2.5, 2, .5), new Vec3(2.5, .5, .5), BLOCK).orElseThrow();
        equal(new Hit(new Vec3(2.5, 1, .5), Direction.UP, BLOCK, false, false), top, "top");
        var west = BlockRaycast.shape(WHOLE, new Vec3(0, .5, .5), new Vec3(4, .5, .5), BLOCK).orElseThrow();
        equal(new Vec3(2, .5, .5), west.point(), "west point");
        equal(Direction.WEST, west.face(), "west face");
        equal(true, BlockRaycast.shape(SLAB, new Vec3(2.5, .75, -1), new Vec3(2.5, .75, 2), BLOCK).isEmpty(), "above slab");
        var side = BlockRaycast.shape(SLAB, new Vec3(2.5, .25, 2), new Vec3(2.5, .25, -1), BLOCK).orElseThrow();
        equal(Direction.SOUTH, side.face(), "slab side");
        equal(1D, side.point().z(), "slab point");
        var inside = BlockRaycast.shape(WHOLE, new Vec3(2.5, .5, .5), new Vec3(2.5, .5, 3), BLOCK).orElseThrow();
        equal(.5 + 2.5 * .001, inside.point().z(), "inside offset");
        equal(Direction.NORTH, inside.face(), "inside faces back");
        equal(true, BlockRaycast.shape(WHOLE, new Vec3(2.5, 2, .5), new Vec3(2.5, 2.0001, .5), BLOCK).isEmpty(), "short ray");
        equal(true, BlockRaycast.shape(List.of(), new Vec3(2.5, 2, .5), new Vec3(2.5, .5, .5), BLOCK).isEmpty(), "empty shape");
        equal(Direction.DOWN, BlockRaycast.nearestDirection(0, -1, 0), "down");
        equal(Direction.UP, BlockRaycast.nearestDirection(0, 1, 0), "up");
        equal(Direction.EAST, BlockRaycast.nearestDirection(1, .2, 0), "east");
        equal(Direction.WEST, BlockRaycast.nearestDirection(-1, 0, .9), "west");
        equal(Direction.UP, BlockRaycast.nearestDirection(0, 1, 1), "tie uses ordinal");
        equal(Direction.NORTH, BlockRaycast.nearestDirection(0, 0, 0), "zero uses North");
    }

    private static void border() {
        var border = new Border(-10, -10, 10, 10);
        var past = new Hit(new Vec3(12, 3.5, 4), Direction.WEST, new BlockPos(12, 3, 4), true, false);
        var edge = border.clamp(past, new Vec3(8, 3.5, 4));
        equal(new Hit(new Vec3(10 - (double) 1.0E-5F, 3.5, 4), Direction.EAST, new BlockPos(9, 3, 4), false, true),
                edge, "east edge");
        var corner = new Hit(new Vec3(-10.5, 4.2, -10.5), Direction.DOWN, new BlockPos(-11, 4, -11), true, false);
        equal(new Hit(new Vec3(-10, 4.2, -10), Direction.UP, new BlockPos(-10, 4, -10), false, true),
                border.clamp(corner, new Vec3(-9.8, 3.4, -9.8)), "north-west clamp");
        var within = new Hit(new Vec3(9, 3.5, 4), Direction.WEST, new BlockPos(9, 3, 4), false, false);
        equal(within, border.clamp(within, new Vec3(8, 3.5, 4)), "within");
        equal(past, border.clamp(past, new Vec3(11, 3.5, 4)), "outside origin");
        equal(new Border(-29_999_984, -29_999_984, 29_999_984, 29_999_984), Border.widest(), "widest border");
        var touchingEast = new Aabb(9, 0, 0, 10, 1, 1);
        equal(true, border.contains(touchingEast), "far face is nudged inward");
        equal(4, border.shape(9.5, .5, touchingEast).size(), "four boundary walls");
    }

    private static void path() {
        Vec3 from = new Vec3(-.5, .75, .5), to = new Vec3(3.5, .75, .5);
        BlockPos fluid = new BlockPos(1, 0, 0);
        var test = new BlockRaycast.Shapes() {
            @Override public List<Aabb> boxes(BlockPos block, ShapeKind kind) {
                return block.equals(BLOCK) ? (kind == ShapeKind.COLLIDER ? SLAB : WHOLE) : List.of();
            }
            @Override public double fluidHeight(BlockPos block, FluidMode mode) {
                return block.equals(fluid) && mode == FluidMode.ANY ? .875 : 0;
            }
        };
        equal(true, BlockRaycast.trace(test, from, to, ShapeKind.COLLIDER, FluidMode.NONE).missed(), "passes over slab");
        equal(BLOCK, BlockRaycast.trace(test, from, to, ShapeKind.OUTLINE, FluidMode.NONE).block(), "outline hit");
        equal(BLOCK, BlockRaycast.trace(test, from, to, ShapeKind.OUTLINE, FluidMode.SOURCE_ONLY).block(), "ignore nonsource fluid");
        equal(fluid, BlockRaycast.trace(test, from, to, ShapeKind.OUTLINE, FluidMode.ANY).block(), "nearer fluid hit");
        var reverse = BlockRaycast.trace(test, to, from, ShapeKind.VISUAL, FluidMode.ANY);
        equal(new Vec3(3, .75, .5), reverse.point(), "reverse cast to east face");
        equal(Direction.EAST, reverse.face(), "reverse face");
    }

    private static void equal(Object expected, Object actual, String context) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(context + ": expected " + expected + ", got " + actual);
    }
}
