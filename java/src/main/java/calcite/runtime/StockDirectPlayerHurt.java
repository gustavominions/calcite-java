package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Exact current ordinary primary player-victim completion. No damage target
 * can be acquired here; the existing direct combat owner already owns it. */
final class StockDirectPlayerHurt {
    private static final double HURT_PUSH=(double).4F;
    interface Output {
        void self(byte[] packet);
        void visible(byte[] packet);
        void soundOther(byte[] packet);
        void velocity(Vec3 velocity);
        void worn();
        void damagePost();
    }
    /** A known direct combat interval, invalidated before admitting an
     * unsupported prior/mixed source. No death message/credit is invented. */
    static final class CombatInterval {
        private long start,last,unknown=Long.MIN_VALUE;
        private boolean active;
        void other(long tick){if(active)last=tick;else unknown=tick;}
        void tick(long tick,boolean alive,Consumer<byte[]> output){
            if(active&&(!alive||tick-last>300)){
                sendEnd(tick,output);active=false;
            }
            if(!alive)unknown=Long.MIN_VALUE;
        }
        private void sendEnd(long tick,Consumer<byte[]> out){
            try{out.accept(new PlayCombatPackets.EndCombat((int)Math.min(Integer.MAX_VALUE,tick-start)).encode());}
            catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        }
        void direct(long tick,Consumer<byte[]> out){
            tick(tick,true,out);
            if(!active&&(unknown==Long.MIN_VALUE||tick-unknown>300)){
                try{out.accept(PlayCombatPackets.EnterCombat.INSTANCE.encode());}
                catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
                active=true;start=tick;
            }else if(!active)unknown=tick;
            last=tick;
        }
    }
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final LongSupplier seeds;
    private final Output output;
    private final CombatInterval combat;
    private final long tick;
    private final int actor,victim,damageType;
    private final AuthoritativeMovement.Snapshot from,at;
    private final double resistance;
    StockDirectPlayerHurt(StockPlayInventoryOwner inventory,StockPlayVitals vitals,LongSupplier seeds,Output output,
            CombatInterval combat,long tick,int actor,int victim,int damageType,AuthoritativeMovement.Snapshot from,
            AuthoritativeMovement.Snapshot at,double resistance){
        this.inventory=inventory;this.vitals=vitals;this.seeds=seeds;this.output=output;this.combat=combat;this.tick=tick;
        this.actor=actor;this.victim=victim;this.damageType=damageType;this.from=from;this.at=at;this.resistance=resistance;
    }
    static boolean supports(AuthoritativeMovement.Snapshot from,AuthoritativeMovement.Snapshot at,double resistance,
                            Map<PlayerInventory.Equipment,Stack> equipment){
        double x=from.position().x()-at.position().x(),z=from.position().z()-at.position().z();
        // Native player-body RNG is not borrowed from gameplay/level random
        // when two players coincide; that unproved draw path remains legacy.
        if(HURT_PUSH*(1-resistance)>0&&x*x+z*z<(double)1.0e-5F)return false;
        for(var item:equipment.values()){
            if(item==null)continue;
            if(StockItemData.name(item.item()).equals("minecraft:totem_of_undying"))return false;
            for(var c:item.patch())if(c.component()!=Component.DAMAGE||!(c.value() instanceof NumberValue n)||n.value()<0)return false;
        }
        return true;
    }
    PlayerHurt.Result hit(float damage,boolean allowDeath){
        return vitals.stockDirectHit(damage,inventory,allowDeath,slot->{
            int event=switch(slot){case FEET->52;case LEGS->51;case CHEST->50;case HEAD->49;default->throw new IllegalStateException("not armor");};
            output.visible(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(victim,(byte)event)));
        },()->combat.direct(tick,output::self),output::damagePost);
    }
    void complete(PlayerHurt.Result result)throws ProtocolException{
        if(!result.accepted())return;
        output.worn();
        if(!result.full())return;
        var packet=new PlayCombatPackets.Damage(victim,damageType,OptionalInt.of(actor),OptionalInt.of(actor),Optional.empty());
        output.visible(packet.encode());
        double x=from.position().x()-at.position().x(),z=from.position().z()-at.position().z();
        float yaw=(float)(ResidentRotation.radians(z,x)*57.2957763671875-(double)at.facing().yaw());
        output.self(new PlayCombatPackets.HurtAnimation(victim,yaw).encode());
        var p=at.position();
        String sound=vitals.health()<=0?"minecraft:entity.player.death":"minecraft:entity.player.hurt";
        var heard=new PlaySoundPackets.At(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(sound)),
                PlaySoundPackets.Source.PLAYERS,PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),1,1,seeds.getAsLong());
        output.soundOther(heard.encode());
        // Native a whole impact sets sync_velocity even with 100% resistance.
        var old=at.physics();var v=CombatRules.knockMotion(new CombatRules.Knock(CombatRules.Kind.HURT,HURT_PUSH,resistance,
                new Vec3(x,0,z)),old.velocity(),old.onGround()).orElse(old.velocity());
        output.velocity(v);
    }
}
