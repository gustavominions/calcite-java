package calcite.world;

import java.util.List;

final class DensitySelector {
    private DensitySelector() {}

    private interface Choice { int index(float n); }

    static boolean inRange(float n, float low, float high) {
        return n >= low && n < high;
    }

    static int intervalIndex(float n, float[] thresholds) {
        for (int i = 0; i < thresholds.length; i++) if (n < thresholds[i]) return i;
        return thresholds.length;
    }

    static DirectDensitySlice.Root rangeChoice(DirectDensitySlice.Root condition, float low, float high,
                                               DirectDensitySlice.Root inside, DirectDensitySlice.Root outside) {
        return compile(condition, n -> inRange(n, low, high) ? 0 : 1, List.of(inside, outside));
    }

    static DirectDensitySlice.Root intervalSelect(DirectDensitySlice.Root condition, float[] thresholds,
                                                  List<DirectDensitySlice.Root> branches) {
        return compile(condition, n -> intervalIndex(n, thresholds), branches);
    }

    private static DirectDensitySlice.Root compile(DirectDensitySlice.Root condition, Choice choice,
                                                    List<DirectDensitySlice.Root> branches) {
        int axes = condition.axes();
        float low = Float.POSITIVE_INFINITY, high = Float.NEGATIVE_INFINITY;
        for (var branch : branches) {
            axes |= branch.axes();
            var range = branch.range();
            if (range != null) {
                low = Math.min(low, range.min());
                high = Math.max(high, range.max());
            }
        }
        TerrainNoise.Range range = high < low ? null : DensityUnary.bounds(low, high);
        return new DirectDensitySlice.Root(axes, range, new DirectDensitySlice.Sampler() {
            private TerrainNoise.Volume volume;
            private final boolean[] prepared=new boolean[branches.size()];

            @Override public void beginVolume(TerrainNoise.Volume next) {
                volume=next;
                condition.sampler().beginVolume(next);
                java.util.Arrays.fill(prepared,false);
            }

            @Override public float sample(int x, int y, int z) {
                int i = choice.index(condition.sampler().sample(x, y, z));
                return branches.get(i).sampler().sample(x, y, z);
            }

            @Override public float inVolume(int x, int y, int z) {
                int i=choice.index(condition.sampler().inVolume(x,y,z));
                var selected=branches.get(i).sampler();
                if(volume!=null&&!prepared[i]) {
                    // Keep wholly unselected branches unevaluated, including their cache fills.
                    if(selected!=condition.sampler()) selected.beginVolume(volume);
                    prepared[i]=true;
                }
                return selected.inVolume(x,y,z);
            }
        });
    }
}
