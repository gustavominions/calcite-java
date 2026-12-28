package calcite.world;

// Port of Calcite storage.chunk.HeldStart/StructureIndex and render.world.structures_of (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SavedSceneRenderer.Cuboid;
import calcite.wire.NbtCodec.*;
import java.math.BigInteger;
import java.util.*;

/** Raw saved structure geometry for pictures, not the live stock spawn/loot index.
 * Includes custom saved start keys and uses actual persisted piece boxes only. */
final class SceneStructureIndex {
    record Start(String id,Cuboid whole,List<Cuboid> pieces){
        Start {pieces=List.copyOf(pieces);}
    }
    record Reference(String id,ChunkPos owner){}
    record Index(List<Start> starts,List<Reference> refs){
        Index {starts=List.copyOf(starts);refs=List.copyOf(refs);}
    }
    static final Index EMPTY=new Index(List.of(),List.of());
    private SceneStructureIndex(){}
    static Index read(ChunkPos pos,Tag saved){
        if(!(saved instanceof CompoundTag root))return EMPTY;
        var starts=new ArrayList<Start>();var refs=new ArrayList<Reference>();
        if(root.children().get("starts") instanceof CompoundTag held){
            for(var entry:held.children().entrySet()){
                if(!(entry.getValue() instanceof CompoundTag start)||!(start.children().get("Children") instanceof ListTag children))continue;
                Cuboid whole=null;var pieces=new ArrayList<Cuboid>();
                for(Tag child:children.elements()){
                    if(!(child instanceof CompoundTag piece))continue;
                    int[] b=ChunkSidecarNbt.fixedInts(piece.children().get("BB"),6).numbers();
                    if(b==null)continue;
                    var box=new Cuboid(Math.min(b[0],b[3]),Math.min(b[1],b[4]),Math.min(b[2],b[5]),
                            Math.max(b[0],b[3]),Math.max(b[1],b[4]),Math.max(b[2],b[5]));
                    pieces.add(box);whole=whole==null?box:whole.with(box);
                }
                if(whole!=null)starts.add(new Start(entry.getKey(),whole,pieces));
            }
        }
        if(root.children().get("References") instanceof CompoundTag held){
            for(var entry:held.children().entrySet())if(entry.getValue() instanceof LongArrayTag keys)for(long key:keys.value()){
                var owner=ChunkPos.unpack(key);
                if(!owner.equals(pos)&&Math.abs((long)owner.x()-pos.x())<=8&&Math.abs((long)owner.z()-pos.z())<=8)
                    refs.add(new Reference(entry.getKey(),owner));
            }
        }
        return new Index(starts,refs);
    }
    /** Native render.scene's elsewhere.pop: newest encountered region first,
     * then its last owner, then earlier owners in original order. Grouping
     * by last encounter avoids a repeated scan of the remaining coordinates. */
    static List<ChunkPos> outsideOrder(Collection<ChunkPos> encounter){
        var regions=new LinkedHashMap<ChunkPos,ArrayList<ChunkPos>>();
        for(var pos:new LinkedHashSet<>(encounter)){
            var region=new ChunkPos(pos.regionX(),pos.regionZ());
            var group=regions.remove(region);
            if(group==null)group=new ArrayList<>();
            group.add(pos);regions.put(region,group);
        }
        var ordered=new ArrayList<ChunkPos>(encounter.size());
        for(var group:regions.sequencedValues().reversed()){
            ordered.add(group.getLast());
            for(int i=0;i<group.size()-1;i++)ordered.add(group.get(i));
        }
        return List.copyOf(ordered);
    }
    /** Native found(...).pop observes each region's asked positions in
     * reverse while regions themselves retain north/west ordering. */
    static List<ChunkPos> referencedOutside(List<ChunkPos> drawing,Map<ChunkPos,List<Reference>> refs){
        var inside=new HashSet<>(drawing);var reached=new HashSet<Reference>();
        var encounter=new LinkedHashSet<ChunkPos>();
        for(int from=0;from<drawing.size();){
            var first=drawing.get(from);int end=from+1;
            while(end<drawing.size()&&drawing.get(end).regionX()==first.regionX()
                    &&drawing.get(end).regionZ()==first.regionZ())end++;
            for(int i=end-1;i>=from;i--)for(var ref:refs.getOrDefault(drawing.get(i),List.of()))
                if(reached.add(ref)&&!inside.contains(ref.owner()))encounter.add(ref.owner());
            from=end;
        }
        return outsideOrder(encounter);
    }
    static List<Start> reaching(Index index,ChunkPos owner,Set<Reference> reached){
        return index.starts.stream().filter(s->reached.contains(new Reference(s.id,owner))).toList();
    }
    static final class Search {
        private final String id;
        private final SavedMapRenderer.Area area;
        private final Set<String> ids=new TreeSet<>();
        private Start nearest;
        private BigInteger least;
        Search(String id,SavedMapRenderer.Area area){this.id=id;this.area=area;}
        void look(List<Start> starts){
            for(var start:starts){
                ids.add(start.id);
                if(!start.id.equals(id))continue;
                // Twice the distance of the bounding-box and area's centers. Keep
                // exact integer ordering even for abnormal saved coordinate values.
                var b=start.whole;
                var dx=BigInteger.valueOf((long)b.x1()+b.x2()-area.x1()-area.x2());
                var dz=BigInteger.valueOf((long)b.z1()+b.z2()-area.z1()-area.z2());
                var distance=dx.multiply(dx).add(dz.multiply(dz));
                if(least==null||distance.compareTo(least)<0){nearest=start;least=distance;}
            }
        }
        SavedSceneRenderer.Selection result(){return new SavedSceneRenderer.Selection(id,nearest==null?null:nearest.whole,List.copyOf(ids));}
    }
}
