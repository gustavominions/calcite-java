package calcite.runtime;

import calcite.game.Vec3;
import java.util.random.RandomGenerator;

/** Native ZombieAttackGoal for an already admitted dry airborne zombie.
 * Ground navigation has refused creating a path, so canUse depends on
 * melee reach, and continuation stops on the next full selector pass.
 * No new navigation path or targeting authority is acquired. */
final class StockZombieMeleeGoal {
    record View(boolean running,long lastCheck,int untilAttack,int recalc,int raiseArm,boolean aggressive){}
    record Turn(boolean look,boolean strike) {}
    private boolean running,aggressive;
    private long lastCheck;
    private int untilAttack,recalc,raiseArm;
    private Vec3 pathed=new Vec3(0,0,0);

    View view(){return new View(running,lastCheck,untilAttack,recalc,raiseArm,aggressive);}
    Turn step(long time,boolean full,Vec3 target,boolean inReach,boolean visible,
              double distanceSquared,RandomGenerator random){
        if(full){
            // Navigation.isDone is true throughout this physical owner.
            if(running){running=false;aggressive=false;}
            if(time-lastCheck>=20){
                lastCheck=time;
                if(target!=null&&inReach){
                    running=true;aggressive=true;recalc=0;untilAttack=0;raiseArm=0;
                }
            }
        }
        if(!running)return new Turn(false,false);
        boolean strike=false;
        if(target!=null){
            recalc=Math.max(recalc-1,0);
            if(visible&&recalc<=0){
                double dx=target.x()-pathed.x(),dy=target.y()-pathed.y(),dz=target.z()-pathed.z();
                boolean unpathed=pathed.x()==0&&pathed.y()==0&&pathed.z()==0;
                if(unpathed||dx*dx+dy*dy+dz*dz>=1||random.nextFloat()<.05F){
                    pathed=target;recalc=4+random.nextInt(7);
                    if(distanceSquared>1024)recalc+=10;else if(distanceSquared>256)recalc+=5;
                    // The native movement request did not produce a path.
                    recalc+=15;
                }
            }
            untilAttack=Math.max(untilAttack-1,0);
            if(untilAttack<=0&&inReach&&visible){untilAttack=20;strike=true;}
        }
        raiseArm++;
        aggressive=raiseArm>=5&&untilAttack<10;
        return new Turn(target!=null,strike);
    }
}
