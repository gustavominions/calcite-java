package calcite.world;

import calcite.data.JsonReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        if (args.length==1) {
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
        System.out.println("Detached feature selection: bounded direct placement and separate decoration shapes");
    }

    private static Map<String,Object> input(String name) {
        return new LinkedHashMap<>(Map.of("seed","1","settings","minecraft:overworld","level",List.of(-64L,384L),
                "source",Map.of("type","minecraft:fixed","biome","minecraft:plains"),
                "feature",Map.of("feature","minecraft:"+name,"placement",STEPS),
                "ops",List.of(List.of("place",0L,0L,8L,0L,8L,"1"))));
    }
}
