package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.util.*;

/** Narrow native Hanging.tick discard receipt, not a general hanging owner. */
final class StockBelowWorldCushion {
    private static final Set<String> FIELDS=Set.of("id","UUID","Pos","Motion","Rotation","fall_distance",
            "Fire","Air","OnGround","Invulnerable","PortalCooldown","NoGravity","Silent","block_pos","color");
    private static final Set<String> COLORS=Set.of("white","orange","magenta","light_blue","yellow","lime","pink",
            "gray","light_gray","cyan","purple","blue","brown","green","red","black");
    private StockBelowWorldCushion(){}
    record Body(UUID uuid,Vec3 position,String color,boolean silent){}
    static UUID read(CompoundTag row,ChunkPos column,int minY){
        var body=canonical(row,column);
        return body!=null&&body.position().y()<(double)minY-64.0?body.uuid():null;
    }
    static Body headlessSupportBody(CompoundTag row,ChunkPos column,int minY){
        var body=canonical(row,column);if(body==null)return null;
        var p=body.position();var f=row.children();var motion=triple(f.get("Motion"));
        // One stock cell footprint at a whole or half-block foot height,
        // with zero motion and no pending fire. The held outline owner
        // separately proves the exact dry stock surface.
        if(p.x()!=Math.floor(p.x())+.5||p.z()!=Math.floor(p.z())+.5||(p.y()!=Math.floor(p.y())&&p.y()!=Math.floor(p.y())+.5)||p.y()<minY+1.0
                ||motion.x()!=0||motion.y()!=0||motion.z()!=0
                ||f.get("Fire") instanceof ShortTag fire&&fire.value()!=0)return null;
        return body;
    }
    private static Body canonical(CompoundTag row,ChunkPos column){
        var f=row.children();
        if(!(f.get("id") instanceof StringTag name)||!name.value().equals("minecraft:cushion")||!FIELDS.containsAll(f.keySet())
                ||!(f.get("color") instanceof StringTag color)||!COLORS.contains(color.value()))return null;
        var uuid=LiveItemEntities.uuid(f.get("UUID"));if(uuid==null)return null;
        var pos=triple(f.get("Pos"));var motion=triple(f.get("Motion"));
        if(pos==null||motion==null||Math.abs(pos.x())>3.0000512e7||Math.abs(pos.z())>3.0000512e7
                ||Math.abs(pos.y())>2.0e7||!ChunkPos.containing(pos.x(),pos.z()).equals(column))return null;
        if(!(f.get("block_pos") instanceof IntArrayTag at)||at.value().length!=3)return null;
        int[] anchor=at.value();
        // Canonical stock anchor, rather than guessing at load_onto's
        // invalid/missing anchor or a different physical owner.
        if(anchor[0]!=(int)Math.floor(pos.x())||anchor[1]!=(int)Math.floor(pos.y())||anchor[2]!=(int)Math.floor(pos.z()))return null;
        if(!(f.get("Rotation") instanceof ListTag angle)||angle.elements().size()!=2
                ||!(angle.elements().get(0) instanceof FloatTag yaw)||!Float.isFinite(yaw.value())
                ||!(angle.elements().get(1) instanceof FloatTag pitch)||!Float.isFinite(pitch.value()))return null;
        if(f.containsKey("fall_distance")&&(!(f.get("fall_distance") instanceof DoubleTag n)||!Double.isFinite(n.value())))return null;
        for(String key:List.of("Fire","Air"))if(f.containsKey(key)&&!(f.get(key) instanceof ShortTag))return null;
        if(f.containsKey("PortalCooldown")&&!(f.get("PortalCooldown") instanceof IntTag))return null;
        for(String key:List.of("OnGround","Invulnerable","NoGravity","Silent"))
            if(f.containsKey(key)&&(!(f.get(key) instanceof ByteTag flag)||(flag.value()!=0&&flag.value()!=1)))return null;
        return new Body(uuid,pos,color.value(),f.get("Silent") instanceof ByteTag silent&&silent.value()!=0);
    }
    private static Vec3 triple(Tag raw){
        if(!(raw instanceof ListTag list)||list.elements().size()!=3
                ||!(list.elements().get(0) instanceof DoubleTag x)||!Double.isFinite(x.value())
                ||!(list.elements().get(1) instanceof DoubleTag y)||!Double.isFinite(y.value())
                ||!(list.elements().get(2) instanceof DoubleTag z)||!Double.isFinite(z.value()))return null;
        return new Vec3(x.value(),y.value(),z.value());
    }
    static boolean uniqueRoot(UUID uuid,List<CompoundTag> rows){
        int count=0;
        for(var root:rows){
            // A nested saved body could already own this identity.
            // Its future constructor/identity ordering is outside this slice.
            if(root.children().containsKey("Passengers"))return false;
            if(uuid.equals(calcite.game.EntityUuids.read(root.children().get("UUID"))))count++;
        }
        return count==1;
    }
}
