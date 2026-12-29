package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.WorldgenRandom;

/** Ordinary cow/mooshroom/pig's priority-zero native FloatGoal. This is a
 * candidate, never the authority for world/peer/goal admission. The actual
 * saved body owns the immutable source stream and accepts a whole turn only
 * after the physical fluid/current/collision cut has succeeded. */
final class StockFloatGoal {
    record State(WorldgenRandom.Legacy.State random,boolean running,int ambientTime){}
    record Turn(State next,boolean jump,ResidentIdleAmbient.Sound ambient){}
    static Turn step(State before,int entity,int tick,int noAction,double waterDepth,
                     ResidentIdleAmbient.Kind ambient,Vec3 at,boolean silent){
        if(before==null||ambient==null||tick<1||!(waterDepth>0)||!Double.isFinite(waterDepth))return null;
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
        if(tick==1||((tick+entity)&1)==0){
            // Full stop/start pass. Float owns only FLAG_JUMP; the
            // other controls are free. Panic/breed/tempt/follow have no
            // candidate in this exact unhurt, adult, player-free scope.
            running=waterDepth>.4;
            // Stroll may request actual random terrain; absent path is
            // not proof of a failed search. Refuse that entire turn.
            if(noAction<100&&random.nextInt(60)==0)return null;
            random.nextFloat(); // LookAtPlayer canUse, even with no players
            if(random.nextFloat()<.02F)return null; // RandomLookAround start
        }
        // Float requiresUpdateEveryTick: a partial tick keeps the running
        // goal even when the current fluid is shallower than the start gate.
        boolean jump=running&&random.nextFloat()<.8F;
        return new Turn(new State(random.snapshot(),running,clock),jump,sound);
    }
}
