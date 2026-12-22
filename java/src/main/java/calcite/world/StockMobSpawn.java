package calcite.world;

import java.util.random.RandomGenerator;

/** Mob.finalizeSpawn for a newly constructed resident, before any species-specific monster draws. */
public record StockMobSpawn(double followBonus,boolean leftHanded){
    public static StockMobSpawn draw(RandomGenerator random){
        double follow=0.0+0.11485000000000001*(random.nextDouble()-random.nextDouble());
        return new StockMobSpawn(follow,random.nextFloat()<.05F);
    }
}
