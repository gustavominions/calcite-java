# Feature timing and focused profiles

The optional `--case-breakdown` in `tools/bench_hot_paths.py` runs a
separate instrumented pass after the normal benchmark. The Java adapter
enables `-Dcalcite.profile.features=true` for this pass. The feature entry
timer includes validation, terrain, decoration and feature output construction.
The remainder includes framing, JSON, pipes, Python and scheduling. It is a
wall-clock residual and does not isolate each component. Native timings are
round trips and do not measure the native engine directly.

## Eight cases

Windows 11, Temurin 21, two forks, two warmups, three measured rounds.
Values are averages of per-fork medians in milliseconds. All replies were
checked against the sealed reference before timing.

| Case | Java round trip | Java feature entry | Outside entry | Calx round trip |
| --- | ---: | ---: | ---: | ---: |
| amplified origin | 1785.7 | 1785.2 | 0.5 | 91.5 |
| biome beach | 378.6 | 378.2 | 0.5 | 56.8 |
| biome end highlands | 19.1 | 18.8 | 0.3 | 6.9 |
| biome forest | 304.7 | 304.3 | 0.4 | 50.0 |
| biome jungle | 326.3 | 325.8 | 0.4 | 53.4 |
| biome nether wastes | 101.6 | 101.3 | 0.4 | 18.3 |
| biome snowy plains | 433.8 | 433.3 | 0.5 | 65.5 |
| overworld origin | 438.9 | 438.3 | 0.5 | 96.1 |

Amplified origin accounts for about 47% of the sum of Java case medians.
Snowy plains and overworld origin each account for about 11%. Per-case
medians need not sum to the median sweep time. The separate normal sweep
measured 3765 ms Java and 442 ms Calx.

## Focused JFR

After three warmups, six repetitions of each selected case were recorded.
Amplified origin had 553 worker execution samples, with inclusive counts
279 for NoiseLattice.perlin, 183 for NoiseLattice.p, 183 for
NoiseLattice.sample, 178 for TerrainNoise.volumePoint and 111 for
ClimateRouter.Context.call. Snowy plains had 135 samples, including 44
for perlin and 32 for p. Its largest sampled allocation attribution was
TerrainAquifer.ensureNearby, about 40.5 MB across six repetitions.
Counts overlap. Allocation weights are estimates.

An iterative biome tree experiment matched 60,000 recursive results and
leaf histories, but the warm production pipeline was 2.307 versus 2.310
chunks/s. It was reverted for lack of demonstrated throughput gain.

## Block lookups

The state-to-block table and allocation-free property updates matched all
37,840 pinned block states and their property choices. The eight-case
feature sweep showed no clear throughput improvement. On the stock
generation, lighting and packet pipeline, three runs per variant with
three warmup and four measured chunks per worker gave 2.361 versus
2.508 chunks/s, and 3,067 versus 2,943 MB allocated per eight chunks.
All packet witnesses matched. This is a cached-center workload.
