package calcite.runtime;

import calcite.game.EntityNumbers;
import calcite.wire.NbtCodec.*;
import java.util.Map;

/** Body.load_from and SavedBody.put_extra for existing resident nonliving bodies.
 * These counters confer neither portal travel nor damage/target authority. */
final class ResidentBodyTimers {
    private ResidentBodyTimers(){}
    static int portal(CompoundTag row){return EntityNumbers.intOr(row.children().get("PortalCooldown"),0);}
    static int unhurt(CompoundTag row){return Math.max(0,EntityNumbers.intOr(row.children().get("invulnerable_time"),0));}
    static void save(Map<String,Tag> fields,int portal,int unhurt){
        // Canonical saves contain PortalCooldown. The existing compact Java
        // rows without that field retain their implicit zero representation.
        if(portal!=0||fields.containsKey("PortalCooldown"))fields.put("PortalCooldown",new IntTag(portal));
        if(unhurt>0)fields.put("invulnerable_time",new IntTag(unhurt));
        else fields.remove("invulnerable_time");
    }
}
