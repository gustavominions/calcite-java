# World generation performance, phase 1 and 2

## Decision

Keep the resource-name validation, surface biome indexing, reusable climate
target buffer and primitive ore-position checks. The numerical density
experiments did not show a dependable end-to-end gain and were reverted.
No floating-point reassociation, FMA or SIMD changes were retained.

## Unprofiled measurements

Windows 11, Temurin 21.0.13.1, strict math. The production component benchmark
uses two independent workers, two warmup chunks per worker and two measured
chunks per worker. It runs generation, lighting and packet encoding. It
revisits two centers, so its results include cache reuse. The four runs were
ordered baseline, final, final, baseline. Numbers below are averages of the
two runs, not a statistical confidence interval.

| Metric | d80193905 | 8652f1d2b |
| --- | ---: | ---: |
| chunks/s | 2.091 | 2.299 |
| worker allocation per 4 chunks | 2,564.7 MB | 1,534.3 MB |
| worker CPU per 4 chunks | 3.618 s | 3.274 s |
| chunk p95 | 1,033.5 ms | 927.3 ms |
| GC time per run | 107 ms | 95 ms |

This is about 10% more throughput and 40% fewer allocated bytes for this
workload. All four runs produced the same packet witness. No worker monitor
blocking or waiting was reported by the thread counters.

The distinct-chunk benchmark measures terrain and surface only, excluding
carvers, decoration, lighting and networking. With seed 42, two workers,
eight warmups and twelve measured chunks per worker, baseline was
37.09–37.45 chunks/s and 92.35 MB per 24 chunks. Final was 36.89–39.75
chunks/s and 45.81–45.82 MB. Throughput overlaps. Seeds 0 and -123 also
matched the baseline block hashes. Do not extrapolate the cached pipeline
speedup to a full server or to fresh terrain.

## Changes and experiments

| Change | Evidence | Decision |
| --- | --- | --- |
| Resource location validation | Isolated regex ~815 ns and 2,244 B/op versus ASCII validation ~54–77 ns and 22.7 B/op. Pipeline allocation ~2,565 to ~1,838 MB. | Keep, ac5305c8f |
| Surface biome lookup | Synthetic sweep ~2.60 to ~0.106 MB; pipeline ~2.26 to ~2.22 chunks/s with no measurable allocation reduction. | Keep local allocation reduction, ee15d7951; no pipeline speedup established |
| Climate target buffer | Pipeline ~1,831 to ~1,708 MB; ~2.23 to ~2.24 chunks/s. 64,512 exact targets and biome decisions checked. | Keep, d78e079e9 |
| Ore position checks | Pipeline ~1,708 to ~1,534 MB; ~2.26 to ~2.30 chunks/s. | Keep, 8652f1d2b |
| Flattened ore arithmetic | Exact raw bits and leaf counts passed, but pipeline throughput did not improve reliably. | Revert |
| Dense grid workspace and direct context arithmetic | Dense grid checked 4,997,120 raw floats and output blocks, heightmaps and fluid marks. No reliable throughput gain. | Revert |
| Byte permutation table | Noise golden values passed; isolated noise improved, but distinct terrain fell from ~26–28 to ~20 chunks/s. | Revert |

## Warm native comparison

The existing sealed adapter benchmark used eight feature cases, two fresh
processes per implementation, two warmup rounds and three measured rounds.
The candidate, baseline and pinned release Calx adapter verified the same
golden replies. Timing includes adapter round trips.

| Implementation | Median round |
| --- | ---: |
| Baseline Java | 3,914.685 ms |
| Final Java | 3,817.921 ms |
| Calx native | 439.530 ms |

Java improved 1.025× on this set and reaches 0.115× native throughput.
The earlier 0.108× figure used a different protocol and is not a direct
before/after comparison. These are feature cases, not a full-server score.

## JFR and next steps

Each retained phase was recorded separately with JFR profile settings.
Only worker events in the benchmark's ProfileWindow were counted.
Allocation weights are statistical estimates. CPU counts are inclusive
stack samples and can overlap. The final recording had 174 worker CPU
samples. The top methods were

| Method | Inclusive samples |
| --- | ---: |
| ClimateBiomeSource.Node.search | 36 |
| ClimateBiomeSource.Resolver.findTarget | 36 |
| PlacedBlockFeature.visit | 27 |
| PlacedBlockFeature.lambda$visit$4 | 25 |
| TreeDecoration.place | 22 |
| TreeDecoration.finish | 20 |
| ClimateBiomeSource.Resolver.chunk | 17 |
| OreFeatures.vein | 16 |
| FeatureFacts.shape | 13 |
| FeatureFacts.leafDistance | 12 |

The final sampled allocation weights still point to Pos.move, block indices
and leaf-distance work. No worker monitor/park events were attributed to a
Calcite method in these recordings. JFR thresholds can miss short locks.
Earlier fresh-generation profiling showed NoiseLattice.p and perlin inlined
at hot call sites. JFR cannot establish which individual bounds checks
survived compilation.

1. Profile distinct terrain with longer warmups before changing noise. Use
   assembly or compiler diagnostics to check bounds checks and hash lookups.
   Revisit bulk noise only when a representative profile supports it.
2. Flatten the biome search or use an iterative traversal. Preserve tie
   history, then compare leaf identities and RNG behavior across seeds and
   boundary coordinates. Measure both fresh terrain and the pipeline.
3. Reuse aquifer neighborhood scratch per owner. Compare raw values, fluid
   decisions and native replies before retaining it.
4. Measure tick latency and contention in a real server workload. The
   component benchmark does not measure server ticks.

Run unprofiled timings separately from JFR. The distinct terrain harness is
`tools/benchmarks/TerrainThroughputBench.java`. The native comparison uses
`tools/bench_hot_paths.py` with the pinned release receipt and stock assets.
Keep all numerical changes behind a separate experiment until raw-bit,
branch, RNG and native-oracle checks pass.
