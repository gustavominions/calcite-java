package calcite.world;

import java.util.*;

/** Differential check of radius-one translation, ordinary fallbacks, and exact order. */
public final class FeatureDependencyStencilTest {
    private static final Comparator<ChunkPos> XY=Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
    // The pre-stencil implementation: every request constructs its own graph.
    static List<ChunkPos> referencePasses(ChunkPos center,int radius) {
        if(radius<0||radius>8) throw new IllegalArgumentException("decoration radius must be 0 through 8");
        var needed=new HashSet<ChunkPos>();
        var pending=new ArrayList<ChunkPos>();
        for(var p:referenceWindow(center,radius)) if(needed.add(p)) pending.add(p);
        for(int i=0;i<pending.size();i++) {
            var p=pending.get(i);
            for(var neighbor:referenceWindow(p,2))
                if(FeatureDependencyPlan.rank(neighbor)<FeatureDependencyPlan.rank(p)&&needed.add(neighbor))pending.add(neighbor);
        }
        pending.sort(Comparator.comparingInt(FeatureDependencyPlan::rank).thenComparing(XY));
        return List.copyOf(pending);
    }
    private static List<ChunkPos> referenceWindow(ChunkPos center,int radius) {
        var out=new ArrayList<ChunkPos>();
        for(int z=-radius;z<=radius;z++)for(int x=-radius;x<=radius;x++)
            out.add(new ChunkPos(Math.addExact(center.x(),x),Math.addExact(center.z(),z)));
        return List.copyOf(out);
    }
    static List<ChunkPos> referenceTerrain(List<ChunkPos> passes) {
        var terrain=new HashSet<ChunkPos>();
        for(var p:passes)terrain.addAll(referenceWindow(p,1));
        var ordered=new ArrayList<>(Set.copyOf(terrain));
        ordered.sort(XY);
        return List.copyOf(ordered);
    }
    private static void check(boolean b,String failure) {if(!b)throw new AssertionError(failure);}
    private static <T> Object observed(java.util.function.Supplier<T> query) {
        try{return query.get();}
        catch(ArithmeticException|IllegalArgumentException expected){return expected.getClass();}
    }
    private static void compare(ChunkPos c,int radius) {
        Object a=observed(()->referencePasses(c,radius)),b=observed(()->FeatureDependencyPlan.passes(c,radius));
        check(a.equals(b),"pass order differs at "+c+" r="+radius);
        if(radius==1) {
            Object expected=observed(()->{var p=referencePasses(c,1);return new FeatureDependencyPlan.Cohort(p,referenceTerrain(p));});
            Object actual=observed(()->FeatureDependencyPlan.cohort(c));
            check(expected.equals(actual),"cohort order differs at "+c);
            if(actual instanceof FeatureDependencyPlan.Cohort plan){
                check(Set.copyOf(plan.terrain()).equals(FeatureDependencyPlan.terrainFor(plan.passes())),"terrain set mismatch");
            }
        }
    }
    public static void main(String[] args) {
        int total=0;
        // Every residue class, both negative and positive quadrants, and signed world border.
        for(int x0:new int[]{-1875000,-300,-3,0,3,300,1874997})
            for(int z0:new int[]{-1875000,-300,-3,0,3,300,1874997})
                for(int x=0;x<3;x++)for(int z=0;z<3;z++){
                    compare(new ChunkPos(x0+x,z0+z),1);total++;
                }
        // Verify the conservative integer overflow fallback, including probes rejected by rank.
        for(int d=0;d<=36;d++)for(int z:new int[]{Integer.MIN_VALUE+d,-1,0,1,Integer.MAX_VALUE-d})
            for(int x:new int[]{Integer.MIN_VALUE+d,Integer.MAX_VALUE-d}){compare(new ChunkPos(x,z),1);total++;}
        var random=new SplittableRandom(0x261);
        for(int radius=0;radius<=8;radius++)for(int i=0;i<40;i++){
            compare(new ChunkPos(random.nextInt(),random.nextInt()),radius);total++;
        }
        compare(new ChunkPos(0,0),-1);compare(new ChunkPos(0,0),9);total+=2;
        var a=FeatureDependencyPlan.cohort(new ChunkPos(0,0));
        try{a.passes().set(0,new ChunkPos(99,99));throw new AssertionError("mutable pass list");}catch(UnsupportedOperationException expected){}
        try{a.terrain().clear();throw new AssertionError("mutable terrain list");}catch(UnsupportedOperationException expected){}
        System.out.println("exact reference plans and exceptions: "+total+" cases, all nine residues");
    }
}
