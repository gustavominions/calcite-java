package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** Only the two no-periodic-action native air-motion effects. A qualified
 * body turn commits a copy after the current held movement has been proved. */
final class ResidentMotionEffects {
    private List<Active> active;
    private boolean committed;
    private ResidentMotionEffects(List<Active> active){this.active=List.copyOf(active);}
    static ResidentMotionEffects read(Tag saved){
        if(!(saved instanceof ListTag rows)||rows.elementType()!=10||rows.elements().isEmpty()||rows.elements().size()>2)return null;
        var out=new ArrayList<Active>();var seen=EnumSet.noneOf(Kind.class);
        for(var row:rows.elements()){
            var effect=MobEffects.read(row).orElse(null);
            // Only a complete canonical stock effect chain; no unfamiliar
            // fields, duplicates, other effects or guessed attributes.
            if(effect==null||!(effect.kind()==Kind.SLOW_FALLING||effect.kind()==Kind.LEVITATION)
                    ||!effect.remaining()||!effect.saved().equals(row)||!seen.add(effect.kind())
                    ||effect.hidden().size()>8||effect.hidden().stream().anyMatch(d->d.duration() < -1))return null;
            out.add(effect);
        }
        return new ResidentMotionEffects(out);
    }
    record Turn(List<Active> active){
        int amplifier(Kind kind){for(var a:active)if(a.kind()==kind)return a.amplifier();return -1;}
        boolean resetsFall(){return !active.isEmpty();}
        ResidentDamageEffects.EffectView effectView(){
            var colors=new ArrayList<Integer>();boolean ambient=!active.isEmpty();
            for(var a:active){
                if(a.now().visible()){
                    colors.add(a.kind().particle(a.now().ambient()).argb());
                    if(!a.now().ambient())ambient=false;
                }
            }
            return new ResidentDamageEffects.EffectView(false,List.copyOf(colors),ambient);
        }
    }
    Turn advance(){
        var next=new ArrayList<Active>(active.size());
        for(var current:active){
            var effect=current.copy();
            if(effect.remaining()){effect.tickDown();if(effect.remaining())next.add(effect);}
        }
        return new Turn(List.copyOf(next));
    }
    void commit(Turn turn){active=turn.active();committed=true;}
    void save(Map<String,Tag> fields){
        if(!committed)return;
        if(active.isEmpty())fields.remove("active_effects");
        else fields.put("active_effects",new ListTag(10,active.stream().<Tag>map(Active::saved).toList()));
    }
}
