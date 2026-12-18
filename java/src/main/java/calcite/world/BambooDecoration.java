package calcite.world;

// Port of pinned Calcite worldgen/overworld.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.FeatureRegion.Pos;
import java.util.Map;
import java.util.Set;

record BambooDecoration(float probability,Set<String> supports,Set<String> soil) {
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int BAMBOO=SurfaceAssets.state("minecraft:bamboo"),PODZOL=SurfaceAssets.state("minecraft:podzol");

    static BambooDecoration read(Map<?,?> definition,FeatureFacts facts) {
        float probability=(float)SurfaceAssets.number(definition.get("probability"));
        if(!(probability>=0f&&probability<=1f)) throw new IllegalArgumentException("bamboo probability");
        return new BambooDecoration(probability,Set.copyOf(facts.resolve("block","#minecraft:supports_bamboo")),
                Set.copyOf(facts.resolve("block","#minecraft:beneath_bamboo_podzol_replaceable")));
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos at) {
        if(!PROPERTIES.air(world.state(at))) return false;
        if(!supports.contains(FeatureFacts.block(world.state(at.move(0,-1,0))))) return true;
        int height=random.nextInt(12)+5;
        if(random.nextFloat()<probability) {
            int radius=random.nextInt(4)+1;
            for(int dx=-radius;dx<=radius;dx++) for(int dz=-radius;dz<=radius;dz++) {
                if(dx*dx+dz*dz>radius*radius) continue;
                int x=at.x()+dx,z=at.z()+dz;
                var below=new Pos(x,world.height(WorldChunk.Heightmap.WORLD_SURFACE,x,z)-1,z);
                if(soil.contains(FeatureFacts.block(world.state(below)))) world.set(below,PODZOL,2);
            }
        }
        int stalk=FeatureFacts.property(FeatureFacts.property(FeatureFacts.property(BAMBOO,"age","1"),
                "leaves","none"),"stage","0");
        int grown=0;
        while(grown<height&&PROPERTIES.air(world.state(at.move(0,grown,0)))) {
            world.set(at.move(0,grown,0),stalk,2);
            grown++;
        }
        if(grown>=3) {
            int large=FeatureFacts.property(stalk,"leaves","large");
            int finalLarge=FeatureFacts.property(large,"stage","1");
            int small=FeatureFacts.property(stalk,"leaves","small");
            world.set(at.move(0,grown,0),finalLarge,2);
            world.set(at.move(0,grown-1,0),large,2);
            world.set(at.move(0,grown-2,0),small,2);
        }
        return true;
    }
}
