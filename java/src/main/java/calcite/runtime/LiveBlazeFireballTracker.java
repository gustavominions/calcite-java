package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityPackets;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import calcite.world.ChunkPos;

/** Per-viewer pairing and movement of small fireballs. */
final class LiveBlazeFireballTracker {
    private final Map<UUID,LiveBlazeFireballs.View> known=new HashMap<>();
    private long lastShot=-1;
    void reset(){known.clear();lastShot=-1;}
    List<byte[]> refresh(List<LiveBlazeFireballs.View> balls,List<LiveBlazeFireballs.Shot> shots,
                         Vec3 viewer,Predicate<ChunkPos> sent)throws IOException{
        var out=new ArrayList<byte[]>();var visible=new HashMap<UUID,LiveBlazeFireballs.View>();
        for(var ball:balls){
            var p=ball.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
            if(dx*dx+dz*dz>64*64||!sent.test(ChunkPos.containing(p.x(),p.z())))continue;
            visible.put(ball.uuid(),ball);var old=known.get(ball.uuid());
            if(old==null){
                int type=StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:small_fireball");
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(ball.entity(),ball.uuid(),type,
                        vec(p),vec(ball.velocity()),angle(ball.pitch()),angle(ball.yaw()),(byte)0,0)));
                if(ball.onFire())out.add(fireFlag(ball.entity(),true));
            }else{
                if(!old.position().equals(p)||old.yaw()!=ball.yaw()||old.pitch()!=ball.pitch())
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(ball.entity(),
                            new PlayEntityPackets.LinearPosition(vec(p)),
                            new PlayEntityPackets.Angles(ball.yaw(),ball.pitch(),0),false)));
                if(!old.velocity().equals(ball.velocity()))
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(ball.entity(),false,vec(ball.velocity()))));
                if(old.onFire()!=ball.onFire())out.add(fireFlag(ball.entity(),ball.onFire()));
            }
        }
        for(var shot:shots){
            if(lastShot>=0&&shot.serial()>lastShot){
                var p=shot.position();double x=p.x()-viewer.x(),y=p.y()-viewer.y(),z=p.z()-viewer.z();
                if(x*x+y*y+z*z<16*16)out.add(shot.sound());
            }
            lastShot=Math.max(lastShot,shot.serial());
        }
        if(lastShot<0)lastShot=0;
        var removed=new ArrayList<Integer>();
        for(var old:known.values())if(!visible.containsKey(old.uuid()))removed.add(old.entity());
        if(!removed.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        known.clear();known.putAll(visible);return List.copyOf(out);
    }
    private static byte[] fireFlag(int entity,boolean burning)throws IOException{
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,List.of(
                new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)(burning?1:0))))));
    }
    private static PackedVelocity.Vec vec(Vec3 p){return new PackedVelocity.Vec(p.x(),p.y(),p.z());}
    private static byte angle(float n){return (byte)Math.floor(n*256/360);}
}
