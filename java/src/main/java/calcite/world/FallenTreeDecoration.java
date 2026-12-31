package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stump, supported ground-level bole, and the stock vine and mushroom decorators. */
final class FallenTreeDecoration {
    private static final int[] SIDES={2,5,3,4};
    private final FeatureProviders.Provider trunk;
    private final CarverProviders.IntDraw length;
    private final Set<String> replaceable;
    private final List<TreeDecorators.Plan> stump,fallen;

    FallenTreeDecoration(Map<?,?> raw,FeatureProviders providers,FeatureFacts facts) {
        trunk=providers.read(raw.get("trunk_provider"));
        length=CarverProviders.integer(raw.get("log_length"),0,16).sample();
        replaceable=Set.copyOf(facts.resolve("block","#minecraft:replaceable_by_trees"));
        stump=TreeDecorators.read(raw.get("stump_decorators"),providers,facts);
        fallen=TreeDecorators.read(raw.get("log_decorators"),providers,facts);
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
        log(world,random,p,null);
        decorate(stump,world,random,List.of(p));
        int d=SIDES[random.nextInt(4)],n=length.draw(random)-2,dist=2+random.nextInt(2);
        var vector=NetherDecoration.SIDES[d];
        var start=p.move(vector[0]*dist,1,vector[2]*dist);
        for(int i=0;i<6;i++) {
            if(valid(world,start)&&solidGround(world,start)) break;
            start=start.move(0,-1,0);
        }
        int gap=0; var at=start;
        for(int i=0;i<n;i++,at=NetherDecoration.moved(at,vector)) {
            if(!valid(world,at)) return true;
            if(solidGround(world,at)) gap=0;
            else if(++gap>2) return true;
        }
        at=start;
        var logs=new HashSet<Pos>();
        for(int i=0;i<n;i++,at=NetherDecoration.moved(at,vector)) {
            log(world,random,at,d>=4?"x":"z");
            logs.add(at);
        }
        var ordered=List.copyOf(logs);
        decorate(fallen,world,random,ordered);
        return true;
    }

    private boolean valid(FeatureRegion world,Pos at) {
        return NetherDecoration.air(world,at)||replaceable.contains(FeatureFacts.block(world.state(at)));
    }
    private static boolean solidGround(FeatureRegion world,Pos at) {
        return world.facts().sturdy(world.state(at.move(0,-1,0)),1);
    }
    private void log(FeatureRegion world,WorldgenRandom random,Pos at,String axis) {
        int state=trunk.state(world,random,at);
        if(axis!=null) {
            int changed=FeatureFacts.property(state,"axis",axis);
            if(changed>=0) state=changed;
        }
        world.set(at,state,3);
        for(int dy=1;dy<=2;dy++) {
            var above=at.move(0,dy,0);
            if(NetherDecoration.air(world,above)) break;
            world.mark(above);
        }
    }

    private static void decorate(List<TreeDecorators.Plan> list,FeatureRegion world,WorldgenRandom random,List<Pos> logs) {
        if(list.isEmpty())return;
        var decorations=new HashSet<Pos>();
        for(var plan:list)TreeDecorators.place(plan,world,random,logs,List.of(),List.of(),decorations,null);
    }
}
