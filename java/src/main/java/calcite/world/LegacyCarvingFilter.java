package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** The old-generation carving filter for one target chunk, as in worldgen.blending. */
public final class LegacyCarvingFilter {
    /** Old vertical generation area from a chunk's blending_data. */
    public record OldArea(ChunkPos chunk,int minSection,int maxSection) {
        public OldArea {
            Objects.requireNonNull(chunk);
            if(minSection < -128 || maxSection > 127 || maxSection <= minSection)
                throw new IllegalArgumentException("invalid old generation section range");
        }

        /** Read the section range from a normalized blending_data compound. */
        public static OldArea read(ChunkPos chunk,CompoundTag blending) {
            if(!(blending.children().get("min_section") instanceof IntTag min)
                    ||!(blending.children().get("max_section") instanceof IntTag max))
                throw new IllegalArgumentException("missing old generation section range");
            return new OldArea(chunk,min.value(),max.value());
        }
    }

    private record Box(double x,double z,double centerY,double radiusY) {}
    private static final class Shift {
        static final TerrainNoise NOISE=TerrainNoise.normal(TerrainNoise.RandomKind.XOROSHIRO,42L,
                new TerrainNoise.NormalParameters(1.0,-3,4,TerrainNoise.Normalization.LEGACY,
                        List.of(1.0,1.0,1.0,0.0)),false);
    }

    private final ChunkPos target;
    private final List<Box> boxes;

    private LegacyCarvingFilter(ChunkPos target,List<Box> boxes) {
        this.target=target;
        this.boxes=List.copyOf(boxes);
    }

    /** Collect the target and its eight immediate neighbors, in the blender's direction order. */
    public static LegacyCarvingFilter around(ChunkPos target,Collection<OldArea> oldAreas) {
        Objects.requireNonNull(target);
        var areas=new java.util.HashMap<ChunkPos,OldArea>();
        for(var area:oldAreas) if(areas.putIfAbsent(area.chunk(),area)!=null)
            throw new IllegalArgumentException("duplicate old generation area");
        int[] dx={0,0,1,1,1,0,-1,-1,-1};
        int[] dz={0,-1,-1,0,1,1,1,0,-1};
        var boxes=new ArrayList<Box>();
        for(int i=0;i<dx.length;i++) {
            var area=areas.get(new ChunkPos(target.x()+dx[i],target.z()+dz[i]));
            if(area==null) continue;
            double radius=(area.maxSection()-area.minSection())*8.0;
            boxes.add(new Box(dx[i]*16.0,dz[i]*16.0,area.minSection()*16.0+radius,radius));
        }
        return new LegacyCarvingFilter(target,boxes);
    }

    /** Build the filter from saved documents, ignoring chunks without blending_data. */
    public static LegacyCarvingFilter fromDocuments(ChunkPos target,Collection<ChunkNbtDocument> documents) {
        var areas=new ArrayList<OldArea>();
        for(var document:documents) {
            var tag=document.tag().children().get("blending_data");
            if(tag instanceof CompoundTag blending) areas.add(OldArea.read(document.position(),blending));
        }
        return around(target,areas);
    }

    void requireTarget(int x,int z) {
        if(target.x()!=x||target.z()!=z) throw new IllegalArgumentException("carving filter belongs to another chunk");
    }

    /** Coordinates are local to the target chunk, including the world-height Y. */
    public boolean carves(int x,int y,int z) {
        if(boxes.isEmpty()) return true;
        var shift=Shift.NOISE;
        double sx=x+0.5+(double)(shift.sample(x,y,z)*4.0f);
        double sy=y+0.5+(double)(shift.sample(y,z,x)*4.0f);
        double sz=z+0.5+(double)(shift.sample(z,x,y)*4.0f);
        for(var box:boxes) {
            double dx=Math.max(0.0,Math.abs(sx-8.0-box.x())-8.0);
            double dy=Math.max(0.0,Math.abs(sy-box.centerY())-box.radiusY());
            double dz=Math.max(0.0,Math.abs(sz-8.0-box.z())-8.0);
            if(Math.sqrt(dx*dx+dy*dy+dz*dz)<4.0) return true;
        }
        return false;
    }
}
