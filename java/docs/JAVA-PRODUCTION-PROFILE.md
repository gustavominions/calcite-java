# Java 21 production profile

This audit starts at Java `d81686384` on `perf-hot-paths`, with native Calx
`faf2c24c` and Minecraft 26.4.1 assets. It measures the stock Overworld chunk
component pipeline through decoration, lighting, packet encoding and framing.
It does not measure a running server, sockets, disk, or gameplay TPS.

## Workload and limits

Windows 11, 28 logical processors, Temurin 21.0.13.1+2. Four workers generate
seed 42 at (0, 0) and (-3, 5), with structure generation disabled. Each worker
warms one chunk before the measured chunk. The default uses independent world
owners. The optional `shared` mode uses one owner, so the same two centers
also exercise existing shared noise caches. These are small, repeatable
samples and cannot be extrapolated to a long run of new terrain. Some other
centers currently fail on unresolved generated block entities, which prevents
a representative unrestricted sweep.

The benchmark counts worker CPU and allocated bytes with ThreadMXBean. JFR
execution samples are attributed to the first project frame and apportioned
across measured worker CPU time. Per-method CPU times are estimates, not
instrumented method durations. Allocation sample weights are estimates in
decimal MB/s. Monitor and park events use the recording's 1 ms threshold and
can miss shorter waits. GC counts and durations are JVM-wide. The benchmark
reports chunk latency, not server tick latency.

## Baseline top CPU paths

Independent owners, JFR window 7.171 s, 26.797 worker CPU seconds, 1,389 samples.

| First project frame | Estimated CPU ms |
|---|---:|
| NoiseLattice.p | 4727 |
| ClimateBiomeSource.Node.search | 2103 |
| BiomeZoom.ColumnCorners.corner | 1582 |
| ClimateRouter.Context.call | 1543 |
| TerrainAquifer.substance | 1543 |
| NoiseLattice.perlin | 1505 |
| ClimateRouter.qualified | 1177 |
| OreDensity.lambda$read$5 | 1138 |
| SurfaceTerrain.chunk | 1100 |
| SurfaceTerrain.Cursor.biome | 868 |

The first-frame attribution includes inlined callees. In particular, the
`p` entry does not imply that an isolated array access consumes all that time.

## Baseline top allocation paths

| First project frame | JFR weighted MB/s |
|---|---:|
| ClimateRouter.qualified | 348.9 |
| SurfaceTerrain.Cursor.biome | 104.2 |
| TerrainAquifer.ensureNearby | 67.9 |
| BiomeZoom.ColumnCorners.corner | 56.9 |
| OverworldDenseGrid.sample | 41.9 |
| ClimateRouter.stockBiomeTargetAtQuart | 38.6 |
| OreFeatures.at | 31.6 |
| FeatureRegion.Pos.move | 25.9 |
| NoiseTerrain.Chunk.copyStates | 23.5 |
| NbtCodec.CompoundTag constructor | 22.5 |

Total sampled allocation was 895.0 MB/s, versus 903.2 MB/s from the thread
counters. Stack inspection linked much of the qualified-name allocation to
recursive block-tag expansion. The baseline recorded no monitor-enter events
in the measured workers. Four park events totaled 1109.6 ms and were attributed
outside the project. This is not a measurement of shared-server contention.

## Changes and measured results

Block tags are compiled once into state-ID bit sets. Verified feature facts
are retained per world owner, and immutable feature-order graphs are retained
by ordered biome list. Placement RNG order is unchanged. The caches are scoped
to their owner and published safely across workers.

Unprofiled alternating base/final/final/base runs, four chunks per process:

| Owners | Base chunks/s | Final chunks/s | Base allocated MB | Final allocated MB |
|---|---:|---:|---:|---:|
| Independent | 0.574, 0.548 | 0.578, 0.587 | 6500, 6512 | 4561, 4553 |
| Shared, warm repeated centers | 2.779, 2.945 | 3.656, 3.612 | 4516, 4515 | 2568, 2561 |

Independent-owner allocation fell about 30%. Its small throughput difference
is inconclusive. Shared-owner throughput rose about 27% in this warm,
repeated-center workload and allocation fell about 43%. All runs produced the
same canonical packet witness. Canonicalization sorts compound keys only.

The final shared cold JFR run measured 0.325 chunks/s with no warmup and
315 ms of worker monitor blocking by ThreadMXBean. JFR recorded 14 monitor
entries, including 94.5 ms attributed to first-use feature facts and 36.3 ms
to schedule initialization. This run includes profiling overhead and cold
initialization. The largest sampled CPU frames were NoiseLattice.p, SurfaceTerrain.chunk
and ClimateBiomeSource.Node.search. Parks totaled 2420.4 ms outside project
frames. The data does not establish a hot steady-state lock.

The cold shared JFR monitor-enter attribution was as follows.

| First project frame | Recorded blocked ms |
|---|---:|
| StockWorldGeneration.featureFacts | 94.520 |
| FeatureFacts.schedule | 36.314 |
| CarverTerrain constructor | 3.497 |
| SurfaceTerrain.chunk | 2.142 |
| StockDecorator.place | 1.161 |
| PlacedBlockFeature.readFeature | 1.067 |
| StockWorldGeneration.begin | 1.028 |

Only seven project frames had recorded monitor entries. The thread-counter
total and JFR event total differ because of event thresholds and boundaries.

A focused sealed native replay verified eight feature cases across Overworld,
Nether and End. Adapter round trips took 3985 ms Java and 431 ms native for
the selected sweep, or 0.108x native throughput. This is one fork and one timed
round, with verification and warmup. It is not a full-server comparison.

All 318 pinned block tags were compared against recursive expansion for all
37,840 states. The schedule test checks ordering and concurrent reuse.
OreCornerReuseTest and the focused native replay passed. The full parity
inventory and a real two-client server session were not rerun.

## Tick scheduler experiment

The existing RegionBenchmark runs 150 synthetic ticks over 64 independent
regions with 30,000 arithmetic iterations per region. These numbers are
scheduler microbenchmarks, not real gameplay latency.

| Workers | p50 ms | p95 ms | p99 ms |
|---|---:|---:|---:|
| 1 | 4.536 | 4.843 | 5.138 |
| 2 | 2.496 | 2.794 | 3.040 |
| 4 | 1.354 | 1.558 | 1.741 |
| 8 | 0.951 | 1.185 | 1.275 |

The checksum matched for all worker counts. No GC collections were reported
in the timed windows.

## Priorities

| Work | Expected impact | Risk | Effort |
|---|---|---|---|
| Fuse dense Overworld noise evaluation and specialize graph nodes | High potential, unproven | High | High |
| Batch biome tree search and surface biome lookup while preserving tie history | High potential, unproven | High | High |
| Reuse aquifer neighborhood state within owner-local batches | Medium potential | High | Medium |
| Retain immutable tag and feature schedules | Measured allocation reduction | Low | Medium |
| Inspect shared owner initialization and noise cache under cold contention | Unknown | Medium | Medium |
| Batch interpolation with Vector API | Kernel-only potential | Medium | Medium |
| Palette, frame and compression fast paths | Low in this workload | Medium | Medium |

Generation dominates this workload. Lighting and encoding were small in the
measured phase totals. Before changing numerical kernels, compare raw float
bits, branch decisions, RNG consumption, chunk sections and native oracle
outputs across seeds and coordinates. Amdahl's law limits the benefit of
optimizing a single sampled frame. No 2x–10x end-to-end gain has been shown.

The detached Vector API experiment compares 1,048,579 finite float outputs
including signed zeros. On this machine it measured roughly 4.5–6.8 ms
vector versus 12.2–14.2 ms scalar, using preassembled arrays. Production
layout and gather costs are excluded. No vector or FMA code is enabled in
production. FMA can change rounding and requires separate parity evidence.

## Reproduce

Compile main sources with Java 21 and include `src/main/resources/` on the
classpath. Compile `tools/benchmarks/StockChunkPipelineBench.java` and
`tools/benchmarks/ProductionProfileBench.java` against those classes. The
benchmark takes the following arguments in order.

```text
ProductionProfileBench 4 1 1 SURFACE CARVERS FEATURES STRUCTURES BUNDLE [shared]
```

Use the pinned assets from the parity asset export. For JFR, configure
`profile.jfc` with method and allocation profiling high, execution sampling
at 5 ms, locking and park thresholds at 1 ms, and enable
`calcite.ProfileWindow`. Start with
`-XX:StartFlightRecording=filename=production.jfr,settings=profile.jfc`.
Then run the summarizer with the measured worker CPU seconds.

```text
python tools/summarize_production_profile.py production.jfr --cpu-seconds 26.797 --output summary.json
```

For the detached vector experiment, compile and run
`VectorInterpolationBench.java` with `--add-modules jdk.incubator.vector`.
The native comparison uses `tools/bench_hot_paths.py` with the pinned native
adapter and its receipt. See its `--help` for asset and classpath options.
