package calcite.world;

import java.nio.file.Path;
import java.util.Set;

/** Checks the cached leaf predicate against the original state inspection. */
public final class LeafDistanceTableTest {
    public static void main(String[] args) throws Exception {
        var facts=FeatureFacts.open(Path.of(args[0]));
        var field=FeatureFacts.class.getDeclaredField("keepsLeaves");
        field.setAccessible(true);
        var keeps=(Set<?>)field.get(facts);
        for(int state=0;state<37840;state++) {
            int expected=7;
            if(keeps.contains(FeatureFacts.block(state)))expected=0;
            else if(facts.shape(state).equals("LeavesBlock")) {
                for(int d=1;d<7;d++) if(FeatureFacts.property(state,"distance",Integer.toString(d))==state) {
                    expected=d;break;
                }
            }
            if(facts.leafDistance(state)!=expected) throw new AssertionError("leaf distance "+state);
        }
        System.out.println("All 37,840 leaf distances match");
    }
}
