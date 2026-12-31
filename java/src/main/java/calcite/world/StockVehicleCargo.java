package calcite.world;

import calcite.command.BlockSavedText;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** Passive native chest vehicle ItemStackWithSlot stage, before chest_read.
 * Does not expose a mutable inventory, resolve a loot table or admit a vehicle. */
final class StockVehicleCargo {
    private static final String MC="minecraft:";
    private static final Set<String> SLOT_FIELDS=Set.of("Slot","id","count","components");
    private StockVehicleCargo(){}

    static Optional<CompoundTag> read(StockVehiclePayload.Kind kind,StockVehiclePayload.PendingLoot pending,Tag source){
        if(kind!=StockVehiclePayload.Kind.CHEST_CART&&kind!=StockVehiclePayload.Kind.CHEST_BOAT)return Optional.empty();
        if(pending!=null){
            // A valid pending descriptor wins over the raw Items, which are
            // not consulted. A foreign descriptor stays opaque. No lookup.
            if(!pending.id().startsWith(MC))return Optional.empty();
            var out=new LinkedHashMap<String,Tag>();out.put("LootTable",new StringTag(pending.id()));
            if(pending.seed()!=0)out.put("LootTableSeed",new LongTag(pending.seed()));
            return Optional.of(new CompoundTag(out));
        }
        var slots=new CompoundTag[27];
        try{
            if(source instanceof ListTag list)for(Tag raw:ChunkSidecarNbt.elements(list)){
                // Native stacks_through ItemStackWithSlot rejects non-compounds
                // or a stack whose required Item ID does not decode.
                if(!(raw instanceof CompoundTag row))continue;
                var f=row.children();
                if(!SLOT_FIELDS.containsAll(f.keySet()))return Optional.empty();
                if(!(f.get("id") instanceof StringTag name))continue;
                String rawName=name.value();if(rawName.indexOf(':')>0&&!rawName.startsWith(MC))return Optional.empty();
                var id=BlockEntitySaveOracle.parseId(rawName);
                if(id.error()!=null)continue;
                if(!id.id().startsWith(MC))return Optional.empty();
                if(id.id().equals(MC+"air")||!BlockSavedText.builtInName(MC+"item",id.id()))continue;
                CompoundTag stack;
                int slot;
                if(f.containsKey("components")){
                    // Reuse the already-proved passive stock static ItemStack
                    // content codec, not live inventory or custom resolution.
                    // No partial repair of unproved component-bearing content.
                    var item=new LinkedHashMap<>(f);item.remove("Slot");
                    var content=StockDisplayContent.read(StockDisplayPayload.Kind.ITEM,new CompoundTag(item));
                    if(content.isEmpty()||!(content.orElseThrow().children().get("item") instanceof CompoundTag saved))return Optional.empty();
                    stack=saved;
                    Number n=ChunkSidecarNbt.number(f.get("Slot"));
                    slot=n==null?0:n.intValue()&255;
                }else{
                    // Native Need.Always defaults the slot/count even for a
                    // malformed primitive, but a required missing/invalid ID
                    // drops the entire record. Decode before last-slot wins.
                    var decoded=BlockSavedItems.slotted(row,ignored->null);
                    if(!(decoded.value() instanceof CompoundTag saved))continue;
                    var content=new LinkedHashMap<>(saved.children());
                    if(!(content.remove("Slot") instanceof ByteTag at))return Optional.empty();
                    slot=at.value()&255;stack=new CompoundTag(content);
                }
                if(slot<slots.length)slots[slot]=stack;
            }
        }catch(IllegalArgumentException|UnsupportedOperationException invalid){
            return Optional.empty();
        }
        var items=new ArrayList<Tag>();
        for(int i=0;i<slots.length;i++)if(slots[i]!=null){
            var slotted=new LinkedHashMap<String,Tag>();slotted.put("Slot",new ByteTag((byte)i));
            slotted.putAll(slots[i].children());items.add(new CompoundTag(slotted));
        }
        return Optional.of(new CompoundTag(Map.of("Items",new ListTag(items.isEmpty()?0:10,items))));
    }
}
