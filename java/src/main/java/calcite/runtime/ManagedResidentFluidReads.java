package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid;
import calcite.game.FluidCurrents;
import calcite.world.ChunkPos;
import calcite.world.StockFluidFacts;
import java.util.Objects;

/** Same stock fluid-state and face facts as the live fluid owner, but only
 * reads an actual already-held FULL column. Private bounded body simulation
 * does not acquire block edits, fluid ticks, players or a new ticket here. */
final class ManagedResidentFluidReads implements FluidCurrents.Blocks {
    private final TicketedStockLevel level;
    private final StockFluidFacts facts;
    private final int minY,maxY;
    ManagedResidentFluidReads(TicketedStockLevel level,StockFluidFacts facts,int minY,int maxY){
        this.level=Objects.requireNonNull(level);this.facts=Objects.requireNonNull(facts);this.minY=minY;this.maxY=maxY;
    }
    @Override public int emptyFluid(){return 0;}
    @Override public int state(BlockPos at){
        if(!loaded(at.x()>>4,at.z()>>4,at.y()))throw new IllegalStateException("private resident fluid read outside held FULL owner");
        // Dimension exterior follows the stock air rule; a missing interior
        // cell is not synthetic air and is never allowed to load terrain.
        if(at.y()<minY||at.y()>=maxY)return 0;
        return level.block(at).orElseThrow(()->new IllegalStateException("private resident fluid cell unavailable"));
    }
    @Override public FlowingFluid.Liquid fluid(int state){
        int id=switch(facts.fluid(state)){case 1->1;case 2->2;default->0;};
        return new FlowingFluid.Liquid(id,facts.amount(state),facts.source(state));
    }
    @Override public boolean loaded(int x,int z,int y){return level.fullResident(new ChunkPos(x,z))&&level.loadedColumn(x,z);}
    @Override public boolean hasFluidSections(int x,int z,int lo,int hi){return loaded(x,z,lo)&&level.fluidSections(x,z,lo,hi);}
    @Override public boolean water(int id){return id==1;}
    @Override public boolean lava(int id){return id==2;}
    @Override public boolean swimmable(int id){return facts.swimmable(id);}
    @Override public boolean fluidFlowBlocker(int state){return facts.blocker(state);}
    @Override public boolean ice(int state){return facts.ice(state);}
    @Override public boolean sturdy(int state,BlockPos at,FlowingFluid.Direction face){return facts.sturdy(state,face.ordinal());}
}
