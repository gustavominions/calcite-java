package calcite.world;

import calcite.data.JsonReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class PlacedFeatureSliceTest {
    private static final List<?> STEPS = List.of(
            Map.of("type","minecraft:count","count",4L),
            Map.of("type","minecraft:in_square"),
            Map.of("type","minecraft:heightmap","heightmap","MOTION_BLOCKING"));

    private static final List<?> DISK_STEPS = List.of(
            STEPS.get(0), STEPS.get(1), Map.of("type","minecraft:heightmap","heightmap","OCEAN_FLOOR_WG"));

    private static final Map<String,?> RANGE=Map.of("type","minecraft:height_range","height",Map.of(
            "type","minecraft:uniform","min_inclusive",Map.of("above_bottom",0L),
            "max_inclusive",Map.of("below_top",0L)));

    public static void main(String[] args) throws Exception {
        for (String name:List.of("forest_rock","huge_brown_mushroom","huge_red_mushroom","mushroom_island_vegetation"))
            assert PlacedFeatureSlice.supports(input(name)):name;
        assert !PlacedFeatureSlice.supports(input("bamboo"));
        assert !PlacedFeatureSlice.supports(input("bamboo_vegetation"));
        var bamboo=input("bamboo_no_podzol");
        assert !PlacedFeatureSlice.supports(bamboo);
        bamboo.put("feature",Map.of("feature","minecraft:bamboo_no_podzol","placement",List.of()));
        assert PlacedFeatureSlice.supports(bamboo);
        bamboo=input("bamboo_some_podzol");
        assert !PlacedFeatureSlice.supports(bamboo);
        bamboo.put("feature",Map.of("feature","minecraft:bamboo_some_podzol","placement",List.of(
                STEPS.get(0),STEPS.get(1),Map.of("type","minecraft:heightmap","heightmap","WORLD_SURFACE_WG"))));
        assert PlacedFeatureSlice.supports(bamboo);
        assert !PlacedFeatureSlice.supports(input("lake"));
        assert !PlacedFeatureSlice.supports(input("lake_lava"));
        var lake=input("lake_lava");
        lake.put("feature",Map.of("feature","minecraft:lake_lava","placement",List.of(
                STEPS.get(0),STEPS.get(1),Map.of("type","minecraft:heightmap","heightmap","WORLD_SURFACE_WG"))));
        assert PlacedFeatureSlice.supports(lake);
        for (String name:List.of("amethyst_geode","underwater_magma")) {
            var placed=input(name);
            assert !PlacedFeatureSlice.supports(placed);
            placed.put("feature",Map.of("feature","minecraft:"+name,"placement",List.of(STEPS.get(0),STEPS.get(1),RANGE)));
            assert PlacedFeatureSlice.supports(placed);
            placed.put("feature",Map.of("feature","minecraft:"+name,"placement",List.of(STEPS.get(0),STEPS.get(1),
                    Map.of("type","minecraft:height_range","height",Map.of("type","minecraft:uniform",
                            "min_inclusive",Map.of("absolute",0L),"max_inclusive",Map.of("below_top",0L))))));
            assert !PlacedFeatureSlice.supports(placed);
        }
        for (String name:List.of("disk_clay","disk_grass","disk_gravel","disk_sand")) {
            var disk=input(name);
            assert !PlacedFeatureSlice.supports(disk);
            disk.put("feature",Map.of("feature","minecraft:"+name,"placement",DISK_STEPS));
            assert PlacedFeatureSlice.supports(disk):name;
            disk.put("feature",Map.of("feature","minecraft:"+name,"placement",List.of(
                    DISK_STEPS.get(0),DISK_STEPS.get(1),Map.of("type","minecraft:heightmap","heightmap","OCEAN_FLOOR"))));
            assert !PlacedFeatureSlice.supports(disk);
        }
        assert !PlacedFeatureSlice.supports(Map.of());
        var input=input("forest_rock");
        input.put("ops",List.of(List.of("decorate",0L,0L)));
        assert !PlacedFeatureSlice.supports(input);
        input.put("ops",List.of(List.of("structured",0L,0L)));
        assert !PlacedFeatureSlice.supports(input);
        input.put("ops",List.of(List.of("place",-1L,0L,8L,0L,8L,"1")));
        assert !PlacedFeatureSlice.supports(input); // outside the declared center chunk
        input.put("ops",List.of(List.of("place",-1L,0L,-8L,0L,8L,"1")));
        assert PlacedFeatureSlice.supports(input);
        input.put("shared",true);
        assert !PlacedFeatureSlice.supports(input);
        input.remove("shared");
        input.put("source",Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        assert !PlacedFeatureSlice.supports(input);
        input=input("forest_rock");
        input.put("feature",Map.of("feature",Map.of("type","minecraft:block_blob"),"placement",STEPS));
        assert !PlacedFeatureSlice.supports(input);
        input.put("feature",Map.of("feature","minecraft:forest_rock","placement",List.of()));
        assert !PlacedFeatureSlice.supports(input);
        var decorate=input("forest_rock");
        decorate.remove("feature");
        decorate.put("ops",List.of(List.of("decorate",0L,0L)));
        assert PlacedFeatureSlice.supportsDecoration(decorate,false);
        decorate.put("final",true);
        assert !PlacedFeatureSlice.supportsDecoration(decorate,true);
        decorate.put("ops",List.of(List.of("structured",0L,0L),List.of("structured",1L,0L)));
        decorate.put("shared",true);
        assert !PlacedFeatureSlice.supportsDecoration(decorate,false);
        assert PlacedFeatureSlice.supportsDecoration(decorate,true);
        decorate.put("source",Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        assert PlacedFeatureSlice.supportsDecoration(decorate,true);
        decorate.put("ops",List.of(List.of("structured",0L,0L),List.of("decorate",1L,0L)));
        assert !PlacedFeatureSlice.supportsDecoration(decorate,true);
        retainedQuartsUsePreviousBlockBiomes();
        endSpikesHaveTheirOwnBoundedPort();
        caveRoomsUseTheStockPlacementChain();
        if (args.length>=1) {
            var fixtures=(Map<?,?>)JsonReader.parseFrame(Files.readString(Path.of(args[0])));
            var selected=new HashSet<>();
            for (Object raw:(List<?>)fixtures.get("cases")) {
                var row=(Map<?,?>)raw;
                if (PlacedFeatureSlice.supports((Map<?,?>)row.get("input"))) selected.add(row.get("id"));
            }
            assert selected.containsAll(Set.of("feature-forest_rock","feature-huge_brown_mushroom",
                    "feature-huge_red_mushroom","feature-mushroom_island_vegetation",
                    "feature-bamboo_no_podzol","feature-bamboo_some_podzol",
                    "feature-amethyst_geode","feature-lake_lava","feature-underwater_magma",
                    "feature-disk_clay","feature-disk_grass","feature-disk_gravel","feature-disk_sand")):selected;
        }
        if(args.length==2) onlyChosenTemplateLoadsAssets(FeatureFacts.open(Path.of(args[1])));
        System.out.println("Detached feature selection: bounded direct placement and separate decoration shapes");
    }

    private static void retainedQuartsUsePreviousBlockBiomes() {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:checkerboard","scale",0L,
                "biomes",List.of("minecraft:plains","minecraft:desert")));
        long seed=53;
        var zoom=BiomeZoom.forSeed(seed);
        var level=new NoiseTerrain.Level(-16,32);
        var columns=new DetachedFeatureBiomes(source.resolver(new ClimateRouter("minecraft:overworld",seed)),level,seed);
        var pos=new ChunkPos(-1,0);
        var first=columns.capture(pos);
        columns.retain(pos,first);
        var second=columns.capture(new ChunkPos(0,0));
        boolean differs=false;
        for(int x=-4;x<0;x++)for(int y=-4;y<4;y++)for(int z=0;z<4;z++) {
            var q=zoom.corner(x<<2,y<<2,z<<2);
            String expected=first.at(q.x(),q.y(),q.z());
            assert second.at(x,y,z).equals(expected);
            if(!first.at(x,y,z).equals(expected))differs=true;
        }
        assert differs:"must sample the retained biome, not just reread the old quart";
        var unretained=first.at(0,1,0);
        assert second.at(0,1,0).equals(unretained);
    }

    private static void endSpikesHaveTheirOwnBoundedPort() {
        var input=input("end_spike");
        input.put("settings","minecraft:end");
        input.put("level",List.of(0L,256L));
        input.put("source",Map.of("type","minecraft:fixed","biome","minecraft:the_end"));
        input.put("feature",Map.of("feature","minecraft:end_spike","placement",List.of()));
        var visits=java.util.stream.LongStream.range(-6,6)
                .mapToObj(cx->List.of("place",cx,0L,cx*16,72L,0L,"-3")).toList();
        input.put("ops",visits);
        assert PlacedFeatureSlice.supportsEndSpikes(input);
        input.put("ops",java.util.stream.Stream.concat(visits.stream(),visits.stream().limit(1)).toList());
        assert !PlacedFeatureSlice.supportsEndSpikes(input);
        input.put("ops",visits.subList(4,6));
        var tower=new LinkedHashMap<String,Object>(Map.of("centerX",-17L,"centerZ",2L,"radius",4L,
                "height",85L,"guarded",true));
        input.put("feature",Map.of("feature",Map.of("type","minecraft:end_spike","spikes",List.of(tower),
                "crystal_beam_target",List.of(1L,128L,9L),"crystal_invulnerable",true),"placement",List.of()));
        assert PlacedFeatureSlice.supportsEndSpikes(input);
        tower.put("radius",9L);
        assert !PlacedFeatureSlice.supportsEndSpikes(input);
        tower.put("radius",4L);
        input.put("ops",List.of(List.of("place",-2L,0L,1L,64L,2L,"0")));
        assert !PlacedFeatureSlice.supportsEndSpikes(input);
    }

    private static void caveRoomsUseTheStockPlacementChain() {
        var input=input("monster_room");
        input.put("settings","minecraft:caves");
        input.put("source",Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var count=new LinkedHashMap<String,Object>(Map.of("type","minecraft:count","count",4096L));
        var uniform=new LinkedHashMap<String,Object>(Map.of("type","minecraft:uniform",
                "min_inclusive",Map.of("absolute",-48L),"max_inclusive",Map.of("absolute",112L)));
        var steps=List.of(count,Map.of("type","minecraft:in_square"),Map.of("type","minecraft:height_range","height",uniform));
        input.put("feature",Map.of("feature","minecraft:monster_room","placement",steps));
        assert PlacedFeatureSlice.supportsCaveRooms(input);
        count.put("count",4097L);
        assert !PlacedFeatureSlice.supportsCaveRooms(input);
        count.put("count",Map.of("type","minecraft:uniform","min_inclusive",14L,"max_inclusive",22L));
        assert PlacedFeatureSlice.supportsCaveRooms(input);
        uniform.put("max_inclusive",Map.of("absolute",-49L));
        assert !PlacedFeatureSlice.supportsCaveRooms(input);
        uniform.put("max_inclusive",Map.of("absolute",112L));
        input.put("feature",Map.of("feature","minecraft:tree","placement",steps));
        assert !PlacedFeatureSlice.supportsCaveRooms(input);
    }

    private static void onlyChosenTemplateLoadsAssets(FeatureFacts facts) {
        var requests=new AtomicInteger();
        java.util.function.Supplier<StockStructureTemplates> missing=()->{ requests.incrementAndGet(); return null; };
        var level=new NoiseTerrain.Level(0,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var bounds=new CarverProviders.Bounds(0,16,0);
        var pos=new FeatureRegion.Pos(0,0,0);
        var unchosen=PlacedBlockFeature.withTemplateSource(templateChoice(0.0),facts,bounds,missing);
        var chosen=PlacedBlockFeature.withTemplateSource(templateChoice(1.0),facts,bounds,missing);
        assert requests.get()==0;
        assert unchosen.place(region,WorldgenRandom.xoroshiro(3L),pos);
        assert requests.get()==0;
        try {
            chosen.place(region,WorldgenRandom.xoroshiro(3L),pos);
            throw new AssertionError("missing selected template did not stop placement");
        } catch(UnsupportedOperationException absent) {
            assert absent.getMessage().contains("verified stock bundle");
        }
        assert requests.get()==1;
    }

    private static Map<String,?> templateChoice(double chance) {
        var data=Map.of("id","minecraft:desert_well");
        var template=Map.of("type","minecraft:template","templates",List.of(Map.of("weight",1L,"data",data)));
        var candidate=Map.of("placement",List.of(),"feature",template);
        var fallback=Map.of("placement",List.of(),"feature",Map.of("type","minecraft:no_op"));
        return Map.of("placement",List.of(),"feature",Map.of("type","minecraft:random_selector",
                "features",List.of(Map.of("feature",candidate,"chance",chance)),"default",fallback));
    }

    private static Map<String,Object> input(String name) {
        return new LinkedHashMap<>(Map.of("seed","1","settings","minecraft:overworld","level",List.of(-64L,384L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:plains"),
                "feature",Map.of("feature","minecraft:"+name,"placement",STEPS),
                "ops",List.of(List.of("place",0L,0L,8L,0L,8L,"1"))));
    }
}
