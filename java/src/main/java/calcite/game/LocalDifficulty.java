package calcite.game;

import java.util.Map;
import java.util.Objects;

/** New-mob local difficulty formula translated from world/difficulty.calx. */
public record LocalDifficulty(Base base, float effective) {
    public enum Base { PEACEFUL, EASY, NORMAL, HARD }
    private static final float[] MOON = {1, 0.75F, 0.5F, 0.25F, 0, 0.25F, 0.5F, 0.75F};

    public LocalDifficulty { Objects.requireNonNull(base); }

    public static LocalDifficulty at(Base base, long total, long inhabited, float moon) {
        if (base == Base.PEACEFUL) return new LocalDifficulty(base, 0);
        float scale = .75F;
        float global = clamp(((float) total + -72_000F) / 1_440_000F, 0, 1) * .25F;
        scale += global;
        float local = 0;
        local += clamp((float) inhabited / 3_600_000F, 0, 1) * (base == Base.HARD ? 1 : .75F);
        local += clamp(moon * .25F, 0, global);
        if (base == Base.EASY) local *= .5F;
        scale += local;
        return new LocalDifficulty(base, base.ordinal() * scale);
    }

    private static float clamp(float value, float low, float high) {
        if (value < low) return low;
        return value <= high ? value : high;
    }

    public float special() {
        if (effective < 2) return 0;
        return effective > 4 ? 1 : (effective - 2) / 2;
    }

    public boolean hard() { return base == Base.HARD; }

    public static float moonBrightness(int phase) { return phase >= 0 && phase < MOON.length ? MOON[phase] : 1; }

    public record Moon(float dimension, Map<Integer, Float> biomes) {
        public Moon { biomes = Map.copyOf(biomes); }
        public float inBiome(int biome) { return biomes.getOrDefault(biome, dimension); }
        public boolean varies() { return !biomes.isEmpty(); }
    }
}
