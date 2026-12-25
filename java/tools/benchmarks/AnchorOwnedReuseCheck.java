package calcite.world;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Non-stock tie fixture: force incompatible incoming histories during replay and compare actual fallback outputs. */
public final class AnchorOwnedReuseCheck {
    public static void main(String[] args)throws Exception {
        boolean prefetched=args.length==1&&args[0].equals("prefetched");
        if(!prefetched&&args.length!=0)throw new IllegalArgumentException("expected optional prefetched mode");
        var surfaces=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
        var carvers=CarverAssets.open(Path.of(System.getenv("CALCITE_TEST_CARVER_ASSETS")));
        var facts=FeatureFacts.open(Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
        var templates=StockStructureTemplates.open(Path.of(System.getenv("CALCITE_TEST_VANILLA_BUNDLE")));
        // Temperature 1141 occurs at first quart cells in overlapping closures of this fixture.
        // Points don't overlap, but an exact midpoint retains the incoming climate leaf.
        int mid=1141;
        var source=ClimateBiomeSource.read(Map.of("type","multi_noise","biomes",List.of(
                point("plains",-2f,encoded(mid-16)),point("desert",encoded(mid+17),2f))));
        var times=new LinkedHashMap<ChunkPos,Long>();
        for(int x=-3;x<=1;x++)for(int z=-1;z<=3;z++)times.put(new ChunkPos(x,z),50L+10*x+z);
        var centers=new ArrayList<>(times.keySet());
        var level=new NoiseTerrain.Level(-32,32); long seed=42L;
        checkTerrainWitness(level);
        var ticks=RankPrefixBatchBench.codec();
        var expected=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
        var memo=StockTerrainMemo.bounded(false);
        for(var center:centers) {
            var one=FreshStockDecoration.withoutStructures(center,"minecraft:overworld",seed,level,source,
                    surfaces,carvers,facts,templates).withStockTerrainMemo(memo);
            while(one.advance()){}
            expected.put(center,FreshStockLighting.finish(center,one.take().orElseThrow(),true,ticks,times.get(center)));
        }
        for(var order:List.of(centers,centers.reversed())) {
            checkClosure(order);
            var batch=FreshUnstructuredBatch.historyFixture(order,seed,source,surfaces,carvers,facts,templates);
            var actual=new LinkedHashMap<ChunkPos,FreshStockLighting.Generated>();
            java.util.function.BiConsumer<ChunkPos,FreshStockLighting.Generated> ready=(at,value)->{
                if(actual.put(at,value)!=null)throw new AssertionError("duplicate result "+at);
                try {RankPrefixBatchBench.check(at,level,expected.get(at),value);}
                catch(Exception error){throw new IllegalStateException("fallback difference "+at,error);}
            };
            if(prefetched)try(var pool=java.util.concurrent.Executors.newFixedThreadPool(3)) {
                batch.generateAnchorReusePrefetched(true,ticks,times,ready,pool,3);
            }else batch.generateAnchorReuse(true,ticks,times,ready);
            if(!actual.keySet().equals(times.keySet())||batch.historyStats().fallbacks()==0)
                throw new AssertionError("fixture did not exercise actual fallback");
            var reuse=batch.anchorReuseStats();
            if(reuse.anchorPasses()==0||reuse.reusedPasses()==0||reuse.anchorPasses()+reuse.otherPasses()>batch.jobs().decoration())
                throw new AssertionError("anchor features were not reused");
            System.out.println("25 raw fallback and survivor results exact "+batch.historyStats()+" "+reuse);
        }
    }


    private static void checkClosure(List<ChunkPos> order) {
        var anchor=new java.util.HashSet<>(FeatureDependencyPlan.passes(order.getFirst(),1));
        var union=new java.util.HashSet<ChunkPos>();
        for(var c:order)union.addAll(FeatureDependencyPlan.passes(c,1));
        for(var owned:anchor)for(var near:FeatureDependencyPlan.window(owned,2)){
            if(union.contains(near)&&!anchor.contains(near)
                    &&FeatureDependencyPlan.rank(near)<=FeatureDependencyPlan.rank(owned))
                throw new AssertionError("anchor closure omitted an earlier overlapping writer");
        }
    }

    private static void checkTerrainWitness(NoiseTerrain.Level level) {
        // The comparison must be against the immutable BEFORE, never the anchor
        // feature column after it has been modified by an already executed pass.
        int[] blocks=new int[level.height()*256],floor=new int[256],surface=new int[256];
        blocks[0]=1; // both a nonzero compact prefix and a trimmed zero tail
        var base=new NoiseTerrain.Chunk(level,blocks,floor,surface,List.of(List.of(),List.of()));
        var body=new FeatureRegion.Chunk(base);
        var witness=new AnchorTerrainWitness(body,null,null);
        body.blocks[0]=0;body.blocks[blocks.length-1]=1;body.baseFloor[0]++;
        body.baseSurface[0]++;body.post.getFirst().add(1);
        if(!witness.matches(new NoiseTerrain.Chunk(level,blocks.clone(),floor,surface,List.of(List.of(),List.of()))))
            throw new AssertionError("witness followed anchor mutation");
        for(int kind=0;kind<5;kind++){
            int[] b=blocks.clone(),f=floor.clone(),s=surface.clone();
            var marks=List.of(List.<Integer>of(),List.<Integer>of());
            switch(kind){
                case 0->b[b.length-1]=1;
                case 1->f[255]++;
                case 2->s[255]++;
                case 3->marks=List.of(List.of(1023),List.of());
                case 4->b[0]=0;
            }
            if(witness.matches(new NoiseTerrain.Chunk(level,b,f,s,marks)))
                throw new AssertionError("witness missed terrain mutation "+kind);
        }
    }

    private static float encoded(int v) {
        float f=(v+(v<0?-.25f:.25f))/10000f;
        if(ClimateRouter.quantize(f)!=v)throw new AssertionError("bad point");
        return f;
    }

    private static Map<String,Object> point(String b,float lo,float hi) {
        var r=List.of(-2f,2f);
        return Map.of("biome",b,"parameters",Map.of("temperature",List.of(lo,hi),"humidity",r,
                "continentalness",r,"erosion",r,"depth",r,"weirdness",r,"offset",0f));
    }
}
