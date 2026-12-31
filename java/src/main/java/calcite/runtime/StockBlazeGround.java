package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;
import java.util.ArrayList;
import java.util.List;

/** Native ordinary grounded Blaze with an empty current target roster.
 * The held terrain and navigation owners supply real neutral land. */
final class StockBlazeGround {
    record State(StockGroundMotion.Voice voice,StockFloatGoal.Look idle,boolean strolling,BlockPos target,
                 StockGroundFollow nav,StockGroundFollow.Fence fence,LiveBlazeBehavior behavior){
        static State initial(WorldgenRandom.Legacy.State random){
            return new State(StockGroundMotion.Voice.initial(random),null,false,null,new StockGroundFollow(),null,new LiveBlazeBehavior());
        }
    }
    record Turn(State next,boolean started,ResidentIdleAmbient.Sound ambient,double wantedY){}
    static Turn step(State before,int id,int tick,int noAction,Vec3 at,float eyes,double entryY,
                     boolean silent,StockDryStroll.Search search){
        var voice=ResidentIdleAmbient.stock("minecraft:blaze","minecraft:classic");
        var ambient=StockGroundMotion.ambient(before.voice(),voice,at,silent);
        var random=WorldgenRandom.Legacy.fromState(ambient.next().random());
        var behavior=before.behavior().copy();var idle=before.idle();var nav=before.nav().copy();
        var fence=before.fence();var target=before.target();
        boolean running=before.strolling(),started=false;
        if(tick==1||((tick+id)&1)==0){
            // Native Nearest(10)'s reduced one-in-five trial even where
            // the actual current roster contains no candidate.
            random.nextInt(5);
            if(running&&nav.done()){running=false;nav.stop();fence=null;}
            if(idle!=null&&idle.time()<0)idle=null;
            boolean preemptedLook=false;
            if(!running&&noAction<100&&random.nextInt(60)==0){
                // Native probability zero still consumes the float.
                random.nextFloat();
                var trials=new ArrayList<BlockPos>(10);
                for(int i=0;i<10;i++){
                    int x=random.nextInt(21)-10,y=random.nextInt(15)-7,z=random.nextInt(21)-10;
                    trials.add(new BlockPos((int)Math.floor(at.x()+x),(int)Math.floor(at.y()+y),(int)Math.floor(at.z()+z)));
                }
                var selected=search.find(List.copyOf(trials),true);
                if(selected==null||!selected.proved())return null;
                if(selected.target()!=null){target=selected.target();running=true;started=true;preemptedLook=idle!=null;idle=null;}
            }
            // Blaze's LookAt and LookAround have equal priority, unlike
            // ordinary farm LookAt. Stroll's MOVE still excludes the
            // lower MOVE|LOOK goal. If it preempts LookAround this
            // pass, the stopped goal still holds LOOK until next
            // unlock_stopped; equal-priority LookAt cannot run yet.
            if(idle==null&&!preemptedLook){
                random.nextFloat();
                if(!running&&random.nextFloat()<.02F){
                    double angle=6.283185307179586*random.nextDouble();
                    idle=new StockFloatGoal.Look(StrictMath.cos(angle),StrictMath.sin(angle),20+random.nextInt(20));
                }
            }
        }
        if(idle!=null)idle=idle.tick();
        double y=Math.abs(entryY)<.003?0:entryY; // grounded Blaze does not scale its falling delta
        y=behavior.hover(y,at.y()+eyes,null,random)+0.0;
        return new Turn(new State(new StockGroundMotion.Voice(random.snapshot(),ambient.next().quiet()),idle,running,target,nav,fence,behavior),started,ambient.sound(),y);
    }
}
