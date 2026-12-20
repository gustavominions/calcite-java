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
        alternateDecorationSettings();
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
        if(args.length==2) {
            var slice=PlacedFeatureSlice.open(null,null,Path.of(args[1]));
            var bambooTrees=input("bamboo_vegetation");
            var finalFloor=Map.of("type","minecraft:heightmap","heightmap","OCEAN_FLOOR");
            bambooTrees.put("feature",Map.of("feature","minecraft:bamboo_vegetation",
                    "placement",List.of(STEPS.get(0),STEPS.get(1),finalFloor)));
            assert slice.supportsStockDirect(bambooTrees);
            bambooTrees.put("feature",Map.of("feature","minecraft:bamboo_vegetation",
                    "placement",List.of(STEPS.get(1),STEPS.get(0),finalFloor)));
            assert !slice.supportsStockDirect(bambooTrees);
            var facts=FeatureFacts.open(Path.of(args[1]));
            onlyChosenTemplateLoadsAssets(facts);
            plantEdgesRetainNativeStatesAndTicks(facts);
            plantBodiesUseOneRegionRandom(facts);
            templateJoinsRunSharedPlantTopology(facts);
            caveJoinsKeepNativeThicknessAndTicks(facts);
            commonStockEdgesKeepLeafFireAndHiveBehavior(facts);
        }
        System.out.println("Detached feature selection: bounded direct placement and separate decoration shapes");
    }

    private static void alternateDecorationSettings() {
        var request=input("forest_rock");
        request.remove("feature");
        request.put("source",Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        for(String preset:List.of("large_biomes","amplified","caves","floating_islands")) {
            request.put("settings","minecraft:"+preset);
            request.put("ops",List.of(List.of("decorate",-12L,8L)));
            assert PlacedFeatureSlice.supportsDecoration(request,false);
            request.put("ops",List.of(List.of("structured",-12L,8L)));
            assert !PlacedFeatureSlice.supportsDecoration(request,true);
        }
        request.put("ops",List.of(List.of("decorate",-12L,8L)));
        request.put("source",Map.of("type","minecraft:multi_noise","preset","minecraft:floating_islands"));
        assert !PlacedFeatureSlice.supportsDecoration(request,false);
        request.put("source",Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        request.put("settings","example:floating_islands");
        assert !PlacedFeatureSlice.supportsDecoration(request,false);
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

    private static void plantEdgesRetainNativeStatesAndTicks(FeatureFacts facts) {
        var level=new NoiseTerrain.Level(0,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
        var region=new FeatureRegion(0,0,facts,chunks,0L,null,null,0,16);
        var predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(0,16,0));
        int stone=SurfaceAssets.state("minecraft:stone"),air=FeatureRegion.AIR;
        var cactusPos=new FeatureRegion.Pos(2,4,2);
        int cactus=SurfaceAssets.state("minecraft:cactus");
        region.set(cactusPos,cactus,19);
        region.set(cactusPos.move(0,-1,0),SurfaceAssets.state("minecraft:sand"),19);
        region.set(cactusPos.move(1,0,0),stone,19);
        assert updatePlant(predicates,region,cactusPos,cactus,5,stone)==cactus;
        assert chunks.get(4).blocksScheduled.values().stream().anyMatch(t->t.pos().equals(cactusPos));

        var vinePos=new FeatureRegion.Pos(4,6,4);
        int head=FeatureFacts.property(SurfaceAssets.state("minecraft:cave_vines"),"berries","true");
        int body=SurfaceAssets.state("minecraft:cave_vines_plant");
        region.set(vinePos,head,19);
        region.set(vinePos.move(0,-1,0),body,19);
        assert updatePlant(predicates,region,vinePos,head,0,body)==FeatureFacts.property(body,"berries","true");
        int kelp=SurfaceAssets.state("minecraft:kelp");
        var kelpPos=new FeatureRegion.Pos(6,5,6);
        region.set(kelpPos,kelp,19);
        assert updatePlant(predicates,region,kelpPos,kelp,2,air)==kelp;
        assert chunks.get(4).fluidsScheduled.values().stream().anyMatch(t->t.pos().equals(kelpPos)&&t.kind()==1);

        var chorusPos=new FeatureRegion.Pos(8,4,8);
        int chorus=SurfaceAssets.state("minecraft:chorus_plant"),endStone=SurfaceAssets.state("minecraft:end_stone");
        region.set(chorusPos,chorus,19);
        region.set(chorusPos.move(0,-1,0),endStone,19);
        assert updatePlant(predicates,region,chorusPos,chorus,0,endStone)==FeatureFacts.property(chorus,"down","true");
        int flower=SurfaceAssets.state("minecraft:chorus_flower");
        assert updatePlant(predicates,region,chorusPos,chorus,5,flower)==FeatureFacts.property(chorus,"east","true");
        assert updatePlant(predicates,region,chorusPos,chorus,5,air)==FeatureFacts.property(chorus,"east","false");

        var stemPos=new FeatureRegion.Pos(10,4,10);
        int stem=FeatureFacts.property(SurfaceAssets.state("minecraft:attached_melon_stem"),"facing","east");
        region.set(stemPos,stem,19);
        assert updatePlant(predicates,region,stemPos,stem,5,air)==FeatureFacts.property(SurfaceAssets.state("minecraft:melon_stem"),"age","7");
        var seaPos=new FeatureRegion.Pos(12,4,12);
        var pickle=FeatureFacts.property(SurfaceAssets.state("minecraft:sea_pickle"),"waterlogged","true");
        region.set(seaPos,pickle,19);
        assert updatePlant(predicates,region,seaPos,pickle,0,air)==air;
        assert chunks.get(4).fluidsScheduled.values().stream().noneMatch(t->t.pos().equals(seaPos));
        region.set(seaPos.move(0,-1,0),stone,19);
        assert updatePlant(predicates,region,seaPos,pickle,0,stone)==pickle;
        assert chunks.get(4).fluidsScheduled.values().stream().anyMatch(t->t.pos().equals(seaPos)&&t.kind()==1);
    }

    private static int updatePlant(FeaturePredicates predicates,FeatureRegion region,FeatureRegion.Pos pos,int state,int face,int neighbor) {
        return PlantNeighborTopology.update(region.facts().shape(state),predicates,region,pos,state,face,neighbor);
    }

    private static void plantBodiesUseOneRegionRandom(FeatureFacts facts) {
        var level=new NoiseTerrain.Level(0,16);
        var base=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(0,16,0));
        long seed=17321;
        int cx=-2,cz=5;
        var vinePos=new FeatureRegion.Pos(-24,6,87);
        var kelpPos=new FeatureRegion.Pos(-22,9,83);
        int cave=SurfaceAssets.state("minecraft:cave_vines"),kelp=SurfaceAssets.state("minecraft:kelp");
        int vine=FeatureFacts.property(SurfaceAssets.state("minecraft:cave_vines_plant"),"berries","true");
        int kelpBody=SurfaceAssets.state("minecraft:kelp_plant");
        for(boolean legacy:new boolean[]{false,true}) {
            var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(base)).toList();
            var world=new FeatureRegion(cx,cz,facts,chunks,seed,null,null,0,16,legacy);
            String key="minecraft:worldgen_region_random";
            WorldgenRandomBits reference=legacy
                    ?new WorldgenRandom.Legacy(seed).forkPositional().fromHashOf(key).forkPositional().at(cx*16,0,cz*16)
                    :new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf(key).forkPositional().at(cx*16,0,cz*16);
            world.set(vinePos,vine,19);
            world.set(kelpPos,kelpBody,19);
            assert updatePlant(predicates,world,vinePos,vine,1,FeatureRegion.AIR)==vine;
            assert chunks.get(4).blocksScheduled.values().stream().anyMatch(t->t.pos().equals(vinePos));
            assert updatePlant(predicates,world,kelpPos,kelpBody,1,kelp)==kelpBody;
            assert chunks.get(4).fluidsScheduled.values().stream().anyMatch(t->t.pos().equals(kelpPos));
            int converted=updatePlant(predicates,world,vinePos,vine,0,FeatureRegion.AIR);
            assert converted==FeatureFacts.property(FeatureFacts.property(cave,"berries","true"),
                    "age",Integer.toString(reference.nextInt(25)));
            assert world.regionRandom().nextBoolean()==reference.nextBoolean();
            assert updatePlant(predicates,world,kelpPos,kelpBody,1,FeatureRegion.AIR)
                    ==FeatureFacts.property(kelp,"age",Integer.toString(reference.nextInt(25)));
            assert world.regionRandom().nextLong()==reference.nextLong();
        }
    }

    private static void templateJoinsRunSharedPlantTopology(FeatureFacts facts) {
        var level=new NoiseTerrain.Level(0,16);
        var terrain=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(terrain)).toList();
        long seed=713L;
        var world=new FeatureRegion(0,0,facts,chunks,seed,null,null,0,16);
        var joins=new StockTemplateJoins(world,3);
        int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water");
        var cactusPos=new FeatureRegion.Pos(3,4,3);
        int cactus=SurfaceAssets.state("minecraft:cactus");
        world.set(cactusPos,cactus,19);
        world.set(cactusPos.move(0,-1,0),SurfaceAssets.state("minecraft:sand"),19);
        var wall=cactusPos.move(-1,0,0);
        world.set(wall,stone,19);
        joins.placed(wall);

        var kelpPos=new FeatureRegion.Pos(11,7,11);
        int kelpBody=SurfaceAssets.state("minecraft:kelp_plant"),kelp=SurfaceAssets.state("minecraft:kelp");
        world.set(kelpPos,kelpBody,19);
        joins.placed(kelpPos);
        for(int d=0;d<6;d++) {
            var beside=NetherDecoration.moved(kelpPos,NetherDecoration.SIDES[d]);
            world.set(beside,d==0?stone:water,19);
            joins.placed(beside);
        }
        joins.finish();
        var expected=new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf("minecraft:worldgen_region_random")
                .forkPositional().at(0,0,0);
        assert world.state(kelpPos)==FeatureFacts.property(kelp,"age",Integer.toString(expected.nextInt(25)));
        assert world.state(cactusPos)==cactus;
        assert chunks.get(4).blocksScheduled.values().stream().anyMatch(t->t.pos().equals(cactusPos)&&t.kind()==FeatureFacts.blockId(cactus));

        var coralPos=new FeatureRegion.Pos(6,4,6);
        int coral=SurfaceAssets.state("minecraft:brain_coral_block");
        var wet=coralPos.move(0,1,0);
        world.set(coralPos,coral,19);
        world.set(wet,water,19);
        var predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(0,16,0));
        assert updatePlant(predicates,world,coralPos,coral,1,water)==coral;
        assert chunks.get(4).blocksScheduled.values().stream().noneMatch(t->t.pos().equals(coralPos));
        world.set(wet,FeatureRegion.AIR,19);
        assert updatePlant(predicates,world,coralPos,coral,1,FeatureRegion.AIR)==coral;
        assert chunks.get(4).blocksScheduled.values().stream().anyMatch(t->t.pos().equals(coralPos)&&t.kind()==FeatureFacts.blockId(coral));
        expected.nextInt(40);
        assert world.regionRandom().nextLong()==expected.nextLong();
    }

    private static void caveJoinsKeepNativeThicknessAndTicks(FeatureFacts facts) {
        var level=new NoiseTerrain.Level(0,16);
        var terrain=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(terrain)).toList();
        var world=new FeatureRegion(0,0,facts,chunks,81L,null,null,0,16);
        var predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(0,16,0));
        var at=new FeatureRegion.Pos(3,5,3);
        int stone=SurfaceAssets.state("minecraft:stone"),water=SurfaceAssets.state("minecraft:water");
        int source=SurfaceAssets.state("minecraft:pointed_dripstone");
        int up=FeatureFacts.property(source,"vertical_direction","up");
        int tip=FeatureFacts.property(up,"thickness","tip");
        var front=at.move(0,1,0);
        world.set(at,tip,19);
        world.set(at.move(0,-1,0),stone,19);
        world.set(front,tip,19);
        assert updateCave(predicates,world,at,tip,1,tip)==FeatureFacts.property(up,"thickness","frustum");
        int ahead=FeatureFacts.property(up,"thickness","frustum");
        world.set(front,ahead,19);
        assert updateCave(predicates,world,at,tip,1,ahead)==FeatureFacts.property(up,"thickness","base");
        int opposing=FeatureFacts.property(FeatureFacts.property(source,"vertical_direction","down"),"thickness","tip_merge");
        world.set(front,opposing,19);
        assert updateCave(predicates,world,at,tip,1,opposing)==FeatureFacts.property(up,"thickness","tip_merge");

        var hanging=new FeatureRegion.Pos(5,7,5);
        world.set(hanging,opposing,19);
        assert updateCave(predicates,world,hanging,opposing,1,FeatureRegion.AIR)==opposing;
        assert world.hasBlockTick(FeatureFacts.blockId(opposing),hanging);
        assert updateCave(predicates,world,hanging,opposing,0,FeatureRegion.AIR)==opposing;

        var sulfur=new FeatureRegion.Pos(7,5,7);
        int dry=FeatureFacts.property(SurfaceAssets.state("minecraft:potent_sulfur"),"potent_sulfur_state","dry");
        int magma=SurfaceAssets.state("minecraft:magma_block");
        world.set(sulfur,dry,19);
        world.set(sulfur.move(0,1,0),water,19);
        world.set(sulfur.move(0,-1,0),magma,19);
        assert updateCave(predicates,world,sulfur,dry,1,water)==FeatureFacts.property(dry,"potent_sulfur_state","dormant");
        var blockEntities=FeatureRegion.blockEntityTags(chunks.get(4));
        assert blockEntities.size()==1;
        assert new calcite.wire.NbtCodec.IntTag(-1).equals(blockEntities.getFirst().children().get("countdown"));
        int flowing=FeatureFacts.property(SurfaceAssets.state("minecraft:lava"),"level","1");
        world.set(sulfur.move(0,-1,0),flowing,19);
        assert updateCave(predicates,world,sulfur,dry,0,flowing)==FeatureFacts.property(dry,"potent_sulfur_state","wet");

        var powderPos=new FeatureRegion.Pos(11,5,11);
        int powder=SurfaceAssets.state("minecraft:white_concrete_powder");
        world.set(powderPos,powder,19);
        world.set(powderPos.move(0,-1,0),water,19);
        assert updateCave(predicates,world,powderPos,powder,0,water)==powder;
        world.set(powderPos.move(1,0,0),water,19);
        var joins=new StockTemplateJoins(world,3);
        joins.placed(powderPos);
        joins.finish();
        assert world.state(powderPos)==SurfaceAssets.state("minecraft:white_concrete");
    }

    private static int updateCave(FeaturePredicates predicates,FeatureRegion region,FeatureRegion.Pos pos,int state,int face,int neighbor) {
        return CaveNeighborTopology.update(region.facts().shape(state),predicates,region,pos,state,face,neighbor);
    }

    private static void commonStockEdgesKeepLeafFireAndHiveBehavior(FeatureFacts facts) {
        var level=new NoiseTerrain.Level(0,16);
        var terrain=new NoiseTerrain.Chunk(level,new int[4096],new int[256],new int[256],List.of(List.of()));
        var chunks=java.util.stream.IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(terrain)).toList();
        var world=new FeatureRegion(0,0,facts,chunks,93L,null,null,0,16);
        var predicates=new FeaturePredicates(facts,new CarverProviders.Bounds(0,16,0));
        int air=FeatureRegion.AIR,oak=SurfaceAssets.state("minecraft:oak_log");
        var leafPos=new FeatureRegion.Pos(3,5,3);
        int leaf=FeatureFacts.property(FeatureFacts.property(SurfaceAssets.state("minecraft:oak_leaves"),"distance","1"),
                "waterlogged","true");
        world.set(leafPos,leaf,19);
        assert updateCommon(predicates,world,leafPos,leaf,5,oak)==leaf;
        assert !world.hasBlockTick(FeatureFacts.blockId(leaf),leafPos);
        assert chunks.get(4).fluidsScheduled.values().stream().anyMatch(t->t.pos().equals(leafPos));
        assert updateCommon(predicates,world,leafPos,leaf,5,air)==leaf;
        assert world.hasBlockTick(FeatureFacts.blockId(leaf),leafPos);

        var firePos=new FeatureRegion.Pos(6,5,6);
        int fire=FeatureFacts.property(SurfaceAssets.state("minecraft:fire"),"age","11");
        var fuel=firePos.move(1,0,0);
        world.set(firePos,fire,19);
        world.set(fuel,oak,19);
        assert updateCommon(predicates,world,firePos,fire,5,oak)==FeatureFacts.property(fire,"east","true");
        int soulSand=SurfaceAssets.state("minecraft:soul_sand");
        world.set(firePos.move(0,-1,0),soulSand,19);
        assert updateCommon(predicates,world,firePos,fire,0,soulSand)==SurfaceAssets.state("minecraft:soul_fire");
        world.set(fuel,air,19);
        world.set(firePos.move(0,-1,0),air,19);
        assert updateCommon(predicates,world,firePos,fire,0,air)==air;

        var hivePos=new FeatureRegion.Pos(8,5,8);
        int hive=SurfaceAssets.state("minecraft:bee_nest");
        world.set(hivePos,hive,19);
        assert updateCommon(predicates,world,hivePos,hive,5,fire)==hive;
        world.bees(hivePos,new int[]{12});
        assert updateCommon(predicates,world,hivePos,hive,5,air)==hive;
        try {
            updateCommon(predicates,world,hivePos,hive,5,fire);
            throw new AssertionError("occupied fresh nest must retain the native fire failure");
        } catch(FeatureRegion.OutOfRegion expected) {
            assert expected.getMessage().equals("Exception generating new chunk");
        }

        var scaffoldPos=new FeatureRegion.Pos(11,5,11);
        int scaffold=FeatureFacts.property(SurfaceAssets.state("minecraft:scaffolding"),"waterlogged","true");
        world.set(scaffoldPos,scaffold,19);
        var joins=new StockTemplateJoins(world,3);
        joins.placed(scaffoldPos);
        joins.finish();
        assert world.state(scaffoldPos)==scaffold;
        assert world.hasBlockTick(FeatureFacts.blockId(scaffold),scaffoldPos);
        assert chunks.get(4).fluidsScheduled.values().stream().anyMatch(t->t.pos().equals(scaffoldPos)&&t.kind()==1);
    }

    private static int updateCommon(FeaturePredicates predicates,FeatureRegion region,FeatureRegion.Pos pos,int state,int face,int neighbor) {
        return CommonNeighborTopology.update(region.facts().shape(state),predicates,region,pos,state,face,neighbor);
    }

    private static Map<String,Object> input(String name) {
        return new LinkedHashMap<>(Map.of("seed","1","settings","minecraft:overworld","level",List.of(-64L,384L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:plains"),
                "feature",Map.of("feature","minecraft:"+name,"placement",STEPS),
                "ops",List.of(List.of("place",0L,0L,8L,0L,8L,"1"))));
    }
}
