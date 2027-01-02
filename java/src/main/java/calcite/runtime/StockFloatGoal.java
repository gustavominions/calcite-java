package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.BlockPos;
import java.util.function.Supplier;
import calcite.world.WorldgenRandom;

/** Ordinary cow/mooshroom/pig's priority-zero native FloatGoal. This is a
 * candidate, never the authority for world/peer/goal admission. The actual
 * saved body owns the immutable source stream and accepts a whole turn only
 * after the physical fluid/current/collision cut has succeeded. */
final class StockFloatGoal {
    // The native look timer is allowed to become negative on a partial
    // tick. Presence, not its timer sign, records a still-running goal.
    record Look(double relX,double relZ,int time){
        Look tick(){return new Look(relX,relZ,time-1);}
    }
    record State(WorldgenRandom.Legacy.State random,boolean running,int ambientTime,Look look){
        State(WorldgenRandom.Legacy.State random,boolean running,int ambientTime){this(random,running,ambientTime,null);}
    }
    @FunctionalInterface interface Search {
        // A positive or unproved destination never belongs to this
        // still-water owner's no-path source receipt.
        boolean allRejected(Supplier<BlockPos> next,boolean land);
    }
    private static BlockPos choice(WorldgenRandom.Legacy random,Vec3 at,int across){
        int x=random.nextInt(across*2+1)-across,y=random.nextInt(15)-7,z=random.nextInt(across*2+1)-across;
        return new BlockPos((int)Math.floor(at.x()+x),(int)Math.floor(at.y()+y),(int)Math.floor(at.z()+z));
    }
    record Turn(State next,boolean jump,ResidentIdleAmbient.Sound ambient){}
    static Turn step(State before,int entity,int tick,int noAction,double waterDepth,
                     ResidentIdleAmbient.Kind ambient,Vec3 at,boolean silent,Search search){
        return step(before,entity,tick,noAction,waterDepth,ambient,at,silent,search,false);
    }
    static Turn step(State before,int entity,int tick,int noAction,double waterDepth,
                     ResidentIdleAmbient.Kind ambient,Vec3 at,boolean silent,Search search,boolean boundary){
        if(before==null||ambient==null||tick<1||waterDepth<0||!Double.isFinite(waterDepth)
                ||!boundary&&!(waterDepth>0))return null;
        var random=WorldgenRandom.Legacy.fromState(before.random());
        // Mob.base_tick_end, before the goals. Even a Silent mob draws its
        // ambient voice pitch if due. It is dispatched only after acceptance.
        boolean due=random.nextInt(1000)<before.ambientTime();
        int clock=due?-ambient.interval():before.ambientTime()+1;
        ResidentIdleAmbient.Sound sound=null;
        if(due){
            float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
            if(!silent)sound=new ResidentIdleAmbient.Sound(ambient,at,pitch);
        }
        boolean running=before.running();
        Look look=before.look();
        if(tick==1||((tick+entity)&1)==0){
            // Full stop/start pass. Floats own only FLAG_JUMP, while
            // LookAround owns FLAG_MOVE|FLAG_LOOK. Higher-priority
            // panic/breed/tempt/follow have no candidate in this exact
            // unhurt, adult scope without players or competing kin.
            running=waterDepth>.4;
            if(look!=null&&look.time()<0)look=null;
            if(noAction<100&&random.nextInt(60)==0){
                // WaterAvoidingRandomStrollGoal in WATER has no
                // probability draw. Try LandRandomPos(15,7), then,
                // ONLY when all fail, DefaultRandomPos(10,7).
                if(search==null)return null;
                if(waterDepth>0){
                    if(!search.allRejected(()->choice(random,at,15),true)
                            ||!search.allRejected(()->choice(random,at,10),false))return null;
                }else{
                    boolean land=random.nextFloat()>=.001F;
                    if(!search.allRejected(()->choice(random,at,10),land))return null;
                }
            }
            // Stroll and LookAtPlayer precede LookAround, so they
            // still have the right to replace it and must draw canUse.
            random.nextFloat(); // LookAtPlayer canUse, even with no players
            if(look==null&&random.nextFloat()<.02F){
                double turn=6.283185307179586*random.nextDouble();
                look=new Look(StrictMath.cos(turn),StrictMath.sin(turn),20+random.nextInt(20));
            }
        }
        // Float requiresUpdateEveryTick: a partial tick keeps the running
        // goal even when the current fluid is shallower than the start gate.
        boolean jump=running&&random.nextFloat()<.8F;
        // RandomLookAround requiresUpdateEveryTick, like Float.
        if(look!=null)look=look.tick();
        return new Turn(new State(random.snapshot(),running,clock,look),jump,sound);
    }
}
