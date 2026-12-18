package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Stump, supported ground-level bole, and the stock vine and mushroom decorators. */
final class FallenTreeDecoration {
    private interface Decorator { void apply(FeatureRegion w,WorldgenRandom random,List<Pos> logs); }
    private record Order(Pos pos) {
        @Override public int hashCode() { return (pos.y()+pos.z()*31)*31+pos.x(); }
    }
    private static final int[] SIDES={2,5,3,4};
    private final FeatureProviders.Provider trunk;
    private final CarverProviders.IntDraw length;
    private final Set<String> replaceable;
    private final List<Decorator> stump,fallen;

    FallenTreeDecoration(Map<?,?> raw,FeatureProviders providers,FeatureFacts facts) {
        trunk=providers.read(raw.get("trunk_provider"));
        length=CarverProviders.integer(raw.get("log_length"),0,16).sample();
        replaceable=Set.copyOf(facts.resolve("block","#minecraft:replaceable_by_trees"));
        stump=read(raw.get("stump_decorators"),providers);
        fallen=read(raw.get("log_decorators"),providers);
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
        log(world,random,p,null);
        for(var decorator:stump) decorator.apply(world,random,List.of(p));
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
        var logs=new HashSet<Order>();
        for(int i=0;i<n;i++,at=NetherDecoration.moved(at,vector)) {
            log(world,random,at,d>=4?"x":"z");
            logs.add(new Order(at));
        }
        var ordered=logs.stream().map(Order::pos).toList();
        for(var decorator:fallen) decorator.apply(world,random,ordered);
        return true;
    }

    private boolean valid(FeatureRegion world,Pos at) {
        return NetherDecoration.air(world,at)||replaceable.contains(FeatureFacts.block(world.state(at)));
    }
    private static boolean solidGround(FeatureRegion world,Pos at) {
        return world.facts().sturdy(world.state(at.move(0,-1,0)),1);
    }
    private void log(FeatureRegion world,WorldgenRandom random,Pos at,String axis) {
        int state=trunk.get(world,random,at);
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

    private static List<Decorator> read(Object raw,FeatureProviders providers) {
        var choices=new ArrayList<Decorator>();
        for(var item:ClimateRouter.list(raw)) {
            var m=SurfaceAssets.map(item);
            String kind=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
            if(kind.equals("minecraft:trunk_vine")) {
                choices.add((w,r,logs)->{
                    int vine=SurfaceAssets.state("minecraft:vine");
                    for(var log:logs) for(int d:new int[]{4,5,2,3}) {
                        int chance=r.nextInt(3);
                        var adjacent=NetherDecoration.moved(log,NetherDecoration.SIDES[d]);
                        if(chance>0&&NetherDecoration.air(w,adjacent))
                            w.set(adjacent,FeatureFacts.property(vine,FeaturePredicates.direction(d^1),"true"),19);
                    }
                });
            } else if(kind.equals("minecraft:attached_to_logs")) {
                float chance=(float)SurfaceAssets.number(m.get("probability"));
                if(!Float.isFinite(chance)||chance<0||chance>1) throw new IllegalArgumentException("invalid log decoration probability");
                var block=providers.read(m.get("block_provider"));
                var ds=ClimateRouter.list(m.get("directions")).stream().mapToInt(o->FeaturePredicates.direction(SurfaceAssets.text(o))).toArray();
                if(ds.length==0) throw new IllegalArgumentException("no log decorator directions");
                choices.add((w,r,logs)->{
                    var shuffled=new ArrayList<>(logs);
                    for(int i=shuffled.size();i>1;i--) java.util.Collections.swap(shuffled,i-1,r.nextInt(i));
                    for(var log:shuffled) {
                        var adjacent=NetherDecoration.moved(log,NetherDecoration.SIDES[ds[r.nextInt(ds.length)]]);
                        if(r.nextFloat()<=chance&&NetherDecoration.air(w,adjacent))
                            w.set(adjacent,block.get(w,r,adjacent),19);
                    }
                });
            } else throw new UnsupportedOperationException("fallen-tree decorator not yet ported: "+kind);
        }
        return List.copyOf(choices);
    }
}
