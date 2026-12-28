package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.Set;

/** Exact existing stock campfire four-slot timer/food owner, no unknown
 * components, loot, placement or external actions. */
public final class ManagedCampfireRow {
    private ManagedCampfireRow(){}
    public static boolean canonical(CompoundTag row){
        var f=row.children();if(!f.keySet().equals(Set.of("id","x","y","z","Items","CookingTimes","CookingTotalTimes"))||
                !new StringTag("minecraft:campfire").equals(f.get("id"))||!(f.get("x") instanceof IntTag)||!(f.get("y") instanceof IntTag)||!(f.get("z") instanceof IntTag)||
                !(f.get("CookingTimes") instanceof IntArrayTag times)||times.value().length!=4||!(f.get("CookingTotalTimes") instanceof IntArrayTag totals)||totals.value().length!=4||
                !(f.get("Items") instanceof ListTag items)||items.elements().size()>4||items.elementType()!=(items.elements().isEmpty()?0:10))return false;
        for(int i=0;i<4;i++)if(times.value()[i]<0||totals.value()[i]<0||times.value()[i]>totals.value()[i]||totals.value()[i]>1_000_000)return false;
        int last=-1;for(var raw:items.elements()){
            if(!(raw instanceof CompoundTag item)||!(item.children().get("Slot") instanceof ByteTag slot)||slot.value()<=last||slot.value()>=4||
                    !new IntTag(1).equals(item.children().get("count"))||ManagedHeatStation.canonicalStack(item,false)==null||totals.value()[slot.value()]<1||
                    times.value()[slot.value()]>=totals.value()[slot.value()])return false;
            last=slot.value();
        }
        return true;
    }
}
