package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayItemEntityPackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/** One viewer's item entity pairings. A fresh viewer starts with an empty set. */
public final class LiveItemTracker {
    private final Thread owner = Thread.currentThread();
    private final int type;
    private final double range;
    private final Map<UUID,LiveItemEntities.View> known = new HashMap<>();
    private long lastPickup;
    public LiveItemTracker(int itemEntityType,double range) {
        if(itemEntityType<0||!Double.isFinite(range)||range<=0)throw new IllegalArgumentException("invalid item tracker");
        type=itemEntityType; this.range=range;
    }
    /** Called after the world entity turn, with the viewer's actual sent chunks. */
    public List<byte[]> refresh(List<LiveItemEntities.View> items,Vec3 viewer,Predicate<ChunkPos> sent) throws IOException {
        return refresh(items,List.of(),viewer,sent);
    }

    List<byte[]> refresh(List<LiveItemEntities.View> items,List<LiveItemEntities.Pickup> pickups,
            Vec3 viewer,Predicate<ChunkPos> sent)throws IOException{
        return refresh(items,pickups,viewer,sent,Map.of());
    }

    List<byte[]> refresh(List<LiveItemEntities.View> items,List<LiveItemEntities.Pickup> pickups,
            Vec3 viewer,Predicate<ChunkPos> sent,Map<Long,List<byte[]>> ownMenuChanges)throws IOException{
        return refresh(items,pickups,viewer,sent,ownMenuChanges,false);
    }

    List<byte[]> refresh(LiveItemEntities items,Vec3 viewer,Predicate<ChunkPos> sent,
            Map<Long,List<byte[]>> ownMenuChanges)throws IOException{
        check();
        return refresh(items.visibleViews(viewer,range,sent),items.pickups(),viewer,sent,ownMenuChanges,true);
    }

    /** Native new ItemEntity pairings immediately after one accepted
     * mooshroom conversion. Ordinary periodic pairing is unchanged. */
    List<byte[]> pairMooshroomDrop(LiveItemEntities owner,LiveItemEntities.MooshroomPublication receipt,int index,
            Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,Predicate<ChunkPos> listed)throws IOException{
        check();
        if(!owner.currentMooshroomPublication(receipt)||index<0||index>=receipt.drops().size())return List.of();
        var item=receipt.drops().get(index);var p=item.position();double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
        double reach=Math.min(range,Math.max(0,viewChunks)*16D);var col=ChunkPos.containing(p.x(),p.z());
        if(known.containsKey(item.uuid())||dx*dx+dz*dz>reach*reach||!sent.test(col)||!listed.test(col))return List.of();
        var bundle=PlayEntityPackets.write(new PlayEntityPackets.Bundle());
        var packets=List.of(bundle,PlayEntityPackets.write(new PlayEntityPackets.Spawn(item.entity(),item.uuid(),type,
                vec(p),vec(item.velocity()),(byte)0,(byte)Math.floor(item.yaw()*256F/360F),(byte)0,0)),
                PlayItemEntityPackets.metadata(item.entity(),item.trackedStack(),item.noGravity()),bundle);
        known.put(item.uuid(),item);return packets;
    }
    private List<byte[]> refresh(List<LiveItemEntities.View> items,List<LiveItemEntities.Pickup> pickups,
            Vec3 viewer,Predicate<ChunkPos> sent,Map<Long,List<byte[]>> ownMenuChanges,boolean filtered)throws IOException{
        check();
        var out=new ArrayList<byte[]>();
        var visible=new HashMap<UUID,LiveItemEntities.View>();
        for(var pickup:pickups)if(pickup.serial()>lastPickup){
            var old=known.get(pickup.uuid());
            boolean seen=old!=null&&old.entity()==pickup.entity();
            if(seen)out.add(PlayItemEntityPackets.writeTake(new PlayItemEntityPackets.Take(
                    pickup.entity(),pickup.collector(),pickup.amount())));
            var changes=ownMenuChanges.get(pickup.serial());
            if(changes!=null){
                out.addAll(changes);
                if(seen){
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(pickup.entity()))));
                    known.remove(pickup.uuid());
                }
            }
            lastPickup=pickup.serial();
        }
        for(var item:items){
            var p=item.position();
            double dx=p.x()-viewer.x(),dy=p.y()-viewer.y(),dz=p.z()-viewer.z();
            if(!filtered&&(dx*dx+dz*dz>range*range||!sent.test(ChunkPos.containing(p.x(),p.z()))))continue;
            visible.put(item.uuid(),item);
            var old=known.get(item.uuid());
            if(old==null){
                byte yaw=angle(item.yaw());
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(item.entity(),item.uuid(),type,
                        vec(p),vec(item.velocity()),(byte)0,yaw,yaw,0)));
                out.add(PlayItemEntityPackets.metadata(item.entity(),item.trackedStack(),item.noGravity()));
            }else{
                if(old.honeyLandings()!=item.honeyLandings())out.add(calcite.wire.PlayJoinBootstrap.writeEntityEvent(
                        new calcite.wire.PlayJoinBootstrap.EntityEvent(item.entity(),(byte)54)));
                if(!old.position().equals(p)||old.onGround()!=item.onGround()||old.yaw()!=item.yaw())
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Sync(item.entity(),
                            new PlayEntityPackets.LinearPosition(vec(p)),
                            new PlayEntityPackets.Angles(item.yaw(),0,item.yaw()),item.onGround())));
                if(!old.velocity().equals(item.velocity()))
                    out.add(PlayEntityPackets.write(new PlayEntityPackets.Velocity(item.entity(),false,vec(item.velocity()))));
                if(old.stackRevision()!=item.stackRevision()||!Objects.equals(old.trackedStack(),item.trackedStack()))
                    out.add(PlayItemEntityPackets.metadata(item.entity(),item.trackedStack()));
            }
        }
        var removed=new ArrayList<Integer>();
        for(var old:known.values())if(!visible.containsKey(old.uuid()))removed.add(old.entity());
        if(!removed.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        known.clear();known.putAll(visible);
        return List.copyOf(out);
    }
    public void reset(){check();known.clear();lastPickup=0;}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("item tracker owner");}
    private static PackedVelocity.Vec vec(Vec3 v){return new PackedVelocity.Vec(v.x(),v.y(),v.z());}
    private static byte angle(float n){return (byte)Math.floor(n*256.0/360.0);}
}
