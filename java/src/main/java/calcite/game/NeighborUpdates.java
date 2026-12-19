package calcite.game;

import calcite.game.FlowingFluid.Direction;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.OptionalInt;

/** Collecting neighbor updater. Nested updates run before the remaining directions of their parent. */
public final class NeighborUpdates {
    private static final Direction[] ORDER={Direction.WEST,Direction.EAST,Direction.DOWN,Direction.UP,Direction.NORTH,Direction.SOUTH};
    public interface World {
        OptionalInt state(BlockPos pos);
        boolean needsNeighbor(int state);
        boolean needsShape(int state);
        boolean experimental();
        RedstoneOrientation initial(Direction front);
        void neighbor(int state,BlockPos pos,int source,BlockPos origin,boolean moved,RedstoneOrientation orientation);
        void shape(int state,BlockPos pos,Direction direction,int neighbor,int flags,int limit);
        default void skipped(BlockPos first) {}
    }
    private sealed interface Update permits Shape,Single,Multi { boolean step(World world); }
    private record Shape(BlockPos pos,Direction direction,int neighbor,int flags,int limit) implements Update {
        public boolean step(World w){
            var state=w.state(pos);
            if(state.isPresent()&&w.needsShape(state.getAsInt()))w.shape(state.getAsInt(),pos,direction,neighbor,flags,limit);
            return false;
        }
    }
    private record Single(BlockPos pos,Integer supplied,int source,BlockPos origin,boolean moved,RedstoneOrientation orientation) implements Update {
        public boolean step(World w){
            var state=supplied==null?w.state(pos):OptionalInt.of(supplied);
            if(state.isPresent()&&w.needsNeighbor(state.getAsInt()))
                w.neighbor(state.getAsInt(),pos,source,origin,moved,orientation);
            return false;
        }
    }
    private static final class Multi implements Update {
        final BlockPos center,origin;
        final int source;
        final Direction skip;
        RedstoneOrientation orientation;
        int next;
        Multi(BlockPos center,int source,BlockPos origin,Direction skip,RedstoneOrientation orientation){
            this.center=center;this.source=source;this.origin=origin;this.skip=skip;this.orientation=orientation;
        }
        public boolean step(World w){
            while(next<ORDER.length){
                Direction d=ORDER[next++];
                if(d==skip)continue;
                if(w.experimental()&&orientation==null)orientation=w.initial(skip==null?null:skip.opposite());
                var pos=d.move(center);var state=w.state(pos);
                if(state.isPresent()&&w.needsNeighbor(state.getAsInt())){
                    var told=orientation==null?null:orientation.withFront(d);
                    w.neighbor(state.getAsInt(),pos,source,origin==null?center:origin,false,told);
                    while(next<ORDER.length&&ORDER[next]==skip)next++;
                    return next<ORDER.length;
                }
            }
            return false;
        }
    }
    private final Thread owner=Thread.currentThread();
    private final World world;
    private final int max;
    private final ArrayDeque<Update> stack=new ArrayDeque<>(),added=new ArrayDeque<>();
    private long count;

    public NeighborUpdates(World world,int max){this.world=Objects.requireNonNull(world);this.max=max;}
    public void shape(BlockPos pos,Direction direction,int neighbor,int flags,int limit){
        submit(pos,new Shape(pos,direction,neighbor,flags,limit));
    }
    public void simple(BlockPos pos,int source,BlockPos origin,RedstoneOrientation orientation){
        submit(pos,new Single(pos,null,source,origin,false,orientation));
    }
    public void full(BlockPos pos,int state,int source,BlockPos origin,boolean moved,RedstoneOrientation orientation){
        submit(pos,new Single(pos,state,source,origin,moved,orientation));
    }
    public void around(BlockPos center,int source,BlockPos origin,Direction skip,RedstoneOrientation orientation){
        submit(center,new Multi(center,source,origin,skip,orientation));
    }
    private void submit(BlockPos pos,Update update){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("neighbor updater belongs to another owner");
        boolean running=count>0,over=max>=0&&count>=max;
        count++;
        if(!over){if(running)added.addLast(update);else stack.push(update);}
        else if(count-1==max)world.skipped(pos);
        if(running)return;
        try{
            while(!stack.isEmpty()||!added.isEmpty()){
                while(!added.isEmpty())stack.push(added.removeLast());
                var top=stack.peek();
                if(top!=null&&!top.step(world))stack.pop();
            }
        }finally{stack.clear();added.clear();count=0;}
    }
}
