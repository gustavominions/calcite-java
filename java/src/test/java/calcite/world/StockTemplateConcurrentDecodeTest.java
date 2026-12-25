package calcite.world;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Shared immutable template decode: distinct/same key, then actual structured oracle generation. */
public final class StockTemplateConcurrentDecodeTest {
    private static final List<String> IDS=List.of("minecraft:igloo/bottom","minecraft:igloo/middle",
            "minecraft:igloo/top","minecraft:shipwreck/rightsideup_full","minecraft:shipwreck/rightsideup_backhalf",
            "minecraft:ruined_portal/giant_portal_1","minecraft:ruined_portal/portal_1",
            "minecraft:village/plains/houses/plains_accessory_1","minecraft:village/plains/houses/plains_animal_pen_1",
            "minecraft:village/plains/houses/plains_armorer_house_1","minecraft:trial_chambers/chamber/chamber_1",
            "minecraft:pillager_outpost/feature_cage_with_allays","minecraft:trial_chambers/chamber/assembly");

    public static void main(String[] args)throws Exception {
        String[] keys={"CALCITE_TEST_VANILLA_BUNDLE","CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_SURFACE_ASSETS",
                "CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS"};
        for(var key:keys)if(System.getenv(key)==null){
            System.out.println("missing optional verified assets: "+key);
            System.exit(77);
        }
        var bundle=asset(keys[0]);var structure=StructureAssets.open(asset(keys[1]),bundle);
        var surface=SurfaceAssets.open(asset(keys[2]));var carvers=CarverAssets.open(asset(keys[3]));
        var facts=FeatureFacts.open(asset(keys[4]));var pools=JigsawPools.openStock(bundle);
        var reference=StockStructureTemplates.open(bundle);
        // Exact positive sealed oracle fixture inputs (cases/features/structured.json).
        var igloo=fixture("-714407419063358609","minecraft:snowy_plains",-24,-12);
        var shipwreck=fixture("-6691495616323570064","minecraft:deep_frozen_ocean",3,-6);
        var serialAssets=new StockWorldGeneration.Structures(structure,pools,reference);
        if(args.length==1&&args[0].equals("serial-oracle")) {
            report("igloo",run(igloo,surface,carvers,facts,serialAssets));
            report("shipwreck",run(shipwreck,surface,carvers,facts,serialAssets));
            return;
        }
        var expected=new ArrayList<StockStructureTemplates.Template>();
        for(var id:IDS)expected.add(reference.template(id));
        var shared=StockStructureTemplates.open(bundle);
        var published=new ConcurrentHashMap<String,StockStructureTemplates.Template>();
        var jobs=new ArrayList<Callable<Boolean>>();
        for(int t=0;t<6;t++){
            int worker=t;
            jobs.add(()->{
                for(int k=0;k<12;k++) {
                    int at=(worker+k)%12;String id=IDS.get(at);
                    var decoded=shared.template(id);
                    check(decoded.equals(expected.get(at)),"distinct-key template decode changed "+id);
                    var old=published.putIfAbsent(id,decoded);
                    check(old==null||old==decoded,"one key published multiple templates");
                    // Placement-specific sort must not mutate the shared ordered palette.
                    if(!decoded.palettes().isEmpty())decoded.placementPalette(0,facts);
                    check(decoded.equals(expected.get(at)),"placement palette modified shared cache");
                }
                return true;
            });
        }
        runTogether(jobs);
        jobs.clear();
        for(int i=0;i<6;i++)jobs.add(()->{
            var decoded=shared.template(IDS.getLast());
            check(decoded.equals(expected.getLast()),"same-key cold decode changed");
            var old=published.putIfAbsent(IDS.getLast(),decoded);
            check(old==null||old==decoded,"same-key decode was not atomic");
            try { decoded.palettes().clear();throw new AssertionError("mutable palettes"); }catch(UnsupportedOperationException expectedException){}
            try { decoded.entityAnchors().clear();throw new AssertionError("mutable entity anchors"); }catch(UnsupportedOperationException expectedException){}
            return true;
        });
        runTogether(jobs);
        check(published.size()==IDS.size(),"missing decoded templates");

        // Actual structured oracle placement through a distinct cold shared
        // templates owner. Each worker has its own structure starts/terrain;
        // only verified immutable template data is shared.
        byte[] expectedIgloo=run(igloo,surface,carvers,facts,serialAssets);
        byte[] expectedShip=run(shipwreck,surface,carvers,facts,serialAssets);
        report("igloo",expectedIgloo);report("shipwreck",expectedShip);
        var concurrent=new StockWorldGeneration.Structures(structure,pools,StockStructureTemplates.open(bundle));
        var placements=List.<Callable<Boolean>>of(
                ()->Arrays.equals(expectedIgloo,run(igloo,surface,carvers,facts,concurrent)),
                ()->Arrays.equals(expectedShip,run(shipwreck,surface,carvers,facts,concurrent)),
                ()->Arrays.equals(expectedIgloo,run(igloo,surface,carvers,facts,concurrent)),
                ()->Arrays.equals(expectedShip,run(shipwreck,surface,carvers,facts,concurrent)));
        runTogether(placements);
        System.out.println("78 concurrent verified decode requests (13 templates), one immutable instance per key; four actual structured placements raw exact");
    }

    private static void runTogether(List<Callable<Boolean>> tasks)throws Exception {
        var ready=new CountDownLatch(tasks.size());var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(tasks.size())) {
            var futures=new ArrayList<java.util.concurrent.Future<Boolean>>();
            for(var work:tasks)futures.add(pool.submit(()->{
                ready.countDown();if(!start.await(20,TimeUnit.SECONDS))throw new AssertionError("decode start timeout");
                return work.call();
            }));
            if(!ready.await(20,TimeUnit.SECONDS))throw new AssertionError("workers not ready");
            start.countDown();
            for(var f:futures)check(f.get(180,TimeUnit.SECONDS),"concurrent structure output differed");
        }
    }
    private static Map<String,Object> fixture(String seed,String biome,int x,int z) {
        return Map.of("seed",seed,"settings","minecraft:overworld","level",List.of(-64L,384L),
                "source",Map.of("type","minecraft:fixed","biome",biome),
                "ops",List.of(List.of("structured",(long)x,(long)z)));
    }
    private static byte[] run(Map<String,Object> input,SurfaceAssets s,CarverAssets c,FeatureFacts f,
                              StockWorldGeneration.Structures assets)throws Exception {
        var result=PlacedFeatureOracle.run(input,s,c,f,assets,assets::templates);
        check(result.output().isEmpty()&&result.blobs().size()==1,"positive structured fixture failed: "+result.output());
        return result.blobs().getFirst();
    }
    private static void report(String name,byte[] data)throws Exception {
        System.out.printf("%s %d bytes SHA256 %s%n",name,data.length,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)));
    }
    private static Path asset(String key){return Path.of(System.getenv(key));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
