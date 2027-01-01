package calcite.runtime;

import calcite.world.WorldgenRandom.Legacy;
import java.util.UUID;

/** Native Body.made, Living.made_drawing and the ordinary Chicken constructor.
 * Level spawn finalization draws are not part of this entity stream. */
record ResidentBodyRandom(float constructorYaw,int eggTime,Legacy.State state) {
    record EasyZombie(double reinforcementBase,double resistance,ResidentBodyRandom after) {}
    /** Mob.zombie_attributes on the natural, zero-special stock zombie only. Its last
     * two rolls still run when the follow and leader thresholds cannot succeed. */
    EasyZombie finalizeEasyZombie(){
        var random=Legacy.fromState(state);
        double reinforcement=random.nextDouble()*(double)0.1F;
        double resistance=random.nextDouble()*(double)0.05F;
        random.nextDouble();random.nextFloat();
        return new EasyZombie(reinforcement,resistance,new ResidentBodyRandom(constructorYaw,eggTime,random.snapshot()));
    }
    static UUID uuid(Legacy r){return new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);}
    static ResidentBodyRandom afterUuid(String type,Legacy.State state){
        var random=Legacy.fromState(state);float yaw=random.nextFloat()*360F;
        int egg=type.equals("minecraft:chicken")?6000+random.nextInt(6000):0;
        if(type.equals(StockSavedRabbit.ID))random.nextInt(40); // Rabbit constructor idle-animation timeout (CAL-201)
        return new ResidentBodyRandom(yaw,egg,random.snapshot());
    }
    static ResidentBodyRandom fromSeed(String type,long seed){
        var random=new Legacy(seed);uuid(random);return afterUuid(type,random.snapshot());
    }
}
