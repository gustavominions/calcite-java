package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Mangrove root simulation and waterlogged or muddy root placement. */
final class MangroveRoots {
    private static final int[][] SIDES={{0,0,-1},{1,0,0},{0,0,1},{-1,0,0}};
    private final CarverProviders.IntDraw offset;
    private final FeatureProviders.Provider root,muddy,above;
    private final Set<String> through,muddyIn;
    private final int width,length;
    private final float skew,aboveChance;

    MangroveRoots(Map<?,?> config,FeatureProviders providers,FeatureFacts facts) {
        if(!ClimateRouter.qualified(SurfaceAssets.text(config.get("type"))).equals("minecraft:mangrove_root_placer"))
            throw new IllegalArgumentException("unknown root placer");
        offset=CarverProviders.integer(config.get("trunk_offset_y"),Integer.MIN_VALUE,Integer.MAX_VALUE).sample();
        root=providers.read(config.get("root_provider"));
        if(config.containsKey("above_root_placement")) {
            var a=SurfaceAssets.map(config.get("above_root_placement"));
            above=providers.read(a.get("above_root_provider"));
            aboveChance=TreeDecorators.chance(a,"above_root_placement_chance");
        } else {above=null;aboveChance=0;}
        var m=SurfaceAssets.map(config.get("mangrove_root_placement"));
        through=Set.copyOf(facts.resolve("block",m.get("can_grow_through")));
        muddyIn=Set.copyOf(facts.resolve("block",m.get("muddy_roots_in")));
        muddy=providers.read(m.get("muddy_roots_provider"));
        width=CarverProviders.i(m.get("max_root_width"));length=CarverProviders.i(m.get("max_root_length"));
        if(width<1||width>12||length<1||length>64)throw new IllegalArgumentException("invalid mangrove root bounds");
        skew=TreeDecorators.chance(m,"random_skew_chance");
    }
    int offset(WorldgenRandom r){return offset.draw(r);}
    private boolean can(FeatureRegion w,Pos p,Set<String> replaceable) {
        int s=w.state(p);String block=FeatureFacts.block(s);
        return ChunkProperties.vanilla26_4_1().air(s)||replaceable.contains(block)||through.contains(block);
    }
    private List<Pos> candidates(WorldgenRandom r,Pos p,int[] dir,Pos origin) {
        Pos below=p.move(0,-1,0),side=p.move(dir[0],0,dir[2]);
        int distance=Math.abs(p.x()-origin.x())+Math.abs(p.y()-origin.y())+Math.abs(p.z()-origin.z());
        if(distance>width-3&&distance<=width)
            return r.nextFloat()<skew?List.of(below,side.move(0,-1,0)):List.of(below);
        if(distance>width||r.nextFloat()<skew)return List.of(below);
        return r.nextBoolean()?List.of(side):List.of(below);
    }
    private boolean simulate(FeatureRegion w,WorldgenRandom r,Pos p,int[] dir,Pos origin,Set<String> replaceable,
                             List<Pos> found,int depth) {
        if(depth==length||found.size()>length)return false;
        for(Pos next:candidates(r,p,dir,origin))if(can(w,next,replaceable)) {
            found.add(next);
            if(!simulate(w,r,next,dir,origin,replaceable,found,depth+1))return false;
        }
        return true;
    }
    private static void put(FeatureRegion w,WorldgenRandom r,FeatureProviders.Provider provider,Pos p,Set<Pos> blocks) {
        int before=w.state(p),s=provider.state(w,r,p);
        int water=FeatureFacts.property(s,"waterlogged",Boolean.toString(w.facts().fluid(before)==1));
        blocks.add(p);w.set(p,water<0?s:water,19);
    }
    boolean place(FeatureRegion w,WorldgenRandom r,Pos origin,Pos trunk,Set<String> replaceable,Set<Pos> blocks) {
        for(int y=origin.y();y<trunk.y();y++)if(!can(w,new Pos(origin.x(),y,origin.z()),replaceable))return false;
        var positions=new ArrayList<Pos>();
        positions.add(trunk.move(0,-1,0));
        for(int[] dir:SIDES) {
            Pos p=trunk.move(dir[0],0,dir[2]);
            var found=new ArrayList<Pos>();
            if(!simulate(w,r,p,dir,trunk,replaceable,found,0))return false;
            positions.addAll(found);positions.add(p);
        }
        for(Pos p:positions) {
            if(muddyIn.contains(FeatureFacts.block(w.state(p)))) {
                put(w,r,muddy,p,blocks);continue;
            }
            if(!can(w,p,replaceable))continue;
            put(w,r,root,p,blocks);
            Pos top=p.move(0,1,0);
            if(above!=null&&r.nextFloat()<aboveChance&&ChunkProperties.vanilla26_4_1().air(w.state(top)))
                put(w,r,above,top,blocks);
        }
        return true;
    }
}
