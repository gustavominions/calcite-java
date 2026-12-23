# stock column grid

The stock Overworld and Amplified column path reuses exact X/Z interpolated
planes along Y. Aligned axes select the corner just as the original bulk
sampler does; no weighted zero, changed float order, or new density approximation.
The public raw density path, other dimensions, legacy override and blending
retain their old routes.

Validation: StockColumnGridTest compared 806,400 raw float bits across 3
settings, 5 seeds, aligned/unaligned coordinates, negative and world-border
positions, and 3 vertical ranges. Large Biomes exercises the old fallback.
All 83 sealed terrain cases passed against pinned Calx 3184491e.

Paired persistent adapter benchmark, terrain/amplified-origin and
terrain/overworld-origin, one pinned logical CPU, JDK 21.0.13.1, 512 MiB heap,
30 warm sweeps then 60 timed sweeps per fork, three alternating forks per
variant, complete golden checks before and after each timed interval:
median Java process CPU 64.667 → 57.500 ms (-11.08%);
median adapter wall time 65.421 → 58.362 ms (-10.79%).
See cpu-ab.json for observations (base = a2147f9d, n0 = column candidate).
This is a two-case terrain adapter comparison, not server tick performance.
