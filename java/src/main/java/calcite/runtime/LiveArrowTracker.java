package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PackedVelocity;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityPackets;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Per-viewer native embedded arrow pairing and periodic PosRot, on the existing stock peer cut. */
final class LiveArrowTracker {
    private static final int TYPE=StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:arrow");
    private static final PackedVelocity.Vec ZERO=new PackedVelocity.Vec(0,0,0);
    private final Thread owner=Thread.currentThread();
    private final LinkedHashMap<UUID,LiveEmbeddedArrows.Presentation> known=new LinkedHashMap<>();
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("arrow tracker owner");}
    void reset(){check();known.clear();}
    List<byte[]> refresh(LiveItemEntities items,Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,
                         Predicate<ChunkPos> listed,ToIntFunction<UUID> ownerId)throws IOException{
        check();
        double range=Math.min(4,Math.max(0,viewChunks))*16.;
        var next=new LinkedHashMap<UUID,LiveEmbeddedArrows.Presentation>();
        for(var arrow:items.embeddedArrowPresentations(viewer,range,sent,listed))
            next.put(arrow.uuid(),arrow);
        var out=new ArrayList<byte[]>();var removed=new ArrayList<Integer>();
        known.forEach((uuid,old)->{
            var fresh=next.get(uuid);
            if(fresh==null||fresh.entity()!=old.entity())removed.add(old.entity());
        });
        if(!removed.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(removed)));
        for(var arrow:next.values()){
            var old=known.get(arrow.uuid());
            if(old==null||old.entity()!=arrow.entity()){
                var p=arrow.position();int data=arrow.owner()==null?0:Math.max(0,ownerId.applyAsInt(arrow.owner()));
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Bundle()));
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Spawn(arrow.entity(),arrow.uuid(),TYPE,
                        new PackedVelocity.Vec(p.x(),p.y(),p.z()),ZERO,arrow.pitch(),arrow.yaw(),(byte)0,data)));
                // All other Entity/AbstractArrow/Arrow fields are native defaults
                // in the admitted canonical saved row; shake belongs to NBT.
                out.add(PlayEntityMetadata.write(new PlayEntityMetadata.Update(arrow.entity(),
                        List.of(new PlayEntityMetadata.Field(10,new PlayEntityMetadata.Flag(true))))));
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Bundle()));
            }else if(old.updates()!=arrow.updates()){
                out.add(PlayEntityPackets.write(new PlayEntityPackets.Delta(arrow.entity(),false,
                        new PlayEntityPackets.LinearDelta(new PlayEntityPackets.Offset((short)0,(short)0,(short)0)),
                        Optional.of(new PlayEntityPackets.PackedAngles(arrow.yaw(),arrow.pitch())))));
            }
        }
        known.clear();known.putAll(next);return List.copyOf(out);
    }
}
