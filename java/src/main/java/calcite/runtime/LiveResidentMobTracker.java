package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayParticlePackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

/** Tracks supported living residents only in columns sent to this viewer. */
final class LiveResidentMobTracker {
    private record Seen(LiveResidentMobs.View view,Vec3 sentVelocity,List<calcite.wire.PlayEquipmentPackets.Slot> sentEquipment) {}
    private Map<UUID,Seen> known=new HashMap<>();
    private boolean trackedSlime;
    private final Map<UUID,Long> primaryWhole=new HashMap<>();
    private final Set<UUID> primaryDeath=new HashSet<>();
    private final PinnedVanillaRegistrySnapshot registry;
    LiveResidentMobTracker(PinnedVanillaRegistrySnapshot registry){this.registry=Objects.requireNonNull(registry);}
    void reset(){known.clear();primaryWhole.clear();primaryDeath.clear();trackedSlime=false;}
    boolean knows(int entity){return known.values().stream().anyMatch(v->v.view().entity()==entity);}
    /** Existing watcher of the actual resident only, not players who merely
     * track its attacker. The complete source-bearing damage event happened
     * synchronously; do not later invent an entity status 2 for that hit. */
    boolean primaryStrike(LiveItemEntities.StockPrimaryStrike hit){
        var t=hit.target();var old=known.get(t.uuid());
        if(old==null||old.view().entity()!=t.entity()||!hit.accepted())return false;
        if(hit.full())primaryWhole.put(t.uuid(),hit.sequence());
        if(hit.afterHealth()<=0)primaryDeath.add(t.uuid());
        return true;
    }
    /** Mob.made -> converted_from retains the fresh head yaw and only
     * its nondefault synchronized values, exactly in the native bundle. */
    List<byte[]> pairConvertedMooshroom(LiveItemEntities owner,LiveItemEntities.MooshroomPublication receipt,
            Vec3 viewer,int radius,Predicate<ChunkPos> sent,Predicate<ChunkPos> listed)throws IOException{
        if(!owner.currentMooshroomPublication(receipt))return List.of();
        var cow=receipt.cow();var p=cow.position();var col=ChunkPos.containing(p.x(),p.z());
        if(known.containsKey(cow.uuid())||!LiveResidentMobs.trackingType(cow.type()).visible(p,viewer,radius)
                ||!sent.test(col)||!listed.test(col))return List.of();
        var presentation=cow.presentation();var fields=new ArrayList<PlayEntityMetadata.Field>(8);
        if(presentation.name()!=null)fields.add(name(cow));
        if(presentation.visible())fields.add(new PlayEntityMetadata.Field(3,new PlayEntityMetadata.Flag(true)));
        if(presentation.silent())fields.add(new PlayEntityMetadata.Field(4,new PlayEntityMetadata.Flag(true)));
        if(cow.noGravity())fields.add(new PlayEntityMetadata.Field(PlayEntityMetadata.NO_GRAVITY_SLOT,new PlayEntityMetadata.Flag(true)));
        fields.add(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.Decimal(cow.health())));
        if(cow.flags()!=0)fields.add(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.Tiny(cow.flags())));
        var bundle=PlayEntityPackets.write(new PlayEntityPackets.Bundle());
        var packets=List.of(bundle,PlayEntityPackets.write(new PlayEntityPackets.Spawn(cow.entity(),cow.uuid(),
                StatisticRegistry.VANILLA_26_4_1.entityTypeId(cow.type()),vec(p),vec(cow.velocity()),
                nativeAngle(cow.pitch()),nativeAngle(cow.yaw()),nativeAngle(cow.headYaw()),0)),
                PlayEntityMetadata.write(new PlayEntityMetadata.Update(cow.entity(),fields)),bundle);
        known.put(cow.uuid(),new Seen(cow,cow.velocity(),cow.equipment()));return packets;
    }
    List<byte[]> removeConvertedMooshroom(LiveItemEntities owner,LiveItemEntities.MooshroomPublication receipt)throws IOException{
        if(!owner.currentMooshroomPublication(receipt))return List.of();
        var removed=receipt.removed();var old=known.get(removed.uuid());
        if(old==null||old.view().entity()!=removed.entity()||!old.view().type().equals("minecraft:mooshroom"))return List.of();
        var packet=PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(removed.entity())));
        known.remove(removed.uuid());primaryWhole.remove(removed.uuid());primaryDeath.remove(removed.uuid());
        return List.of(packet);
    }
    private static byte nativeAngle(float degrees){return (byte)Math.floor(degrees*256F/360F);}
    List<byte[]> refresh(LiveItemEntities owner,Vec3 viewer,int radius,Predicate<ChunkPos> sent)throws IOException{
        return update(owner.mobViews(viewer,radius,sent),owner.mobDeaths(),viewer);
    }
    List<byte[]> refresh(List<LiveResidentMobs.View> mobs,List<LiveResidentMobs.Death> deaths,
            Vec3 viewer,Predicate<ChunkPos> sent)throws IOException{
        var reachable=mobs.stream().filter(m->LiveResidentMobs.trackingType(m.type()).visible(m.position(),viewer,32)
                &&sent.test(ChunkPos.containing(m.position().x(),m.position().z()))).toList();
        return update(reachable,deaths,viewer);
    }
    private List<byte[]> update(List<LiveResidentMobs.View> mobs,List<LiveResidentMobs.Death> deaths,
                                Vec3 viewer)throws IOException{
        var out=new ArrayList<byte[]>();var visible=new HashMap<UUID,Seen>();
        // Native slime tickDeath emits event 60 BEFORE Shown.Split creates
        // its child entities. Preserve that owner order for a tracked parent.
        HashSet<UUID> earlySlimeDeaths=null;
        if(trackedSlime)for(var death:deaths){
            var old=known.get(death.uuid());
            if(old!=null&&old.view().entity()==death.entity()&&old.view().type().equals(StockSavedSlime.ID)
                    &&mobs.stream().noneMatch(m->m.uuid().equals(death.uuid()))){
                out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(death.entity(),(byte)60)));
                if(earlySlimeDeaths==null)earlySlimeDeaths=new HashSet<>();
                earlySlimeDeaths.add(death.uuid());
            }
        }
        trackedSlime=false;
        for(var mob:mobs){
            if(mob.slimeSize()>0)trackedSlime=true;
            var p=mob.position();
            var previous=known.get(mob.uuid());
            var old=previous==null?null:previous.view();
            var sentVelocity=previous==null?mob.velocity():previous.sentVelocity();
            var sentEquipment=mob.equipment();
            if(old==null){
                int type=StatisticRegistry.VANILLA_26_4_1.entityTypeId(mob.type());
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(mob.entity(),mob.uuid(),type,
                        vec(p),vec(mob.velocity()),angle(mob.pitch()),angle(mob.yaw()),angle(mob.headYaw()),0)));
                out.add(metadata(mob,true));
                if(!mob.equipment().isEmpty())out.add(calcite.wire.PlayEquipmentPackets.write(mob.entity(),mob.equipment()));
            }else{
                if(mob.groundSwingSequence()>old.groundSwingSequence()){
                    out.add(calcite.wire.PlayHeldInputPackets.writeSwing(new calcite.wire.PlayHeldInputPackets.SwingAnimation(
                            mob.entity(),0,1,6)));
                }
                boolean drowned=old.drownSequence()!=mob.drownSequence();
                boolean drownDamage=old.drownDamageSequence()!=mob.drownDamageSequence();
                if(drowned)out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(mob.entity(),(byte)67)));
                if(drownDamage){
                    int damageType=registry.networkId("minecraft:damage_type","minecraft:drown").orElseThrow();
                    out.add(new calcite.wire.PlayCombatPackets.Damage(mob.entity(),damageType,OptionalInt.empty(),OptionalInt.empty(),Optional.empty()).encode());
                }
                if(sendVelocity(sentVelocity,mob.velocity())){
                    sentVelocity=mob.velocity();
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(mob.entity(),false,vec(sentVelocity))));
                }
                boolean sync=!old.position().equals(p)||old.ground()!=mob.ground()
                        ||angle(old.yaw())!=angle(mob.yaw())||angle(old.pitch())!=angle(mob.pitch());
                if(sync)
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(mob.entity(),
                            new PlayEntityPackets.LinearPosition(vec(p)),
                            new PlayEntityPackets.Angles(mob.yaw(),mob.pitch(),mob.headYaw()),mob.ground())));
                boolean ordinaryMeta=old.baby()!=mob.baby()||old.ageLocked()!=mob.ageLocked()
                        ||old.charged()!=mob.charged()||old.mushroomType()!=mob.mushroomType()
                        ||old.sheared()!=mob.sheared()||old.color()!=mob.color()
                        ||!Objects.equals(old.appearance(),mob.appearance());
                boolean airChanged=old.air()!=mob.air();
                boolean frozenChanged=old.frozenTicks()!=mob.frozenTicks();
                if(drownDamage&&!ordinaryMeta&&old.health()!=mob.health()){
                    // The native dirty slots for this admitted baseTick
                    // are the changed air and health, after its damage packet.
                    var fields=new ArrayList<PlayEntityMetadata.Field>(2);
                    if(airChanged){fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,mob.air())));airChanged=false;}
                    fields.add(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.Decimal(mob.health())));
                    out.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(mob.entity(),fields)));
                }else if(ordinaryMeta||old.health()!=mob.health())out.add(metadata(mob,false));
                // Slot 15 is independently dirty when an ordinary zombie's
                // actual attack goal raises or lowers its arms. Explicitly
                // write zero on withdrawal, not just nondefault pairing rows.
                boolean mobFlagsChanged=old.flags()!=mob.flags()
                        &&(mob.flags()==0||!ordinaryMeta&&old.health()==mob.health());
                boolean flagsChanged=old.sharedFlags()!=mob.sharedFlags();
                boolean nameChanged=!Objects.equals(old.presentation().name(),mob.presentation().name());
                boolean particlesChanged=!old.effects().particles().equals(mob.effects().particles());
                boolean ambienceChanged=old.effects().ambient()!=mob.effects().ambient();
                if(flagsChanged||mobFlagsChanged||airChanged||frozenChanged||nameChanged||particlesChanged||ambienceChanged){
                    var fields=new ArrayList<PlayEntityMetadata.Field>(4);
                    if(flagsChanged)fields.add(sharedFlags(mob));
                    if(airChanged)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,mob.air())));
                    if(nameChanged)fields.add(name(mob));
                    if(frozenChanged)fields.add(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,mob.frozenTicks())));
                    if(particlesChanged)fields.add(effectParticles(mob));
                    if(ambienceChanged)fields.add(effectAmbience(mob));
                    if(mobFlagsChanged)fields.add(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.Tiny(mob.flags())));
                    out.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(mob.entity(),fields)));
                }
                if(!sync&&angle(old.headYaw())!=angle(mob.headYaw()))
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Head(mob.entity(),angle(mob.headYaw()))));
                if(old.health()>0&&mob.health()<=0&&!primaryDeath.contains(mob.uuid()))out.add(PlayJoinBootstrap.writeEntityEvent(
                        new PlayJoinBootstrap.EntityEvent(mob.entity(),(byte)3)));
                else if(mob.health()>0&&old.hurtSequence()!=mob.hurtSequence()&&!drownDamage&&!Objects.equals(primaryWhole.get(mob.uuid()),mob.hurtSequence()))
                    out.add(PlayJoinBootstrap.writeEntityEvent(
                            new PlayJoinBootstrap.EntityEvent(mob.entity(),(byte)2)));
                // Wear is settled after detectEquipmentUpdates. Existing viewers see the
                // break event immediately and the equipment delta on the next body turn.
                if(mob.beforeSunWear()!=null)sentEquipment=old.sunWearSequence()==mob.sunWearSequence()
                        ?previous.sentEquipment():mob.beforeSunWear();
                var beforeGear=previous.sentEquipment();
                if(!beforeGear.equals(sentEquipment)){
                    var changed=new ArrayList<calcite.wire.PlayEquipmentPackets.Slot>();
                    var currentGear=sentEquipment;
                    for(var before:beforeGear)if(currentGear.stream().noneMatch(now->now.kind()==before.kind()))
                        changed.add(new calcite.wire.PlayEquipmentPackets.Slot(before.kind(),null));
                    for(var now:currentGear)if(!beforeGear.contains(now))changed.add(now);
                    if(!changed.isEmpty())out.add(calcite.wire.PlayEquipmentPackets.write(mob.entity(),changed));
                }
                if(old.sunBreakSequence()!=mob.sunBreakSequence())out.add(PlayJoinBootstrap.writeEntityEvent(
                        new PlayJoinBootstrap.EntityEvent(mob.entity(),(byte)49)));
                if(old.hearts()!=mob.hearts())out.add(PlayJoinBootstrap.writeEntityEvent(
                        new PlayJoinBootstrap.EntityEvent(mob.entity(),(byte)18)));
                if(old.grazing()!=mob.grazing())out.add(PlayJoinBootstrap.writeEntityEvent(
                        new PlayJoinBootstrap.EntityEvent(mob.entity(),(byte)10)));
            }
            visible.put(mob.uuid(),new Seen(mob,sentVelocity,sentEquipment));
            primaryWhole.remove(mob.uuid());primaryDeath.remove(mob.uuid());
            if(old==null||old.growthSequence()!=mob.growthSequence())for(var effect:mob.growthParticles()){
                var at=effect.at();double x=at.x()-viewer.x(),y=at.y()-viewer.y(),z=at.z()-viewer.z();
                if(x*x+y*y+z*z>=32*32)continue;
                var type=switch(effect.effect()){
                    case HAPPY_VILLAGER -> PlayParticlePackets.Type.HAPPY_VILLAGER;
                    case PAUSE_MOB_GROWTH -> PlayParticlePackets.Type.PAUSE_MOB_GROWTH;
                    case RESET_MOB_GROWTH -> PlayParticlePackets.Type.RESET_MOB_GROWTH;
                };
                out.add(new PlayParticlePackets.Update(new PlayParticlePackets.Particle(type,PlayParticlePackets.Simple.INSTANCE),
                        false,false,at.x(),at.y(),at.z(),0,0,0,0,0,0,1,PlayParticlePackets.Randomization.DEFAULT).encode());
            }
            if(mob.eggSound()!=null&&(old==null||old.eggSequence()!=mob.eggSequence())&&mob.eggSound().audible(viewer))
                out.add(mob.eggSound().packet());
        }
        var removed=new ArrayList<Integer>();
        for(var old:known.values())if(!visible.containsKey(old.view().uuid()))removed.add(old.view().entity());
        if(!removed.isEmpty()){
            for(var death:deaths){
                var old=known.get(death.uuid());
                if(old!=null&&old.view().entity()==death.entity()&&!visible.containsKey(death.uuid())&&(earlySlimeDeaths==null||!earlySlimeDeaths.contains(death.uuid())))
                    out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(death.entity(),(byte)60)));
            }
            out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        }
        primaryWhole.keySet().retainAll(visible.keySet());primaryDeath.retainAll(visible.keySet());
        known=visible;return List.copyOf(out);
    }
    private static boolean sendVelocity(Vec3 sent,Vec3 now){
        double x=now.x()-sent.x(),y=now.y()-sent.y(),z=now.z()-sent.z(),diff=x*x+y*y+z*z;
        return diff>1e-7||(diff>0&&now.x()*now.x()+now.y()*now.y()+now.z()*now.z()==0);
    }
    private byte[] metadata(LiveResidentMobs.View mob,boolean pairing)throws IOException{
        var fields=new ArrayList<PlayEntityMetadata.Field>();
        if(mob.rabbit()!=null){
            // Native rabbit_data is ageable_data plus the INT variant.
            // Pairing writes only non-default slots; a grown baby marks
            // slot16 false as its sole metadata delta.
            if(pairing){
                fields.add(new PlayEntityMetadata.Field(4,new PlayEntityMetadata.Flag(true)));
                fields.add(new PlayEntityMetadata.Field(PlayEntityMetadata.NO_GRAVITY_SLOT,new PlayEntityMetadata.Flag(true)));
                fields.add(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.Decimal(mob.health())));
                fields.add(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.Tiny(mob.flags())));
                if(mob.baby())fields.add(new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Flag(true)));
                if(mob.rabbit().type()!=0)fields.add(new PlayEntityMetadata.Field(18,new PlayEntityMetadata.IntegerField(1,mob.rabbit().type())));
            }else fields.add(new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Flag(mob.baby())));
            return PlayEntityMetadata.write(new PlayEntityMetadata.Update(mob.entity(),fields));
        }
        if(pairing){
            var presentation=mob.presentation();
            if(mob.sharedFlags()!=0)fields.add(sharedFlags(mob));
            if(mob.air()!=300)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,mob.air())));
            if(presentation.name()!=null)fields.add(name(mob));
            if(presentation.visible())fields.add(new PlayEntityMetadata.Field(3,new PlayEntityMetadata.Flag(true)));
            if(presentation.silent())fields.add(new PlayEntityMetadata.Field(4,new PlayEntityMetadata.Flag(true)));
            if(mob.noGravity())fields.add(new PlayEntityMetadata.Field(PlayEntityMetadata.NO_GRAVITY_SLOT,
                    new PlayEntityMetadata.Flag(true)));
            if(mob.frozenTicks()!=0)fields.add(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,mob.frozenTicks())));
        }
        if(mob.slimeSize()==0||!pairing||mob.health()!=1F)
            fields.add(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.Decimal(mob.health())));
        if(pairing){
            if(!mob.effects().particles().isEmpty())fields.add(effectParticles(mob));
            if(mob.effects().ambient())fields.add(effectAmbience(mob));
        }
        if(mob.flags()!=0)fields.add(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.Tiny(mob.flags())));
        if(mob.type().equals("minecraft:zombie")&&mob.baby())
            fields.add(new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Flag(true)));
        if(mob.type().equals("minecraft:blaze"))
            fields.add(new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Tiny((byte)(mob.charged()?1:0))));
        if(mob.slimeSize()==0&&!mob.type().equals("minecraft:zombie")&&!mob.type().equals("minecraft:blaze")){
            fields.add(new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Flag(mob.baby())));
            fields.add(new PlayEntityMetadata.Field(17,new PlayEntityMetadata.Flag(mob.ageLocked())));
        }
        if(mob.slimeSize()>1)fields.add(new PlayEntityMetadata.Field(18,new PlayEntityMetadata.IntegerField(1,mob.slimeSize())));
        if(mob.type().equals("minecraft:sheep")){
            byte wool=(byte)(mob.color()|(mob.sheared()?16:0));
            fields.add(new PlayEntityMetadata.Field(18,new PlayEntityMetadata.Tiny(wool)));
        }
        if(mob.type().equals("minecraft:mooshroom"))
            fields.add(new PlayEntityMetadata.Field(18,new PlayEntityMetadata.IntegerField(1,mob.mushroomType())));
        var appearance=mob.appearance();
        if(appearance!=null){
            int slot=appearance.family().equals("pig")?19:18;
            int serializer=switch(appearance.family()){
                case "cow" -> 23;
                case "pig" -> 28;
                case "chicken" -> 30;
                default -> throw new IllegalStateException("unsupported farm appearance");
            };
            String registryName="minecraft:"+appearance.family();
            registry.networkId(registryName+"_variant",appearance.variant()).ifPresent(id->
                    fields.add(new PlayEntityMetadata.Field(slot,new PlayEntityMetadata.IntegerField(serializer,id))));
            registry.networkId(registryName+"_sound_variant",appearance.sound()).ifPresent(id->
                    fields.add(new PlayEntityMetadata.Field(slot+1,new PlayEntityMetadata.IntegerField(serializer+1,id))));
        }
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(mob.entity(),fields));
    }
    private static PlayEntityMetadata.Field effectParticles(LiveResidentMobs.View mob){
        var colors=mob.effects().particles();
        PlayEntityMetadata.Value value=colors.size()>1?new PlayEntityMetadata.EntityEffectParticleList(colors):
                new PlayEntityMetadata.EntityEffectParticles(colors.isEmpty()?java.util.OptionalInt.empty():java.util.OptionalInt.of(colors.getFirst()));
        return new PlayEntityMetadata.Field(PlayEntityMetadata.EFFECT_PARTICLES_SLOT,value);
    }
    private static PlayEntityMetadata.Field effectAmbience(LiveResidentMobs.View mob){
        return new PlayEntityMetadata.Field(PlayEntityMetadata.EFFECT_AMBIENCE_SLOT,new PlayEntityMetadata.Flag(mob.effects().ambient()));
    }
    private static PlayEntityMetadata.Field sharedFlags(LiveResidentMobs.View mob) {
        return new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny(mob.sharedFlags()));
    }
    private static PlayEntityMetadata.Field name(LiveResidentMobs.View mob) {
        return new PlayEntityMetadata.Field(2,new PlayEntityMetadata.OptionalComponent(
                Optional.ofNullable(mob.presentation().name())));
    }
    private static PackedVelocity.Vec vec(Vec3 p){return new PackedVelocity.Vec(p.x(),p.y(),p.z());}
    private static byte angle(float n){return (byte)Math.floor(n*256/360);}
}
