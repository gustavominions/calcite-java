package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid;
import calcite.game.ScheduledBlockTicks.Owned;
import java.util.Objects;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

/** Dispatch scheduled work against current level state before invoking a block or fluid tick. */
public abstract class StockSimulationHooks implements TicketedStockSimulation.Hooks {
    private final FlowingFluid.World world;
    private final FlowingFluid.Rules fluids;
    private final IntUnaryOperator blockKind;
    private final Predicate<BlockPos> loaded;

    protected StockSimulationHooks(FlowingFluid.World world,FlowingFluid.Rules fluids,
                                   IntUnaryOperator blockKind,Predicate<BlockPos> loaded){
        this.world=Objects.requireNonNull(world);this.fluids=Objects.requireNonNull(fluids);
        this.blockKind=Objects.requireNonNull(blockKind);this.loaded=Objects.requireNonNull(loaded);
    }
    @Override public final void block(Owned owned){
        var tick=owned.tick();var pos=tick.position();
        if(loaded.test(pos)&&blockKind.applyAsInt(world.state(pos))==tick.kind())tickBlock(tick.kind(),pos);
    }
    @Override public final void fluid(Owned owned){
        var tick=owned.tick();
        if(loaded.test(tick.position()))FlowingFluid.tick(world,tick.kind(),tick.position(),fluids);
    }
    protected abstract void tickBlock(int kind,BlockPos position);
}
