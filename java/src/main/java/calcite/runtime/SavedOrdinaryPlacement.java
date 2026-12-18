package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.Mining;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerBlockUse.View;
import calcite.world.BlockPos;
import calcite.world.SavedLightingWorld;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/** Adjacent-air placement of owner-approved ordinary full cubes in one saved cohort. */
public final class SavedOrdinaryPlacement<S> {
    public interface Held<S> {
        S current(Hand hand);
        /** Registry-owned projection only for ordinary full cubes, not arbitrary blocks/items. */
        OptionalInt fullCubeState(S stack);
        int count(S stack);
        S withCount(S stack,int positiveCount);
        /** Install an already validated replacement on this same owner; null means empty. */
        void put(Hand hand,S stack);
    }

    @FunctionalInterface public interface Site {
        /** Owner policy, support/destination membership, bounds, permissions and other entity collisions. Read only. */
        boolean allows(Interaction<?> click,BlockPos destination,Aabb fullCube);
    }

    private final Thread owner=Thread.currentThread();
    private final SavedLightingWorld world;
    private final Held<S> held;
    private final Site site;

    public SavedOrdinaryPlacement(SavedLightingWorld world,Held<S> held,Site site){
        this.world=Objects.requireNonNull(world);this.held=Objects.requireNonNull(held);this.site=Objects.requireNonNull(site);
    }

    /**
     * Called only for the dispatcher's item fallback. The caller supplies the current owner view,
     * including current position; the client never supplies the block state or inventory count.
     */
    public Optional<SavedLightingWorld.Edit> place(Interaction<S> click,View current){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("saved placement is owner only");
        Objects.requireNonNull(click);Objects.requireNonNull(current);
        if(!current.loaded()||current.awaiting()||current.dimension()!=click.hit().dimension()
                ||(current.mode()!=Mode.SURVIVAL&&current.mode()!=Mode.CREATIVE))return Optional.empty();
        if(!Mining.blockInReach(click.hit().pos(),current.feet(),current.pose(),current.scale(),current.blockRange(),1))
            return Optional.empty();
        Hand hand=click.hit().hand();
        S stack=held.current(hand);
        if(stack==null||!Objects.equals(stack,click.held()))return Optional.empty();
        var state=held.fullCubeState(stack);
        int count=held.count(stack);
        if(state.isEmpty()||state.getAsInt()<=0||count<=0)return Optional.empty();
        BlockPos clicked=worldPos(click.hit().pos());
        BlockPos destination=worldPos(click.hit().face().neighbor(click.hit().pos()));
        var shape=new Aabb(destination.x(),destination.y(),destination.z(),destination.x()+1,destination.y()+1,destination.z()+1);
        if(!site.allows(click,destination,shape)||shape.intersects(current.pose().box(current.feet(),current.scale())))return Optional.empty();
        // This route deliberately excludes replaceable fluids/plants and changed or empty supports.
        if(click.state()==0||world.blockState(clicked)!=click.state()||world.blockState(destination)!=0)return Optional.empty();
        boolean survival=current.mode()==Mode.SURVIVAL;
        S smaller=survival&&count>1?Objects.requireNonNull(held.withCount(stack,count-1)):null;
        var edit=world.replaceBlock(destination,state.getAsInt());
        if(edit.isPresent()&&survival)held.put(hand,smaller);
        return edit;
    }

    private static BlockPos worldPos(calcite.game.BlockPos p){return new BlockPos(p.x(),p.y(),p.z());}
}
