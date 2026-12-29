package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.WorldgenRandom;
import java.util.ArrayList;
import java.util.List;

/** Ordinary active farm animal dry selector. A real random stroll may
 * select a target and start, but the already-airborne ground navigation
 * refuses creating a path. The owner certifies every physical candidate
 * and the complete zero-input travel before retaining the source stream. */
final class StockDryStroll {
    record State(WorldgenRandom.Legacy.State random,int ambientTime,StockFloatGoal.Look look,
                 boolean strolling,BlockPos target){}
    record Selection(boolean proved,BlockPos target){}
    interface Search { Selection find(List<BlockPos> attempts,boolean land); }
    record Turn(State next,ResidentIdleAmbient.Sound ambient,int attempts,boolean land){}
    static Turn step(State before,int entity,int tick,int noAction,ResidentIdleAmbient.Kind voice,
            Vec3 at,boolean silent,Search search){
        var random=WorldgenRandom.Legacy.fromState(before.random());
        boolean due=random.nextInt(1000)<before.ambientTime();
        int clock=due?-voice.interval():before.ambientTime()+1;
        ResidentIdleAmbient.Sound sound=null;
        if(due){
            float pitch=(random.nextFloat()-random.nextFloat())*.2F+1F;
            if(!silent)sound=new ResidentIdleAmbient.Sound(voice,at,pitch);
        }
        var look=before.look();var target=before.target();boolean strolling=before.strolling(),land=false;
        int tried=0;
        if(tick==1||((tick+entity)&1)==0){
            // Navigation.isDone after an airborne path refusal, so the
            // running Stroll stops only on this next full selector pass.
            strolling=false;
            if(look!=null&&look.time()<0)look=null;
            if(noAction<100&&random.nextInt(60)==0){
                land=random.nextFloat()>=.001F;
                var attempts=new ArrayList<BlockPos>(10);
                for(int i=0;i<10;i++){
                    // LandRandomPos and DefaultRandomPos use the same
                    // x,y,z draw order without a home restriction.
                    int x=random.nextInt(21)-10,y=random.nextInt(15)-7,z=random.nextInt(21)-10;
                    attempts.add(new BlockPos((int)Math.floor(at.x()+x),(int)Math.floor(at.y()+y),(int)Math.floor(at.z()+z)));
                }
                var selected=search.find(List.copyOf(attempts),land);
                if(selected==null||!selected.proved())return null;
                tried=attempts.size();
                if(selected.target()!=null){
                    target=selected.target();strolling=true;look=null; // higher-priority MOVE replaces LookAround
                }
            }
            // LookAtPlayer uses LOOK alone, canUse draws even with no
            // players and while Stroll is running. LookAround holds both.
            random.nextFloat();
            if(!strolling&&look==null&&random.nextFloat()<.02F){
                double turn=6.283185307179586*random.nextDouble();
                look=new StockFloatGoal.Look(StrictMath.cos(turn),StrictMath.sin(turn),20+random.nextInt(20));
            }
        }
        if(look!=null)look=look.tick();
        return new Turn(new State(random.snapshot(),clock,look,strolling,target),sound,tried,land);
    }
}
