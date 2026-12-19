package calcite.world;

// Port of Calcite worldgen.sampler's island_height and island_value (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

/** The detached End outer-islands density function. */
final class DensityEndIslands {
    private DensityEndIslands() {}

    static DirectDensitySlice.Root root(long seed) {
        // This function uses the legacy stream regardless of the router's random mode.
        var random=new WorldgenRandom.Legacy(seed);
        random.consume(17292);
        var noise=TerrainNoise.simplex(random,true);
        return new DirectDensitySlice.Root(5,new TerrainNoise.Range(-0.84375f,0.5625f),
                (x,y,z)->sample(noise,x,z));
    }

    private static float sample(TerrainNoise noise,int x,int z) {
        // The divisions and remainders truncate toward zero, including at negative coordinates.
        int sectionX=x/8,sectionZ=z/8;
        int chunkX=sectionX/2,chunkZ=sectionZ/2;
        int subX=sectionX%2,subZ=sectionZ%2;
        float height=-100f;
        for(int dx=-12;dx<=12;dx++) for(int dz=-12;dz<=12;dz++) {
            long tx=(long)chunkX+dx,tz=(long)chunkZ+dz;
            if(tx*tx+tz*tz<=4096 || !(noise.sample((double)tx,(double)tz)<-0.9f)) continue;
            float size=(Math.abs((float)tx)*3439f+Math.abs((float)tz)*147f)%13f+9f;
            float a=subX-dx*2,b=subZ-dz*2;
            float value=Math.clamp(100f-(float)Math.sqrt(a*a+b*b)*size,-100f,80f);
            height=Math.max(height,value);
        }
        return (height-8f)/128f;
    }
}
