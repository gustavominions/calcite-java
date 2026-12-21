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
