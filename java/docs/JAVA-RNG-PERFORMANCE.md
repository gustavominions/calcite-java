# RNG performance

The gameplay and worldgen streams still produce the same draws. A Legacy
discard now composes powers of the affine state update instead of generating
and rejecting each intermediate draw. The wrapper delegates only for the
two built-in RNGs. Xoroshiro discards by advancing its state directly, without
computing the unused outputs. The Gaussian spare is not cleared by a skip.

On this shared AMD EPYC 9V45 Linux VM, four paired OpenJDK 21 processes per
variant, pinned to one logical CPU per comparison, gave these results:

| Operation | Before | After |
|---|---:|---:|
| Legacy discard 50 plus next int | 63.7 ns | 6.8 ns |
| Legacy discard 262 plus next int | 321.8 ns | 6.3 ns |
| Legacy discard 17,292 plus next int | 22.42 µs | 8.41 ns |
| End island sampler initialization | 22.91 µs | 0.90 µs |

The standalone benchmark outputs ten samples per process and a digest. Compare
the digest first; use the repository baseline `fc68bbd` and the same benchmark
source on each build. End sampler initialization is not End terrain generation.

```sh
javac -cp target/jdk-build/classes -d target/rng-bench tools/benchmarks/{RandomConsumeBench,EndSamplerInitBench}.java
taskset -c 0 java -XX:-UsePerfData -Xms256m -Xmx256m -cp target/rng-bench:target/jdk-build/classes RandomConsumeBench 262 100000
taskset -c 0 java -XX:-UsePerfData -Xms256m -Xmx256m -cp target/rng-bench:target/jdk-build/classes calcite.world.EndSamplerInitBench 1000
```

The stock RNG oracle is an end-to-end adapter workload, not a raw draw timing.
All 182 signatures matched in every invocation against ref `faf2c24c`.
With 25 warmup and 25 measured sweeps per process, Java went from 12,861 to
13,992 cases/s (+8.8%), and native Calx reached 53,954 cases/s. Java did not
beat native on this workload. A separate run on a shared logical CPU was noisy
and favored the baseline, so recheck on dedicated hardware before using this
as a throughput gate.

The new test checks 264 exact streams and the custom wrapper and large-count
paths. `TerrainNoiseTest` and `TerrainDensityTest` pass. The existing
`NoiseTerrainTest` Nether hash assertion fails identically before and after.

## Stock cave and canyon source selection

A target chunk scans 289 source chunks before carving. A nearby target overlaps
most of that window. On multi-noise worlds a terrain worker now retains up to
1,024 climate targets for that scan, comparing the full signed source coordinates
before reuse. Each biome-tree search still runs in order: when two leaves tie,
the original tree's previous leaf breaks the tie. Do not cache the resulting
biome instead. The first or a scattered mask uses the uncached path; custom
carvers, fixed biomes and other source types also bypass this grid.

Compared to `553b8e00503b418f42601ceaa384c22e677b8769` on the same AMD
EPYC 9V45 shared VM, OpenJDK 21.0.13.1, Linux CPU 0, the production mask stage
(including stock climate sampling, RNG and geometry) measured:

| 16-mask itinerary | Before, CPU ms/mask | After, CPU ms/mask | Before → after, wall ms/mask |
|---|---:|---:|---:|
| Adjacent 4×4, stride 1 | 0.818 | 0.494 | 2.477 → 1.872 |
| Scattered 4×4, stride 40 | 1.001 | 0.970 | 1.864 → 1.757 |

Each figure is a median of 4 fork medians, with alternating order; the last 16
of 36 rounds per fork were measured, two alternating seeds. Every round starts
a fresh terrain instance, traverses unique target chunks, and checks the same
mask hash after timing. Adjacent CPU fork medians ranged 0.776–0.880 before
and 0.443–0.566 after. Wall time on shared hardware is noisy; scattered
measurements overlap and are not evidence of a speedup. The ~1.66× adjacent
CPU result is **not** RNG draw throughput, full chunk generation or server TPS.

```sh
# From java/, use the same benchmark source on both classpaths.
javac -cp target/jdk-build/classes -d target/rng-bench tools/benchmarks/CarverNeighborhoodBench.java
taskset -c 0 java -XX:-UsePerfData -XX:ActiveProcessorCount=1 -Xms192m -Xmx320m \
  -cp target/rng-bench:target/jdk-build/classes calcite.world.CarverNeighborhoodBench \
  "$SURFACE_ASSET" "$CARVER_ASSET" 4 36 1  # repeat with stride 40
```

The patched adapter matched all 227 pinned `carvers` outputs for original
Calcite `faf2c24c`. The focused test covers 2,240 signed-coordinate samples,
including colliding grid slots and coordinate overflow, plus alternating
previous-leaf ties on a cache hit. The existing fixture mask hash also passed.
