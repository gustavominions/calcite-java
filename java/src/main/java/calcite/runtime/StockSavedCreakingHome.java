package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.util.*;

/** Selected native Creaking home from an actual saved root, NOT a living AI projection. */
final class StockSavedCreakingHome {
    record Body(UUID uuid,BlockPos home){}
    private StockSavedCreakingHome(){}
    static Body read(CompoundTag saved,ChunkPos owner){
        var f=saved.children();
        if(!(f.get("id") instanceof StringTag name)||!name.value().equals("minecraft:creaking"))return null;
        // Keep custom/compound/unknown body ownership outside the roster.
        for(String key:List.of("Passengers","RootVehicle","Vehicle","Leash","leash","data","NoPhysics","Scale","scale","Pose"))
            if(f.containsKey(key))return null;
        var uuid=LiveItemEntities.uuid(f.get("UUID"));
        if(uuid==null||!(f.get("home_pos") instanceof IntArrayTag at)||at.value().length!=3)return null;
        var p=triple(f.get("Pos"));var velocity=triple(f.get("Motion"));
        if(p==null||velocity==null||Math.abs(p.x())>3.0000512e7||Math.abs(p.z())>3.0000512e7
                ||Math.abs(p.y())>2.0e7||!ChunkPos.containing(p.x(),p.z()).equals(owner))return null;
        if(!(f.get("Rotation") instanceof ListTag angles)||angles.elements().size()!=2
                ||!(angles.elements().get(0) instanceof FloatTag yaw)||!Float.isFinite(yaw.value())
                ||!(angles.elements().get(1) instanceof FloatTag pitch)||!Float.isFinite(pitch.value()))return null;
        // A saved alive stock root supplies this identity. The separate
        // tearing/death state and home-bound Brain cannot be projected by
        // the ordinary Java resident owner.
        if(!(f.get("Health") instanceof FloatTag health)||!Float.isFinite(health.value())||health.value()<=0)return null;
        if(f.containsKey("DeathTime")&&(!(f.get("DeathTime") instanceof ShortTag death)||death.value()!=0))return null;
        if(f.containsKey("Brain")&&!(f.get("Brain") instanceof CompoundTag))return null;
        var xyz=at.value();return new Body(uuid,new BlockPos(xyz[0],xyz[1],xyz[2]));
    }
    private static Vec3 triple(Tag raw){
        if(!(raw instanceof ListTag list)||list.elements().size()!=3
                ||!(list.elements().get(0) instanceof DoubleTag x)||!Double.isFinite(x.value())
                ||!(list.elements().get(1) instanceof DoubleTag y)||!Double.isFinite(y.value())
                ||!(list.elements().get(2) instanceof DoubleTag z)||!Double.isFinite(z.value()))return null;
        return new Vec3(x.value(),y.value(),z.value());
    }
}
