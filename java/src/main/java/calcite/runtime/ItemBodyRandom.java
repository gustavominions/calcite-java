package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.WorldgenRandom.Legacy;
import java.util.UUID;

/** Native ItemEntity.made/new/moving. Read uses made, never new. */
record ItemBodyRandom(UUID uuid,float bob,float yaw,Vec3 motion,Legacy random) {
    static ItemBodyRandom made(long seed,boolean drawMotion){
        var r=new Legacy(seed);var uuid=ResidentBodyRandom.uuid(r);
        float bob=r.nextFloat()*3.1415927F*2F,yaw=r.nextFloat()*360F;
        var motion=drawMotion?new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1):new Vec3(0,0,0);
        return new ItemBodyRandom(uuid,bob,yaw,motion,r);
    }
}
