package calcite.game;

import calcite.game.FlowingFluid.Direction;
import java.util.Objects;

/** Redstone signal aggregation from worldgen/signals.calx. Block-specific power is supplied by the level. */
public final class SignalQueries {
    public enum Kind { OTHER, BLOCK, WIRE, REPEATER, COMPARATOR }
    public interface World {
        int state(BlockPos pos);
        Kind kind(int state);
        boolean conductor(int state,BlockPos pos);
        boolean source(int state);
        int weak(int state,BlockPos pos,Direction direction,boolean wires);
        int strong(int state,BlockPos pos,Direction direction,boolean wires);
        int wirePower(int state);
    }
    private final World world;
    public SignalQueries(World world){this.world=Objects.requireNonNull(world);}
    public int signal(BlockPos pos,Direction direction,boolean wires){
        int state=world.state(pos),given=world.weak(state,pos,direction,wires);
        return world.conductor(state,pos)?Math.max(given,stronglyPowered(pos,wires)):given;
    }
    public int direct(BlockPos pos,Direction direction,boolean wires){
        return world.strong(world.state(pos),pos,direction,wires);
    }
    public int stronglyPowered(BlockPos pos,boolean wires){
        int best=0;
        for(var d:Direction.values()){
            best=Math.max(best,direct(d.move(pos),d,wires));
            if(best>=15)return best;
        }
        return best;
    }
    public int bestNeighbor(BlockPos pos,boolean wires){
        int best=0;
        for(var d:Direction.values()){
            int value=signal(d.move(pos),d,wires);
            if(value>=15)return 15;
            best=Math.max(best,value);
        }
        return best;
    }
    public boolean hasNeighbor(BlockPos pos,boolean wires){
        for(var d:Direction.values())if(signal(d.move(pos),d,wires)>0)return true;
        return false;
    }
    public int control(BlockPos pos,Direction direction,boolean diodesOnly,boolean wires){
        int state=world.state(pos);Kind kind=world.kind(state);
        if(diodesOnly)return kind==Kind.REPEATER||kind==Kind.COMPARATOR?world.strong(state,pos,direction,wires):0;
        if(kind==Kind.BLOCK)return 15;
        if(kind==Kind.WIRE)return world.wirePower(state);
        boolean source=kind==Kind.WIRE?wires:world.source(state);
        return source?world.strong(state,pos,direction,wires):0;
    }
    public boolean repeaterLocked(BlockPos pos,Direction facing){
        Direction clockwise=switch(facing){
            case NORTH->Direction.EAST;case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;
            default->throw new IllegalArgumentException("repeater facing must be horizontal");
        };
        var opposite=clockwise.opposite();
        return Math.max(control(clockwise.move(pos),clockwise,true,true),
                control(opposite.move(pos),opposite,true,true))>0;
    }
}
