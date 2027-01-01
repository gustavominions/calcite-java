package calcite.world;

import java.util.List;
import java.util.Map;

/** Stock old blended noise and the three built-in base_3d_noise references. */
public final class DensityBlendedSlice {
    private DensityBlendedSlice() {}

    public record Result(Map<String,Object> output, List<byte[]> blobs) {}

    public static Result run(Map<?,?> input, List<byte[]> blobs) {
        if (!(input.get("seed") instanceof String seed) || !(input.get("legacy_random") instanceof Boolean legacy))
            throw new IllegalArgumentException("expected density seed and options");
        long state = Long.parseLong(seed);
        var result = DirectDensitySlice.runRoots(input, blobs, "old blended noise", node -> root(node, state, legacy));
        return new Result(result.output(), result.blobs());
    }

    static DirectDensitySlice.Root root(Object node,long state,boolean legacy) {
        var parameters=read(node);
        WorldgenRandomBits random=legacy?new WorldgenRandom.Legacy(state)
                :new WorldgenRandom.Xoroshiro(state).forkPositional().fromHashOf("minecraft:terrain");
        var noise=new DensityBlended(random,parameters);
        if(!DensityBlended.nativeVolumeEnabled())return new DirectDensitySlice.Root(7,noise.range(),noise);
        // Explicit detached reference volume owns just its latest operation.
        return new DirectDensitySlice.Root(7,noise.range(),new DirectDensitySlice.Sampler(){
            private DensityBlended.VolumeLoan loan;
            public float sample(int x,int y,int z){return noise.sample(x,y,z);}
            public void beginVolume(TerrainNoise.Volume v){loan=TerrainNoise.nativeVolumeEligible(v)?noise.new VolumeLoan(v):null;}
            public float inVolume(int x,int y,int z){return loan!=null&&loan.contains(x,y,z)?loan.get(x,y,z):noise.inVolume(x,y,z);}
        });
    }

    private static DensityBlended.Parameters read(Object value) {
        if (value instanceof String alias) return stock(alias);
        if (!(value instanceof Map<?,?> node)) throw new UnsupportedOperationException("expected stock old blended noise");
        if (!"old_blended_noise".equals(node.get("type")) && !"minecraft:old_blended_noise".equals(node.get("type")))
            throw new UnsupportedOperationException("expected stock old blended noise");
        return new DensityBlended.Parameters(number(node, "xz_scale"), number(node, "y_scale"),
                number(node, "xz_factor"), number(node, "y_factor"), number(node, "smear_scale_multiplier"));
    }

    private static double number(Map<?,?> node, String key) {
        if (node.get(key) instanceof Number n) return n.doubleValue();
        if (node.get(key) instanceof Boolean b) return b ? 1.0 : 0.0;
        throw new IllegalArgumentException("expected numeric blended noise field " + key);
    }

    private static DensityBlended.Parameters stock(String id) {
        return switch (id) {
            case "minecraft:overworld/base_3d_noise", "overworld/base_3d_noise" -> stock(0.125, 160.0, 8.0);
            case "minecraft:nether/base_3d_noise", "nether/base_3d_noise" -> stock(0.375, 60.0, 8.0);
            case "minecraft:end/base_3d_noise", "end/base_3d_noise" -> stock(0.25, 160.0, 4.0);
            default -> throw new UnsupportedOperationException("unsupported blended density reference");
        };
    }

    private static DensityBlended.Parameters stock(double yScale, double yFactor, double smear) {
        return new DensityBlended.Parameters(0.25, yScale, 80.0, yFactor, smear);
    }
}
