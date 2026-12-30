# Native fixed noise layer sequence

The existing seeded noise stack's layers are created once and never
changed. Store that sequence in a private array, as the existing
`perf-hot-paths` snapshot does and native `worldgen.noise.Stack`
models, instead of an immutable List with an iterator on each sampled
point. The original layer order, per-layer frequency/amplitude,
permutation, smeared scale, f32 multiplication and accumulation,
f64 coordinate operations and native exported layer constants are
unchanged. The array is copied on construction and not exposed.

## Validation

All 1,001 sealed native noise cases for source `0a957126`, 36 native
stock density frames (891,648 raw f32), and the independent native 14
stock plan byte bodies (1,006,046 bytes across two seeds) remained
exact. Native source/layer/axis export, all seven presets, and the
independent `TerrainNoiseTest` hashes also passed.

JFR of the actual two-frame S307 pre-surface workload had 818 execution
samples, 98 in the immutable-list iterator, and about 1.325 GB of
sampled allocation weight at that iterator. The array eliminates this
iterator by construction.

On CPU 8, JDK 21, Xms/Xmx 512 MiB, alternating A/B/B/A/A/B, three
processes per variant, 100 warm + 50 measured sweeps, the same original
two `TerrainOracle` frames (input SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`)
were exact in every sweep (1,824 native-golden frames). Latency remains
mixed: pooled p50 52.524 → 52.418 ms, p95 104.694 → 108.916 ms, median
process CPU 60.4 → 59.8 ms. Two of three paired wall/CPU medians favored
the array, not a robust latency improvement on this shared machine.

An independent thread allocation counter on the **same actual
`TerrainOracle.run` owner and exact native raw input/output bodies**
used four fresh JVMs (A/B/B/A), 60 warm and 30 measured sweeps each,
CPU 8, 512 MiB. Both native payloads (26,972 and 30,004 bytes) were
verified each time, 720 complete native frames including warm sweeps:

| Variant | Per-process median allocated bytes per complete sweep |
|---|---:|
| Original List | 11,298,160 / 11,309,552 |
| Private array | 7,380,240 / 7,389,456 |

Median of the two process medians: 11,303,856 → 7,384,848 bytes,
**3,919,008 fewer bytes per sweep (34.67%)**. This is a scoped memory
improvement, not a Calx comparison, server TPS or latency claim.

To reproduce the allocation measurement after a normal build, compile
`java/tools/BenchmarkStockTerrainAllocation.java` against the compiled
production classes. Run its `calcite.world.BenchmarkStockTerrainAllocation`
main with the checked-in
`java/src/test/resources/native-stock-terrain-allocation/cases.json`
path, 60 warm sweeps, 30 measured sweeps, and the same JVM settings.
Compare independently compiled original and candidate classpaths.
