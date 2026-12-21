package calcite.world;

import java.util.Random;

public final class EndIslandHeightsTest {
    public static void main(String[] args) {
        Random points=new Random(25L);
        int count=0;
        for(long seed:new long[]{0,-1,42,Long.MIN_VALUE,Long.MAX_VALUE,91811573L}) {
            var random=new WorldgenRandom.Legacy(seed);
            random.consume(17292);
            var noise=TerrainNoise.simplex(random,true);
            // Whole quart/section sign changes, the central exclusion circle, and
            // extreme block coordinates all keep the old rounding and threshold.
            for(int i=0;i<1800;i++) {
                int x,z;
                if(i<720) { x=points.nextInt(-1500,1500); z=points.nextInt(-1500,1500); }
                else if(i<1300) { x=points.nextInt(-30_000_000,30_000_000); z=points.nextInt(-30_000_000,30_000_000); }
                else { x=points.nextInt(); z=points.nextInt(); }
                float expected=brute(noise,x,z);
                float actual=EndIslandHeights.sample(noise,x,z);
                if(Float.floatToRawIntBits(actual)!=Float.floatToRawIntBits(expected))
                    throw new AssertionError(seed+" at "+x+","+z+": "+expected+" != "+actual);
                count++;
            }
        }
        System.out.println("end island heights: "+count+" exact float-bit comparisons");
    }

    private static float brute(TerrainNoise noise,int x,int z) {
        int sectionX=x/8,sectionZ=z/8,cx=sectionX/2,cz=sectionZ/2,sx=sectionX%2,sz=sectionZ%2;
        float height=-100f;
        for(int dx=-12;dx<=12;dx++) for(int dz=-12;dz<=12;dz++) {
            long ix=(long)cx+dx,iz=(long)cz+dz;
            if(ix*ix+iz*iz<=4096 || !(noise.sample((double)ix,(double)iz)<-.9f)) continue;
            float size=(Math.abs((float)ix)*3439f+Math.abs((float)iz)*147f)%13f+9f;
            float a=sx-dx*2,b=sz-dz*2;
            float density=Math.clamp(100f-(float)Math.sqrt(a*a+b*b)*size,-100f,80f);
            height=Math.max(height,density);
        }
        return (height-8f)/128f;
    }
}
