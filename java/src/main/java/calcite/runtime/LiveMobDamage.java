package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.CombatRules;
import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayCombatPackets;
import calcite.wire.PlayEntityPackets;
import java.io.IOException;
import java.util.*;

/** Applies dimension-owned melee and projectile strikes to the player's hurt and movement owners. */
final class LiveMobDamage {
    private LiveItemEntities source;
    private long last;
    List<byte[]> tick(LiveItemEntities items,AuthoritativeMovement motion,StockPlayVitals vitals,
                      StockPlayInventoryOwner inventory,PinnedVanillaRegistrySnapshot registry,int entity,
                      int difficulty,boolean canDie,java.util.function.Consumer<byte[]> tracked)throws IOException{
        if(source!=items){
            source=items;last=0;
            for(var e:items.mobAttacks())last=Math.max(last,e.serial());
            return List.of();
        }
        var out=new ArrayList<byte[]>();
        for(var e:items.mobAttacks()){
            if(e.serial()<=last)continue;
            last=e.serial();
            var p=motion.snapshot();var mode=p.profile().mode();
            if(!e.target().equals(playerId)||difficulty==0||!p.loaded()||p.awaitingTeleport()
                    ||!p.profile().body().alive()||vitals.health()<=0
                    ||mode==AuthoritativeMovement.Mode.CREATIVE||mode==AuthoritativeMovement.Mode.SPECTATOR)continue;
            float amount=difficulty==1?Math.min(e.damage()/2+1,e.damage()):difficulty==3?e.damage()*1.5f:e.damage();
            boolean burns=e.fireTicks()>0;
            int previousFire=burns?vitals.ignite(e.fireTicks()):0;
            var hit=vitals.hit(amount,inventory,canDie,burns?LiveCombatEnchantments.Source.FIREBALL:
                    LiveCombatEnchantments.Source.MOB_MELEE);
            if(!hit.accepted()){
                if(burns)vitals.restoreFire(previousFire);
                continue;
            }
            int type=registry.networkId("minecraft:damage_type",burns?"minecraft:fireball":"minecraft:mob_attack")
                    .orElseThrow(()->new IOException("missing mob damage type"));
            var damage=new PlayCombatPackets.Damage(entity,type,OptionalInt.of(e.directEntity()),OptionalInt.of(e.attacker()),
                    Optional.empty()).encode();
            out.add(damage);
            if(hit.full()){
                tracked.accept(damage);
                var at=p.position();double dx=e.position().x()-at.x(),dz=e.position().z()-at.z();
                float yaw=(float)(Math.toDegrees(Math.atan2(dz,dx))-p.facing().yaw());
                out.add(new PlayCombatPackets.HurtAnimation(entity,yaw).encode());
                double resistance=Math.clamp(StockEquipmentSlots.attribute(inventory.equipment(),
                        "minecraft:knockback_resistance",0),0,1);
                var velocity=CombatRules.knockMotion(new CombatRules.Knock(CombatRules.Kind.HURT,.4,resistance,
                        new Vec3(dx,0,dz)),p.physics().velocity(),p.physics().onGround()).orElse(p.physics().velocity());
                var old=p.physics();
                motion.updatePhysics(new AuthoritativeMovement.Physics(old.position(),velocity,old.onGround(),
                        old.horizontalCollision(),old.verticalCollision(),old.verticalBelow(),old.supportingBlock(),old.blockless()));
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(entity,false,
                        new PackedVelocity.Vec(velocity.x(),velocity.y(),velocity.z()))));
            }
            inventory.broadcastCommandInventory(out::add);
            out.add(vitals.healthPacket());
        }
        return List.copyOf(out);
    }
    private UUID playerId;
    void bindPlayer(UUID id){playerId=Objects.requireNonNull(id);}
}
