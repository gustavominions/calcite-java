package calcite.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Fresh-world decoration dependencies from Calcite's three-by-three color order. */
public final class FeatureDependencyPlan {
    private static final int[] RANKS={0,7,8,1,6,5,2,3,4};
    private FeatureDependencyPlan() {}

    public static int rank(ChunkPos pos) {
        return RANKS[Math.floorMod(pos.x(),3)+3*Math.floorMod(pos.z(),3)];
    }

    /** All passes needed to finish the requested radius, ordered before their dependents. */
    public static List<ChunkPos> passes(ChunkPos center,int radius) {
        if(radius<0||radius>8) throw new IllegalArgumentException("decoration radius must be 0 through 8");
        return passes(List.of(center),radius);
    }

    /** Exactly the four distinct positions of a compact 2x2 requested cut. */
    static boolean compactSquare(List<ChunkPos> centers){
        if(centers.size()!=4||new HashSet<>(centers).size()!=4)return false;
        int minX=centers.stream().mapToInt(ChunkPos::x).min().orElseThrow(),maxX=centers.stream().mapToInt(ChunkPos::x).max().orElseThrow();
        int minZ=centers.stream().mapToInt(ChunkPos::z).min().orElseThrow(),maxZ=centers.stream().mapToInt(ChunkPos::z).max().orElseThrow();
        return (long)maxX-minX==1&&(long)maxZ-minZ==1;
    }

    /** The monotone lower-rank dependency closure distributes over union.
     * Beyond the existing one/two-center paths only a compact four-center
     * offline cut is admitted; no larger live task radius is created. */
    static List<ChunkPos> passes(List<ChunkPos> centers,int radius){
        if(radius<0||radius>8||centers.isEmpty()||centers.size()>2&&!compactSquare(centers))
            throw new IllegalArgumentException("invalid bounded fresh closure");
        var needed=new HashSet<ChunkPos>();
        var pending=new ArrayList<ChunkPos>();
        for(var center:centers)for(var pos:window(center,radius))if(needed.add(pos))pending.add(pos);
        for(int i=0;i<pending.size();i++) {
            var pos=pending.get(i);
            for(var neighbor:window(pos,2))
                if(rank(neighbor)<rank(pos)&&needed.add(neighbor)) pending.add(neighbor);
        }
        pending.sort(Comparator.comparingInt(FeatureDependencyPlan::rank)
                .thenComparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
        return List.copyOf(pending);
    }

    static List<ChunkPos> window(ChunkPos center,int radius) {
        var list=new ArrayList<ChunkPos>();
        for(int dz=-radius;dz<=radius;dz++) for(int dx=-radius;dx<=radius;dx++)
            list.add(new ChunkPos(Math.addExact(center.x(),dx),Math.addExact(center.z(),dz)));
        return List.copyOf(list);
    }

    public static Set<ChunkPos> terrainFor(List<ChunkPos> passes) {
        var terrain=new HashSet<ChunkPos>();
        for(var pass:passes) terrain.addAll(window(pass,1));
        return Set.copyOf(terrain);
    }
}
