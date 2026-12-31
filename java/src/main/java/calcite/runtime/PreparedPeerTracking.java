package calcite.runtime;

import calcite.wire.SharedPlayPackets;

import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayEquipmentPackets;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.PlayAttributePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayMobEffectPackets;
import calcite.game.AuthoritativeMovement.Snapshot;
import calcite.game.PlayerInventory.Equipment;
import calcite.game.Vec3;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Owner-thread pairing and position updates for the explicitly prepared peer cohort. */
final class PreparedPeerTracking {
    private static final int MOVE_INTERVAL=2, POSITION_INTERVAL=60, FULL_SYNC_DELAY=400;
    private static final double MOVE_EPSILON_SQUARED=7.6293945e-6F;
    private record Seen(PreparedWorldPlay.PeerState state,boolean spawned,Motion motion) {
        Seen(PreparedWorldPlay.PeerState state,boolean spawned){this(state,spawned,null);}
    }
    // the playback clock starts with the viewer's spawn and advances only on accepted output.
    private record Motion(Vec3 base,byte yaw,byte pitch,boolean grounded,int phase,int elapsed,int repairRuns) {
        static Motion start(PreparedWorldPlay.PeerState state){
            return new Motion(state.motion().position(),PreparedPeerTracking.yaw(state),PreparedPeerTracking.pitch(state),
                    state.motion().physics().onGround(),1,0,0);
        }
    }
    private record MovementGroup(Seen before,Motion after,List<byte[]> bodies) {
        boolean matches(Seen other){
            return before.state()==other.state()&&java.util.Objects.equals(before.motion(),other.motion());
        }
    }

    // keep a movement-only group framed once; mix with private updates in original order.
    private static final class ViewerOutput {
        final ArrayList<byte[]> packets=new ArrayList<>();
        List<byte[]> movement;
        int at;

        void append(List<byte[]> bodies){
            if(bodies.isEmpty())return;
            if(movement!=null)packets.addAll(at,movement);
            at=packets.size();
            movement=bodies;
        }

        List<byte[]> finish(){
            if(movement==null)return packets;
            if(packets.isEmpty())return movement;
            packets.addAll(at,movement);
            return packets;
        }
    }

    private final Map<Integer,Map<Integer,Seen>> viewers=new HashMap<>();
    private final Map<UUID,java.util.Set<UUID>> tabEntries=new HashMap<>();
    private final int playerType=StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:player");

    private final LinkedHashSet<PreparedWorldPlay> joined=new LinkedHashSet<>();
    private int latencyTicks;
    private boolean statusChanged;
    void refreshStatus(calcite.wire.PreparedCohortListener listener,long now){
        listener.refreshStatus(now,statusChanged,joined.size(),()->joined.stream().map(PreparedWorldPlay::statusSample).toList());
        statusChanged=false;
    }

    void tickPlayerList(List<PreparedWorldPlay> owners)throws IOException {
        statusChanged|=joined.retainAll(owners);
        for(var owner:owners){
            if(owner.listedLatency().isPresent())statusChanged|=joined.add(owner);
            else statusChanged|=joined.remove(owner);
        }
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
        var group=SharedPlayPackets.forRecipients(update,owners.size());
        for(var owner:owners)owner.sendPeer(group);
    }

    interface PeerView<P> {
        java.util.OptionalInt listed(P peer);
        Optional<PreparedWorldPlay.PeerState> state(P peer);
        boolean inLevel(P peer);
        boolean sees(P peer,PreparedWorldPlay.PeerState target);
        boolean send(P peer,List<byte[]> packets);
    }

    private static final PeerView<PreparedWorldPlay> WORLD_PLAY=new PeerView<>() {
        public java.util.OptionalInt listed(PreparedWorldPlay peer){return peer.listedEntity();}
        public Optional<PreparedWorldPlay.PeerState> state(PreparedWorldPlay peer){return peer.peerState();}
        public boolean inLevel(PreparedWorldPlay peer){return peer.entityInLevel();}
        public boolean sees(PreparedWorldPlay peer,PreparedWorldPlay.PeerState target){return peer.seesPeer(target);}
        public boolean send(PreparedWorldPlay peer,List<byte[]> packets){return peer.sendPeer(packets);}
    };

    void update(List<PreparedWorldPlay> owners)throws IOException {
        update(owners,WORLD_PLAY);
        for(var subject:owners){
            byte[] dirty=subject.takeDirtyAppearance();
            if(dirty==null)continue;
            int target=subject.listedEntity().orElse(-1);
            if(target<0)continue;
            var packets=List.of(dirty);
            for(var viewer:owners)if(viewer!=subject&&paired(viewer.listedEntity().orElse(-1),target))
                viewer.sendPeer(packets);
            subject.sendPeer(packets);
        }
    }

    /** Whether the recipient's successfully queued tab list contains the subject. */
    boolean knowsTab(UUID subject,UUID recipient) {
        return subject.equals(recipient)||tabEntries.getOrDefault(recipient,java.util.Set.of()).contains(subject);
    }

    void sendHat(UUID subject,PreparedWorldPlay viewer,byte[] body){
        if(!viewer.peerId().equals(subject)&&knowsTab(subject,viewer.peerId()))viewer.sendPeer(List.of(body));
    }

    <P> void update(List<P> owners,PeerView<P> views)throws IOException {
        var active=new LinkedHashMap<Integer,PreparedWorldPlay.PeerState>();
        var placed=new HashSet<Integer>();
        var inLevel=new HashSet<Integer>();
        for(var owner:owners){
            views.listed(owner).ifPresent(placed::add);
            views.state(owner).ifPresent(state->{
                active.put(state.entity(),state);placed.add(state.entity());
                if(views.inLevel(owner))inLevel.add(state.entity());
            });
        }
        viewers.keySet().retainAll(placed);
        tabEntries.keySet().retainAll(active.values().stream().map(s->s.tab().id()).toList());
        for(int id:placed)if(!active.containsKey(id))resetSpawned(id);
        // Two peers can each see only one other player, so there's no movement to share.
        Map<Integer,MovementGroup> fanout=active.size()>2?new HashMap<>():null;
        var scratch=fanout==null?null:new ArrayList<byte[]>(2);
        for(var viewer:owners){
            var self=views.state(viewer).orElse(null);
            if(self==null)continue;
            var known=viewers.computeIfAbsent(self.entity(),ignored->new LinkedHashMap<>());
            var output=new ViewerOutput();
            var packets=output.packets;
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
                boolean visible=inLevel.contains(self.entity())&&inLevel.contains(target.entity())&&views.sees(viewer,target);
                boolean spawned=previous!=null&&previous.spawned();
                Motion motion=null;
                if(visible&&!spawned){
                    pair(packets,target);
                    if(ordinary(target.motion()))motion=Motion.start(target);
                }else if(!visible&&spawned){
                    packets.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(target.entity()))));
                }else if(visible&&spawned){
                    if(fanout==null)motion=movement(packets,previous,target);
                    else{
                        var group=fanout.get(target.entity());
                        if(group==null||!group.matches(previous)){
                            scratch.clear();
                            motion=movement(scratch,previous,target);
                            group=new MovementGroup(previous,motion,scratch.isEmpty()?List.of():
                                    SharedPlayPackets.forRecipients(scratch,2));
                            fanout.put(target.entity(),group);
                        }else motion=group.after();
                        output.append(group.bodies());
                    }
                }
                if(visible&&spawned){
                    var equipment=equipment(target,previous.state());
                    if(!equipment.isEmpty())packets.add(PlayEquipmentPackets.write(target.entity(),equipment));
                    presentation(packets,target.entity(),target.presentation(),previous.state().presentation(),target.equipment());
                }
                next.put(target.entity(),new Seen(target,visible,motion));
            }
            if(views.send(viewer,output.finish())){known.clear();known.putAll(next);}
            tabEntries.put(self.tab().id(),known.values().stream().map(s->s.state().tab().id())
                    .collect(java.util.stream.Collectors.toUnmodifiableSet()));
        }
    }

    private void pair(List<byte[]> packets,PreparedWorldPlay.PeerState target)throws IOException {
        int entity=target.entity();
        var now=target.presentation();
        byte[] delimiter=PlayEntityPackets.write(new PlayEntityPackets.Bundle());
        packets.add(delimiter);
        packets.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(entity,target.tab().id(),playerType,
                position(target),new PackedVelocity.Vec(0,0,0),pitch(target),yaw(target),yaw(target),0)));
        var metadata=now.metadata();
        if(!target.pairedAppearance().isEmpty()){
            metadata=new ArrayList<>(metadata);
            metadata.addAll(target.pairedAppearance());
            metadata.sort(java.util.Comparator.comparingInt(PlayEntityMetadata.Field::slot));
        }
        if(!metadata.isEmpty())packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,metadata)));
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
        // The ordinary freeze owner has a single dirty metadata field.
        // Native send_living_changes sends it before the transient speed attribute.
        var frozen=freezeOnly(now.metadata(),old.metadata());
        if(frozen!=null)packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,List.of(frozen))));
        if(!now.attributes().equals(old.attributes())){
            var attributes=new ArrayList<>(now.attributes());
            for(var prior:old.attributes())if(now.attributes().stream()
                    .noneMatch(a->a.networkId()==prior.networkId()))
                attributes.add(LiveEffectAttributes.packet(prior.networkId(),nowEquipment, new LiveEffectAttributes()));
            if(!attributes.isEmpty())packets.add(PlayAttributePackets.write(new PlayAttributePackets.Update(entity,attributes)));
        }else if(now.frostSpeedRevision()!=old.frostSpeedRevision()){
            var speed=now.attributes().stream().filter(a->a.networkId()==26).toList();
            if(!speed.isEmpty())packets.add(PlayAttributePackets.write(new PlayAttributePackets.Update(entity,speed)));
        }
        if(frozen==null&&!now.metadata().isEmpty()&&!now.metadata().equals(old.metadata()))
            packets.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,now.metadata())));
    }

    private static PlayEntityMetadata.Field freezeOnly(List<PlayEntityMetadata.Field> now,List<PlayEntityMetadata.Field> old){
        PlayEntityMetadata.Field next=null,prior=null;
        for(var f:now)if(f.slot()==7){next=f;break;}
        if(next==null)return null;
        for(var f:old)if(f.slot()==7){prior=f;break;}
        if(next.equals(prior))return null;
        return now.stream().filter(f->f.slot()!=7).toList().equals(old.stream().filter(f->f.slot()!=7).toList())?next:null;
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

    /** New listener has a complete tab roster but has not paired any entity yet.
     * Replace old tab membership (including stale departures) rather than replaying additions. */
    void resetRegistryViewer(int viewer,List<PreparedWorldPlay.PeerState> roster){
        var known=new LinkedHashMap<Integer,Seen>();
        for(var peer:roster)known.put(peer.entity(),new Seen(peer,false));
        viewers.put(viewer,known);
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

    private static Motion movement(List<byte[]> packets,Seen previous,PreparedWorldPlay.PeerState target)throws IOException {
        var old=previous.state().motion();var now=target.motion();
        boolean grounded=now.physics().onGround();
        boolean ordinary=ordinary(now),wasOrdinary=ordinary(old);
        if(!ordinary||!wasOrdinary){
            if(ordinary!=wasOrdinary||changed(previous.state(),target))
                sync(packets,target,new PlayEntityPackets.LinearPosition(position(target)));
            return ordinary?Motion.start(target):null;
        }
        var sent=previous.motion()==null?Motion.start(previous.state()):previous.motion();
        int phase=(sent.phase()+1)%POSITION_INTERVAL;
        int elapsed=sent.elapsed()+1;
        if(sent.phase()%MOVE_INTERVAL!=0)
            return new Motion(sent.base(),sent.yaw(),sent.pitch(),sent.grounded(),phase,elapsed,sent.repairRuns());

        int repairRuns=sent.repairRuns()+1;
        byte yaw=yaw(target),pitch=pitch(target);
        boolean turned=yaw!=sent.yaw()||pitch!=sent.pitch();
        var from=sent.base();var to=now.position();
        double dx=to.x()-from.x(),dy=to.y()-from.y(),dz=to.z()-from.z();
        boolean sendPosition=dx*dx+dy*dy+dz*dz>=MOVE_EPSILON_SQUARED||sent.phase()==0;
        boolean repair=repairRuns>FULL_SYNC_DELAY||grounded!=sent.grounded();
        long x=relative(to.x(),from.x()),y=relative(to.y(),from.y()),z=relative(to.z(),from.z());
        if(repair||sendPosition&&(wide(x)||wide(y)||wide(z))){
            sync(packets,target,new PlayEntityPackets.SteppedPosition(
                    List.of(new PlayEntityPackets.AbsoluteStep(position(target),elapsed)),false));
            return new Motion(to,yaw,pitch,grounded,phase,0,repair?0:repairRuns);
        }
        var angles=new PlayEntityPackets.PackedAngles(yaw,pitch);
        if(sendPosition){
            var step=new PlayEntityPackets.TrackedDeltaStep(elapsed,new PlayEntityPackets.Offset((short)x,(short)y,(short)z));
            var delta=new PlayEntityPackets.SteppedDelta(false,List.of(step));
            packets.add(PlayEntityPackets.write(new PlayEntityPackets.Delta(target.entity(),grounded,delta,
                    turned?Optional.of(angles):Optional.empty())));
        }else if(turned)packets.add(PlayEntityPackets.write(new PlayEntityPackets.Rotation(target.entity(),grounded,angles)));
        if(yaw!=sent.yaw())packets.add(PlayEntityPackets.write(new PlayEntityPackets.Head(target.entity(),yaw)));
        return new Motion(sendPosition?to:from,yaw,pitch,grounded,phase,0,repairRuns);
    }

    private static void sync(List<byte[]> packets,PreparedWorldPlay.PeerState target,
                             PlayEntityPackets.PositionPath path)throws IOException {
        var now=target.motion();var angles=now.facing();
        packets.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(target.entity(),path,
                new PlayEntityPackets.Angles(angles.yaw(),angles.pitch(),angles.yaw()),now.physics().onGround())));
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
