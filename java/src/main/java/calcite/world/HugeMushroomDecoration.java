package calcite.world;

// Port of pinned Calcite worldgen/features.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

record HugeMushroomDecoration(boolean red,FeatureProviders.Provider cap,FeatureProviders.Provider stem,int radius,
                             FeaturePredicates.Test substrate,Set<String> leaves,Set<String> replaceable) {
    static HugeMushroomDecoration read(Map<?,?> definition,FeatureProviders providers,FeaturePredicates predicates,
                                       FeatureFacts facts) {
        int radius=definition.containsKey("foliage_radius")?SurfaceAssets.i(definition.get("foliage_radius")):2;
        if(radius>32||radius<0) throw new UnsupportedOperationException("huge mushroom beyond bounded feature region");
        return new HugeMushroomDecoration(ClimateRouter.qualified(SurfaceAssets.text(definition.get("type")))
                .equals("minecraft:huge_red_mushroom"),providers.read(definition.get("cap_provider")),
                providers.read(definition.get("stem_provider")),radius,predicates.read(definition.get("can_place_on")),
                Set.copyOf(facts.resolve("block","#minecraft:leaves")),
                Set.copyOf(facts.resolve("block","#minecraft:replaceable_by_mushrooms")));
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos origin) {
        int height=random.nextInt(3)+4;
        if(random.nextInt(12)==0) height*=2;
        if(origin.y()<world.level().minY()+1||origin.y()+height+1>=world.level().topExclusive()) return false;
        if(!substrate.at(world,origin.move(0,-1,0))) return false;
        for(int y=0;y<=height;y++) {
            int space=red||y<=3?0:radius;
            for(int x=-space;x<=space;x++) for(int z=-space;z<=space;z++) {
                int state=world.state(origin.move(x,y,z));
                if(!ChunkProperties.vanilla26_4_1().air(state)&&!leaves.contains(FeatureFacts.block(state))) return false;
            }
        }
        if(red) redCap(world,random,origin,height);
        else brownCap(world,random,origin,height);
        for(int y=0;y<height;y++) placeBlock(world,origin.move(0,y,0),stem.get(world,random,origin));
        return true;
    }

    private void redCap(FeatureRegion world,WorldgenRandom random,Pos origin,int height) {
        for(int y=height-3;y<=height;y++) {
            int size=y<height?radius:radius-1,center=radius-2;
            for(int x=-size;x<=size;x++) for(int z=-size;z<=size;z++) {
                boolean xEdge=x==-size||x==size,zEdge=z==-size||z==size;
                if(y<height&&xEdge==zEdge) continue;
                int state=required(cap.get(world,random,origin));
                if(hasSides(state)&&FeatureFacts.property(state,"up","true")>=0)
                    state=sides(FeatureFacts.property(state,"up",Boolean.toString(y>=height-1)),
                            x< -center,x>center,z< -center,z>center);
                placeBlock(world,origin.move(x,y,z),state);
            }
        }
    }

    private void brownCap(FeatureRegion world,WorldgenRandom random,Pos origin,int height) {
        for(int x=-radius;x<=radius;x++) for(int z=-radius;z<=radius;z++) {
            boolean minX=x==-radius,maxX=x==radius,minZ=z==-radius,maxZ=z==radius;
            boolean xEdge=minX||maxX,zEdge=minZ||maxZ;
            if(xEdge&&zEdge) continue;
            int state=required(cap.get(world,random,origin));
            if(hasSides(state)) state=sides(state,minX||zEdge&&x==1-radius,maxX||zEdge&&x==radius-1,
                    minZ||xEdge&&z==1-radius,maxZ||xEdge&&z==radius-1);
            placeBlock(world,origin.move(x,height,z),state);
        }
    }

    private static boolean hasSides(int state) {
        for(String name:new String[]{"west","east","north","south"})
            if(FeatureFacts.property(state,name,"true")<0) return false;
        return true;
    }

    private static int sides(int state,boolean west,boolean east,boolean north,boolean south) {
        state=FeatureFacts.property(state,"west",Boolean.toString(west));
        state=FeatureFacts.property(state,"east",Boolean.toString(east));
        state=FeatureFacts.property(state,"north",Boolean.toString(north));
        return FeatureFacts.property(state,"south",Boolean.toString(south));
    }

    private void placeBlock(FeatureRegion world,Pos at,int state) {
        required(state);
        int before=world.state(at);
        if(ChunkProperties.vanilla26_4_1().air(before)||replaceable.contains(FeatureFacts.block(before)))
            world.set(at,state,3);
    }

    private static int required(int state) {
        if(state<0) throw new IllegalStateException("Empty state provider");
        return state;
    }
}
