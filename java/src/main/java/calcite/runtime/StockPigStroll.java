package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Native ordinary farm Stroll/LookAround selector. The actual held
 * land-choice and Navigation owners supply the candidate route. */
final class StockPigStroll {
    /** Actual uninterrupted ordinary current player witness. Its gaze
     * is a LOOK-only goal and ticks on the complete selector passes. */
    record PlayerLook(UUID who,int entity,int remaining){}
    record LookInput(UUID who,int entity,Vec3 at,float eyes,Supplier<Boolean> sight){}
    record State(StockGroundMotion.Voice voice,StockFloatGoal.Look look,boolean running,BlockPos target,
                 StockGroundFollow nav,StockGroundFollow.Fence fence,PlayerLook playerLook) {
        State(StockGroundMotion.Voice voice,StockFloatGoal.Look look,boolean running,BlockPos target,
              StockGroundFollow nav,StockGroundFollow.Fence fence){this(voice,look,running,target,nav,fence,null);}
        static State initial(WorldgenRandom.Legacy.State random){
            return new State(StockGroundMotion.Voice.initial(random),null,false,null,new StockGroundFollow(),null,null);
        }
    }
    record Turn(StockGroundMotion.Voice voice,StockFloatGoal.Look look,boolean running,BlockPos target,
                StockGroundFollow nav,StockGroundFollow.Fence fence,boolean started,ResidentIdleAmbient.Sound ambient,
                PlayerLook playerLook,LookInput playerTick){}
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
    record PriorityTurn(boolean blocked,boolean preempt,boolean stopNavigation){
        PriorityTurn(boolean blocked,boolean preempt){this(blocked,preempt,preempt);}
    }
    static Turn step(State before,int id,int tick,int noAction,ResidentIdleAmbient.Kind voice,Vec3 at,boolean silent,
                     float pitchBase,StockDryStroll.Search search,Priority priority){
        return step(before,id,tick,noAction,voice,at,silent,pitchBase,search,priority,null);
    }
    static Turn step(State before,int id,int tick,int noAction,ResidentIdleAmbient.Kind voice,Vec3 at,boolean silent,
                     float pitchBase,StockDryStroll.Search search,Priority priority,LookInput input){
        var ambient=StockGroundMotion.ambient(before.voice(),voice,at,silent,pitchBase);
        var random=WorldgenRandom.Legacy.fromState(ambient.next().random());
        var look=before.look();var target=before.target();var nav=before.nav().copy();var fence=before.fence();
        boolean running=before.running(),started=false;
        var playerLook=before.playerLook();LookInput playerTick=null;
        if(playerLook!=null&&(input==null||!playerLook.who().equals(input.who())||playerLook.entity()!=input.entity()))return null;
        if(tick==1||((tick+id)&1)==0){
            // Native running Stroll checks navigation completion at the
            // next full pass. STOP drops the path; the last target stays.
            if(running&&nav.done()){running=false;nav.stop();if(!nav.waiting())fence=null;}
            if(look!=null&&look.time()<0)look=null;
            if(playerLook!=null&&(playerLook.remaining()<=0||rangeSquared(at,input.at())>36))playerLook=null;
            boolean blocked=false;
            if(priority!=null){
                var upper=priority.select(random);if(upper==null)return null;
                blocked=upper.blocked();
                if(upper.preempt()){
                    if(upper.stopNavigation()){nav.stop();if(!nav.waiting())fence=null;}
                    running=false;look=null;playerLook=null;
                }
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
            // Stroll holds MOVE, not LOOK. LookAtPlayer's higher
            // priority can replace LookAround, including an already
            // running one. An active LOOK owner never draws canUse.
            if(!blocked&&playerLook==null&&random.nextFloat()<.02F&&input!=null&&rangeSquared(at,input.at())<=36){
                var seen=input.sight().get();if(seen==null)return null;
                if(seen){playerLook=new PlayerLook(input.who(),input.entity(),(40+random.nextInt(40)+1)/2);look=null;}
            }
            if(!blocked&&!running&&look==null&&playerLook==null&&random.nextFloat()<.02F){
                double angle=6.283185307179586*random.nextDouble();
                look=new StockFloatGoal.Look(StrictMath.cos(angle),StrictMath.sin(angle),20+random.nextInt(20));
            }
            if(playerLook!=null){
                playerTick=input;playerLook=new PlayerLook(playerLook.who(),playerLook.entity(),playerLook.remaining()-1);
            }
        }
        if(look!=null)look=look.tick();
        return new Turn(new StockGroundMotion.Voice(random.snapshot(),ambient.next().quiet()),look,running,target,
                nav,fence,started,ambient.sound(),playerLook,playerTick);
    }
    private static double rangeSquared(Vec3 a,Vec3 b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;
    }
}
