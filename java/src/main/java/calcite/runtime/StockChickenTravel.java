package calcite.runtime;

import calcite.world.WorldgenRandom;
import calcite.game.Vec3;

/** Chicken's source living movement emissions and late aiStep wings. The
 * transient counters belong to the actual loaded body, never its NBT. */
record StockChickenTravel(StockPigStroll.State stroll,float flight,float nextFlap,float speed,
                          boolean young) {
    StockChickenTravel(StockPigStroll.State stroll,float flight,float nextFlap,float speed){
        this(stroll,flight,nextFlap,speed,false);
    }
    static StockChickenTravel initial(WorldgenRandom.Legacy.State random){
        return initial(random,false);
    }
    static StockChickenTravel initial(WorldgenRandom.Legacy.State random,boolean young){
        return new StockChickenTravel(StockPigStroll.State.initial(random),0F,1F,0F,young);
    }
    record Emission(float distance,float nextFlap,boolean flap){}
    Emission emit(Vec3 resolved,boolean standingAir){
        float gone=(float)(Math.sqrt(resolved.x()*resolved.x()+resolved.y()*resolved.y()+resolved.z()*resolved.z())*(double).6F);
        float next=flight+gone;
        boolean flap=standingAir&&next>nextFlap;
        return new Emission(next,flap?next+speed/2F:nextFlap,flap);
    }
    float lateSpeed(boolean ground){return Math.clamp(speed+(ground?-1F:4F)*.3F,0F,1F);}
}
