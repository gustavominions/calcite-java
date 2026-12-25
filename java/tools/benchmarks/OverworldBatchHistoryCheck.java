package calcite.world;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Deliberately conflicting retained-biome histories, not a stock seed timing fixture. */
public final class OverworldBatchHistoryCheck {
    private static final ChunkPos TARGET=new ChunkPos(0,0), A=new ChunkPos(0,0), B=new ChunkPos(2,1);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,16);
    private static final String SETTING="minecraft:overworld";
    private static final long SEED=721;

    public static void main(String[] args)throws Exception {
        var router=new ClimateRouter(SETTING,SEED);
        var target=router.atQuart(router.context(),0,0,0);
        int mid=Math.toIntExact(target.temperature());
        var source=ClimateBiomeSource.read(Map.of("type","multi_noise","biomes",List.of(
                point("plains",-2,encoded(mid-16)),point("desert",encoded(mid+17),2))));
        var r=source.resolver(router);
        var left=prime(r,true); var right=prime(r,false);
        var aRef=source.resolver(router); var bRef=source.resolver(router);
        aRef.quartPalettes(left,0,16); bRef.quartPalettes(right,0,16);
        var aExpected=aRef.quartPalettes(TARGET,0,16);
        var bExpected=bRef.quartPalettes(TARGET,0,16);
        if(aExpected.getFirst().get(0)==bExpected.getFirst().get(0)) throw new AssertionError("test did not create a tie");
        var surfaces=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var carvers=CarverAssets.open(Path.of(System.getenv("CALCITE_TEST_CARVER_ASSETS")));
        var aPlan=FeatureDependencyPlan.passes(A,1); var bPlan=FeatureDependencyPlan.passes(B,1);
        var onlyA=aPlan.stream().filter(x->!bPlan.contains(x)).findFirst().orElseThrow();
        var onlyB=bPlan.stream().filter(x->!aPlan.contains(x)).findFirst().orElseThrow();
        var shared=aPlan.stream().filter(bPlan::contains).findFirst().orElseThrow();
        for(boolean reverse:List.of(false,true)) {
            var gen=new CarverTerrain(surfaces,carvers,SETTING,SEED,source,null,null);
            var lanes=new OverworldBatchHistories(reverse?List.of(B,A):List.of(A,B),LEVEL,gen,
                    ()->{throw new AssertionError("unexpected terrain request");},source.resolver(router));
            lanes.beginPass(onlyA); lanes.quart(left);
            lanes.beginPass(onlyB); lanes.quart(right);
            lanes.beginPass(shared);
            var got=lanes.quart(TARGET);
            if(!OverworldBatchHistories.sameQuarts(got,reverse?bExpected:aExpected)
                    ||lanes.refused(A)!=reverse||lanes.refused(B)==reverse||lanes.stats().quartRefusals()!=1
                    ||lanes.stats().terrainRefusals()!=0) throw new AssertionError("wrong participant survived: "+lanes.stats());
            // A repeated query is a local retained hit: no second fallback or climate transition.
            var stats=lanes.stats();
            if(lanes.quart(TARGET)!=got||!stats.equals(lanes.stats())) throw new AssertionError("replayed a local hit");
            lanes.release();
        }

        var base=new NoiseTerrain.Chunk(LEVEL,new int[4096],new int[256],new int[256],List.of(List.of()));
        var bare=new FeatureRegion.Chunk(base);
        for(int mutation=0;mutation<4;mutation++) {
            var edit=new FeatureRegion.Chunk(base);
            if(!OverworldBatchHistories.sameBase(bare,edit)) throw new AssertionError("equal fresh chunks rejected");
            switch(mutation) {
                case 0->edit.blocks[4095]++;
                case 1->edit.baseFloor[255]++;
                case 2->edit.baseSurface[255]++;
                case 3->edit.post.getFirst().add(1023);
            }
            if(OverworldBatchHistories.sameBase(bare,edit)) throw new AssertionError("missed terrain field "+mutation);
        }
        var palette=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,128,1);
        var equal=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,128,1);
        var unequal=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,128,2);
        var mixed=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,128,1);
        var otherMixed=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,128,1);
        mixed.set(63,2); otherMixed.set(63,2);
        if(!OverworldBatchHistories.sameQuarts(List.of(palette,mixed),List.of(equal,otherMixed))
                ||!OverworldBatchHistories.sameQuarts(List.of(palette),List.of(palette))
                ||OverworldBatchHistories.sameQuarts(List.of(palette),List.of(unequal))
                ||OverworldBatchHistories.sameQuarts(List.of(palette),List.of(mixed)))
            throw new AssertionError("incorrect singleton/reference biome equality");
        otherMixed.set(63,3);
        if(OverworldBatchHistories.sameQuarts(List.of(mixed),List.of(otherMixed)))
            throw new AssertionError("missed last biome cell");
        System.out.println("two orderings retained the correct tied leaf and refused the other lane; four terrain mutations detected");
    }

    private static ChunkPos prime(ClimateBiomeSource.Resolver r,boolean left) {
        for(int x=1;x<=256;x++) for(int z=-4;z<=4;z++) {
            var p=new ChunkPos(x,z);
            var q=r.quartPalettes(p,0,16);
            int actual=q.getFirst().get(3,3,3);
            var label=((calcite.wire.NbtCodec.StringTag)VanillaWorldRegistries.v26_4_1().biomes().encode(actual)).value();
            if(label.equals(left?"minecraft:plains":"minecraft:desert")) return p;
        }
        throw new AssertionError("could not prime the test");
    }

    private static float encoded(int v) {
        float f=(v+(v<0?-.25f:.25f))/10000f;
        if(ClimateRouter.quantize(f)!=v) throw new AssertionError("non-exact fixture");
        return f;
    }

    private static Map<String,Object> point(String biome,float lo,float hi) {
        var r=List.of(-2f,2f);
        return Map.of("biome",biome,"parameters",Map.of("temperature",List.of(lo,hi),
                "humidity",r,"continentalness",r,"erosion",r,"depth",r,"weirdness",r,"offset",0f));
    }
}
