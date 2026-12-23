package calcite.runtime;

import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.StringTag;

public final class TinyBodyMovementTest {
    public static void main(String[] args) throws Exception {
        var stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        var column=new ChunkPos(0,0);
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(column)){
            level.settleBetweenTicks();level.startWork(column,true);level.startWork(column,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            var feet=new Vec3(8.5,65,8.5);
            var tiny=new Vec3(0,-5.0e-8,0);
            var land=physics.move(feet,tiny);
            if(!land.onGround()||!land.position().equals(feet)||!land.velocity().equals(tiny))
                throw new AssertionError("tiny real floor contact did not settle");
            var airborne=new Vec3(8.5,65.5,8.5);
            var fall=physics.move(airborne,tiny);
            if(fall.onGround()||fall.position().y()!=airborne.y()+tiny.y())
                throw new AssertionError("nearby floor incorrectly clipped free movement");
            var up=new Vec3(0,5.0e-8,0);
            var rise=physics.move(feet,up);
            if(rise.onGround()||rise.position().y()!=feet.y()+up.y())
                throw new AssertionError("touching a floor cut upward movement");
            var close=new Vec3(8.5,65.0001,8.5);
            var blocked=physics.move(close,new Vec3(0,-1,0));
            if(!blocked.onGround()||!blocked.position().equals(close))
                throw new AssertionError("blocked short displacement must not drift the position");
        }
        System.out.println("live tiny body movement matches swept geometry and commit thresholds");
    }
}
