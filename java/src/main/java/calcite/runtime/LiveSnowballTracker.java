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
        return refresh(balls,bursts,viewer,4,sent,ignored->true,ignored->0);
    }
    List<byte[]> pairStockLaunch(LiveSnowballs.View ball,Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,
                                 Predicate<ChunkPos> listed,int owner,long currentBurst)throws IOException{
        if(!ball.nativeLaunch()||known.containsKey(ball.uuid())||!stockVisible(ball,viewer,viewChunks,sent,listed))return List.of();
        var out=new ArrayList<byte[]>(4);pairNative(out,ball,owner);
        known.put(ball.uuid(),ball);
        // First immediate pairing precedes the regular refresh. Retain a same-turn impact
        // without replaying historical bursts a formerly unpaired viewer never saw.
        if(lastBurst<0)lastBurst=currentBurst;
        return List.copyOf(out);
    }
    private static boolean stockVisible(LiveSnowballs.View ball,Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,Predicate<ChunkPos> listed){
        var p=ball.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z(),range=Math.min(4,Math.max(0,viewChunks))*16.;
        var col=ChunkPos.containing(p.x(),p.z());
        return dx*dx+dz*dz<=range*range&&sent.test(col)&&listed.test(col);
    }
    private void pairNative(List<byte[]> out,LiveSnowballs.View ball,int owner)throws IOException{
        out.add(PlayEntityPackets.write(new PlayEntityPackets.Bundle()));
        out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(ball.entity(),ball.uuid(),type,vec(ball.position()),vec(ball.velocity()),
                angle(ball.pitch()),angle(ball.yaw()),(byte)0,Math.max(0,owner))));
        out.add(PlayItemEntityPackets.metadata(ball.entity(),ball.stack(),ball.noGravity(),ball.frozenTicks()));
        out.add(PlayEntityPackets.write(new PlayEntityPackets.Bundle()));
    }
    List<byte[]> refresh(List<LiveSnowballs.View> balls,List<LiveSnowballs.Burst> bursts,Vec3 viewer,int viewChunks,
                         Predicate<ChunkPos> sent,Predicate<ChunkPos> listed,java.util.function.ToIntFunction<UUID> ownerId)throws IOException{
        var out=new ArrayList<byte[]>();var visible=new HashMap<UUID,LiveSnowballs.View>();
        for(var ball:balls){
            var p=ball.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
            if(ball.nativeLaunch()? !stockVisible(ball,viewer,viewChunks,sent,listed):
                    dx*dx+dz*dz>64*64||!sent.test(ChunkPos.containing(p.x(),p.z())))continue;
            visible.put(ball.uuid(),ball);var old=known.get(ball.uuid());
            if(old==null){
                if(ball.nativeLaunch())pairNative(out,ball,ball.owner()==null?0:ownerId.applyAsInt(ball.owner()));
                else{
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(ball.entity(),ball.uuid(),type,
                            vec(p),vec(ball.velocity()),angle(ball.pitch()),angle(ball.yaw()),(byte)0,0)));
                    out.add(PlayItemEntityPackets.metadata(ball.entity(),ball.stack(),ball.noGravity(),ball.frozenTicks()));
                }
            }else{
                if(!old.position().equals(p)||old.yaw()!=ball.yaw()||old.pitch()!=ball.pitch())
                    out.add(PlayEntityPackets.writeLinearSync(ball.entity(),p.x(),p.y(),p.z(),ball.yaw(),ball.pitch(),0,false));
                var v=ball.velocity();
                if(!old.velocity().equals(v))
                    out.add(PlayEntityPackets.writeMotion(ball.entity(),false,v.x(),v.y(),v.z()));
            }
        }
        // Many simultaneous impacts used to rescan every known projectile for each event.
        // Build the ID view only after several impact queries, keeping the previous UUID map's
        // iteration order unchanged for remove packets and retaining the cheap single-hit path.
        Set<Integer> knownIds=null;
        int impactQueries=0;
        for(var burst:bursts){
            if(lastBurst>=0&&burst.serial()>lastBurst){
                if(burst.impact()&&known.size()>32&&++impactQueries==4){
                    knownIds=HashSet.newHashSet(known.size());
                    for(var old:known.values())knownIds.add(old.entity());
                }
                if(burst.impact()&&(knownIds==null?knows(burst.entity()):knownIds.contains(burst.entity())))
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
    private boolean knows(int entity){
        for(var old:known.values())if(old.entity()==entity)return true;
        return false;
    }
    private static PackedVelocity.Vec vec(Vec3 p){return new PackedVelocity.Vec(p.x(),p.y(),p.z());}
    private static byte angle(float n){return (byte)Math.floor(n*256/360);}
}
