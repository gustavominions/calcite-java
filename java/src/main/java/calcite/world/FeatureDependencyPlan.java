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

    private static final Comparator<ChunkPos> COORDINATES=Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
    // A descending rank chain has at most eight steps of two chunks. The
    // initial radius and every examined (even rejected) neighbor fit in this margin.
    private static final int EXACT_MARGIN=32;

    /** Caller-private absolute coordinates in the same canonical traversal order. */
    record Cohort(List<ChunkPos> passes,List<ChunkPos> terrain) {}

    private record Stencil(List<ChunkPos> passes,List<ChunkPos> terrain) {
        static Stencil at(int x,int z) {
            var center=new ChunkPos(x,z);
            var pass=genericPasses(center,1);
            var terrain=terrainFor(pass).stream().sorted(COORDINATES).toList();
            return new Stencil(relative(center,pass),relative(center,terrain));
        }
        private static List<ChunkPos> relative(ChunkPos center,List<ChunkPos> positions) {
            return positions.stream().map(p->new ChunkPos(p.x()-center.x(),p.z()-center.z())).toList();
        }
    }

    /** Generated once using the reference closure, not a hand-maintained table.
     * All nine classes are periodic under translation by a multiple of three. */
    private static final class Ordinary {
        static final List<Stencil> RADIUS_ONE=create();
        private static List<Stencil> create() {
            var plans=new ArrayList<Stencil>(9);
            for(int z=0;z<3;z++)for(int x=0;x<3;x++)plans.add(Stencil.at(x,z));
            return List.copyOf(plans);
        }
    }

    private static Stencil stencil(ChunkPos center) {
        int x=center.x(),z=center.z();
        if(x<Integer.MIN_VALUE+EXACT_MARGIN||x>Integer.MAX_VALUE-EXACT_MARGIN
                ||z<Integer.MIN_VALUE+EXACT_MARGIN||z>Integer.MAX_VALUE-EXACT_MARGIN)return null;
        return Ordinary.RADIUS_ONE.get(Math.floorMod(x,3)+3*Math.floorMod(z,3));
    }

    private static List<ChunkPos> translate(ChunkPos center,List<ChunkPos> relative) {
        var out=new ChunkPos[relative.size()];
        for(int i=0;i<out.length;i++) {
            var p=relative.get(i);
            out[i]=new ChunkPos(center.x()+p.x(),center.z()+p.z());
        }
        return List.of(out);
    }

    /** Stock cohorts always consume the terrain union sorted by X then Z. */
    static Cohort cohort(ChunkPos center) {
        var plan=stencil(center);
        if(plan==null) {
            var passes=genericPasses(center,1);
            return new Cohort(passes,terrainFor(passes).stream().sorted(COORDINATES).toList());
        }
        return new Cohort(translate(center,plan.passes()),translate(center,plan.terrain()));
    }

    public static int rank(ChunkPos pos) {
        return RANKS[Math.floorMod(pos.x(),3)+3*Math.floorMod(pos.z(),3)];
    }

    /** All passes needed to finish the requested radius, ordered before their dependents. */
    public static List<ChunkPos> passes(ChunkPos center,int radius) {
        if(radius<0||radius>8) throw new IllegalArgumentException("decoration radius must be 0 through 8");
        if(radius==1) {
            var plan=stencil(center);
            if(plan!=null)return translate(center,plan.passes());
        }
        return genericPasses(center,radius);
    }

    private static List<ChunkPos> genericPasses(ChunkPos center,int radius) {
        var needed=new HashSet<ChunkPos>();
        var pending=new ArrayList<ChunkPos>();
        for(var pos:window(center,radius)) if(needed.add(pos)) pending.add(pos);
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
