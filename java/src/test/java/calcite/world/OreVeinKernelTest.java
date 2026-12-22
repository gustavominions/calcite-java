package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class OreVeinKernelTest {
    public static void main(String[] args) {
        checkPruning();
        for(boolean legacy:new boolean[]{false,true}) {
            int stone=SurfaceAssets.state("minecraft:stone");
            var level=new NoiseTerrain.Level(-16,48);
            var chunks=new ArrayList<FeatureRegion.Chunk>();
            for(int c=0;c<9;c++) {
                var states=new int[level.height()*256];
                var heights=new int[256];
                for(int i=0;i<states.length;i++) if((i+c)%37!=0)states[i]=stone;
                Arrays.fill(heights,level.topExclusive());
                chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,states,heights,heights,
                        java.util.Collections.nCopies(3,List.of()))));
            }
            var region=new FeatureRegion(0,0,null,chunks,0,null,null,0,48);
            var bounds=new CarverProviders.Bounds(-16,48,0);
            var rng=legacy?WorldgenRandom.legacy(17L):WorldgenRandom.xoroshiro(17L);
            long fingerprint=1;
            for(int i=0;i<195;i++) {
                int size=(i*31)%65;
                var feature=Map.of("type","minecraft:ore","size",(long)size,"discard_chance_on_air_exposure",(i%3)*.5,
                        "targets",List.of(Map.of("target",Map.of("predicate_type","minecraft:random_block_match",
                                "block","minecraft:stone","probability",0.75),"state","minecraft:gold_ore")));
                var placed=new PlacedBlockFeature(Map.of("feature",feature,"placement",List.of()),null,bounds);
                var pos=new FeatureRegion.Pos((i*13)%16,-20+(i*7)%59,(i*11)%16);
                fingerprint=31*fingerprint+(placed.place(region,rng,pos)?1:0);
                fingerprint=31*fingerprint+rng.nextLong();
            }
            for(var c:chunks) {
                fingerprint=31*fingerprint+Arrays.hashCode(c.blocks);
                fingerprint=31*fingerprint+Arrays.hashCode(c.nonAir);
            }
            // Captured from the unmodified Java placement path at 917bcb2f.
            long expected=legacy?6932289916719276865L:4008886203365934438L;
            if(fingerprint!=expected)throw new AssertionError("ore placement or RNG changed: "+fingerprint);
        }
    }

    private static void checkPruning() {
        var random=new java.util.Random(5169);
        for(int trial=0;trial<20000;trial++) {
            int n=1+trial%64;
            double step=switch(trial%4){case 0->0;case 1->.25;default->random.nextDouble();};
            var data=new double[n*4];
            for(int i=0;i<n;i++) {
                double r=trial%4==1?(.5+.25*random.nextInt(8)):(.5+3*random.nextDouble());
                if(trial%4==2) {
                    r=.5+i*step;
                    if(i%3==1)r=Math.nextDown(r);
                    if(i%3==2)r=Math.nextUp(r);
                }
                data[(i<<2)+3]=r;
            }
            var brute=data.clone();
            for(int i=0;i<n;i++) {
                int a=(i<<2)+3;
                if(brute[a]<0)continue;
                double distance=step;
                for(int j=i+1;j<n;j++,distance+=step) {
                    int b=(j<<2)+3;
                    if(brute[b]<0)continue;
                    double diff=brute[a]-brute[b];
                    if(diff*diff>distance*distance) {
                        if(diff<0) { brute[a]=-1; break; }
                        brute[b]=-1;
                    }
                }
            }
            OreFeatures.prune(data,n,step,Arrays.stream(data).max().orElseThrow());
            if(!Arrays.equals(data,brute))throw new AssertionError("sphere containment at trial "+trial);
        }
    }
}
