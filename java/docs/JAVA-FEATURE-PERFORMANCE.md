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

## Final comparison

Revision 0c389ecec versus the block and leaf lookup changes. The final
instrumented pass used two forks, two warmups and three rounds. The table
shows averages of per-fork medians. Times are milliseconds per request,
allocation is Java worker MB per request, and rate is feature entries per
second. The entry includes terrain, decoration and output construction.

| Case | Java entry ms before → after | Entry/s before → after | MB before → after | Calx round trip ms | Java outside ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| amplified origin | 1813.43 → 1813.26 | 0.55 → 0.55 | 35.96 → 35.06 | 90.57 | 0.53 |
| beach | 383.17 → 390.66 | 2.61 → 2.56 | 30.59 → 30.44 | 56.01 | 0.47 |
| end highlands | 19.25 → 19.54 | 51.94 → 51.18 | 11.56 → 11.56 | 6.87 | 0.32 |
| forest | 306.34 → 307.87 | 3.26 → 3.25 | 29.46 → 29.33 | 49.48 | 0.40 |
| jungle | 324.85 → 329.32 | 3.08 → 3.04 | 30.28 → 30.16 | 52.60 | 0.46 |
| nether wastes | 102.63 → 102.05 | 9.74 → 9.80 | 17.42 → 17.41 | 17.91 | 0.42 |
| snowy plains | 434.11 → 447.77 | 2.30 → 2.23 | 30.91 → 30.72 | 64.85 | 0.53 |
| overworld origin | 441.09 → 439.35 | 2.27 → 2.28 | 37.62 → 37.44 | 95.40 | 0.55 |

The separate uninstrumented sweep measured 3830.3 ms baseline, 3816.5 ms
final and 442.2 ms Calx. The final ratio was 0.116x. The feature sweep
does not establish a meaningful speedup. The retained changes improved the
cached-center generation, lighting and packet pipeline in six-run
comparisons. They reduced allocation there by roughly 4% for block lookups
and a further 3% for leaf distances. Startup cost for the leaf table is
outside the warm pipeline measurements.

## Rejected experiments

The iterative biome tree matched 60,000 recursive decisions and leaf
histories, with no measurable pipeline throughput gain. Reusable placement
callbacks matched the targeted tests and eight sealed cases, but throughput
overlapped the baseline despite lower pipeline allocation. Both were reverted.
Replacing tree extent streams and the temporary set also showed no clear
feature throughput gain and was reverted.

The aquifer dense owner cache matched 16,000 fallback decisions and fluid
marks. A longer fresh-terrain run reduced allocation from about 371 to
309 MB per 192 chunks. Throughput varied around 47–48 chunks/s and the
component pipeline did not improve. The cache was reverted.

## C2 diagnostics

On this Java 21 build, PrintInlining showed hot inlining of perlin and p.
The sample method was too large to inline at some call sites and compiled
separately. Disassembly of the compiled p showed a masked index, an array
length comparison and a conditional branch before the load. The compiled
sample retained repeated permutation loads and bounds branches. Integer
loads use a scaled DWORD address. Byte loads use a zero-extending BYTE
load. The separate perlin body contained rounding, double-to-int and
int-to-double conversions, and double-to-float conversions.

An explicit length guard did not remove most checks. Its fresh-terrain
throughput was about 44.3 versus 47.0 chunks/s and it was reverted.
With 40 warmup chunks per worker, the earlier 26–28 to 20 chunks/s byte
table regression did not reproduce consistently. The assembly differences
alone do not establish the cause of that earlier result.

## Final focused JFR

Six warm repetitions after three warmups produced 547 execution samples for
amplified origin. Inclusive counts were perlin 253, sample 173, p 173,
TerrainNoise.volumePoint 127, TerrainNoise.sample 126, Context.call 124,
ClimateRouter.lambda$compile$3 120, bulkGrid 82 and
DensePlanes.sample 67. Counts overlap. Snowy plains had 121 samples,
including perlin 40 and p 31. Its largest sampled allocation attribution
remained TerrainAquifer.ensureNearby at 44.4 MB. These are sampled
weights over the recording window.

The next high-impact target is fresh terrain noise. No float reordering or
FMA was retained. The native checks cover the eight selected feature cases,
and the focused tests cover block lookups, leaf distances, biome targets and
raw density floats. They do not prove exhaustive server-wide RNG parity.
