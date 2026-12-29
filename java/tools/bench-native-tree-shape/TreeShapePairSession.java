package calcite.world;
import java.util.*;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
public final class TreeShapePairSession {
 private static final String BIOME="minecraft:old_growth_pine_taiga";
 private final NoiseTerrain.Level level=new NoiseTerrain.Level(-64,384);
 private final SurfaceAssets surface;
 private final FeatureFacts facts;
 private final FlatWorldSettings settings=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
         new FlatWorldSettings.Layer(63,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),BIOME,List.of(),true,false);
 private final FlatStockDecorator decorator;
 private final PlacedBlockFeature tree;
 public TreeShapePairSession()throws Exception{
  surface=SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS")));
  facts=FeatureFacts.open(Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
  decorator=new FlatStockDecorator(settings,facts,level);
  tree=new PlacedBlockFeature(Map.of("feature","minecraft:mega_pine","placement",List.of()),facts,new CarverProviders.Bounds(0,384,-63));
 }
 private long[] measure(boolean biome){
  var bean=ManagementFactory.getThreadMXBean();
  long elapsed=0,cpu=0,h=0;
  for(int i=0;i<(biome?8:16);i++){
   var chunks=new ArrayList<FeatureRegion.Chunk>();
   for(int j=0;j<9;j++)chunks.add(new FeatureRegion.Chunk(settings.terrain(level,true)));
   var region=FeatureRegion.withRetainedBiomes(0,0,facts,chunks,42L+i,(x,y,z)->BIOME,surface,-63,384);
   long c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
   if(biome)decorator.decorate(region,0,0,42L+i,BIOME,ignored->{});
   else if(!tree.place(region,WorldgenRandom.xoroshiro(42L+i),new FeatureRegion.Pos(8,1,8)))throw new AssertionError("stock tree refused");
   elapsed+=System.nanoTime()-t;cpu+=bean.getCurrentThreadCpuTime()-c;
   for(var chunk:chunks){for(int id:chunk.blocks)h=h*31+id;for(var rows:chunk.post)for(int mark:rows)h=h*31+mark;}
  }
  return new long[]{elapsed,cpu,h};
 }
 public long[] tree(){return measure(false);}
 public long[] biome(){return measure(true);}
}
