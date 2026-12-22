package calcite.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/** Nonempty starts in 16x16-chunk cells, ordered like the original x-then-z scan. */
final class StructureStartIndex {
    record Hit(ChunkPos key,StructureStarts.Start start,int adaptation,StructureStarts.Box bounds) {}
    private final Map<ChunkPos,Map<ChunkPos,List<Hit>>> cells=new HashMap<>();
    private final ToIntFunction<String> adaptations;
    StructureStartIndex(ToIntFunction<String> adaptations) { this.adaptations=adaptations; }

    void put(ChunkPos pos,List<StructureStarts.Start> starts) {
        var cell=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var entries=new ArrayList<Hit>(starts.size());
        for(var s:starts) {
            StructureStarts.Box box=null;
            for(var piece:s.pieces())box=StructureBeardifier.enclose(box,piece.box());
            if(box!=null)entries.add(new Hit(pos,s,adaptations.applyAsInt(s.id()),box));
        }
        if(entries.isEmpty()) {
            var bucket=cells.get(cell);
            if(bucket!=null&&bucket.remove(pos)!=null&&bucket.isEmpty())cells.remove(cell);
        } else cells.computeIfAbsent(cell,k->new HashMap<>()).put(pos,List.copyOf(entries));
    }

    List<Hit> intersecting(int cx,int cz) {
        var candidates=new ArrayList<List<Hit>>();
        for(int x=(cx-8)>>4;x<=(cx+8)>>4;x++)for(int z=(cz-8)>>4;z<=(cz+8)>>4;z++) {
            var bucket=cells.get(new ChunkPos(x,z));
            if(bucket==null)continue;
            bucket.forEach((k,v)->{
                if(k.x()>=cx-8&&k.x()<=cx+8&&k.z()>=cz-8&&k.z()<=cz+8)candidates.add(v);
            });
        }
        candidates.sort(Comparator.<List<Hit>>comparingInt(v->v.getFirst().key.x())
                .thenComparingInt(v->v.getFirst().key.z()));
        var hits=new ArrayList<Hit>();
        for(var group:candidates)for(var entry:group) {
            if(StructureReferences.touches(entry.bounds,cx<<4,cz<<4,entry.adaptation==0?0:12))hits.add(entry);
        }
        return hits;
    }
}
