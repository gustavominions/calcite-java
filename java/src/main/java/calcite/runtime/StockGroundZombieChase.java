package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.BlockPos;
import calcite.game.MobPathSearch;
import calcite.world.WorldgenRandom;
import java.util.UUID;

/** Native ordinary grounded ZombieAttackGoal while the selected target
 * and neutral path owner remain proved. A failed unproved initial
 * selection or later request is not an idle/alternative goal witness. */
final class StockGroundZombieChase {
    static final double BASE=(double).23F;
    record State(WorldgenRandom.Legacy.State random,int quiet,UUID target,int unseen,
                 long lastCheck,int recalc,int untilAttack,int arms,int removeBlockDelay,Vec3 pathed,
                 StockGroundFollow nav,StockGroundFollow.Fence fence) {
        static State initial(WorldgenRandom.Legacy.State random){
            return new State(random,0,null,0,0,0,0,0,0,new Vec3(0,0,0),new StockGroundFollow(),null);
        }
    }
    /** Native Mob.burn_undead at the actual dry carried endpoint,
     * after the ordinary goal/travel's private random continuation. */
    record SunTurn(State next,boolean ignites){}
    static SunTurn sun(State before,float light,java.util.function.BooleanSupplier seesSky){
        if(!(light>.5F))return new SunTurn(before,false);
        var random=WorldgenRandom.Legacy.fromState(before.random());
        boolean hit=random.nextFloat()*30F<(light-.4F)*2F;
        boolean ignite=hit&&seesSky.getAsBoolean();
        return new SunTurn(new State(random.snapshot(),before.quiet(),before.target(),before.unseen(),before.lastCheck(),
                before.recalc(),before.untilAttack(),before.arms(),before.removeBlockDelay(),before.pathed(),before.nav(),before.fence()),ignite);
    }
    record View(long lastCheck,int recalc,int untilAttack,int arms,boolean aggressive,int unseen,StockGroundFollow.View navigation,int removeBlockDelay){}
    static View view(State n){
        return new View(n.lastCheck(),n.recalc(),n.untilAttack(),n.arms(),n.arms()>=5&&n.untilAttack()<10,n.unseen(),n.nav().view(),n.removeBlockDelay());
    }
    interface Search {
        BlockPos goal(Vec3 target);
        MobPathSearch.Path find(BlockPos goal);
        StockGroundFollow.Fence fence();
        boolean current(StockGroundFollow.Fence fence);
        Double groundY(Vec3 next);
        // Only an all-held negative RemoveBlockGoal search is represented.
        boolean noRemovableEgg();
    }
    record Turn(State next,ResidentIdleAmbient.Sound ambient,boolean strike){}
    static Turn tick(State before,int entity,int tick,long time,Vec3 feet,float width,boolean grounded,
                     UUID who,Vec3 target,boolean seen,boolean reaches,boolean silent,boolean griefing,Search search){
        var ambient=StockGroundMotion.ambient(new StockGroundMotion.Voice(before.random(),before.quiet()),
                ResidentIdleAmbient.stock("minecraft:zombie","minecraft:classic"),feet,silent);
        var random=WorldgenRandom.Legacy.fromState(ambient.next().random());
        var nav=before.nav().copy();var fence=before.fence();
        long lastCheck=before.lastCheck();int recalc=before.recalc(),attack=before.untilAttack(),arms=before.arms(),unseen=before.unseen(),removeDelay=before.removeBlockDelay();
        Vec3 pathed=before.pathed();boolean full=tick<=1||((tick+entity)&1)==0;
        if(!grounded)return null;
        if(before.target()==null){
            if(tick!=1||!full||time-lastCheck<20||!seen||random.nextInt(5)!=0)return null;
            // RemoveBlock has priority four but is registered earlier than
            // melee. An all-negative held search consumes its failed
            // nextStartTick draw before either registered LOOK trial.
            // Once melee owns MOVE, the lower priority RemoveBlock is
            // never tried; its clock remains unchanged.
            if(griefing){
                if(!search.noRemovableEgg())return null;
                removeDelay=(200+random.nextInt(200)+1)/2;
            }
            // Nearest(Player) succeeds before the other target goals can
            // draw or examine a nonplayer target. On the initial start
            // pass the zombie registered its two LOOK goals *before*
            // melee. Prove their failed random trials here; a possible
            // lower-goal start needs its separate visibility/lifetime owner.
            if(random.nextFloat()<.02F||random.nextFloat()<.02F)return null;
            lastCheck=time;
            var goal=search.goal(target);if(goal==null)return null;
            var initial=search.find(goal);if(initial==null)return null;
            fence=search.fence();if(fence==null)return null;
            nav.request(initial,feet,1.0);if(nav.done())return null;
            recalc=attack=arms=unseen=0;
        }else{
            if(!who.equals(before.target())||!search.current(fence))return null;
            if(full){
                if(squared(feet,target)>35.0*35.0)return null;
                if(seen)unseen=0;else if(++unseen>30)return null;
                // After the path completes, unrelated lower-priority goals
                // may consume their own random sequence. Stop before that.
                if(nav.done())return null;
            }
        }
        double distance=squared(feet,target);
        recalc=Math.max(0,recalc-1);
        if(seen&&recalc==0&&(pathed.equals(new Vec3(0,0,0))||squared(pathed,target)>=1||random.nextFloat()<.05F)){
            pathed=target;recalc=4+random.nextInt(7);
            if(distance>1024)recalc+=10;else if(distance>256)recalc+=5;
            var goal=search.goal(target);if(goal==null)return null;
            if(nav.needsSearch(goal)){
                var found=search.find(goal);if(found==null)return null;
                fence=search.fence();if(fence==null)return null;
                nav.request(found,feet,1.0);
            }else nav.request(null,feet,1.0);
            if(nav.done())recalc+=15;
        }
        attack=Math.max(0,attack-1);boolean strike=attack==0&&reaches&&seen;
        if(strike)attack=20;
        ++arms;
        var wanted=nav.tick(feet,width,true,time);
        if(wanted!=null){
            Double y=search.groundY(wanted);if(y==null||y!=feet.y())return null;
            nav.groundedWanted(y);
        }
        nav.controls(feet,BASE);
        return new Turn(new State(random.snapshot(),ambient.next().quiet(),who,unseen,lastCheck,recalc,attack,arms,removeDelay,pathed,nav,fence),
                ambient.sound(),strike);
    }
    private static double squared(Vec3 a,Vec3 b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;
    }
}
