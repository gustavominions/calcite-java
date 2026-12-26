package calcite.runtime;

import calcite.game.EntityUuids;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.util.Map;
import java.util.UUID;

/** A physical, ordinary stock root whose spawn-count position is known without loading its AI.
 * Native Entities.counted / kept_type do not require a body turn to contribute a local cap.
 * This deliberately does not classify arbitrary kept records as simulated mobs. */
record KeptStockSpawnCount(UUID uuid,String type,ChunkPos column) {
    static KeptStockSpawnCount read(ChunkPos owner,CompoundTag row){
        var f=row.children();
        if(!(f.get("id") instanceof StringTag id)||!stock(id.value())
                ||LiveResidentMobs.type(id.value())!=null)return null;
        // All these stock kinds' native custom_persistence has no
        // species-specific condition beyond being a passenger or leashed.
        // A relationship, custom name or custom accounting is unproved.
        if(!falseOrAbsent(f,"PersistenceRequired")||!falseOrAbsent(f,"FromBucket")
                ||f.containsKey("CustomName")||f.containsKey("Passengers")
                ||f.containsKey("RootVehicle")||f.containsKey("Vehicle")
                ||f.containsKey("Leash")||f.containsKey("leash")
                ||f.containsKey("BukkitValues")||f.containsKey("Paper.OriginWorld"))return null;
        var uuid=EntityUuids.read(f.get("UUID"));
        if(uuid==null||!(f.get("Pos") instanceof ListTag p)
                ||p.elements().size()!=3||p.elementType()!=6)return null;
        var axes=p.elements();
        if(!(axes.get(0) instanceof DoubleTag x)||!(axes.get(1) instanceof DoubleTag y)
                ||!(axes.get(2) instanceof DoubleTag z))return null;
        var at=new Vec3(x.value(),y.value(),z.value());
        if(!Double.isFinite(at.x())||!Double.isFinite(at.y())||!Double.isFinite(at.z())
                ||Math.abs(at.x())>30_000_000||Math.abs(at.z())>30_000_000
                ||!ChunkPos.containing(at.x(),at.z()).equals(owner))return null;
        return new KeptStockSpawnCount(uuid,id.value(),owner);
    }
    private static boolean falseOrAbsent(Map<String,Tag> f,String key){
        return !f.containsKey(key)||f.get(key) instanceof ByteTag b&&b.value()==0;
    }
    private static boolean stock(String type){
        return switch(type){
            case "minecraft:horse","minecraft:skeleton","minecraft:creeper","minecraft:spider","minecraft:slime" -> true;
            default -> false;
        };
    }
}
