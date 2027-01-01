package calcite.game;

import calcite.game.FlowingFluid.Direction;
import java.util.Objects;
import java.util.OptionalInt;

/** Comparator input and output calculations from world/block_updates.calx. */
public final class ComparatorLogic {
    public interface World extends SignalQueries.World {
        /** Empty when the block has no analog output, including when its output would be zero. */
        OptionalInt analogOutput(BlockPos pos, int state, Direction towardComparator);
        /** Signal of the item frame on this block facing the comparator's input direction. */
        OptionalInt frameSignal(BlockPos pos, Direction inputDirection);
    }

    public record Result(int output, boolean powered) {}

    private final World world;
    private final SignalQueries signals;

    public ComparatorLogic(World world) {
        this.world = Objects.requireNonNull(world);
        this.signals = new SignalQueries(world);
    }

    /** The facing points from the comparator toward its input block. */
    public Result calculate(BlockPos pos, Direction facing, boolean subtract) {
        return calculateWithInput(pos,facing,subtract,input(pos,facing));
    }

    /** The same comparator side logic after a source owner has determined
     * this exact intermediate analog input without changing the world. */
    public Result calculateWithInput(BlockPos pos,Direction facing,boolean subtract,int input) {
        Direction clockwise = clockwise(facing);
        if (input == 0) return new Result(0, false);
        Direction other = clockwise.opposite();
        int side = Math.max(signals.control(clockwise.move(pos), clockwise, false, true),
                signals.control(other.move(pos), other, false, true));
        int output = side > input ? 0 : subtract ? input - side : input;
        boolean powered = input > side || input == side && !subtract;
        return new Result(output, powered);
    }

    public int input(BlockPos pos, Direction facing) {
        clockwise(facing); // Validate horizontal facing before reading the world.
        BlockPos behind = facing.move(pos);
        int signal = signals.signal(behind, facing, true);
        int state = world.state(behind);
        if (signal < 15 && world.kind(state) == SignalQueries.Kind.WIRE) {
            signal = Math.max(signal, world.wirePower(state));
        }
        OptionalInt analog = world.analogOutput(behind, state, facing.opposite());
        if (analog.isPresent()) return analog.getAsInt();
        if (signal < 15 && world.conductor(state, behind)) {
            BlockPos past = facing.move(behind);
            OptionalInt frame = world.frameSignal(past, facing);
            analog = world.analogOutput(past, world.state(past), facing.opposite());
            if (analog.isPresent()) return frame.isPresent()
                    ? Math.max(analog.getAsInt(), frame.getAsInt()) : analog.getAsInt();
            if (frame.isPresent()) return frame.getAsInt();
        }
        return signal;
    }

    private static Direction clockwise(Direction facing) {
        return switch (facing) {
            case NORTH -> Direction.EAST;
            case EAST -> Direction.SOUTH;
            case SOUTH -> Direction.WEST;
            case WEST -> Direction.NORTH;
            default -> throw new IllegalArgumentException("comparator facing must be horizontal");
        };
    }
}
