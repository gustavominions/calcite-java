package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.TranslatableText;
import java.util.*;

/** Actual resident actor receipt, never a PreparedCohortService.Player.
 * NBT is fetched only for typed data terminals, not ordinary score work. */
public record StockResidentActor(StockResidentPick pick,String type,Tag name,CompoundTag data) {
    CompoundTag bareDisplay(){
        var named=new LinkedHashMap<String,Tag>();
        if(name instanceof StringTag s)named.put("text",s);
        else if(name instanceof CompoundTag c)named.putAll(c.children());
        else throw new IllegalArgumentException("unowned resident name");
        named.put("hover_event",new CompoundTag(Map.of("action",new StringTag("show_entity"),
                "id",new StringTag(type),"uuid",LiveItemEntities.uuidTag(pick.uuid()),"name",name)));
        named.put("insertion",new StringTag(pick.uuid().toString()));
        return new CompoundTag(named);
    }
    static Tag typeName(String type){return new TranslatableText("entity."+type.replace(':','.' )).toNbt();}
}
