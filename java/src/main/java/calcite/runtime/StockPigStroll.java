package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;
import java.util.ArrayList;
import java.util.List;

/** Native ordinary farm Stroll/LookAround selector. The actual held
 * land-choice and Navigation owners supply the candidate route. */
final class StockPigStroll {
    record State(StockGroundMotion.Voice voice,StockFloatGoal.Look look,boolean running,BlockPos target,
                 StockGroundFollow nav,StockGroundFollow.Fence fence) {
        static State initial(WorldgenRandom.Legacy.State random){
            return new State(StockGroundMotion.Voice.initial(random),null,false,null,new StockGroundFollow(),null);
        }
    }
    record Turn(StockGroundMotion.Voice voice,StockFloatGoal.Look look,boolean running,BlockPos target,
                StockGroundFollow nav,StockGroundFollow.Fence fence,boolean started,ResidentIdleAmbient.Sound ambient){}
    static Turn step(State before,int id,int tick,int noAction,ResidentIdleAmbient.Kind voice,Vec3 at,boolean silent,
                     StockDryStroll.Search search){
        return step(before,id,tick,noAction,voice,at,silent,1F,search);
    }
    static Turn step(State before,int id,int tick,int noAction,ResidentIdleAmbient.Kind voice,Vec3 at,boolean silent,
                     float pitchBase,StockDryStroll.Search search){
        return step(before,id,tick,noAction,voice,at,silent,pitchBase,search,null);
    }
    /** A higher-priority actual source goal evaluated on the same full
     * selector pass and body stream before any lower canUse draw. */
    interface Priority { PriorityTurn select(WorldgenRandom.Legacy random); }
    record PriorityTurn(boolean blocked,boolean preempt){}
    static Turn step(State before,int id,int tick,int noAction,ResidentIdleAmbient.Kind voice,Vec3 at,boolean silent,
                     float pitchBase,StockDryStroll.Search search,Priority priority){
        var ambient=StockGroundMotion.ambient(before.voice(),voice,at,silent,pitchBase);
        var random=WorldgenRandom.Legacy.fromState(ambient.next().random());
        var look=before.look();var target=before.target();var nav=before.nav().copy();var fence=before.fence();
        boolean running=before.running(),started=false;
        if(tick==1||((tick+id)&1)==0){
            // Native running Stroll checks navigation completion at the
            // next full pass. STOP drops the path; the last target stays.
            if(running&&nav.done()){running=false;nav.stop();fence=null;}
            if(look!=null&&look.time()<0)look=null;
            boolean blocked=false;
            if(priority!=null){
                var upper=priority.select(random);if(upper==null)return null;
                blocked=upper.blocked();
                if(upper.preempt()){running=false;nav.stop();fence=null;look=null;}
            }
            if(!blocked&&!running&&noAction<100&&random.nextInt(60)==0){
                boolean land=random.nextFloat()>=.001F;
                var attempts=new ArrayList<BlockPos>(10);
                for(int i=0;i<10;i++){
                    int x=random.nextInt(21)-10,y=random.nextInt(15)-7,z=random.nextInt(21)-10;
                    attempts.add(new BlockPos((int)Math.floor(at.x()+x),(int)Math.floor(at.y()+y),(int)Math.floor(at.z()+z)));
                }
                var chosen=search.find(List.copyOf(attempts),land);
                if(chosen==null||!chosen.proved())return null;
                if(chosen.target()!=null){
                    target=chosen.target();running=true;started=true;look=null;
                }
            }
            // Stroll holds MOVE, not LOOK. LookAtPlayer canUse draws
            // even if the actual roster has no player. LookAround is
            // preempted by Stroll and holds both flags.
            if(!blocked)random.nextFloat();
            if(!blocked&&!running&&look==null&&random.nextFloat()<.02F){
                double angle=6.283185307179586*random.nextDouble();
                look=new StockFloatGoal.Look(StrictMath.cos(angle),StrictMath.sin(angle),20+random.nextInt(20));
            }
        }
        if(look!=null)look=look.tick();
        return new Turn(new StockGroundMotion.Voice(random.snapshot(),ambient.next().quiet()),look,running,target,
                nav,fence,started,ambient.sound());
    }
}
