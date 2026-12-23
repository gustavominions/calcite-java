package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.world.FeatureRegion.Pos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class WorldgenRangeParityTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Pos STILL=new Pos(4,10,4),FLOWING=new Pos(5,10,4);
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(0,16,0);
    private static final Map<String,Object> LEAVES=Map.of("id","minecraft:oak_leaves","properties",
            Map.of("distance","3","persistent","false","waterlogged","false"));

    public static void main(String[] args)throws Exception {
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)StandaloneSkip.missing("stock feature facts");
        var facts=FeatureFacts.open(Path.of(path));
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        var level=new NoiseTerrain.Level(0,16);
        for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(new NoiseTerrain.Chunk(level,
                new int[4096],new int[256],new int[256],List.of(List.of()))));
        var world=new FeatureRegion(0,0,facts,chunks,1,null,null,0,16);
        int water=SurfaceAssets.state("minecraft:water"),flow=FeatureFacts.property(water,"level","1");
        world.set(STILL,water,2);world.set(FLOWING,flow,2);
        var predicates=new FeaturePredicates(facts,BOUNDS);
        var providers=new FeatureProviders(facts,predicates);

        fluid(world,predicates,"source","true",true,false);
        fluid(world,predicates,"source",Map.of(),true,true);
        fluid(world,predicates,"source",Map.of("min","true"),true,false);
        fluid(world,predicates,"source",Map.of("max","false"),false,true);
        fluid(world,predicates,"source",Map.of("min","true","max","false"),false,false);
        fluid(world,predicates,"source",Map.of("min","false","max","true"),true,true);
        fluid(world,predicates,"source",Map.of("min","yes"),false,false);
        fluid(world,predicates,"level","8",true,false);
        fluid(world,predicates,"level",Map.of("max","7"),false,true);
        fluid(world,predicates,"level",Map.of("min","+1","max","8"),true,true);
        fluid(world,predicates,"level",Map.of("max","9"),false,false);
        fluid(world,predicates,"level",Map.of("min","0"),false,false);
        fluid(world,predicates,"level",Collections.singletonMap("min",null),true,true);
        fluid(world,predicates,"source",Collections.singletonMap("max",null),true,true);
        fluid(world,predicates,"falling",Map.of(),false,false);
        for(var bad:List.of(Map.of("source",true),Map.of("source",List.of()),Collections.singletonMap("source",null),
                Map.of("source",Map.of("min",true)),Map.of("level",8),Map.of("level",Map.of("max",8)),Map.of("falling",true),
                Map.of("level",Map.of("min","bad","max",8))))invalid(()->predicates.read(fluid(bad)));

        int base=SurfaceAssets.state(LEAVES);
        for(Object range:List.of(8,uniform(1,8),uniform(-5,0),Integer.MAX_VALUE)){
            var rng=WorldgenRandom.xoroshiro(202);
            check(providers.read(provider(range)).get(world,rng,STILL)==base,"invalid range changed state");
            check(rng.nextLong()==WorldgenRandom.xoroshiro(202).nextLong(),"invalid range drew from RNG");
        }
        for(var range:List.of(-1,uniform(-5,-1),Integer.MIN_VALUE))
            invalid(()->providers.read(provider(range)).get(world,WorldgenRandom.xoroshiro(404),STILL));
        var expected=WorldgenRandom.xoroshiro(303);
        int within=expected.nextIntBetween(1,7);
        var actual=WorldgenRandom.xoroshiro(303);
        check(providers.read(provider(uniform(1,7))).get(world,actual,STILL)
                ==FeatureFacts.property(base,"distance",Integer.toString(within))&&actual.nextLong()==expected.nextLong(),
                "supported range changed draw position");

        var feature=Map.of("type","simple_block","to_place",provider(uniform(1,8)));
        invalid(()->new PlacedBlockFeature(Map.of("feature",feature,"placement",
                List.of(Map.of("type","fixed_placement","positions",List.of()))),facts,BOUNDS));
        var placed=new PlacedBlockFeature(Map.of("feature",feature,"placement",List.of(
                Map.of("type","fixed_placement","positions",List.of(List.of(4L,10L,4L),List.of(5L,10L,4L),List.of(20L,10L,4L))),
                Map.of("type","block_predicate_filter","predicate",fluid(Map.of("source",Map.of("min","true")))))),facts,BOUNDS);
        var rng=WorldgenRandom.xoroshiro(202);
        check(placed.place(world,rng,STILL)&&rng.nextLong()==WorldgenRandom.xoroshiro(202).nextLong(),
                "placement failed or consumed RNG");
        var biomes=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)biomes.put(new ChunkPos(x,z),List.of(new RuntimePalette(
                RuntimePalette.Kind.NOISE_BIOMES,VanillaWorldRegistries.v26_4_1().biomes().size(),0)));
        var result=world.handoff(CENTER,biomes).terrain();
        var doc=ChunkNbtDocument.createFull(CENTER,0).withSection(result.storageSection(0,GeneratedBlockRegistry.stock(),true));
        var dir=Files.createTempDirectory("worldgen-range");
        try {
            try(var file=AnvilRegionFile.open(dir,0,0,true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
            try(var file=AnvilRegionFile.openReadOnly(dir,0,0)){
                var after=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow().section(0).orElseThrow()
                        .palette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates()).orElseThrow();
                check(after.get(4,10,4)==base&&after.get(5,10,4)==flow,"Anvil block state after reopening");
            }
        } finally {
            try(var files=Files.list(dir)){for(var file:files.toList())Files.delete(file);}
            Files.delete(dir);
        }
        System.out.println("worldgen range predicates, provider draws and fixed placements survived Anvil reopen");
    }

    private static Map<?,?> uniform(int min,int max){return Map.of("type","uniform","min_inclusive",min,"max_inclusive",max);}
    private static Map<?,?> provider(Object values){return Map.of("type","randomized_int","source",LEAVES,"property","distance","values",values);}
    private static Map<?,?> fluid(Map<?,?> state){return Map.of("type","matching_fluids","fluids","minecraft:water","state",state);}
    private static void fluid(FeatureRegion w,FeaturePredicates p,String key,Object matcher,boolean still,boolean flowing){
        var condition=p.read(fluid(Map.of(key,matcher)));
        check(condition.at(w,STILL)==still&&condition.at(w,FLOWING)==flowing,key+" "+matcher);
    }
    private static void invalid(Runnable f){try{f.run();}catch(IllegalArgumentException ok){return;}throw new AssertionError("invalid feature accepted");}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
