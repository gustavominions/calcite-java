package calcite.world;

import calcite.world.SavedMapRenderer.Area;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.nio.file.*;
import java.util.*;

/** Real offline native-rank checker: a compact four-center immutable cut,
 * independently forked whenever any placement or writable feature exists. */
public final class SharedSquareGeneratorCheckTest {
    private static void check(boolean pass,String message){if(!pass)throw new AssertionError(message);}
    private enum Mode{READ_ONLY,FEATURE,STRUCTURE}
    public static void main(String[] args)throws Exception{
        String[] env={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:env)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var inputs=new StockGeneratorRenderer.Inputs(Path.of(System.getenv(env[0])),Path.of(System.getenv(env[1])),
                Path.of(System.getenv(env[2])),Path.of(System.getenv(env[3])),Path.of(System.getenv(env[4])));
        for(var a:List.of(new ChunkPos(30,30),new ChunkPos(-12,0),new ChunkPos(2,0))){
            var centers=square(a);var combined=new HashSet<ChunkPos>();var bases=new HashSet<ChunkPos>();
            for(var c:centers){var passes=FeatureDependencyPlan.passes(c,1);combined.addAll(passes);bases.addAll(FeatureDependencyPlan.terrainFor(passes));}
            var union=FeatureDependencyPlan.passes(centers,1);
            check(combined.equals(Set.copyOf(union))&&bases.equals(FeatureDependencyPlan.terrainFor(union)),"native rank closure is not union of independent cuts");
            check(union.equals(FeatureDependencyPlan.passes(centers.reversed(),1)),"reverse request changed native rank order");
            var shuffled=List.of(centers.get(2),centers.get(0),centers.get(3),centers.get(1));
            check(union.equals(FeatureDependencyPlan.passes(shuffled,1)),"permutation changed native rank order");
        }
        check(!FeatureDependencyPlan.compactSquare(List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(2,0),new ChunkPos(3,0))),"wide group admitted");
        check(!FeatureDependencyPlan.compactSquare(List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(0,1),new ChunkPos(0,1))),"duplicate group admitted");
        verifyCatalog(inputs.vanillaBundle());
        // Real native stock scenes: far End no writes, near End positive
        // entity/feature placement, Nether fossil exact beard/density proof.
        run(inputs,"minecraft:the_end",new ChunkPos(30,30),Mode.READ_ONLY);
        run(inputs,"minecraft:the_end",new ChunkPos(2,0),Mode.FEATURE);
        run(inputs,"minecraft:the_nether",new ChunkPos(-12,0),Mode.STRUCTURE);
    }
    private static List<ChunkPos> square(ChunkPos a){
        return List.of(a,new ChunkPos(a.x()+1,a.z()),new ChunkPos(a.x(),a.z()+1),new ChunkPos(a.x()+1,a.z()+1));
    }
    /** Authenticated compressed template/processor data share only the
     * catalog. The actual decoded template objects and caches never do. */
    @SuppressWarnings({"rawtypes","unchecked"})
    private static void verifyCatalog(Path bundle)throws Exception{
        var owner=StockStructureTemplates.open(VerifiedVanillaBundle.open(bundle));
        var workers=List.of(owner.detachedWorker(),owner.detachedWorker(),owner.detachedWorker(),owner.detachedWorker());
        for(var worker:workers)check(owner.sharesCatalog(worker)&&worker.decodedCount()==0,"worker did not take immutable empty-cache receipt");
        var ids=List.of("minecraft:nether_fossils/fossil_1","minecraft:nether_fossils/fossil_2");
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(4)){
            var tasks=new ArrayList<java.util.concurrent.Future<StockStructureTemplates.Template>>();
            for(var worker:workers)tasks.add(pool.submit(()->worker.template(ids.getFirst())));
            var first=tasks.getFirst().get();
            for(int i=1;i<tasks.size();i++){
                var actual=tasks.get(i).get();
                check(actual!=first&&actual.equals(first),"decoded template not privately owned or source changed");
            }
        }
        for(var worker:workers)check(worker.decodedCount()==1,"another decoder populated this worker");
        check(owner.decodedCount()==0,"catalog owner decoded during worker read");
        workers.getFirst().template(ids.getLast());
        check(workers.getFirst().decodedCount()==2&&workers.get(1).decodedCount()==1,"cross-worker decode map");
        Object processor=workers.getFirst().processors("minecraft:empty");
        check(processor==workers.getLast().processors("minecraft:empty"),"processor source not shared");
        try{((Map)processor).put("fixture",List.of());throw new AssertionError("mutable processor map");}
        catch(UnsupportedOperationException frozen){}
        try{((List)((Map)processor).get("processors")).add(Map.of());throw new AssertionError("mutable nested processor list");}
        catch(UnsupportedOperationException frozen){}
        System.out.println("one authenticated structure catalog, four private decoder maps, distinct exact cached template objects");
    }

    /** Explicit sequential independent owners, separate from the checker
     * request-order and parallel worker comparisons. */
    private static Map<ChunkPos,FreshStockLighting.Storage> independent(StockGeneratorRenderer.Inputs inputs,
                    String dimension,List<ChunkPos> centers)throws Exception{
        var surfaces=SurfaceAssets.open(inputs.surfaces());var carvers=CarverAssets.open(inputs.carvers());
        var verified=VerifiedVanillaBundle.open(inputs.vanillaBundle());
        var assets=new StockWorldGeneration.Structures(StructureAssets.open(inputs.structures(),verified),
                JigsawPools.openStock(verified),StockStructureTemplates.open(verified));
        var owner=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false),dimension,surfaces,carvers,inputs.features(),assets);
        check(owner.detachedSquare(List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(2,0),new ChunkPos(3,0))).isEmpty(),
                "actual generator admitted noncompact four-center cut");
        var bodies=new LinkedHashMap<ChunkPos,FreshStockLighting.Storage>();
        for(var pos:centers){
            var co=owner.begin(pos);while(co.advance()){}
            bodies.put(pos,FreshStockLighting.finishStorage(pos,co.take().orElseThrow(),owner.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()));
        }
        return Map.copyOf(bodies);
    }

    private static void run(StockGeneratorRenderer.Inputs inputs,String dimension,ChunkPos a,Mode mode)throws Exception{
        var centers=square(a);var union=FeatureDependencyPlan.passes(centers,1);
        int terrain=FeatureDependencyPlan.terrainFor(union).size();
        int before=0,passes=0;
        for(var c:centers){var plan=FeatureDependencyPlan.passes(c,1);before+=FeatureDependencyPlan.terrainFor(plan).size();passes+=plan.size();}
        check(terrain<before&&union.size()<passes,"square gives no native closure sharing");
        var raw=new LinkedHashMap<ChunkPos,byte[]>();var packets=new LinkedHashMap<ChunkPos,byte[]>();
        var independent=independent(inputs,dimension,centers);
        var sidecars=new ArrayList<Map<ChunkPos,List<CompoundTag>>>();var folders=new ArrayList<Path>();
        var bounds=new SavedChunkFeed.Dimension(0,16,!dimension.equals("minecraft:the_nether"));
        for(var pos:centers){
            var body=independent.get(pos);raw.put(pos,body.document().bytes());
            packets.put(pos,SavedChunkFeed.decodeStock(body.document(),bounds).packet().encode());
        }
        int[] observations={0,0,0};long[] bytes={0,0};
        var result=StockGeneratorChecker.check(inputs,42,dimension,
                new Area(a.x()<<4,a.z()<<4,((a.x()+1)<<4)+15,((a.z()+1)<<4)+15),List.of(1,4),System.out::println,
                (done,folder,entities)->{
                    folders.add(folder);sidecars.add(entities);
                    for(var pos:centers)try(var region=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
                        var data=region.read(pos).orElseThrow();var doc=ChunkNbtDocument.read(data);
                        check(doc.status().orElseThrow().equals("minecraft:full"),"square worker did not finish "+pos);
                        var packet=SavedChunkFeed.decodeStock(doc,bounds).packet().encode();
                        var previous=raw.putIfAbsent(pos,data);var previousPacket=packets.putIfAbsent(pos,packet);
                        if(previous!=null){
                            check(Arrays.equals(previous,data),"square physical NBT differs "+pos+" "+done.run());
                            check(Arrays.equals(previousPacket,packet),"square full packet differs "+pos+" "+done.run());
                        }
                        var saved=(CompoundTag)doc.tag().children().get("structures");
                        var starts=(CompoundTag)saved.children().get("starts");
                        if(!starts.children().isEmpty())observations[1]++;
                        if(starts.children().containsKey("minecraft:nether_fossil"))observations[2]++;
                        bytes[0]+=data.length;bytes[1]+=packet.length;observations[0]++;
                    }
                });
        check(result.equal()&&observations[0]==12,"actual square checker "+result);
        var serial=result.runs().getFirst();
        check(serial.sharedGeneratedTerrain()==terrain&&serial.sharedPairs()==0&&serial.sharedTerrainPairs()==0,
                "square grouped as pair or repeated terrain "+serial);
        check(serial.sharedSquares()==(mode==Mode.READ_ONLY?1:0)&&serial.sharedTerrainSquares()==(mode==Mode.READ_ONLY?0:1),
                "wrong actual square feature ownership "+serial);
        for(var control:result.runs().subList(1,3))
            check(control.peakActive()==4&&control.sharedSquares()==0&&control.sharedTerrainSquares()==0&&control.sharedGeneratedTerrain()==0,
                    "four independent workers reduced or shared "+control);
        int named=sidecars.getFirst().values().stream().mapToInt(List::size).sum();
        for(var run:sidecars){
            for(var pos:centers)check(GeneratorChunkDifference.entities(independent.get(pos).entities(),run.getOrDefault(pos,List.of())),
                    "square entity rows differ from independent owner "+pos);
            check(run.keySet().equals(sidecars.getFirst().keySet()),"square entity positions changed");
            for(var pos:run.keySet())check(GeneratorChunkDifference.entities(sidecars.getFirst().get(pos),run.get(pos)),
                    "native unnamed entity rows differ "+pos);
        }
        if(mode==Mode.READ_ONLY)check(named==0&&observations[1]==0&&serial.sharedStructureProofs()==0,"observational scene not empty");
        if(mode==Mode.FEATURE){
            check(named>0&&serial.sharedStructureProofs()==0,"positive independent feature cut absent");
            for(var rows:sidecars.getFirst().values())for(var row:rows)
                check(new StringTag("minecraft:end_crystal").equals(row.children().get("id")),"unexpected End entity");
        }
        if(mode==Mode.STRUCTURE){
            check(serial.sharedStructureProofs()==terrain&&serial.verifiedStructureBases()==before&&serial.sharedAdaptedBases()>0,
                    "missing four independent positive structure proofs "+serial);
            check(observations[2]>=3,"native seed42 fossil structure proof absent");
        }
        check(folders.stream().noneMatch(Files::exists),"square scratch world retained");
        System.out.printf("square %s: %d terrain/%d passes -> %d terrain/%d rank passes, %d proofs/%d adapted/%d independent rechecks, %d FULL (%d bytes), %d packets (%d bytes), %d native unnamed entity rows per run%n",
                mode,before,passes,terrain,union.size(),serial.sharedStructureProofs(),serial.sharedAdaptedBases(),serial.verifiedStructureBases(),
                observations[0],bytes[0],observations[0],bytes[1],named);
    }
}
