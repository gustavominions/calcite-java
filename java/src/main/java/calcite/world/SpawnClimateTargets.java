package calcite.world;

import java.util.List;

/** The pinned noise settings' spawn-target ranges, in quantized climate coordinates. */
public final class SpawnClimateTargets {
    private SpawnClimateTargets() {}

    public record Range(int axis,long min,long max) {
        public long distance(ClimateRouter.Target target) {
            long value=target.coordinate(axis);
            return value>max ? value-max : Math.max(0,min-value);
        }
    }

    private static final List<List<Range>> OVERWORLD=List.of(point(-10000,-1600),point(1600,10000));

    private static List<Range> point(long ridgeMin,long ridgeMax) {
        // The settings store these fields in this order, which is also their sampling order.
        return List.of(new Range(2,-1100,10000),new Range(3,-10000,10000),
                new Range(5,ridgeMin,ridgeMax),new Range(0,-10000,10000),
                new Range(1,-10000,10000));
    }

    public static List<List<Range>> forSettings(String settings) {
        return switch(ClimateRouter.qualified(settings)) {
            case "minecraft:overworld","minecraft:large_biomes","minecraft:amplified" -> OVERWORLD;
            case "minecraft:caves","minecraft:floating_islands","minecraft:nether","minecraft:end" -> List.of();
            default -> throw new IllegalArgumentException("no spawn targets for "+settings);
        };
    }
}
