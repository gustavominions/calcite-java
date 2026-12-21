package calcite.world;

import java.util.Arrays;

// Port of Calcite worldgen.sampler's island_height and island_value (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

/** Exact stock End island height, visiting only offsets that can raise the result. */
final class EndIslandHeights {
    private static final int RADIUS=12;
    private static final float MIN=-100f,MAX=80f;
    private static final int INNER_SQUARED=4096;
    private static final Ring[] RINGS=rings();

    private EndIslandHeights() {}

    private record Ring(int[] offsets,float[] distances,float[] ceilings) {}

    static float sample(TerrainNoise noise,int x,int z) {
        // Section and chunk divisions truncate toward zero, not toward -infinity.
        return sampleSections(noise,x/8,z/8);
    }

    /** Owner-context memo. Multiple vertical corners and neighboring block
     * coordinates use the exact same seeded eight-block section sample. */
    static final class Memo {
        private final TerrainNoise noise;
        private final long[] keys=new long[64];
        private final float[] heights=new float[keys.length];

        Memo(TerrainNoise noise) { this.noise=noise; }

        float sample(int x,int z) {
            int sx=x/8,sz=z/8;
            int slot=(sx&7)|((sz&7)<<3);
            // A signed block coordinate divided by eight cannot reach MIN_VALUE,
            // so toggling its top bit reserves the empty key without a flag array.
            long key=((long)(sx^Integer.MIN_VALUE)<<32)|Integer.toUnsignedLong(sz);
            if(keys[slot]==key) return heights[slot];
            float height=sampleSections(noise,sx,sz);
            heights[slot]=height;
            keys[slot]=key;
            return height;
        }
    }

    private static float sampleSections(TerrainNoise noise,int sectionX,int sectionZ) {
        int cx=sectionX/2,cz=sectionZ/2;
        long farX=Math.abs((long)cx)+RADIUS,farZ=Math.abs((long)cz)+RADIUS;
        if(farX*farX+farZ*farZ<=INNER_SQUARED) return normalize(MIN);

        var ring=RINGS[(sectionX%2+1)*3+sectionZ%2+1];
        float height=MIN;
        for(int i=0;i<ring.offsets.length;i++) {
            // Size is at least 9. Offsets are ordered by distance, so this bound
            // also applies to every remaining offset. Max of the finite values
            // is independent of visitation order.
            if(ring.ceilings[i]<=height) break;
            int offset=ring.offsets[i];
            long ix=(long)cx+(offset>>5)-RADIUS,iz=(long)cz+(offset&31)-RADIUS;
            if(ix*ix+iz*iz<=INNER_SQUARED) continue;
            float size=(Math.abs((float)ix)*3439f+Math.abs((float)iz)*147f)%13f+9f;
            float next=100f-ring.distances[i]*size;
            if(next>height&&noise.sample((double)ix,(double)iz)<-.9f) {
                if(next>=MAX) return normalize(MAX);
                height=next;
            }
        }
        return normalize(height);
    }

    private static float normalize(float height) { return (height-8f)/128f; }

    private static Ring[] rings() {
        var result=new Ring[9];
        for(int sx=-1;sx<=1;sx++) for(int sz=-1;sz<=1;sz++) {
            int[] sorted=new int[(RADIUS*2+1)*(RADIUS*2+1)];
            int at=0;
            for(int x=-RADIUS;x<=RADIUS;x++) for(int z=-RADIUS;z<=RADIUS;z++) {
                int a=sx-x*2,b=sz-z*2;
                sorted[at++]=((a*a+b*b)<<10)|((x+RADIUS)<<5)|(z+RADIUS);
            }
            Arrays.sort(sorted);
            int[] offsets=new int[sorted.length];
            float[] distances=new float[sorted.length],ceilings=new float[sorted.length];
            int useful=0;
            for(int entry:sorted) {
                float distance=(float)Math.sqrt(entry>>>10);
                float ceiling=100f-distance*9f;
                if(ceiling<=MIN) break;
                offsets[useful]=entry&1023;
                distances[useful]=distance;
                ceilings[useful++]=ceiling;
            }
            result[(sx+1)*3+sz+1]=new Ring(Arrays.copyOf(offsets,useful),
                    Arrays.copyOf(distances,useful),Arrays.copyOf(ceilings,useful));
        }
        return result;
    }
}
