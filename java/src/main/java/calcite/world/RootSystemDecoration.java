package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

/** Places rooted dirt below a tree and hanging roots around its origin. */
final class RootSystemDecoration {
    private final PlacedBlockFeature tree;
    private final FeatureProviders.Provider root,hanging;
    private final FeaturePredicates.Test allowed;
    private final FeaturePredicates predicates;
    private final Set<String> replaceable;
    private final int space,levelDistance,deviation,radius,attempts,column,hangingRadius,hangingSpan,hangingAttempts,water;

    RootSystemDecoration(Map<?,?> m,FeatureFacts facts,FeatureProviders providers,FeaturePredicates predicates,
                         PlacedBlockFeature tree) {
        this.tree=tree;this.predicates=predicates;root=providers.read(m.get("root_state_provider"));
        hanging=providers.read(m.get("hanging_root_state_provider"));
        allowed=predicates.read(m.get("allowed_tree_position"));
        replaceable=Set.copyOf(facts.resolve("block",m.get("root_replaceable")));
        space=field(m,"required_vertical_space_for_tree");levelDistance=field(m,"level_test_distance");
        deviation=field(m,"max_level_deviation");radius=field(m,"root_radius");
        attempts=field(m,"root_placement_attempts");column=field(m,"root_column_max_height");
        hangingRadius=field(m,"hanging_root_radius");hangingSpan=field(m,"hanging_roots_vertical_span");
        hangingAttempts=field(m,"hanging_root_placement_attempts");water=field(m,"allowed_vertical_water_for_tree");
    }
    private static int field(Map<?,?> m,String key) { return SurfaceAssets.i(m.get(key)); }
    private static int spread(WorldgenRandom r,int n) { return r.nextInt(n)-r.nextInt(n); }
    private static boolean air(FeatureRegion w,Pos p) { return ChunkProperties.vanilla26_4_1().air(w.state(p)); }

    boolean place(FeatureRegion w,WorldgenRandom r,Pos origin) {
        if(!air(w,origin))return false;
        if(placeTree(w,r,origin)) for(int i=0;i<hangingAttempts;i++) {
            Pos p=origin.move(spread(r,hangingRadius),spread(r,hangingSpan),spread(r,hangingRadius));
            if(air(w,p)) {
                int state=hanging.get(w,r,p);
                if(state>=0&&predicates.survives(w,p,state)&&w.facts().sturdy(w.state(p.move(0,1,0)),0))
                    w.set(p,state,2);
            }
        }
        return true;
    }
    private boolean placeTree(FeatureRegion w,WorldgenRandom r,Pos origin) {
        for(int i=0;i<column;i++) {
            Pos p=origin.move(0,i+1,0);
            if(w.height(WorldChunk.Heightmap.WORLD_SURFACE,p.x(),p.z())<p.y())return false;
            if(!allowed.at(w,p)||!space(w,p))continue;
            int below=w.state(p.move(0,-1,0));
            if(w.facts().fluid(below)==2||!w.facts().solid(below))return false;
            if(!tree.place(w,r,p))continue;
            for(int y=0;y<i;y++) for(int a=0;a<attempts;a++) {
                Pos dirt=origin.move(spread(r,radius),y,spread(r,radius));
                if(replaceable.contains(FeatureFacts.block(w.state(dirt)))) {
                    int state=root.get(w,r,dirt);if(state>=0)w.set(dirt,state,2);
                }
            }
            return true;
        }
        return false;
    }
    private boolean space(FeatureRegion w,Pos p) {
        for(int i=1;i<=space;i++) {
            int s=w.state(p.move(0,i,0));
            if(!ChunkProperties.vanilla26_4_1().air(s)&&!(i+1<=water&&w.facts().fluid(s)==1))return false;
        }
        if(levelDistance>0) for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
            int x=d[0]*levelDistance,z=d[1]*levelDistance;
            if(air(w,p.move(x,-deviation,z))||!air(w,p.move(x,deviation,z)))return false;
        }
        return true;
    }
}
