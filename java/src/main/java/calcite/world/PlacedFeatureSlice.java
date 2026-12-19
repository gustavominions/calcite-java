package calcite.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bounded, explicit stock placement subset of the detached features probe. */
public final class PlacedFeatureSlice {
    private static final Set<String> NAMES = Set.of(
            "minecraft:forest_rock", "minecraft:huge_brown_mushroom",
            "minecraft:huge_red_mushroom", "minecraft:mushroom_island_vegetation",
            "minecraft:bamboo_no_podzol", "minecraft:bamboo_some_podzol",
            "minecraft:lake_lava", "minecraft:amethyst_geode", "minecraft:underwater_magma",
            "minecraft:disk_clay", "minecraft:disk_grass", "minecraft:disk_gravel", "minecraft:disk_sand");
    private static final Map<String,?> FULL_HEIGHT=Map.of("type","minecraft:height_range","height",Map.of(
            "type","minecraft:uniform","min_inclusive",Map.of("above_bottom",0L),
            "max_inclusive",Map.of("below_top",0L)));
    private static final Set<String> FIELDS = Set.of("seed","settings","level","source","feature","ops");
    private final SurfaceAssets surface;
    private final CarverAssets carvers;
    private final FeatureFacts facts;

    private PlacedFeatureSlice(SurfaceAssets surface, CarverAssets carvers, FeatureFacts facts) {
        this.surface=surface;
        this.carvers=carvers;
        this.facts=facts;
    }

    public static PlacedFeatureSlice open(SurfaceAssets surface, CarverAssets carvers, Path facts)
            throws IOException {
        return new PlacedFeatureSlice(surface,carvers,FeatureFacts.open(facts));
    }

    static boolean supports(Map<?,?> input) {
        if (!input.keySet().equals(FIELDS) || !"minecraft:overworld".equals(input.get("settings"))
                || !List.of(-64L,384L).equals(input.get("level"))) return false;
        if (!(input.get("source") instanceof Map<?,?> source) || source.size()!=2
                || !"minecraft:fixed".equals(source.get("type")) || !(source.get("biome") instanceof String))
            return false;
        if (!(input.get("feature") instanceof Map<?,?> feature) || feature.size()!=2
                || !(feature.get("feature") instanceof String name) || !NAMES.contains(name)) return false;
        if (!(feature.get("placement") instanceof List<?> placement) || !placement(name,placement))
            return false;
        if (!(input.get("ops") instanceof List<?> ops) || ops.isEmpty() || ops.size()>4) return false;
        for (Object raw:ops) {
            if (!(raw instanceof List<?> op) || op.size()!=7 || !"place".equals(op.getFirst())
                    || !coordinate(op.get(1)) || !coordinate(op.get(2))
                    || !coordinate(op.get(3)) || !coordinate(op.get(4)) || !coordinate(op.get(5))
                    || !(op.get(6) instanceof String)) return false;
            long x=(Long)op.get(3),y=(Long)op.get(4),z=(Long)op.get(5);
            if (Math.floorDiv(x,16)!=(Long)op.get(1) || Math.floorDiv(z,16)!=(Long)op.get(2)
                    || x<-30_000_000 || x>30_000_000 || z<-30_000_000 || z>30_000_000
                    || y<-64 || y>=320) return false;
        }
        return true;
    }

    private static boolean placement(String name,List<?> steps) {
        if ("minecraft:bamboo_no_podzol".equals(name)) return steps.isEmpty();
        if (!(steps.size()==3 && steps.getFirst() instanceof Map<?,?> count && count.size()==2
                && "minecraft:count".equals(count.get("type")) && count.get("count") instanceof Long n
                && n>=0 && n<=16 && Map.of("type","minecraft:in_square").equals(steps.get(1)))) return false;
        return switch(name) {
            case "minecraft:amethyst_geode", "minecraft:underwater_magma" -> FULL_HEIGHT.equals(steps.get(2));
            case "minecraft:bamboo_some_podzol", "minecraft:lake_lava" -> heightmap("WORLD_SURFACE_WG").equals(steps.get(2));
            case "minecraft:disk_clay", "minecraft:disk_grass", "minecraft:disk_gravel", "minecraft:disk_sand" ->
                    heightmap("OCEAN_FLOOR_WG").equals(steps.get(2));
            default -> heightmap("MOTION_BLOCKING").equals(steps.get(2));
        };
    }

    private static Map<String,String> heightmap(String kind) {
        return Map.of("type","minecraft:heightmap","heightmap",kind);
    }

    private static boolean coordinate(Object value) {
        return value instanceof Long n && n>=Integer.MIN_VALUE && n<=Integer.MAX_VALUE;
    }

    public TerrainOracle.Result run(Map<?,?> input, List<byte[]> blobs) throws IOException {
        if (!supports(input))
            throw new UnsupportedOperationException("outside the detached stock feature placement slice");
        if (!blobs.isEmpty()) throw new IllegalArgumentException("features takes no blobs");
        return PlacedFeatureOracle.run(input,surface,carvers,facts);
    }
}
