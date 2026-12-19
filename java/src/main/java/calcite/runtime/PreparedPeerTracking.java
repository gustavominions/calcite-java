package calcite.runtime;

import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayEquipmentPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.PlayAttributePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayMobEffectPackets;
import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.game.PlayerInventory.Equipment;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Owner-thread pairing and position updates for the explicitly prepared peer cohort. */
final class PreparedPeerTracking {
    private record Seen(PreparedWorldPlay.PeerState state,boolean spawned) {}
    private final Map<Integer,Map<Integer,Seen>> viewers=new HashMap<>();
    private final int playerType=StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:player");

    private final LinkedHashSet<PreparedWorldPlay> joined=new LinkedHashSet<>();
    private int latencyTicks;

    void tickPlayerList(List<PreparedWorldPlay> owners)throws IOException {
        joined.retainAll(owners);
        for(var owner:owners)if(!joined.contains(owner)&&owner.listedLatency().isPresent())joined.add(owner);
        if(++latencyTicks<=600)return;
        latencyTicks=0;
        var entries=new ArrayList<PlayPlayerListPacket.Entry>();
        for(var owner:joined){
            var latency=owner.listedLatency();
            if(latency.isPresent())entries.add(owner.tabEntry(latency.getAsInt()));
        }
        if(entries.isEmpty())return;
        var update=List.of(PlayPlayerListPacket.writeUpdate(
                new PlayPlayerListPacket.Update(PlayPlayerListPacket.LATENCY,entries)));
        for(var owner:owners)owner.sendPeer(update);
    }

    void update(List<PreparedWorldPlay> owners)throws IOException {
        var active=new LinkedHashMap<Integer,PreparedWorldPlay.PeerState>();
        var placed=new HashSet<Integer>();
        for(var owner:owners){
            owner.listedEntity().ifPresent(placed::add);
            owner.peerState().ifPresent(state->{active.put(state.entity(),state);placed.add(state.entity());});
        }
        viewers.keySet().retainAll(placed);
        for(int id:placed)if(!active.containsKey(id))resetSpawned(id);
        for(var viewer:owners){
            var self=viewer.peerState().orElse(null);
            if(self==null)continue;
            var known=viewers.computeIfAbsent(self.entity(),ignored->new LinkedHashMap<>());
            var packets=new ArrayList<byte[]>();
            var next=new LinkedHashMap<Integer,Seen>();
            for(var old:known.entrySet()){
                if(active.containsKey(old.getKey()))continue;
                var seen=old.getValue();
                if(seen.spawned())packets.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(old.getKey()))));
                if(placed.contains(old.getKey()))next.put(old.getKey(),new Seen(seen.state(),false));
                else packets.add(PlayPlayerListPacket.writeRemove(List.of(seen.state().tab().id())));
            }
            for(var target:active.values()){
                if(target.entity()==self.entity())continue;
                var previous=known.get(target.entity());
                if(previous==null)packets.add(PlayPlayerListPacket.writeUpdate(new PlayPlayerListPacket.Update(255,List.of(target.tab()))));
                boolean visible=viewer.seesPeer(target);
                boolean spawned=previous!=null&&previous.spawned();
                if(visible&&!spawned){
                    pair(packets,target);
                }else if(!visible&&spawned){
                    packets.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(target.entity()))));
                }else if(visible&&spawned){
                    movement(packets,previous.state(),target);
                }
                if(visible&&spawned){
                    var equipment=equipment(target,previous.state());
                    if(!equipment.isEmpty())packets.add(PlayEquipmentPackets.write(target.entity(),equipment));
                    presentation(packets,target.entity(),target.presentation(),previous.state().presentation(),target.equipment());
                }
                next.put(target.entity(),new Seen(target,visible));
            }
            if(viewer.sendPeer(packets)){known.clear();known.putAll(next);}
        }
    }

    private void pair(List<byte[]> packets,PreparedWorldPlay.PeerState target)throws IOException {
        int entity=target.entity();
        var now=target.presentation();
        byte[] delimiter=PlayEntityPackets.write(new PlayEntityPackets.Bundle());
        packets.add(delimiter);
        packets.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(entity,target.tab().id(),playerType,
                position(target),new PackedVelocity.Vec(0,0,0),pitch(target),yaw(target),yaw(target),0)));
        if(!now.metadata().isEmpty())packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,now.metadata())));
        if(!now.attributes().isEmpty())packets.add(PlayAttributePackets.write(new PlayAttributePackets.Update(entity,now.attributes())));
        var worn=equipment(target,null);
        if(!worn.isEmpty())packets.add(PlayEquipmentPackets.write(entity,worn));
        packets.add(delimiter);
        for(var effect:now.effects().values())packets.add(LiveConsumableEffects.update(entity,effect.state()));
    }

    /** Send presentation changes while the entity remains paired. */
    private static void presentation(List<byte[]> packets,int entity,LiveConsumableEffects.Presentation now,
                                     LiveConsumableEffects.Presentation old,
                                     Map<Equipment,calcite.wire.ScalarItemStacks.Stack> nowEquipment)throws IOException {
        for(int id:old.effects().keySet())if(!now.effects().containsKey(id))
            packets.add(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(entity,id)));
        for(var entry:now.effects().entrySet()){
            var previous=old.effects().get(entry.getKey());
            if(previous==null||previous.revision()!=entry.getValue().revision())
                packets.add(LiveConsumableEffects.update(entity,entry.getValue().state()));
        }
        if(!now.attributes().equals(old.attributes())){
            var attributes=new ArrayList<>(now.attributes());
            for(var prior:old.attributes())if(now.attributes().stream()
                    .noneMatch(a->a.networkId()==prior.networkId()))
                attributes.add(LiveEffectAttributes.packet(prior.networkId(),nowEquipment, new LiveEffectAttributes()));
            if(!attributes.isEmpty())packets.add(PlayAttributePackets.write(new PlayAttributePackets.Update(entity,attributes)));
        }
        if(!now.metadata().isEmpty()&&!now.metadata().equals(old.metadata()))
            packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,now.metadata())));
    }

    private static List<PlayEquipmentPackets.Slot> equipment(PreparedWorldPlay.PeerState now,PreparedWorldPlay.PeerState old){
        var out=new ArrayList<PlayEquipmentPackets.Slot>();
        for(var kind:Equipment.values()){
            var stack=now.equipment().get(kind);
            if(old==null?stack!=null:!java.util.Objects.equals(stack,old.equipment().get(kind)))
                out.add(new PlayEquipmentPackets.Slot(kind,stack));
        }
        return out;
    }

    boolean paired(int viewer,int target){
        var known=viewers.get(viewer);
        var seen=known==null?null:known.get(target);
        return seen!=null&&seen.spawned();
    }

    List<Integer> spawnedFor(int viewer){
        var known=viewers.get(viewer);
        return known==null?List.of():known.entrySet().stream().filter(e->e.getValue().spawned()).map(Map.Entry::getKey).sorted().toList();
    }

    /** The dimension-change packet already removed these entities from this viewer. */
    void resetSpawned(int viewer){
        var known=viewers.get(viewer);
        if(known!=null)known.replaceAll((id,seen)->new Seen(seen.state(),false));
    }

    private static boolean changed(PreparedWorldPlay.PeerState a,PreparedWorldPlay.PeerState b){
        return !a.motion().position().equals(b.motion().position())||!a.motion().facing().equals(b.motion().facing())||
                a.motion().physics().onGround()!=b.motion().physics().onGround();
    }

    private static void movement(List<byte[]> packets,PreparedWorldPlay.PeerState previous,
                                 PreparedWorldPlay.PeerState target)throws IOException {
        if(!changed(previous,target))return;
        var old=previous.motion();var now=target.motion();
        boolean grounded=now.physics().onGround();
        byte yaw=yaw(target),pitch=pitch(target),oldYaw=yaw(previous);
        boolean turned=yaw!=oldYaw||pitch!=pitch(previous);
        var from=old.position();var to=now.position();
        long x=relative(to.x(),from.x()),y=relative(to.y(),from.y()),z=relative(to.z(),from.z());
        if(!ordinary(old)||!ordinary(now)||grounded!=old.physics().onGround()||wide(x)||wide(y)||wide(z)){
            var angles=now.facing();
            packets.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(target.entity(),
                    new PlayEntityPackets.LinearPosition(position(target)),
                    new PlayEntityPackets.Angles(angles.yaw(),angles.pitch(),angles.yaw()),grounded)));
            return;
        }
        var angles=new PlayEntityPackets.PackedAngles(yaw,pitch);
        if(x!=0||y!=0||z!=0){
            var delta=new PlayEntityPackets.LinearDelta(new PlayEntityPackets.Offset((short)x,(short)y,(short)z));
            packets.add(PlayEntityPackets.write(new PlayEntityPackets.Delta(target.entity(),grounded,delta,
                    turned?Optional.of(angles):Optional.empty())));
        }else if(turned)packets.add(PlayEntityPackets.write(new PlayEntityPackets.Rotation(target.entity(),grounded,angles)));
        if(yaw!=oldYaw)packets.add(PlayEntityPackets.write(new PlayEntityPackets.Head(target.entity(),yaw)));
    }

    private static boolean ordinary(Snapshot motion){
        var profile=motion.profile();var body=profile.body();var posture=profile.posture();
        return body.alive()&&!profile.abilities().flying()&&!body.gliding()&&!body.spinning()&&!posture.riding()&&
                !posture.sleeping()&&!posture.changingDimension()&&!motion.awaitingTeleport();
    }

    // quantize both endpoints so zero-delta samples do not shift the client's relative base.
    private static long relative(double next,double old){return Math.round(next*4096.0)-Math.round(old*4096.0);}
    private static boolean wide(long axis){return axis<Short.MIN_VALUE||axis>Short.MAX_VALUE;}

    private static PackedVelocity.Vec position(PreparedWorldPlay.PeerState p){
        var v=p.motion().position();return new PackedVelocity.Vec(v.x(),v.y(),v.z());
    }
    private static byte yaw(PreparedWorldPlay.PeerState p){return PlayEntityPackets.packDegrees(p.motion().facing().yaw());}
    private static byte pitch(PreparedWorldPlay.PeerState p){return PlayEntityPackets.packDegrees(p.motion().facing().pitch());}
}
