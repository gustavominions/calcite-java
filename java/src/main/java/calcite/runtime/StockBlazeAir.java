package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Complete native active dry-air Blaze target/idle/hover selector on
 * the admitted zero-horizontal-input body. All land trials must have no
 * supporting block, and combat can only charge a visible ranged target;
 * a movement command or a newly fired projectile retires this receipt. */
final class StockBlazeAir {
    record State(WorldgenRandom.Legacy.State random,int quiet,UUID target,int unseen,boolean attacking,
                 StockFloatGoal.Look idleLook,LiveBlazeBehavior behavior) {
        static State initial(WorldgenRandom.Legacy.State random){return new State(random,0,null,0,false,null,new LiveBlazeBehavior());}
    }
    record Aim(UUID uuid,Vec3 at,float eyes,boolean visible) {}
    interface Search {
        Aim existing(UUID id);
        Aim nearest();
        boolean allLandUnsupported(List<BlockPos> trials);
    }
    record Turn(State next,ResidentIdleAmbient.Sound ambient,Aim aim,StockFloatGoal.Look idleLook,double wantedY){}
    static Turn step(State before,int entity,int tick,int noAction,Vec3 at,float eyes,double entryY,double range,
                     ResidentIdleAmbient.Kind voice,boolean silent,Search search){
        var random=WorldgenRandom.Legacy.fromState(before.random());
        int quiet=before.quiet();
        ResidentIdleAmbient.Sound sound=null;
        if(random.nextInt(1000)<quiet){
            quiet=-voice.interval();
            float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
            if(!silent)sound=new ResidentIdleAmbient.Sound(voice,at,pitch);
        }else quiet++;
        var behavior=before.behavior().copy();
        var aim=before.target()==null?null:search.existing(before.target());
        int unseen=before.unseen();
        boolean full=tick<=1||((tick+entity)&1)==0;
        boolean attacking=before.attacking();
        var idle=before.idleLook();
        if(full){
            if(aim!=null){
                if(distance(at,aim.at())>range*range)aim=null;
                else if(aim.visible())unseen=0;
                else if(++unseen>30)aim=null;
            }
            // Native Nearest(10) reduces its canUse interval to five.
            if(aim==null){
                unseen=0;
                if(random.nextInt(5)==0)aim=search.nearest();
            }
            if(attacking&&aim==null){behavior.stop();attacking=false;}
            if(!attacking&&aim!=null){
                attacking=true;behavior.start();idle=null;
            }
            if(!attacking){
                if(idle!=null&&idle.time()<0)idle=null;
                if(noAction<100&&random.nextInt(60)==0){
                    // Blaze's probability=0, but WaterAvoidingRandomStroll
                    // still draws its float before ten LandRandomPos trials.
                    random.nextFloat();
                    var trials=new ArrayList<BlockPos>(10);
                    for(int i=0;i<10;i++){
                        int x=random.nextInt(21)-10,y=random.nextInt(15)-7,z=random.nextInt(21)-10;
                        trials.add(new BlockPos((int)Math.floor(at.x()+x),(int)Math.floor(at.y()+y),(int)Math.floor(at.z()+z)));
                    }
                    if(!search.allLandUnsupported(List.copyOf(trials)))return null;
                }
                // The higher-priority attack is absent and the prechecked
                // nearby-player roster has nobody within this LookAt range.
                // A running equal-priority LookAround holds LOOK, so it
                // prevents that goal's canUse draw.
                if(idle==null){
                    random.nextFloat();
                    if(random.nextFloat()<.02F){
                        double turn=6.283185307179586*random.nextDouble();
                        idle=new StockFloatGoal.Look(StrictMath.cos(turn),StrictMath.sin(turn),20+random.nextInt(20));
                    }
                }
            }
        }else if(before.target()!=null&&aim==null){
            // An absent/expired external roster on a reduced pass cannot
            // retain an unchecked target or assert a movement continuation.
            return null;
        }
        if(attacking){
            if(aim==null)return null;
            double d=distance(at,aim.at());
            if(d<4||d>=range*range||!aim.visible())return null;
            var attack=behavior.tick(d,range,true);
            if(attack.moveToTarget()||attack.action()!=LiveBlazeBehavior.Action.NONE)return null;
        }else if(idle!=null)idle=idle.tick();
        // Blaze.aiStep scales a falling delta before snap, then its custom
        // AI height step precedes Living.travelInAir's self-movement and drag.
        double y=entryY<0?entryY*.6:entryY;
        y=Math.abs(y)<.003?0:y;
        Double targetEyes=aim==null?null:aim.at().y()+aim.eyes();
        y=behavior.hover(y,at.y()+eyes,targetEyes,random)+0.0;
        return new Turn(new State(random.snapshot(),quiet,aim==null?null:aim.uuid(),unseen,attacking,idle,behavior),
                sound,attacking?aim:null,idle,y);
    }
    private static double distance(Vec3 a,Vec3 b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;
    }
}
