package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.MobEffects.Active;
import calcite.game.MobEffects.Kind;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.io.IOException;

/** The saved effects consulted by the resident damage and visibility paths. Other effects stay in the sidecar. */
final class ResidentDamageEffects {
    private final Map<Kind,Active> active=new LinkedHashMap<>();
    record EffectView(boolean invisible,List<Integer> particles,boolean ambient){
        static final EffectView NONE=new EffectView(false,List.of(),false);
    }
    // Other effects without an invisibility history keep their existing projection behavior.
    private boolean projectsVisibility;
    private EffectView effectView=EffectView.NONE;
    EffectView effectView(){return effectView;}
    private void refreshEffectView(){
        boolean invisible=active.containsKey(Kind.INVISIBILITY);
        boolean ambient=active.isEmpty()?effectView.ambient():true;
        var colors=new ArrayList<Integer>(active.size());
        for(var effect:active.values())if(effect.now().visible()){
            Integer color=effect.kind().particle(effect.now().ambient()).argb();
            if(color!=null)colors.add(color);
            if(!effect.now().ambient())ambient=false;
        }
        effectView=new EffectView(invisible,List.copyOf(colors),ambient);
    }
    static ResidentDamageEffects read(Tag saved){
        ResidentDamageEffects out=null;
        for(var e:MobEffects.readAll(saved))if(handles(e.kind())){
            if(out==null)out=new ResidentDamageEffects();
            out.active.put(e.kind(),e);
        }
        if(out!=null&&out.active.containsKey(Kind.INVISIBILITY)){
            out.projectsVisibility=true;out.refreshEffectView();
        }
        return out;
    }
    static boolean handles(Kind k){return k==Kind.FIRE_RESISTANCE||k==Kind.RESISTANCE||k==Kind.ABSORPTION||k==Kind.INVISIBILITY||pulse(k);}
    private static boolean pulse(Kind k){
        return k==Kind.POISON||k==Kind.WITHER||k==Kind.REGENERATION||k==Kind.INSTANT_HEALTH||k==Kind.INSTANT_DAMAGE;
    }
    static boolean handlesAll(Tag saved){
        if(saved==null)return true;
        if(!(saved instanceof ListTag rows))return false;
        for(var row:rows.elements())if(MobEffects.read(row).filter(e->handles(e.kind())).isEmpty())return false;
        return true;
    }
    int amplifier(Kind kind){var e=active.get(kind);return e==null?-1:e.amplifier();}
    void tick(int turn,int entity,LiveItemEntities owner)throws IOException{
        var abs=owner.mobAbsorption(entity);boolean appearanceChanged=false;
        for(var it=active.values().iterator();it.hasNext();){
            var e=it.next();boolean kept=e.remaining();
            if(kept){
                int clock=e.now().infinite()?turn:e.duration();
                if(pulse(e.kind())&&e.kind().shouldTick(clock,e.amplifier()))
                    owner.mobEffectPulse(entity,e.kind(),e.amplifier());
                if(e.kind()==Kind.ABSORPTION&&!(abs.amount>0))kept=false;
                else if(e.tickDown()){
                    appearanceChanged=true;
                    if(e.kind()==Kind.ABSORPTION)abs.effect(e.amplifier());
                    if(abs!=null)abs.keep();
                }
            }
            if(!kept||!e.remaining()){
                it.remove();appearanceChanged=true;if(e.kind()==Kind.ABSORPTION)abs.effect(-1);if(abs!=null)abs.keep();
            }
        }
        if(projectsVisibility&&appearanceChanged)refreshEffectView();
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
