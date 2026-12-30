package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.WorldgenRandom;

/** Native ordinary sheep's dry EatBlock and lower idle selector
 * on the already admitted grounded body. A possible Stroll is a
 * different owner, never assumed to fail its world/path search. */
final class StockSheepEat {
    enum Food { NONE,GROUND,PLANT }
    record State(StockGroundMotion.Voice voice,int remaining,boolean running,StockFloatGoal.Look look) {
        static State initial(WorldgenRandom.Legacy.State random){
            return new State(StockGroundMotion.Voice.initial(random),0,false,null);
        }
    }
    record Turn(State next,ResidentIdleAmbient.Sound ambient,boolean started,boolean goalTick,boolean checkedFood,Food meal){}
    static Turn step(State previous,int id,int tick,int noAction,Food food,ResidentIdleAmbient.Kind voice,Vec3 at,boolean silent){
        var ambient=StockGroundMotion.ambient(previous.voice(),voice,at,silent);
        var random=WorldgenRandom.Legacy.fromState(ambient.next().random());
        int remaining=previous.remaining();
        boolean running=previous.running(),started=false,goalTick=false,checkedFood=false;
        var look=previous.look();
        if(tick==1||((tick+id)&1)==0){
            // Priority 5 EatBlock owns MOVE|LOOK|JUMP, interrupting
            // lower LookAround; no lower canUse draw while it runs.
            if(running&&remaining==0)running=false;
            if(look!=null&&look.time()<0)look=null;
            if(!running&&random.nextInt(500)==0){
                checkedFood=true;
                if(food!=Food.NONE){remaining=20;running=true;started=true;look=null;}
            }
            if(running){
                remaining=Math.max(0,remaining-1);goalTick=true;
                if(remaining==2)checkedFood=true;
            }
            else{
                if(noAction<100&&random.nextInt(60)==0)return null;
                // LookAtPlayer checks its draw before finding no actual
                // player. RandomLookAround is the lower priority owner.
                random.nextFloat();
                if(look==null&&random.nextFloat()<.02F){
                    double angle=6.283185307179586*random.nextDouble();
                    look=new StockFloatGoal.Look(StrictMath.cos(angle),StrictMath.sin(angle),20+random.nextInt(20));
                }
            }
        }
        if(look!=null)look=look.tick();
        var nextVoice=new StockGroundMotion.Voice(random.snapshot(),ambient.next().quiet());
        return new Turn(new State(nextVoice,remaining,running,look),ambient.sound(),started,goalTick,checkedFood,
                goalTick&&remaining==2?food:Food.NONE);
    }
}
