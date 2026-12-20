package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayItemEntityPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlaySoundPackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

/** Per-viewer pairing and impact particles for the dimension's snowballs. */
final class LiveSnowballTracker {
    private final int type;
    private final Map<UUID,LiveSnowballs.View> known=new HashMap<>();
    private long lastBurst=-1;
    LiveSnowballTracker(int type){this.type=type;}
    void reset(){known.clear();lastBurst=-1;}
    List<byte[]> refresh(List<LiveSnowballs.View> balls,List<LiveSnowballs.Burst> bursts,Vec3 viewer,
                         Predicate<ChunkPos> sent)throws IOException{
        var out=new ArrayList<byte[]>();var visible=new HashMap<UUID,LiveSnowballs.View>();
        for(var ball:balls){
            var p=ball.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
            if(dx*dx+dz*dz>64*64||!sent.test(ChunkPos.containing(p.x(),p.z())))continue;
            visible.put(ball.uuid(),ball);var old=known.get(ball.uuid());
            if(old==null){
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(ball.entity(),ball.uuid(),type,
                        vec(p),vec(ball.velocity()),angle(ball.pitch()),angle(ball.yaw()),(byte)0,0)));
                out.add(PlayItemEntityPackets.metadata(ball.entity(),ball.stack(),ball.noGravity()));
            }else{
                if(!old.position().equals(p)||old.yaw()!=ball.yaw()||old.pitch()!=ball.pitch())
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(ball.entity(),
                            new PlayEntityPackets.LinearPosition(vec(p)),new PlayEntityPackets.Angles(ball.yaw(),ball.pitch(),0),false)));
                if(!old.velocity().equals(ball.velocity()))
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(ball.entity(),false,vec(ball.velocity()))));
            }
        }
        for(var burst:bursts){
            if(lastBurst>=0&&burst.serial()>lastBurst){
                if(burst.impact()&&known.values().stream().anyMatch(b->b.entity()==burst.entity()))
                    out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(burst.entity(),(byte)3)));
                else if(!burst.impact()){
                    var p=burst.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
                    if(dx*dx+dz*dz<=16*16)out.add(new PlaySoundPackets.At(
                            new PlaySoundPackets.Direct("minecraft:entity.snowball.throw",Optional.empty()),
                            PlaySoundPackets.Source.PLAYERS,PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),
                            .5f,burst.pitch(),burst.serial()).encode());
                }
            }
            lastBurst=Math.max(lastBurst,burst.serial());
        }
        if(lastBurst<0)lastBurst=0;
        var removed=new ArrayList<Integer>();
        for(var old:known.values())if(!visible.containsKey(old.uuid()))removed.add(old.entity());
        if(!removed.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        known.clear();known.putAll(visible);return List.copyOf(out);
    }
    private static PackedVelocity.Vec vec(Vec3 p){return new PackedVelocity.Vec(p.x(),p.y(),p.z());}
    private static byte angle(float n){return (byte)Math.floor(n*256/360);}
}
