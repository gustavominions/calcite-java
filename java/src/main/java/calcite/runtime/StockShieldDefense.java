package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.Vec3;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemUseData;
import calcite.world.StockItemData;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/** Native default shield transaction on the already authorized, ordinary
 * direct player melee source. Never executes custom BLOCKS_ATTACKS. */
final class StockShieldDefense {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final LiveStockItemUseWorld use;
    private final int entity;
    private final Supplier<RandomGenerator> levelRandom;
    private final Consumer<byte[]> self,tracked;
    record Ward(boolean blocked,boolean full,boolean broken){}
    private static final Ward MISS=new Ward(false,false,false);
    StockShieldDefense(StockPlayInventoryOwner inventory,StockPlayVitals vitals,LiveStockItemUseWorld use,
                       int entity,Supplier<RandomGenerator> levelRandom,Consumer<byte[]> self,Consumer<byte[]> tracked){
        this.inventory=Objects.requireNonNull(inventory);this.vitals=Objects.requireNonNull(vitals);
        this.use=Objects.requireNonNull(use);this.entity=entity;this.levelRandom=Objects.requireNonNull(levelRandom);
        this.self=Objects.requireNonNull(self);this.tracked=Objects.requireNonNull(tracked);
    }
    static float axeDisable(Stack held){
        if(held==null||!StockItemData.name(held.item()).endsWith("_axe"))return 0;
        var actual=ITEMS.effective(held,Component.WEAPON);
        var stock=ITEMS.effective(new Stack(held.item(),1,java.util.List.of()),Component.WEAPON);
        return actual instanceof StockItemUseData.Weapon weapon&&actual.equals(stock)?weapon.disableSeconds():0;
    }
    static boolean angle(Vec3 player,Vec3 origin,float yaw){
        double x=origin.x()-player.x(),z=origin.z()-player.z();
        double length=Math.sqrt(x*x+z*z);
        double nx=length<(double)1.0e-5F?0:x/length,nz=length<(double)1.0e-5F?0:z/length;
        double rot=(double)(-yaw*0.017453292F);
        double vx=AuthoritativeMovement.tableSin(rot),vz=AuthoritativeMovement.tableCos(rot);
        // Native strict_acos and f32 angle bound. Do not substitute an
        // approximate dot predicate at the accepted horizontal boundary.
        return !(StrictMath.acos(nx*vx+nz*vz)>(double)(0.017453292F*90.0F));
    }
    Ward block(AuthoritativeMovement.Snapshot motion,Vec3 source,float damage,float disableSeconds,int attacker,int damageType)throws ProtocolException{
        var mode=motion.profile().mode();
        if(!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive()||
                motion.profile().posture().sleeping()||motion.profile().posture().riding()||
                mode==AuthoritativeMovement.Mode.CREATIVE||mode==AuthoritativeMovement.Mode.SPECTATOR||
                !(vitals.health()>0)||!Float.isFinite(damage)||damage<=0)return MISS;
        var held=use.raisedShield();
        // Native block delay 0.25s, rounded to five ticks. Other damage kinds
        // and special mob shield reactions don't enter this owner.
        if(held==null||held.elapsed()<5)return MISS;
        boolean blocked=angle(motion.position(),source,motion.facing().yaw());
        // hurtBlockingItem awards used before its wear, even where the
        // horizontal reduction is zero after passing the above guards.
        inventory.countUsed(held.stack().item());
        if(!blocked)return MISS;
        boolean broken=false;
        if(!(damage<3F)){
            int wear=(int)Math.floor((double)(1F+damage));
            if(wear>0&&inventory.wearStockShield(held.hand(),held.stack(),wear)){
                broken=use.held(held.hand())==null;
                if(broken){
                    use.shieldUsedUp(held);
                    byte event=(byte)(held.hand()==Hand.MAIN?47:48);
                    byte[] packet=PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(entity,event));
                    self.accept(packet);tracked.accept(packet);
                }
                inventory.broadcastCommandInventory(self);
            }
        }
        if(!broken&&disableSeconds>0){
            int ticks=Math.round(disableSeconds*20F);
            if(ticks>0){
                use.shieldDisabled(held,ticks);
                use.shieldSound("minecraft:item.shield.break",.8F,pitch());
            }
        }
        var accepted=vitals.stockShieldCooldown();
        if(accepted.accepted()){
            if(accepted.full()){
                if(!broken)use.shieldSound("minecraft:item.shield.block",1F,pitch());
                else{
                    byte[] packet=new calcite.wire.PlayCombatPackets.Damage(entity,damageType,java.util.OptionalInt.of(attacker),
                            java.util.OptionalInt.of(attacker),java.util.Optional.empty()).encode();
                    self.accept(packet);tracked.accept(packet);
                }
                // Native whole player hit also announces the player's normal
                // hurt sound to nearby peers (not the hurt player).
                use.shieldHurtSound();
            }
            inventory.countShieldDamage(damage);
        }
        return new Ward(true,accepted.full(),broken);
    }
    private float pitch(){return .8F+levelRandom.get().nextFloat()*.4F;}
}
