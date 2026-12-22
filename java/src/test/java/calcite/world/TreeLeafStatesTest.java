package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

public final class TreeLeafStatesTest {
    public static void main(String[] args) throws Exception {
        int orderCases=0;
        for(boolean linked:new boolean[]{false,true}) {
            for(int span:new int[]{1,2,17,64,65,4095,4096,4097,Integer.MAX_VALUE}) {
                Set<FeatureRegion.Pos> points=linked?new LinkedHashSet<>():new HashSet<>();
                for(int n=0;n<256;n++) {
                    int y=n<2?(n==0?0:span-1):(n*31%29)%span;
                    points.add(new FeatureRegion.Pos(n,y,63-n));
                }
                checkOrder(points);
                points.add(new FeatureRegion.Pos(0,Integer.MIN_VALUE,0));
                points.add(new FeatureRegion.Pos(0,Integer.MAX_VALUE,0));
                checkOrder(points);
                orderCases+=2;
            }
        }
        checkOrder(Set.of());checkOrder(Set.of(new FeatureRegion.Pos(0,0,0)));
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)StandaloneSkip.missing("generated feature facts");
        var facts=FeatureFacts.open(Path.of(path));
        var keeps=Set.copyOf(facts.resolve("block","#minecraft:prevents_nearby_leaf_decay"));
        int leaves=0,supports=0,transitions=0;
        for(int state=0;state<37840;state++) {
            int expected=-1;
            if(keeps.contains(FeatureFacts.block(state))) {
                expected=0;supports++;
            } else if(facts.shape(state).equals("LeavesBlock")) {
                leaves++;
                for(int d=1;d<=7;d++) {
                    int target=FeatureFacts.property(state,"distance",Integer.toString(d));
                    if(target==state)expected=d;
                    if(target<0||facts.withLeafDistance(state,d)!=target)
                        throw new AssertionError("changed other leaf properties: "+state+" -> "+d);
                    transitions++;
                }
                if(expected<0)throw new AssertionError("missing distance: "+state);
            }
            if(facts.optionalLeafDistance(state)!=expected||facts.leafDistance(state)!=(expected<0?7:expected))
                throw new AssertionError("wrong distance: "+state);
        }
        if(leaves==0||supports==0)throw new AssertionError("missing stock trees");
        System.out.printf("%d order cases, 37840 states, %d leaves, %d supports, %d transitions%n",
                orderCases+2,leaves,supports,transitions);
    }

    private static void checkOrder(Set<FeatureRegion.Pos> points) {
        var expected=new ArrayList<>(points);
        expected.sort(Comparator.comparingInt(FeatureRegion.Pos::y));
        if(!expected.equals(TreeDecoration.byHeight(points)))throw new AssertionError("tree decorator order");
    }
}
