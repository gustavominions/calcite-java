package calcite.game;

import calcite.game.FlowingFluid.Direction;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

/** Experimental redstone directions and 48 context indices from world/orientation.calx. */
public record RedstoneOrientation(Direction up, Direction front, boolean left) {
    public static final int COUNT = 48;
    private static final int AXIS_Y = 0, AXIS_Z = 1, AXIS_X = 2;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final BlockPos ORIGIN = new BlockPos(0, 0, 0);

    public RedstoneOrientation {
        Objects.requireNonNull(up);
        Objects.requireNonNull(front);
        if (axis(up) == axis(front)) throw new IllegalArgumentException("up and front share an axis");
    }

    public static RedstoneOrientation fromIndex(int i) {
        if (i < 0 || i >= COUNT) throw new IllegalArgumentException("invalid orientation index");
        Direction up = DIRECTIONS[i >> 3];
        int frontKey = (i >> 1) & 3;
        boolean negative = (frontKey & 1) == 1;
        boolean onSecond = (frontKey >> 1) == 1;
        int axis = axis(up) == AXIS_Y ? (onSecond ? AXIS_X : AXIS_Z)
                : onSecond ? AXIS_Y : axis(up) == AXIS_Z ? AXIS_X : AXIS_Z;
        return new RedstoneOrientation(up, DIRECTIONS[axis * 2 + (negative ? 0 : 1)], (i & 1) == 0);
    }

    public int index() {
        int frontAxisKey = axis(up) == AXIS_Y ? (axis(front) == AXIS_X ? 1 : 0) : axis(front) == AXIS_Y ? 1 : 0;
        int negative = front.ordinal() % 2 == 0 ? 1 : 0;
        int key = frontAxisKey << 1 | negative;
        return ((up.ordinal() << 2) + key << 1) + (left ? 0 : 1);
    }

    public Direction side() {
        BlockPos f = front.move(ORIGIN), u = up.move(ORIGIN);
        Direction right = direction(f.y() * u.z() - f.z() * u.y(),
                f.z() * u.x() - f.x() * u.z(), f.x() * u.y() - f.y() * u.x());
        return left ? right.opposite() : right;
    }

    public RedstoneOrientation withFront(Direction d) {
        Direction turnedUp = d == up ? front.opposite() : d == up.opposite() ? front : up;
        return new RedstoneOrientation(turnedUp, d, left);
    }

    public RedstoneOrientation withUp(Direction d) {
        Direction turnedFront = d == front ? up.opposite() : d == front.opposite() ? up : front;
        return new RedstoneOrientation(d, turnedFront, left);
    }

    public RedstoneOrientation withFrontPreserveUp(Direction d) { return axis(d) == axis(up) ? this : withFront(d); }

    public RedstoneOrientation withFrontAdjustSideBias(Direction d) {
        RedstoneOrientation turned = withFront(d);
        return front == turned.side() ? turned.withMirror() : turned;
    }

    public RedstoneOrientation withBias(boolean bias) { return left == bias ? this : new RedstoneOrientation(up, front, bias); }
    public RedstoneOrientation withMirror() { return withBias(!left); }

    public List<Direction> directions() {
        Direction side = side();
        return List.of(front.opposite(), front, side, side.opposite(), up.opposite(), up);
    }

    public List<Direction> horizontalDirections() {
        Direction side = side();
        return List.of(front.opposite(), front, side, side.opposite());
    }

    public List<Direction> verticalDirections() { return List.of(up.opposite(), up); }

    public static Optional<RedstoneOrientation> initial(IntUnaryOperator randomBelow, boolean experiments,
            Direction front, Direction up) {
        if (!experiments) return Optional.empty();
        RedstoneOrientation orientation = fromIndex(randomBelow.applyAsInt(COUNT)).withBias(true);
        if (up != null) orientation = orientation.withUp(up);
        if (front != null) orientation = orientation.withFront(front);
        return Optional.of(orientation);
    }

    private static int axis(Direction d) { return d.ordinal() / 2; }

    private static Direction direction(int x, int y, int z) {
        if (y != 0) return y < 0 ? Direction.DOWN : Direction.UP;
        if (z != 0) return z < 0 ? Direction.NORTH : Direction.SOUTH;
        return x < 0 ? Direction.WEST : Direction.EAST;
    }
}
