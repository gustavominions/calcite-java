package calcite.world;

import calcite.game.MobEffects;
import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Stock SuspiciousStewEffects.CODEC of a saved ordinary mooshroom's stew_effects field. */
public final class SavedMooshroomStew {
    private SavedMooshroomStew(){}
    private static final ListTag EMPTY=new ListTag(0,List.of());

    public static Tag read(Tag saved){
        // Codec.listOf accepts NBT arrays as lists too. Their primitive
        // elements cannot read as the required effect-entry record.
        if(saved instanceof ByteArrayTag||saved instanceof IntArrayTag||saved instanceof LongArrayTag)return EMPTY;
        if(!(saved instanceof ListTag list))return null;
        var out=new ArrayList<Tag>();
        for(int i=0;i<list.elements().size();i++){
            // NbtIo.addAndUnwrap presents a one-empty-key compound's
            // inner tag as this element (Java's physical list is uniform).
            if(!(ChunkSidecarNbt.item(list,i) instanceof CompoundTag row)
                    ||!(row.children().get("id") instanceof StringTag id))continue;
            String registered;
            try{registered=ConfigurationPackets.id(id.value());}
            catch(ProtocolException invalid){continue;}
            if(MobEffects.find(registered).isEmpty())continue;
            int duration=duration(row.children().get("duration"));
            var fields=new LinkedHashMap<String,Tag>();
            // Native JavaHashMap serialized bucket order for these two
            // keys is duration then id; the lenient default is omitted.
            if(duration!=160)fields.put("duration",new IntTag(duration));
            fields.put("id",new StringTag(registered));
            out.add(new CompoundTag(fields));
        }
        // ListOf's partial value keeps successful entries in source order,
        // including duplicates. Even all-failed input has a present empty
        // list: do not turn it into an absent stew effect.
        return out.isEmpty()?EMPTY:new ListTag(10,out);
    }

    private static int duration(Tag raw){
        // Native NbtOps.getNumberValue then Number.intValue, NOT the
        // entity NBT floor conversion. Invalid/missing values default.
        return switch(raw){
            case ByteTag n -> n.value();
            case ShortTag n -> n.value();
            case IntTag n -> n.value();
            case LongTag n -> (int)n.value();
            case FloatTag n -> (int)n.value();
            case DoubleTag n -> (int)n.value();
            case null, default -> 160;
        };
    }
}
