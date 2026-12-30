package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayItemEntityPackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlaySoundPackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Pairs free-flying rockets and delivers their transient launch and burst events per viewer. */
final class LiveFireworkTracker {
    private final int type;
    private final Map<UUID,LiveFireworks.View> known=new HashMap<>();
    private long lastEvent=-1;
    LiveFireworkTracker(int type){this.type=type;}
    void reset(){known.clear();lastEvent=-1;}
    List<byte[]> refresh(List<LiveFireworks.View> rockets,List<LiveFireworks.Event> events,Vec3 viewer,
                         Predicate<ChunkPos> sent)throws IOException{
        return refresh(rockets,events,viewer,4,sent,c->true,id->0);
    }
    List<byte[]> pairStockLaunch(LiveFireworks.View shot,Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,
                                 Predicate<ChunkPos> listed,int owner,long currentEvent)throws IOException{
        if(!shot.nativeLaunch()||known.containsKey(shot.uuid())||!stockVisible(shot.position(),viewer,viewChunks,sent,listed))return List.of();
        var out=new ArrayList<byte[]>(4);pairNative(out,shot,owner);
        known.put(shot.uuid(),shot);if(lastEvent<0)lastEvent=currentEvent;return List.copyOf(out);
    }
    private boolean stockVisible(Vec3 p,Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,Predicate<ChunkPos> listed){
        double x=p.x()-viewer.x(),z=p.z()-viewer.z(),range=Math.min(4,Math.max(0,viewChunks))*16.;
        var col=ChunkPos.containing(p.x(),p.z());
        return x*x+z*z<=range*range&&sent.test(col)&&listed.test(col);
    }
    private void pairNative(List<byte[]> out,LiveFireworks.View r,int owner)throws IOException{
        out.add(PlayEntityPackets.write(new PlayEntityPackets.Bundle()));
        out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(r.entity(),r.uuid(),type,vec(r.position()),vec(r.velocity()),
                angle(r.pitch()),angle(r.yaw()),(byte)0,Math.max(0,owner))));
        out.add(PlayItemEntityPackets.metadata(r.entity(),r.stack()));
        out.add(PlayEntityPackets.write(new PlayEntityPackets.Bundle()));
    }
    List<byte[]> refresh(List<LiveFireworks.View> rockets,List<LiveFireworks.Event> events,Vec3 viewer,int viewChunks,
            Predicate<ChunkPos> sent,Predicate<ChunkPos> listed,java.util.function.ToIntFunction<UUID> ownerId)throws IOException{
        var out=new ArrayList<byte[]>();var visible=new HashMap<UUID,LiveFireworks.View>();
        for(var r:rockets){
            var p=r.position();if(r.nativeLaunch()?!stockVisible(p,viewer,viewChunks,sent,listed):!visible(p,viewer,sent,64))continue;
            visible.put(r.uuid(),r);var old=known.get(r.uuid());
            if(old==null){
                if(r.nativeLaunch())pairNative(out,r,r.owner()==null?0:ownerId.applyAsInt(r.owner()));
                else{
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(r.entity(),r.uuid(),type,vec(p),vec(r.velocity()),
                            angle(r.pitch()),angle(r.yaw()),(byte)0,0)));
                    out.add(PlayItemEntityPackets.metadata(r.entity(),r.stack()));
                    if(r.attached()!=null)out.add(attachment(r));
                }
            }else{
                if(!java.util.Objects.equals(old.attached(),r.attached()))out.add(attachment(r));
                if(!old.position().equals(p)||old.yaw()!=r.yaw()||old.pitch()!=r.pitch())
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(r.entity(),new PlayEntityPackets.LinearPosition(vec(p)),
                            new PlayEntityPackets.Angles(r.yaw(),r.pitch(),0),false)));
                if(!old.velocity().equals(r.velocity()))out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(r.entity(),false,vec(r.velocity()))));
            }
        }
        if(lastEvent>=0)for(var event:events)if(event.serial()>lastEvent){
            if(event.honey()){
                // Body.honey_fall_act emits an entity event, not a launch sound.
                // It belongs to viewers already tracking the entity, not to a
                // newly paired viewer (nor a late/reloaded rocket).
                if(visible(event.position(),viewer,sent,64)
                        &&known.values().stream().anyMatch(r->r.entity()==event.entity()))
                    out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(event.entity(),(byte)54)));
            }else if(event.stockSoundSeed()!=null){
                // Native level sound is one shared registered sound and
                // one seed, 3D radius48, not per-viewer entity-ID randomness.
                var p=event.position();double x=p.x()-viewer.x(),y=p.y()-viewer.y(),z=p.z()-viewer.z();
                if(x*x+y*y+z*z<48*48){
                    int id=calcite.wire.ScalarItemStacks.builtin().stockSoundId("minecraft:entity.firework_rocket.launch");
                    out.add(new PlaySoundPackets.At(new PlaySoundPackets.Registered(id),PlaySoundPackets.Source.AMBIENT,
                            PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),3,1,event.stockSoundSeed()).encode());
                }
            }else if(event.nativeRocket()&&event.burst()){
                // Native entity event is to the actual tracker audience,
                // not limited to the launch sound's smaller radius.
                boolean paired=known.values().stream().anyMatch(r->r.entity()==event.entity())
                        ||visible.values().stream().anyMatch(r->r.entity()==event.entity());
                if(paired)out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(event.entity(),(byte)17)));
            }else if(visible(event.position(),viewer,sent,48)){
                if(event.burst()){
                    boolean paired=known.values().stream().anyMatch(r->r.entity()==event.entity())
                            ||visible.values().stream().anyMatch(r->r.entity()==event.entity());
                    if(paired)out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(event.entity(),(byte)17)));
                }else{
                    var p=event.position();
                    out.add(new PlaySoundPackets.At(new PlaySoundPackets.Direct("minecraft:entity.firework_rocket.launch",java.util.Optional.empty()),
                            PlaySoundPackets.Source.AMBIENT,PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),3,1,event.entity()).encode());
                }
            }
        }
        for(var event:events)lastEvent=Math.max(lastEvent,event.serial());
        if(lastEvent<0)lastEvent=0;
        var removed=new ArrayList<Integer>();for(var old:known.values())if(!visible.containsKey(old.uuid()))removed.add(old.entity());
        if(!removed.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        known.clear();known.putAll(visible);return List.copyOf(out);
    }
    private static boolean visible(Vec3 p,Vec3 viewer,Predicate<ChunkPos> sent,double range){
        double x=p.x()-viewer.x(),z=p.z()-viewer.z();return x*x+z*z<=range*range&&sent.test(ChunkPos.containing(p.x(),p.z()));
    }
    private static PackedVelocity.Vec vec(Vec3 p){return new PackedVelocity.Vec(p.x(),p.y(),p.z());}
    private static byte[] attachment(LiveFireworks.View r)throws IOException {
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(r.entity(),List.of(new PlayEntityMetadata.Field(9,
                new PlayEntityMetadata.IntegerField(19,r.attached()==null?0:r.attached()+1)))));
    }
    private static byte angle(float n){return (byte)Math.floor(n*256.0/360.0);}
}
