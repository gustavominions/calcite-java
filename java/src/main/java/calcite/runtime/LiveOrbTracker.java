package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketRegistry;
import calcite.wire.PacketWriter;
import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityPackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/** Per-viewer pairing for the dimension's shared experience residents. */
final class LiveOrbTracker {
    private final int type;
    private final Map<UUID,LiveExperienceOrbs.View> known=new HashMap<>();
    private long lastCollection;
    LiveOrbTracker(int type){this.type=type;}
    void reset(){known.clear();lastCollection=0;}
    List<byte[]> refresh(List<LiveExperienceOrbs.View> orbs,List<LiveExperienceOrbs.Pickup> collections,
                         Vec3 viewer,Predicate<ChunkPos> sent)throws IOException {
        var out=new ArrayList<byte[]>();var visible=new HashMap<UUID,LiveExperienceOrbs.View>();
        for(var event:collections)if(event.serial()>lastCollection){
            if(known.containsKey(event.uuid()))out.add(take(event.entity(),event.collector()));
            lastCollection=event.serial();
        }
        for(var orb:orbs){
            var p=orb.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
            if(dx*dx+dz*dz>96*96||!sent.test(ChunkPos.containing(p.x(),p.z())))continue;
            visible.put(orb.uuid(),orb);var old=known.get(orb.uuid());
            if(old==null){
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(orb.entity(),orb.uuid(),type,vec(p),
                        vec(orb.velocity()),(byte)0,angle(orb.yaw()),(byte)0,0)));
                out.add(value(orb));
            }else{
                if(!old.position().equals(p)||old.ground()!=orb.ground())
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(orb.entity(),
                            new PlayEntityPackets.LinearPosition(vec(p)),new PlayEntityPackets.Angles(orb.yaw(),0,0),orb.ground())));
                if(!old.velocity().equals(orb.velocity()))
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(orb.entity(),false,vec(orb.velocity()))));
                if(old.value()!=orb.value())out.add(value(orb));
            }
        }
        var removed=new ArrayList<Integer>();
        for(var old:known.values())if(!visible.containsKey(old.uuid()))removed.add(old.entity());
        if(!removed.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        known.clear();known.putAll(visible);return List.copyOf(out);
    }
    static byte[] take(int orb,int player){
        int id=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"take_item_entity");
        return new PacketWriter().varInt(id).varInt(orb).varInt(player).varInt(1).toByteArray();
    }
    private static byte[] value(LiveExperienceOrbs.View o)throws IOException{
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(o.entity(),List.of(
                new PlayEntityMetadata.Field(8,new PlayEntityMetadata.IntegerField(1,o.value())))));
    }
    private static PackedVelocity.Vec vec(Vec3 p){return new PackedVelocity.Vec(p.x(),p.y(),p.z());}
    private static byte angle(float n){return (byte)Math.floor(n*256/360);}
}
