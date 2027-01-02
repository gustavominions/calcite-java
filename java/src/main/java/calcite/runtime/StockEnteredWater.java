package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.world.VanillaWorldRegistries;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Selected native onInsideBlock water contacts from accepted ordinary player movement.
 * No fluid-height heuristic, chunk acquisition, teleport path or movement mutation. */
final class StockEnteredWater {
    private static final Set<String> BOATS=Set.of("acacia_boat","bamboo_raft","birch_boat","cherry_boat",
            "dark_oak_boat","jungle_boat","mangrove_boat","oak_boat","pale_oak_boat","poplar_boat","spruce_boat");
    private static final String PREFIX="minecraft:recipes/transportation/";
    private static final double INNER=(double)1e-5F,STILL=(double)(1e-5F*1e-5F);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=REG.blockTypeId("minecraft:water");
    private static final Set<Integer> AIR=Set.of(REG.blockTypeId("minecraft:air"),
            REG.blockTypeId("minecraft:cave_air"),REG.blockTypeId("minecraft:void_air"));
    record Move(Vec3 from,Vec3 to) {}
    enum Contact { NONE, WATER, OUTSIDE_SCOPE }
    /** Only the exact verified stock declaration, complete OR and its own recipe reward. */
    static boolean exact(StockAdvancementCatalog.Listener l){
        var c=l.criterion();var d=l.definition();
        if(!d.id().startsWith(PREFIX)||!BOATS.contains(d.id().substring(PREFIX.length()))||
                !"minecraft:enter_block".equals(c.trigger())||!"in_water".equals(c.name())||
                !c.conditions().equals(Map.of("blocks","minecraft:water")))return false;
        String recipe="minecraft:"+d.id().substring(PREFIX.length());
        return d.criteria().size()==2&&d.criteria().stream().anyMatch(other->
                other.name().equals("has_the_recipe")&&other.trigger().equals("minecraft:recipe_unlocked")&&
                        other.conditions().equals(Map.of("recipes",recipe)))&&
                d.requirements().equals(List.of(List.of("has_the_recipe","in_water")))&&
                d.experience()==0&&d.recipes().equals(List.of(recipe));
    }
    private final BooleanSupplier active;
    private final Runnable entered;
    private final ArrayList<Move> moves=new ArrayList<>(4);
    private Vec3 tickFeet;
    private TicketedStockLevel level;
    private boolean invalid;
    StockEnteredWater(BooleanSupplier active,Runnable entered){
        this.active=Objects.requireNonNull(active);this.entered=Objects.requireNonNull(entered);
    }
    void reset(){moves.clear();tickFeet=null;level=null;invalid=false;}
    boolean watches(){return active.getAsBoolean();}
    private static boolean ordinary(AuthoritativeMovement.Snapshot m){
        var p=m.profile();var b=p.body();var posture=p.posture();
        return m.loaded()&&!m.awaitingTeleport()&&b.alive()&&!b.noPhysics()&&!b.gliding()&&!b.spinning()&&
                !p.abilities().flying()&&(p.mode()==AuthoritativeMovement.Mode.SURVIVAL||p.mode()==AuthoritativeMovement.Mode.ADVENTURE)&&
                !posture.riding()&&!posture.sleeping()&&!posture.changingDimension()&&!posture.credits()&&!posture.waitingForRespawn()&&
                (b.pose()==PlayerPose.STANDING||b.pose()==PlayerPose.CROUCHING||b.pose()==PlayerPose.SWIMMING)&&b.scale()==1F;
    }
    void accepted(AuthoritativeMovement.Snapshot motion,Vec3 previous,TicketedStockLevel owner){
        if(!active.getAsBoolean())return;
        if(!ordinary(motion)||level!=null&&level!=owner){invalid=true;return;}
        level=owner;
        Vec3 want=moves.isEmpty()?tickFeet:moves.getLast().to();
        if(want!=null&&!want.equals(previous)){invalid=true;return;}
        if(!bounded(previous,motion.position())||moves.size()>=16){invalid=true;return;}
        // Native keeps nearly-stationary moves too, but only the target cell
        // matters. Retain the exact accepted endpoints until the owner tick.
        moves.add(new Move(previous,motion.position()));
    }
    void tick(AuthoritativeMovement.Snapshot motion,TicketedStockLevel owner){
        if(!active.getAsBoolean()){reset();return;}
        try{
            if(!ordinary(motion)||invalid||level!=null&&level!=owner)return;
            var feet=motion.position();
            if(moves.isEmpty()){
                if(tickFeet!=null&&!tickFeet.equals(feet))return; // unknown/server-only movement
            }else if(!moves.getLast().to().equals(feet))return;
            var result=contacts(moves,feet,motion.profile().body().pose(),owner::block);
            if(result==Contact.WATER)entered.run();
        }finally{
            moves.clear();tickFeet=motion.position();level=owner;invalid=false;
        }
    }
    // The packet owner already clamps ordinary positions to these limits.
    // Do not hand other (e.g. server-issued) coordinates to the bounded
    // swept geometry or its integer cell traversal as if they came from it.
    private static boolean usable(Vec3 point){
        return Math.abs(point.x())<=30_000_000&&Math.abs(point.z())<=30_000_000&&Math.abs(point.y())<=20_000_000;
    }
    private static boolean bounded(Vec3 from,Vec3 to){
        if(!usable(from)||!usable(to))return false;
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        // Native axial requested movement and direct inside walk coincide here.
        // No clipped diagonal path is guessed, and an <=8 axial stretch is
        // strictly within native's 16-step inside budget.
        int axes=(dx!=0?1:0)+(dy!=0?1:0)+(dz!=0?1:0);
        return axes<=1&&Double.isFinite(dx+dy+dz)&&Math.abs(dx)+Math.abs(dy)+Math.abs(dz)<=8;
    }
    private static int floor(double v){return (int)Math.floor(v);}
    private static Contact state(Function<BlockPos,OptionalInt> held,BlockPos p){
        var got=held.apply(p);
        if(got.isEmpty())return Contact.OUTSIDE_SCOPE;
        int state=got.getAsInt();
        if(state<0||state>=REG.blockStates().size())return Contact.OUTSIDE_SCOPE;
        int block=REG.blockType(state);
        if(block==WATER)return Contact.WATER;
        return AIR.contains(block)?Contact.NONE:Contact.OUTSIDE_SCOPE;
    }
    private static boolean tiny(Move mv){
        double x=mv.to.x()-mv.from.x(),y=mv.to.y()-mv.from.y(),z=mv.to.z()-mv.from.z();
        return x*x+y*y+z*z<STILL;
    }
    /** Same native target deflation, still cell order and direct swept candidate geometry.
     * Only all-air/water contact is supported. A different block (including a hazard,
     * waterlogged stock or gateway) or absent column refuses the *whole* sample. */
    static Contact contacts(List<Move> moves,Vec3 feet,PlayerPose pose,Function<BlockPos,OptionalInt> held){
        if(!usable(feet))return Contact.OUTSIDE_SCOPE;
        boolean water=false;
        if(moves.isEmpty()||moves.size()==1&&tiny(moves.getFirst())){
            var b=pose.box(feet,1F).deflate(INNER);
            for(int z=floor(b.minZ());z<=floor(b.maxZ());z++)
                for(int y=floor(b.minY());y<=floor(b.maxY());y++)
                    for(int x=floor(b.minX());x<=floor(b.maxX());x++){
                        var c=state(held,new BlockPos(x,y,z));
                        if(c==Contact.OUTSIDE_SCOPE)return c;
                        water|=c==Contact.WATER;
                    }
            return water?Contact.WATER:Contact.NONE;
        }
        var seen=new HashSet<Long>();
        for(var mv:moves){
            if(!bounded(mv.from,mv.to))return Contact.OUTSIDE_SCOPE;
            var b=pose.box(mv.to,1F).deflate(INNER);
            var walk=InsideTraversal.intersected(mv.from,mv.to,b);
            for(var met:walk.met()){
                if(!seen.add(met.position().pack()))continue;
                var c=state(held,met.position());
                if(c==Contact.OUTSIDE_SCOPE)return c;
                water|=c==Contact.WATER;
            }
        }
        return water?Contact.WATER:Contact.NONE;
    }
}
