package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerAttack;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.Set;
import java.util.function.LongSupplier;

/** Completion of an already accepted ordinary primary stock melee attack.
 * No target lookup, damage authority or arbitrary component is provided here. */
final class StockPlayerMeleeReceipt {
    interface Output {
        void sound(byte[] body);
        void visible(byte[] body);
        void particle(PlayParticlePackets.Update body);
        void worn();
    }
    @FunctionalInterface interface Sweep {void execute()throws IOException;}
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final LongSupplier soundSeed;
    private final Output output;
    private final int actor;
    private final AuthoritativeMovement.Snapshot source;
    StockPlayerMeleeReceipt(StockPlayInventoryOwner inventory,StockPlayVitals vitals,LongSupplier seed,
                            int actor,AuthoritativeMovement.Snapshot source,Output output){
        this.inventory=inventory;this.vitals=vitals;this.soundSeed=seed;this.actor=actor;this.source=source;this.output=output;
    }
    /** Already admitted plain stock melee, worn DAMAGE and the existing typed
     * sharpness-only damage bonus; other weapon/post-attack behaviors retain
     * the previous owner rather than being claimed as a native receipt. */
    static boolean supports(Stack held){
        if(held==null)return true;
        String key=StockItemData.name(held.item());
        if(!StockEquipmentSlots.simpleAttack(held)||key.equals("minecraft:mace")||
                ScalarItemStacks.builtin().effective(held,Component.DAMAGE_TYPE)!=null)return false;
        int sharp=StockEnchantmentRegistry.builtin().index("minecraft:sharpness");
        for(var change:held.patch()){
            if(change.component()==Component.DAMAGE&&change.value() instanceof ScalarItemStacks.NumberValue n&&n.value()>=0)continue;
            if(change.component()==Component.ENCHANTMENTS){
                var value=change.value();
                if(value instanceof ScalarItemStacks.EnchantmentValue e&&!e.empty()&&e.index()==sharp&&e.level()>0&&e.level()<=5)continue;
                if(value instanceof StockItemEnchantments.Levels l&&l.entries().keySet().equals(Set.of(sharp))
                        &&l.entries().get(sharp)>0&&l.entries().get(sharp)<=5)continue;
            }
            return false;
        }
        return true;
    }
    private void sound(String action)throws ProtocolException{
        var at=source.position();
        int id=ScalarItemStacks.builtin().stockSoundId("minecraft:entity.player.attack."+action);
        output.sound(new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.PLAYERS,
                PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()),1,1,soundSeed.getAsLong()).encode());
    }
    private static byte[] animate(int entity,int action){
        int id=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"animate");
        return new PacketWriter(8).varInt(id).varInt(entity).u8(action).toByteArray();
    }
    private static PlayParticlePackets.Update particles(PlayParticlePackets.Type kind,Vec3 at,
            float dx,float dy,float dz,float speed,int count){
        return new PlayParticlePackets.Update(new PlayParticlePackets.Particle(kind,PlayParticlePackets.Simple.INSTANCE),
                false,false,at.x(),at.y(),at.z(),dx,dy,dz,speed,speed,speed,count,PlayParticlePackets.Randomization.DEFAULT);
    }
    void missed()throws ProtocolException{sound("nodamage");}
    void complete(Stack held,PlayerAttack.Swing swing,int target,Vec3 targetMiddle,float dealt,Sweep sweep)throws IOException{
        if(!Float.isFinite(dealt)||!supports(held)||!java.util.Objects.equals(inventory.held(),held))
            throw new IllegalStateException("unproved ordinary melee receipt");
        if(swing.sweep()){
            sound("sweep");sweep.execute();
            float turn=source.facing().yaw()*.017453292F;
            float dx=-AuthoritativeMovement.tableSin(turn),dz=AuthoritativeMovement.tableCos(turn);
            var p=source.position();
            double y=p.y()+(double)source.profile().body().pose().height(source.profile().body().scale())*.5;
            output.particle(particles(PlayParticlePackets.Type.SWEEP_ATTACK,new Vec3(p.x()+dx,y,p.z()+dz),dx,0,dz,0,0));
        }
        if(swing.critical()){
            sound("crit");output.visible(animate(target,1));
        }else if(!swing.sweep())sound(swing.strength()>.9F?"strong":"weak");
        if(swing.magicDamage()>0)output.visible(animate(target,2));
        if(held!=null&&ScalarItemStacks.builtin().effective(held,Component.WEAPON) instanceof StockItemUseData.Weapon weapon){
            inventory.countUsed(held.item());
            if(source.profile().mode()!=AuthoritativeMovement.Mode.CREATIVE&&inventory.wearStockMelee(held,weapon.damage())){
                if(inventory.held()==null)
                    output.visible(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(actor,(byte)47)));
                output.worn();
            }
        }
        inventory.countMeleeDamage(dealt);
        if(dealt>2F)output.particle(particles(PlayParticlePackets.Type.DAMAGE_INDICATOR,targetMiddle,.1F,0,.1F,.2F,(int)((double)dealt*.5)));
        vitals.exhaustStockMelee();
    }
}
