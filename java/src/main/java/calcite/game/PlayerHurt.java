package calcite.game;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ShortTag;
import java.util.LinkedHashMap;
import java.util.Objects;

/** Incoming damage timing and vitals for a player. The level supplies damage reduction and effects. */
public final class PlayerHurt {
    @FunctionalInterface public interface Reduction { float apply(float amount); }

    public record Result(CombatRules.Hit hit, float absorbed, float healthDamage, boolean lethal) {
        public boolean accepted() { return hit != CombatRules.Hit.IGNORE; }
        public boolean full() { return hit == CombatRules.Hit.FULL; }
    }

    /** The pre-armor hit allowed by the current cooldown; original incoming owns future cooldown. */
    public record Offer(float incoming,float portion,CombatRules.HitResult timing) {}
    public Offer offer(float incoming){
        if(!Float.isFinite(incoming)||incoming<=0||!(status.health()>0))return null;
        var decision=CombatRules.cooldown(incoming,lastHurt,cooldown,false);
        if(decision.hit()==CombatRules.Hit.IGNORE)return null;
        return new Offer(incoming,decision.hit()==CombatRules.Hit.EXCESS?incoming-lastHurt:incoming,decision);
    }

    private final PlayerStatus status;
    private int cooldown, hurtTime;
    private float lastHurt;

    private PlayerHurt(PlayerStatus status, int hurtTime) {
        this.status = Objects.requireNonNull(status);
        this.hurtTime = hurtTime;
    }

    /** Damage cooldown and last damage are transient; HurtTime is saved by the living entity. */
    public static PlayerHurt read(CompoundTag saved, PlayerStatus status) {
        int time = saved != null && saved.children().get("HurtTime") instanceof ShortTag n ? n.value() : 0;
        return new PlayerHurt(status, time);
    }

    /** Called once per living tick. */
    public void tick() {
        if (cooldown > 0) cooldown--;
        if (hurtTime > 0) hurtTime--;
    }

    public int hurtTime() { return hurtTime; }
    public int cooldown() { return cooldown; }

    /** Applies an already validated source amount. Reduction receives only the portion allowed by cooldown. */
    public Result apply(float amount, boolean bypassCooldown, float maxAbsorption, float exhaustion,
                        Reduction reduction) {
        Objects.requireNonNull(reduction);
        if (!Float.isFinite(amount) || amount < 0 || !Float.isFinite(maxAbsorption) || maxAbsorption < 0
                || !Float.isFinite(exhaustion) || exhaustion < 0)
            throw new IllegalArgumentException("invalid incoming damage parameters");
        var ignore = new Result(CombatRules.Hit.IGNORE, 0, 0, false);
        if (!(status.health() > 0)) return ignore;
        var decision = CombatRules.cooldown(amount, lastHurt, cooldown, bypassCooldown);
        if (decision.hit() == CombatRules.Hit.IGNORE) return ignore;
        float portion = decision.hit() == CombatRules.Hit.EXCESS ? amount - lastHurt : amount;
        return settle(amount,portion,decision,maxAbsorption,exhaustion,reduction,false);
    }

    /** A successful event can change the amount applied, not the original cooldown comparison. */
    public Result applyEdited(Offer offered,float portion,float maxAbsorption,float exhaustion,Reduction reduction){
        Objects.requireNonNull(reduction);
        if(!Float.isFinite(portion)||portion<0||!Float.isFinite(maxAbsorption)||maxAbsorption<0
                ||!Float.isFinite(exhaustion)||exhaustion<0)throw new IllegalArgumentException("invalid edited damage");
        if(offered==null||!offered.equals(offer(offered.incoming())))
            return new Result(CombatRules.Hit.IGNORE,0,0,false);
        return settle(offered.incoming(),portion,offered.timing(),maxAbsorption,exhaustion,reduction,false);
    }

    /** Native ordinary direct player's reduction/absorption expression order. */
    public Result applyStockDirect(float amount,float maxAbsorption,float exhaustion,Reduction reduction){
        Objects.requireNonNull(reduction);
        if(!Float.isFinite(amount)||amount<0||!Float.isFinite(maxAbsorption)||maxAbsorption<0||
                !Float.isFinite(exhaustion)||exhaustion<0)throw new IllegalArgumentException("invalid stock direct damage");
        if(!(status.health()>0))return new Result(CombatRules.Hit.IGNORE,0,0,false);
        var decision=CombatRules.cooldown(amount,lastHurt,cooldown,false);
        if(decision.hit()==CombatRules.Hit.IGNORE)return new Result(CombatRules.Hit.IGNORE,0,0,false);
        float portion=decision.hit()==CombatRules.Hit.EXCESS?amount-lastHurt:amount;
        return settle(amount,portion,decision,maxAbsorption,exhaustion,reduction,true);
    }

    /** Pinned ordinary player drowning: no armor/effect reduction,
     * no exhaustion, native absorption expression. The tick owner has
     * already aged the old HurtTime, so a newly full base hit must age
     * its newly assigned ten once, as Network.player_base_hurts does. */
    public Result applyStockBaseDrowning(){
        return applyStockDirect(2F,0F,0F,value->value);
    }
    /** The native whole-hit presentation still sees ten; the body turn
     * starts after the base tick's one newly assigned HurtTime decrement. */
    public void finishStockBaseDrowning(Result hit){finishStockBaseHit(hit);}
    /** A newly full base hurt is aged once before aiStep; an inside
     * hurt starts after that age and retains ten. */
    public void finishStockBaseHit(Result hit){
        if(hit.full()){
            if(hurtTime!=10)throw new IllegalStateException("stale stock base hurt time");
            hurtTime--;
        }
    }

    private Result settle(float amount,float portion,CombatRules.HitResult decision,float maxAbsorption,float exhaustion,
                          Reduction reduction,boolean nativeAbsorption){
        float reduced = reduction.apply(portion);
        if (!Float.isFinite(reduced) || reduced < 0) throw new IllegalArgumentException("invalid reduced damage");
        lastHurt = amount;
        if (decision.hit() == CombatRules.Hit.FULL) {
            cooldown = decision.cooldown();
            hurtTime = 10;
        }
        float before = status.health();
        float absorbed,healthDamage;
        if(nativeAbsorption){
            healthDamage=Math.max(reduced-status.absorption(),0F);
            absorbed=reduced-healthDamage;
        }else{
            absorbed=Math.min(Math.max(status.absorption(),0),reduced);
            healthDamage=Math.max(0,reduced-absorbed);
        }
        status.setAbsorption(Math.clamp(status.absorption()-absorbed,0,maxAbsorption));
        if (healthDamage != 0) {
            status.exhaust(exhaustion);
            status.setHealth(before - healthDamage, Float.MAX_VALUE);
        }
        return new Result(decision.hit(), absorbed, healthDamage, status.health() <= 0);
    }

    /** Write the living entity's saved timing alongside the vitals owner's fields. */
    public CompoundTag write(CompoundTag prior) {
        var fields = new LinkedHashMap<>(prior.children());
        fields.put("HurtTime", new ShortTag((short) hurtTime));
        return new CompoundTag(fields);
    }
}
