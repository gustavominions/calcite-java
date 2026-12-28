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
        }
        var out=new ArrayList<byte[]>();
        var before=motion.snapshot();
        // Native pickup's cube contact is on the PLAYER turn, not a periodic
        // goal attack queued during the mob's tick. The isolated stock cut
        // has no item/orb/projectile or unrelated mob post-attack effects.
        List<LiveResidentMobs.Attack> contacts=List.of();
        if(difficulty!=0&&canDie&&before.loaded()&&!before.awaitingTeleport()&&before.profile().body().alive()
                &&vitals.health()>0&&!before.profile().posture().sleeping()&&!before.profile().posture().riding()
                &&!items.listensForPlayerDamage()&&!blockingItem(inventory)&&plainVictim(inventory))
            contacts=items.stockSlimeContacts(playerId,entity,before);
        var events=items.mobAttacks();
        if(!contacts.isEmpty()){
            var together=new ArrayList<LiveResidentMobs.Attack>(events.size()+contacts.size());
            together.addAll(events);together.addAll(contacts);events=together;
        }
        for(var e:events){
            boolean touch=e.serial()==0;
            if(!touch){if(e.serial()<=last)continue;last=e.serial();}
            var p=motion.snapshot();var mode=p.profile().mode();
            if(!e.target().equals(playerId)||difficulty==0||!p.loaded()||p.awaitingTeleport()
                    ||!p.profile().body().alive()||vitals.health()<=0
                    ||mode==AuthoritativeMovement.Mode.CREATIVE||mode==AuthoritativeMovement.Mode.SPECTATOR)continue;
            float amount=difficulty==1?Math.min(e.damage()/2+1,e.damage()):difficulty==3?e.damage()*1.5f:e.damage();
            boolean burns=e.fireTicks()>0;
            var damageSource=burns?LiveCombatEnchantments.Source.FIREBALL:LiveCombatEnchantments.Source.MOB_MELEE;
            String damageType=burns?"minecraft:fireball":"minecraft:mob_attack";
            // Native fireball_hurts_by ignites (and thaws) before asking the hurt owner;
            // a rejected hit restores Fire but does not restore TicksFrozen.
            int previousFire=burns?vitals.ignite(e.fireTicks()):0;
            calcite.game.PlayerHurt.Offer offer=null;
            LiveItemEntities.DamageDecision change=null;
            Double editedPush=null;
            // A real resident must still own the source. Player-owned/unattributed projectiles,
            // sleeping/riding owners and shield-specific mitigation have separate rules.
            if(e.residentAttacker()!=null&&canDie&&!p.profile().posture().sleeping()
                    &&!p.profile().posture().riding()&&items.listensForPlayerDamage()&&!blockingItem(inventory)){
                offer=vitals.mobDamageOffer(amount,damageSource);
                if(offer!=null){
                    double initialPush=offer.timing().hit()==CombatRules.Hit.FULL?.4F:0.0;
                    change=items.playerDamage(playerId,entity,e.attacker(),e.residentAttacker(),damageType,
                            p,vitals,inventory,offer.portion(),initialPush);
                    if(change.cancelled()){
                        if(burns)vitals.restoreFire(previousFire);
                        continue;
                    }
                    if(change.knockback()!=initialPush)editedPush=change.knockback();
                    // Inventory and motion changes published by a successful handler are current.
                    p=motion.snapshot();
                }
            }
            var hit=change!=null&&change.amount()!=offer.portion()
                    ?vitals.editedMobDamage(offer,change.amount(),inventory,canDie,damageSource)
                    :vitals.hit(amount,inventory,canDie,damageSource);
            if(!hit.accepted()){
                if(burns)vitals.restoreFire(previousFire);
                continue;
            }
            if(touch)items.stockSlimeContactAccepted(e);
            int type=registry.networkId("minecraft:damage_type",damageType)
                    .orElseThrow(()->new IOException("missing mob damage type"));
            var damage=new PlayCombatPackets.Damage(entity,type,OptionalInt.of(e.attacker()),OptionalInt.of(e.directEntity()),
                    Optional.empty()).encode();
            out.add(damage);
            var at=p.position();
            var flight=e.projectileMotion();
            double dx=flight==null?e.position().x()-at.x():-flight.x();
            double dz=flight==null?e.position().z()-at.z():-flight.z();
            if(hit.full()){
                tracked.accept(damage);
                float yaw=(float)(Math.toDegrees(Math.atan2(dz,dx))-p.facing().yaw());
                out.add(new PlayCombatPackets.HurtAnimation(entity,yaw).encode());
            }
            double power=editedPush!=null?editedPush:hit.full()?.4F:0.0;
            if(hit.full()||power>0){
                double resistance=Math.clamp(StockEquipmentSlots.attribute(inventory.equipment(),
                        "minecraft:knockback_resistance",0),0,1);
                var velocity=CombatRules.knockMotion(new CombatRules.Knock(CombatRules.Kind.HURT,power,resistance,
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
    private static boolean plainVictim(StockPlayInventoryOwner inventory){
        // Native victim_post_attack owns enchanted retaliation; do not claim
        // that behavior until its player-to-resident settlement is ported.
        for(var worn:inventory.equipment().values())if(StockEquipmentSlots.enchanted(worn))return false;
        return true;
    }
    private static boolean blockingItem(StockPlayInventoryOwner inventory){
        return blocking(inventory.held())||blocking(inventory.inventory().slot(99,inventory.selected()));
    }
    private static boolean blocking(calcite.wire.ScalarItemStacks.Stack stack){
        return stack!=null&&calcite.wire.ScalarItemStacks.builtin().effective(stack,
                calcite.wire.ScalarItemStacks.Component.BLOCKS_ATTACKS)!=null;
    }
    private UUID playerId;
    void bindPlayer(UUID id){playerId=Objects.requireNonNull(id);}
}
