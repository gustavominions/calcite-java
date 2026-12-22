package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** The saved effects consulted by the resident damage path. Other effects stay in the sidecar. */
final class ResidentDamageEffects {
    private final EnumMap<Kind,Active> active=new EnumMap<>(Kind.class);
    static ResidentDamageEffects read(Tag saved){
        ResidentDamageEffects out=null;
        for(var e:MobEffects.readAll(saved))if(handles(e.kind())){
            if(out==null)out=new ResidentDamageEffects();
            out.active.put(e.kind(),e);
        }
        return out;
    }
    static boolean handles(Kind k){return k==Kind.FIRE_RESISTANCE||k==Kind.RESISTANCE;}
    static boolean handlesAll(Tag saved){
        if(saved==null)return true;
        if(!(saved instanceof ListTag rows))return false;
        for(var row:rows.elements())if(MobEffects.read(row).filter(e->handles(e.kind())).isEmpty())return false;
        return true;
    }
    int amplifier(Kind kind){var e=active.get(kind);return e==null?-1:e.amplifier();}
    void tick(){
        for(var it=active.values().iterator();it.hasNext();){
            var e=it.next();
            if(e.remaining())e.tickDown();
            if(!e.remaining())it.remove();
        }
    }
    void save(Map<String,Tag> f){
        if(!(f.get("active_effects") instanceof ListTag rows))return;
        var out=new ArrayList<Tag>();var seen=EnumSet.noneOf(Kind.class);
        for(var row:rows.elements()){
            var kind=MobEffects.read(row).map(Active::kind).orElse(null);
            if(!handles(kind))out.add(row);
            else if(seen.add(kind)&&active.containsKey(kind))out.add(active.get(kind).saved());
        }
        if(out.isEmpty())f.remove("active_effects");else f.put("active_effects",new ListTag(10,out));
    }
}
