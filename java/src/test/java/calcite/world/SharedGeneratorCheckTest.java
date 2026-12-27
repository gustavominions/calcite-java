package calcite.world;

import calcite.world.SavedMapRenderer.Area;
import java.nio.file.*;
import java.util.*;

/** Real checker worker widths select one guarded shared closure and independent controls. */
public final class SharedGeneratorCheckTest {
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args)throws Exception{
        var a=new ChunkPos(30,31);var b=new ChunkPos(31,31);
        var x=FeatureDependencyPlan.passes(a,1);var y=FeatureDependencyPlan.passes(b,1);
        var union=FeatureDependencyPlan.passes(List.of(a,b),1);
        var expected=new HashSet<>(x);expected.addAll(y);
        check(Set.copyOf(union).equals(expected)&&union.size()<x.size()+y.size(),"complete shared dependency closure");
        check(union.equals(FeatureDependencyPlan.passes(List.of(b,a),1)),"reversed request changed rank order");
        int legacyTerrain=FeatureDependencyPlan.terrainFor(x).size()+FeatureDependencyPlan.terrainFor(y).size();
        int sharedTerrain=FeatureDependencyPlan.terrainFor(union).size();
        check(sharedTerrain<legacyTerrain,"terrain closure not shared");
        String[] env={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:env)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var inputs=new StockGeneratorRenderer.Inputs(Path.of(System.getenv(env[0])),Path.of(System.getenv(env[1])),
                Path.of(System.getenv(env[2])),Path.of(System.getenv(env[3])),Path.of(System.getenv(env[4])));
        var base=new HashMap<ChunkPos,byte[]>();var scratch=new ArrayList<Path>();int[] bytes={0},checked={0};
        var result=StockGeneratorChecker.check(inputs,42,"minecraft:the_end",new Area(a.x()<<4,a.z()<<4,(b.x()<<4)+15,(b.z()<<4)+15),
                List.of(1,2),System.out::println,(run,folder,entities)->{
                    check(entities.isEmpty(),"shared no-entity receipt");
                    scratch.add(folder);
                    for(var p:List.of(a,b)){
                        try(var file=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
                            var raw=file.read(p).orElseThrow();var doc=ChunkNbtDocument.read(raw);
                            check(doc.position().equals(p)&&doc.status().orElseThrow().equals("minecraft:full"),"physical center");
                            var old=base.putIfAbsent(p,raw);
                            if(old!=null)check(Arrays.equals(old,raw),"exact saved bytes "+p+" "+run);
                            bytes[0]+=raw.length;checked[0]++;
                        }
                    }
                });
        check(result.equal()&&result.runs().size()==3&&checked[0]==6,"actual checker comparison "+result);
        check(result.runs().getFirst().sharedPairs()==1&&result.runs().getFirst().sharedTerrainPairs()==0
                &&result.runs().getFirst().sharedGeneratedTerrain()==sharedTerrain&&result.runs().getFirst().peakActive()==1,
                "shared closure not consumed by actual baseline "+result);
        for(var done:result.runs().subList(1,3))check(done.sharedPairs()==0&&done.sharedTerrainPairs()==0&&done.sharedGeneratedTerrain()==0&&done.peakActive()==2,"two actual independent workers "+done);
        check(scratch.stream().noneMatch(Files::exists),"private scratch not retired");
        // Positive structure fixture (shipwreck) must not use the shared path.
        var structureAssets=new StockWorldGeneration.Structures(StructureAssets.open(inputs.structures(),inputs.vanillaBundle()),
                JigsawPools.openStock(inputs.vanillaBundle()),StockStructureTemplates.open(inputs.vanillaBundle()));
        var surfaces=SurfaceAssets.open(inputs.surfaces());var carvers=CarverAssets.open(inputs.carvers());
        var stock=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false),"minecraft:overworld",
                surfaces,carvers,inputs.features(),structureAssets);
        check(stock.detachedPair(List.of(new ChunkPos(-46,28),new ChunkPos(-46,29))).isEmpty(),"positive structure pair admitted");
        check(stock.detachedPair(List.of(a,new ChunkPos(a.x()+2,a.z()))).isEmpty(),"nonadjacent pair admitted");
        var endSource=ClimateBiomeSource.read(Map.of("type","minecraft:the_end"));
        var write=FreshStockDecoration.sharedPair(List.of(new ChunkPos(0,0),new ChunkPos(1,0)),"minecraft:end",42,
                new NoiseTerrain.Level(0,256),endSource,surfaces,carvers,inputs.features(),structureAssets,true).orElseThrow();
        try{
            while(write.advance()){}
            throw new AssertionError("positive End feature write admitted in shared closure");
        }catch(UnsupportedOperationException denied){
            check(denied.getMessage().contains("shared feature pass"),"wrong write guard "+denied);
            check(write.take().isEmpty(),"failed shared pass could publish");
            check(write.forkAfterWrite().size()==2,"immutable terrain fork receipt");
            try{write.forkAfterWrite();throw new AssertionError("twice-consumed terrain fork");}
            catch(IllegalStateException consumed){}
        }
        // Actual positive End decoration pair. Serial generation shares only
        // the immutable bases; both completed feature owners are independent.
        var c=new ChunkPos(2,0);var d=new ChunkPos(3,0);
        int formerly=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(c,1)).size()
                +FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(d,1)).size();
        int reused=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(List.of(c,d),1)).size();
        var writableBase=new HashMap<ChunkPos,byte[]>();var writableScratch=new ArrayList<Path>();
        var entityBase=new ArrayList<Map<ChunkPos,List<calcite.wire.NbtCodec.CompoundTag>>>();
        int[] writableBytes={0},writableChecked={0};
        var writableResult=StockGeneratorChecker.check(inputs,42,"minecraft:the_end",
                new Area(c.x()<<4,0,(d.x()<<4)+15,15),List.of(1,2),System.out::println,
                (run,folder,entities)->{
                    writableScratch.add(folder);entityBase.add(entities);
                    for(var pos:List.of(c,d))try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
                        var raw=file.read(pos).orElseThrow();var old=writableBase.putIfAbsent(pos,raw);
                        if(old!=null)check(Arrays.equals(old,raw),"writable independent feature bytes "+pos+" "+run);
                        writableBytes[0]+=raw.length;writableChecked[0]++;
                    }
                });
        check(writableResult.equal()&&writableChecked[0]==6,"positive-feature checker comparison "+writableResult);
        var serial=writableResult.runs().getFirst();
        check(serial.sharedPairs()==0&&serial.sharedTerrainPairs()==1&&serial.sharedGeneratedTerrain()==reused,
                "positive-feature checker regenerated bases "+serial);
        for(var done:writableResult.runs().subList(1,3))check(done.sharedGeneratedTerrain()==0&&done.peakActive()==2,
                "parallel independent feature owners "+done);
        var named=entityBase.getFirst();
        int generatedRows=named.values().stream().mapToInt(List::size).sum();
        check(generatedRows>0,"missing positive generated entity control");
        for(var list:named.values())for(var row:list)
            check(new calcite.wire.NbtCodec.StringTag("minecraft:end_crystal").equals(row.children().get("id")),
                    "unexpected positive generated entity");
        for(var run:entityBase){
            check(run.keySet().equals(named.keySet()),"generated entity owner positions differ");
            for(var at:named.keySet())check(GeneratorChunkDifference.entities(named.get(at),run.get(at)),
                    "native unnamed entity sidecars differ");
        }
        check(writableScratch.stream().noneMatch(Files::exists),"writable scratch not retired");
        System.out.printf("positive-feature checker: %d->%d terrain steps, two independent feature cuts, %d FULL bodies (%d bytes), %d native-unnamed exact End crystal rows per run%n",
                formerly,reused,writableChecked[0],writableBytes[0],generatedRows);
        System.out.printf("shared generator checker: %d terrain / %d passes -> %d terrain / %d passes, %d physical FULL bodies (%d bytes) equal, positive structure/writable feature/nonadjacent refused%n",
                legacyTerrain,x.size()+y.size(),sharedTerrain,union.size(),checked[0],bytes[0]);
    }
}
