package calcite.game;

import java.util.Objects;
import java.util.Optional;

/** Player attack charge and swing calculations from the pinned server network rules. */
public final class PlayerAttack {
    public record Range(float min,float max,float margin) {
        public Range {
            if(!Float.isFinite(min)||!Float.isFinite(max)||!Float.isFinite(margin)||min<0||max<min||margin<0)
                throw new IllegalArgumentException("invalid attack range");
        }
    }
    public record Swing(float damage,float strength,boolean critical,boolean sweep,boolean sprintKnockback,float baseDamage,float magicDamage) {
        public Swing(float damage,float strength,boolean critical,boolean sweep,boolean sprintKnockback){
            this(damage,strength,critical,sweep,sprintKnockback,damage,0);
        }
    }
    public record Conditions(boolean living,boolean onGround,double fallDistance,boolean climbing,boolean inWater,
                             boolean blind,boolean riding,boolean sprinting,boolean sword,double horizontalSpeedSquared,
                             double movementSpeed) {}

    private int ticker;
    /** Called on each living player tick. */
    public void tick() { if(ticker<Integer.MAX_VALUE)ticker++; }
    public void reset() { ticker=0; }
    public int ticker() { return ticker; }

    private static float delay(double attackSpeed) {
        if(!Double.isFinite(attackSpeed)||attackSpeed<=0)throw new IllegalArgumentException("invalid attack speed");
        return (float)(1.0/attackSpeed*20.0);
    }
    public float strength(double attackSpeed) {
        return Math.clamp((ticker+0.5F)/delay(attackSpeed),0F,1F);
    }
    /** Item minimum charge uses the server's five-tick allowance. */
    public boolean charged(double attackSpeed,float minimum) {
        return !(minimum>0 && (ticker+5.0F)/delay(attackSpeed)<minimum);
    }

    /** Distance is measured from the attacker's eyes to the target box, with server tolerance. */
    public static boolean inRange(Vec3 eyes,Aabb target,Range range) {
        Objects.requireNonNull(eyes); Objects.requireNonNull(target); Objects.requireNonNull(range);
        double x=Math.max(Math.max(target.minX()-eyes.x(),eyes.x()-target.maxX()),0);
        double y=Math.max(Math.max(target.minY()-eyes.y(),eyes.y()-target.maxY()),0);
        double z=Math.max(Math.max(target.minZ()-eyes.z(),eyes.z()-target.maxZ()),0);
        double distance=Math.sqrt(x*x+y*y+z*z);
        return distance>=range.min()-range.margin()-3.0 && distance<=range.max()+range.margin()+3.0;
    }

    /** The caller resolves item enchantments and smash damage against the actual target. */
    public Optional<Swing> swing(double attackSpeed,float base,float enchantedBaseDelta,float smashBonus,Conditions c) {
        Objects.requireNonNull(c);
        float strength=strength(attackSpeed);
        float magic=strength*enchantedBaseDelta;
        float damage=base*(0.2F+strength*strength*0.8F);
        reset();
        if(!(damage>0)&&!(magic>0))return Optional.empty();
        boolean full=strength>0.9F, knock=c.sprinting()&&full;
        damage+=smashBonus;
        boolean crit=c.living()&&full&&c.fallDistance()>0&&!c.onGround()&&!c.climbing()&&!c.inWater()
                &&!c.blind()&&!c.riding()&&!c.sprinting();
        if(crit)damage*=1.5F;
        double sweepSpeed=(double)(float)c.movementSpeed()*2.5;
        boolean sweep=full&&!crit&&!knock&&c.onGround()&&c.sword()&&c.horizontalSpeedSquared()<sweepSpeed*sweepSpeed;
        return Optional.of(new Swing(damage+magic,strength,crit,sweep,knock,damage,magic));
    }

    public static float smashBonus(double fallDistance,float enchantmentPerBlock) {
        double fall=Math.max(0,fallDistance);
        double bonus=fall<=3?4*fall:fall<=8?12+2*(fall-3):22+fall-8;
        return (float)(bonus+enchantmentPerBlock*fall);
    }
}
