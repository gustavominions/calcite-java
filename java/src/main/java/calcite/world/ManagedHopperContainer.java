package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.Set;

/** Exact existing stock hopper and plain ordinary container store rows.
 * No loot, double chests, labels, locks, mod stacks or heterogeneous owners. */
public final class ManagedHopperContainer {
    private static final Set<String> KINDS=Set.of("minecraft:hopper","minecraft:barrel","minecraft:chest");
    private ManagedHopperContainer(){}
    public static boolean kind(String id){return KINDS.contains(id);}
    public static boolean canonical(CompoundTag row){
        var fields=row.children();
        if(!(fields.get("id") instanceof StringTag id)||!kind(id.value())||
                !(fields.get("x") instanceof IntTag)||!(fields.get("y") instanceof IntTag)||!(fields.get("z") instanceof IntTag))return false;
        boolean hopper=id.value().equals("minecraft:hopper");int capacity=hopper?5:27;
        if(!fields.keySet().equals(hopper?Set.of("id","x","y","z","Items","TransferCooldown"):Set.of("id","x","y","z","Items"))||
                hopper&&(!(fields.get("TransferCooldown") instanceof IntTag cooldown)||cooldown.value()<-1||cooldown.value()>8)||
                !(fields.get("Items") instanceof ListTag list)||list.elements().size()>capacity||list.elementType()!=(list.elements().isEmpty()?0:10))return false;
        int last=-1;for(var raw:list.elements()){
            if(!(raw instanceof CompoundTag item)||!(item.children().get("Slot") instanceof ByteTag slot)||slot.value()<=last||slot.value()>=capacity||
                    ManagedHeatStation.canonicalStack(item,false)==null)return false;
            last=slot.value();
        }
        return true;
    }
}
