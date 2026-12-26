package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.wire.PlayEntityPackets;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;

/** Passive fixed-frame tracker: immutable pairing, sent/listed chunk admission and retirement. */
final class FixedFrameTracker {
    private final Thread owner=Thread.currentThread();
    private final LinkedHashMap<UUID,Integer> known=new LinkedHashMap<>();
    private List<LiveItemEntities.FrameColumn> lastColumns=List.of();
    private double lastX=Double.NaN,lastZ=Double.NaN,lastRange=Double.NaN;
    private long scans;
    long scans(){check();return scans;}
    List<byte[]> refresh(LiveItemEntities items,Vec3 viewer,int viewChunks,Predicate<ChunkPos> sent,
                         Predicate<ChunkPos> listed)throws IOException{
        check();
        double range=Math.min(10,Math.max(0,viewChunks))*16.0;
        var columns=items.fixedFrameColumns(viewer,range,sent,listed);
        // The per-column immutable frame identities are the actual visibility
        // witness. For idle peers, do not scan thousands of fixed frames
        // again just because another world turn elapsed.
        if(lastX==viewer.x()&&lastZ==viewer.z()&&lastRange==range&&lastColumns.equals(columns))return List.of();
        lastX=viewer.x();lastZ=viewer.z();lastRange=range;lastColumns=columns;scans++;
        double limit=range*range;var visible=new ArrayList<FixedFramePresentation.View>();
        for(var column:columns)for(var frame:column.views()){
            double dx=frame.position().x()-viewer.x(),dz=frame.position().z()-viewer.z();
            if(dx*dx+dz*dz<=limit)visible.add(frame);
        }
        var next=new LinkedHashMap<UUID,Integer>();
        for(var frame:visible)next.put(frame.uuid(),frame.entity());
        var out=new ArrayList<byte[]>();
        var retired=new ArrayList<Integer>();
        known.forEach((uuid,id)->{if(!Objects.equals(next.get(uuid),id))retired.add(id);});
        if(!retired.isEmpty())out.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(retired)));
        for(var frame:visible)if(!Objects.equals(known.get(frame.uuid()),frame.entity()))out.addAll(frame.pairing());
        known.clear();known.putAll(next);
        return List.copyOf(out);
    }
    void reset(){check();known.clear();lastColumns=List.of();lastX=lastZ=lastRange=Double.NaN;}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("frame tracker owner");}
}
