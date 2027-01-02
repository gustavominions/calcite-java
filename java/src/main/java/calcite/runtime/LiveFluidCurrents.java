package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid;
import calcite.game.FluidCurrents;
import java.util.Objects;

/** Reads immersion and current facts from the same live columns used by fluid ticks. */
final class LiveFluidCurrents implements FluidCurrents.Blocks {
    private final LivePlayWorld world;
    private final LiveFluidWorld fluids;
    LiveFluidCurrents(LivePlayWorld world,LiveFluidWorld fluids) {
        this.world=Objects.requireNonNull(world); this.fluids=Objects.requireNonNull(fluids);
    }
    boolean fastLava(){return fluids.fastLava();}
    boolean ownedBy(LivePlayWorld owner){return world==owner;}
    boolean ownedBy(TicketedStockLevel owner){return world.ownedBy(owner);}
    @Override public int emptyFluid() { return 0; }
    @Override public int state(BlockPos pos) { return world.state(pos).orElse(fluids.airState()); }
    @Override public FlowingFluid.Liquid fluid(int state) { return fluids.liquid(state); }
    @Override public boolean loaded(int x,int z,int minY) { return world.loadedColumn(x,z); }
    @Override public boolean hasFluidSections(int x,int z,int minY,int maxY) { return world.fluidSections(x,z,minY,maxY); }
    @Override public boolean water(int fluid) { return fluid==fluids.waterFluid(); }
    @Override public boolean lava(int fluid) { return fluid==fluids.lavaFluid(); }
    @Override public boolean swimmable(int fluid) { return fluids.swimmable(fluid); }
    @Override public boolean fluidFlowBlocker(int state) { return fluids.flowBlocker(state); }
    @Override public boolean ice(int state) { return fluids.ice(state); }
    @Override public boolean sturdy(int state,BlockPos pos,FlowingFluid.Direction face) {
        return fluids.fullFace(state,face);
    }
}
