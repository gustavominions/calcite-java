# Native masked stock cave volume

The masked cave volume is selected by default only under the existing
guarded ordinary primitive early proof. Set
`-Dcalcite.referenceNativeCaveVolume=false` to use the previous scalar
cave corner source. The primitive early proof, previous blended-volume
flag and post-only fallback remain unchanged. The scoped performance
decision below documents both the short-warmup regression and
confirmed steady-state improvements.

## Source owner

The prior isolated early-terrain JFR had 155 execution samples;
31 included StockCaveDensity. This is inclusive stack attribution,
not 20% promised runtime improvement. The existing scalar cave
source dispatches the selected noise stacks separately at each
main-grid corner. Native sampler.calx `fill_body` Choice and Select,
`choose_by_cells`, and `fill_masked` Noise instead prepare branch
masks across the active volume, with direct per-octave volume
operations. The previous native lattice volume-run port makes this
true source owner available without changing its arithmetic.

Native Calcite revision `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0faa92327a95489169732761d34c24ce9a7`.

| Source | SHA-256 |
| --- | --- |
| src/worldgen/sampler.calx | bfd3cfde1682a967bbec2b234dbbf8ae2e8fe9749a04cbe4631067669c970967 |
| src/worldgen/density.calx | 30422cae1d0abb36f57abc5fbe6b790b229ead104be1527a36e83b826ad5f526 |
| src/worldgen/noise.calx | 8a0b595739ec022893b4de97d19493be79bc9b738515fc5e2a52a2eea8c31c54 |
| src/worldgen/noise_simd.calx | 7bbe41753be0c1542b4ae5605c2be25f038f7354f8a4a8e20e5e83d2a17a5321 |

The immutable seeded cave source keeps its exact scalar fallback.
The new bounded volume scratch has nine contiguous f32 planes and
four byte masks/selector planes, maximum 1,225 active coordinates,
plus two 49-value Y-only alpha planes and one existing bounded
Perlin axis/run scratch. It belongs to the sampled Context and is
reused only across its own cuts. No output survives into another
cut: each active word is written before use, each mask prefix is
rewritten, and accumulation planes start at positive zero.
There is no global or coordinate result cache.

The shallow/deep choice is the original `[-1000000,1.5625)`
interval. Only deep lanes sample the cheese/layer, spaghetti 2D
and pillar source owners. The roughness and pillar zero masks retain
their original product selection semantics. Native rarity selector
branches are grouped by their exact thresholds, with no unselected
branch sampled and each selected amplitude applied **after** the
noise stack's f32 accumulation. The native volume kernel prepares
axis values and shared vertical-cell gradient terms, maintaining
the existing f64 coordinate scales, f32 operation order, mask and
octave semantics. All scalar math, including the clamp and signed
zero rules, is unchanged. This ports the actual volume Select/Choice
owner; it does not invent speculative Min/Max interval pruning.

The early proof's first tile is filled exactly as before. Its
existing proof then needs all remaining main lattice corners, so
only the remaining unsampled slots can use the new volume owner;
all first-tile slots remain untouched. The exact decoded stock
terrain table SHA-256 gate
`96acdd410dfa94246e799bd152e4f94fcda8f79e6ac6433e5d4ee04196e62935`
and existing ordinary material-only early guards still apply. The
three main roots 276/488/557 select their verified terrain inputs
157/474/543. The original Y-only lower slide (96) and upper
slide (97/439) generate the mask for cave sampling (both alpha
nonzero); native Lerp branch selection and arithmetic, neutral
beard and 0.64f multiplication retain exact order. Elevation is
still the original XZ axis owner at node 243. If an owner does not
match, this preparation does nothing and the original lattice
requests the exact scalar corners. Given, blended, beard, legacy,
general raw density, face reuse, singleton and foreign volumes
do not receive this optional path. No additional terrain, device
or provider authority is introduced.

## Exact direct native receipt

Pinned native adapter binary SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.
Actual native density rig, cached=false, legacy_random=false, one
function per case, one empty blob. The inline authored root uses
the exact native stock named subgraphs
`minecraft:overworld/caves/entrances`,
`minecraft:overworld/caves/spaghetti_roughness_function`,
`minecraft:overworld/caves/spaghetti_2d`,
and `minecraft:overworld/caves/pillars`. Define the following root
around each constant terrain t, using the native JSON fields
left/right, input, and when_in_range/when_out_of_range:

- L = mul(square(noise(cave_layer, xz=1, y=8)), 4)
- C = add(clamp(add(noise(cave_cheese, xz=1, y=0.6666666666666666), 0.27), -1, 1),
  clamp(add(mul(t, -0.64), 1.5), 0, 0.5)).
- P = range_choice(pillars, -1000000, 0.03, -1000000, pillars).
- deep = max(min(min(add(L,C), entrances), add(spaghetti_2d, roughness)), P).
- shallow = min(t, mul(entrances,5)).
- root = range_choice(t,-1000000,1.5625,shallow,deep).

For each of three seed/place pairs run the four constants
-0.75, 1.5, 1.5625, 3.0, followed in each case by the two volumes
below. The case index i is zero based.

| i | seed | bx | bz |
| --- | --- | --- | --- |
| 0 | 0 | -48 | 80 |
| 1 | 42 | 1200 | -1200 |
| 2 | 7691288805808601729 | 20096 | 20112 |

Volume order (width,height,depth,x,y,z,stepX,stepY,stepZ):
`(5,49,5,bx,-64,bz,4,8,4)` and
`(3,9,4,-16777219+i,-80,33554427-i,7,16,5)`.
The 12 native responses contain one f32 blob each, 24 volumes,
15,996 values / 63,984 bytes, combined SHA-256
`91c9656a5cc8e265e972766673d0ef5dd2deab19ebcc5cd36a2cd5b73f7fabc3`.
Each response's root metadata is axes=7 and range hex
[c0216470,419a8ff2]; the direct Java test compares the numeric
blob, not a separately implemented range codec. Actual local
receipt JSON SHA-256
`776fbd6e09fd34c8062fe00aa5f4663fa6d68da64aea35c6eec2cbaae296ea2e`.

`NativeCaveVolumeTest` recomputes the native digest directly from
the new masked volume and compares every output word with the
existing scalar owner. It also verifies 2,202 mixed active lanes
(735 deep), 1,797 untouched poison inactive lanes, exact selected
elevation call counts, interleaved seed and extent reuse, and
all-inactive, undersized, aliased and oversized refusal controls.

## Exact whole and cold regression

All explicit cave-volume runs passed:

- NativeEarlyAquiferTileProofTest: 5,760 native layer decisions /
  46,080 rows, normalized SHA
  `7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`,
  720 earlier sky-pruned layers, 734,464 poison untouched solved
  slots and 162,560 exact unknown raw f32; 49 admission refusals.
- NativeOwnedDensityScratchTest: 84 whole native frames /
  7,741,440 states / 690,944 bytes, 36 raw frames / 891,648 f32,
  poisoned independent context reuse.
- NativeGivenFillCrossTest: 14 actual native ordinary/given CPU
  cuts / 140,664 packed words / 1,890 aquifer cells /
  950,272 carve checks / 3,628 schedules, native SHA
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
  Also passes default and both blended+cave explicit flags.
- NativeStockGeneratedSectionsTest: nine columns / 98 sections /
  401,408 cells / 92,869 raw and 95,589 packet bytes / seven
  actual cold MCA reopens, no wrong profiles.
- NativeSurfaceHandoffTest: 565,248 blocks / 4,608 heights /
  8,832 biome cells / 505 marks; 781 actual structure-adapted
  and 4,307 carved.
- AquiferNearest12Test: 65,536 exact native SIMD quartets and
  98,304 physical cold raw-terrain states, SHA
  `f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

This is native source and binary/cold correctness evidence.
No whole-server, official-client, full upstream revision or GPU
claim is made.

Preserved regression log SHA-256 `d73efe8dc449f69fa83260553a432c702f8b3ba9400cab2c4effe13197e9aaec`.


## Isolated comparison

Six fresh JVMs, CPU 7, OpenJDK 21.0.13.1, 500 MiB fixed heap,
SerialGC, ActiveProcessorCount=1. Both lanes use the same candidate
classes, existing primitive early proof true, former post-density
and native blended-volume flags false. A leaves batched cave volume
false; B sets only that flag true. The existing
`NativeAquiferTileRowsTest bench` warms four identical 48-chunk
batches before three measured batches per fork (order A/B/B/A/A/B).
Every measured output compares the full block/height/mark stream,
all 18 SHA-256
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | lane | median wall ms | median caller CPU ms | allocated bytes |
| ---: | :---: | ---: | ---: | ---: |
| 1 | A | 175.111 | 123.816 | 38,067,264 |
| 2 | B | 224.998 | 107.148 | 40,524,288 |
| 3 | B | 260.129 | 115.778 | 40,692,608 |
| 4 | A | 134.562 | 119.601 | 38,067,264 |
| 5 | A | 135.812 | 120.551 | 38,067,264 |
| 6 | B | 244.851 | 113.289 | 40,687,648 |

Median of fork medians: A/B wall 135.812/244.851 ms (**+80.29%**);
caller CPU 120.551/113.289 ms (-6.02%); allocated bytes
38,067,264/40,687,648 (+6.88%). All three paired CPU values
favor B and all three elapsed-time pairs disfavor B. The
wall/CPU disparity is observed, not an established scheduler
or GC diagnosis. Raw local benchmark JSON SHA-256
`3221708b7a3b5f530ff7322b6291129b4d06548f370523b2715533a79eef9e95`.

The independent raw two-frame adapter confirmation uses the pinned
native binary and official stock assets above, CPU 8 with
`amplified-origin` and `overworld-origin`, identical 747 input
bytes SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
56,976 output binary bytes per sweep, SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`.
Nine fresh processes, fixed 512 MiB Java heap and the same
candidate classpath, primitive true and other reference flags
false. Order A/B/N/B/N/A/N/A/B; each 150 warmup and 60 measured
sweeps, plus initial and final checks. N is actual pinned Calx.
Every result object and binary blob compares to the independent
native result after each sweep: 3,816 verified frames after
six exact preflight frames.

| lane | p50 wall ms | p95 wall ms | median fork mean process CPU ms/sweep |
| --- | ---: | ---: | ---: |
| Calx N | 10.444 | 11.058 | 10.667 |
| Java primitive A | 30.329 | 44.412 | 31.500 |
| Java masked cave B | 27.053 | 34.547 | 28.500 |

B improves p50 **10.80%**, p95 **22.21%** and process CPU
**9.52%** on this two-frame workload. All three interleaved
pairs favor B on p50 and CPU, two of three favor B in p95.
B is still 2.59x slower than Calx p50. Local raw benchmark JSON
SHA-256
`39228e7998d6d79de641cc8b91bf224207776545032a661f964c8346454e2c46`.

Despite the real raw two-frame gain, the measured short-warmup
48-chunk elapsed-time regression was material and consistent.
The candidate initially remained explicit pending diagnosis and
a separately authorized long-warm confirmation (below).


### One bounded diagnostic pair (not a speed benchmark)

To distinguish short-batch added terrain work from JVM startup
competition, repeat exactly that 48-chunk workload once per lane
with four warmup batches and three measured batches, same JVM/CPU
settings and exact full hash for every batch. Outside the timed
body take caller and process CPU, GC count/time, cumulative
compilation time, Linux `/proc/thread-self/schedstat` runtime and
runnable queue wait, CPU7 steal ticks, and GC/safepoint logs.
MXBean and proc snapshots are diagnostic, not an alternative
performance benchmark. Compilation time is elapsed compilation
activity, not the compiler's exact CPU consumption.

| lane/batch | wall ms | main CPU ms | process CPU ms | runnable wait ms | compilation ms | GC ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A1 | 190.805 | 137.671 | 190 | 57.957 | 105 | 0 |
| A2 | 133.925 | 119.943 | 130 | 13.996 | 23 | 0 |
| A3 | 176.821 | 118.589 | 180 | 12.380 | 7 | 51 |
| B1 | 292.924 | 142.325 | 290 | 155.957 | 279 | 0 |
| B2 | 237.034 | 116.585 | 240 | 124.679 | 68 | 0 |
| B3 | 181.107 | 107.962 | 180 | 59.999 | 125 | 11 |

All six complete block/height/mark hashes match. The measured
wall disparity aligns with significantly greater runnable queue
wait and real additional total-process CPU while compilation is
still active; the candidate's main terrain CPU is lower in the
last two batches. Main-thread runtime plus queue wait accounts
for most elapsed time outside GC. The compilation delta totals
135 ms A versus 472 ms B. This is consistent with JIT competition
for the pinned CPU during short warmup, not merely added source
arithmetic or pure external host scheduling noise. CPU7 steal
was zero except one tick in B1. GC logs show a measured Young
pause of 51.407 ms A and 10.657 ms B, so added measured GC
does not explain the candidate's slower wall. The additional
compilation startup cost is real; the primary long-warmup raw
adapter improvement did not by itself establish the broad
48-chunk steady-state result. This motivated the final isolated
long-warmup confirmation below.

Local diagnostic SHA-256:
- A snapshot log `eb833f0242734d889050e80c262bf76b3d1acf7ffaec61c043d306ecd3f97a88`;
  B `f2daec3627b18a6c9050499445a5a586a1091bb1319100b53f172a639f8746fb`.
- A GC log `d2186c0670dbca27a58ce12d867112307a58372031c713a1252dbb2c9ed7b562`;
  B `5f35117f47a3f6b7be7fa2659c2976a224c870c9243a31a636a95c7fdb9c1595`.


### Final long-warm broad confirmation and promotion

The final authorized broad experiment uses the identical corpus,
CPU 7/JVM/heap/SerialGC/ActiveProcessorCount=1 and six fresh
interleaved processes A/B/B/A/A/B, but warms 30 full 48-chunk
batches (rather than four) before three measured batches per
fork. Each warmup and measured output is verified against the
same complete digest, with all 180 warmup and 18 measured
batches exact. Measure process CPU plus caller CPU and allocation,
and report warmup cost separately. Snapshot instrumentation
is outside the measured fill. Compilation activity during
measurement is materially lower than in the short-warmup
diagnostic.

| fork | lane | median wall ms | median caller CPU ms | median process CPU ms | allocated bytes |
| ---: | :---: | ---: | ---: | ---: | ---: |
| 1 | A | 124.672 | 120.977 | 120 | 38,065,728 |
| 2 | B | 102.196 | 102.139 | 110 | 40,512,832 |
| 3 | B | 102.888 | 101.584 | 100 | 40,512,832 |
| 4 | A | 124.744 | 121.496 | 130 | 38,065,728 |
| 5 | A | 121.062 | 120.190 | 120 | 38,065,728 |
| 6 | B | 113.854 | 103.179 | 110 | 40,512,832 |

| lane | median wall ms | median caller CPU ms | median process CPU ms | allocated bytes |
| --- | ---: | ---: | ---: | ---: |
| A | 124.672 | 120.977 | 120 | 38,065,728 |
| B | 102.888 | 102.139 | 110 | 40,512,832 |
| difference | -17.47% | -15.57% | -8.33% | +6.43% |

All three paired forks favor B on wall, caller CPU and process CPU.
No GC in the median measured batch for either lane. Median per-fork
compilation delta A 3ms, B 6ms; median runnable wait 3.583ms A,
4.930ms B. The real allocation increase remains documented.

| warmup incl. construction/verification (30 batches) | median A | median B |
| --- | ---: | ---: |
| wall ms | 10,761.920 | 10,964.294 |
| process CPU ms | 10,700 | 10,900 |
| GC ms | 48 | 36 |
| compilation ms | 3,143 | 4,423 |

Warmup is +1.88% wall and +1.87% process CPU with +40.73%
compilation elapsed activity. This is not a cold-start improvement.
The short-warmup regression remains relevant to startup/JIT-sensitive
uses. Local long-warm benchmark JSON SHA-256
`dd881d661ef6428da670e09a13ab4e17997e9f927d294b375a31c5dc19776944`.

The two separate sustained workloads now support making the
bounded stock cave volume default in the existing early
proof: long-warm broad p50 -17.47% wall and -15.57% caller CPU;
actual two-frame native adapter p50 -10.80%, CPU -9.52%.
The Java two-frame result remains 2.59x slower than Calx,
not whole-server performance parity. The exact previous scalar
cave route is retained via
`-Dcalcite.referenceNativeCaveVolume=false`, and the independent
early proof/post-only flags and exceptional-route fences are
unchanged.

Only the selection flag's default was changed after the final
measurement. The promoted default passed the direct 15,996-f32
native witness, all early proof/mask, whole/raw, given-fill/carve,
section/cold MCA, surface/carver and cold raw physical regressions
listed above. In addition, explicit cave false, explicit early
false, and explicit post-only each match the same 14 native
given-fill/carve cuts. The earlier both-flags explicit check
was also exact. No stage, raw result or authority was relaxed.
Promoted regression log SHA-256
`5b2532673fea5c10dc4d767922c6ce1568a9c7c6b07111321f8be85283254503`.
