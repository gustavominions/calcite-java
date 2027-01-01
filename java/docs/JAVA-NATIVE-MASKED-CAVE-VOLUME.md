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

## Explicit strict shallow minimum mask

The historical performance branch
`87ae848d0017d90c000c54e49215c930f1593f9b` has a strict
finite stock shallow-min prebound in its scalar StockCaveDensity.
The current native masked-volume route previously evaluated
the rarity selector and both spaghetti 3D noise stacks in every
active cave lane. Import only that exact algebra into the
authenticated bounded stock volume owner, not the older scalar
LastCells, saturation, or a general density approximation.

Enable the candidate with
`-Dcalcite.referenceStockShallowMin=true`; off by default.
The existing authenticated stock graph/ordinary early corner
guard, bounded world coordinates, normal nonsmeared layers,
finite weights/parameters/range and finite coordinate scales
must all hold. All other scalar, deep, foreign, blended, given
and untreated paths remain as before. The additional thickness
plane and needed mask belong to the existing scratch context
and are allocated lazily only on this candidate.

For a shallow lane, after the original entrance, roughness and
thickness calculations, the original result is

`min(terrain, 5*min(entrance, rough+clamp(max(abs(a),abs(b))+thickness,-1,1)))`.

The two seeded stock spaghetti noise stacks have finite amplitudes
and frequencies, no smear or exceptional coordinate input; their
wrapped ordinary lattices have finite bounded gradient/fade/lerp
arithmetic. Therefore `max(abs(a),abs(b)) >= 0`. Define the actual
binary32 operands with the source zero-multiply semantics:

- `known = min(terrain, mul(entrance,5))`
- `lower = mul(rough + clamp(thickness,-1,1),5)`

If both are finite and nonzero, the component operands are finite,
and `known < lower` strictly, monotonic addition, clamp and positive
multiplication prove that the omitted branch cannot win. Emit
`known` directly; do not sample the rarity or two selected noise
stacks for that lane. Ties, signed-zero comparisons, NaN/nonfinite
inputs, the deep branch and an unproved noise source run the
original volume expression. This is the same finite monotonic
proof as the historical scalar lane, applied via the native
Min/Select masked-volume pattern; no changed octave ordering,
amplitude math, cross-cut result cache or speculative bound.

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. `sampler.calx`'s
finite Min skip/masked-fill owner SHA-256
`bfd3cfde1682a967bbec2b234dbbf8ae2e8fe9749a04cbe4631067669c970967`.
The existing decoded stock table identity and the full-volume
raw arithmetic proof remain authoritative.

The old early-fill JFR (before the current cave volume and tile
writer defaults) has 155 execution samples; 73 include NoiseLattice,
34 include StockCaveDensity, 23 include DensityBlended. These are
inclusive historical stack attributions rather than current speed
estimates. `StockShallowMinOwnerTest` counts in the six actual
two-frame benchmark fills (the original amplified-origin and
overworld-origin seeds/positions, actual sky-pruned extent):
2,326 of 4,473 active remaining main-cave lanes omitted (3,409
shallow lanes), 6,978 logical rarity/spaghetti stack-lane samples
not requested. The first tile's original point source stays
untouched. Three additional Large Biomes cuts exercise the same
owner. This is reduced work, **not** a measured throughput claim.

Untimed correctness with the candidate explicitly enabled:

- `NativeCaveVolumeTest --shallow-min`: 15,996 independently native
  f32 and 2,202 mixed active lanes, 1,797 untouched poison slots,
  original cave hash
  `91c9656a5cc8e265e972766673d0ef5dd2deab19ebcc5cd36a2cd5b73f7fabc3`.
  4,125 of 16,716 bounded active lanes omitted; unadmitted
  non-normal source and exterior cuts decline, all-inactive and
  invalid shape controls unchanged.
- `NativeEarlyAquiferTileProofTest`: 5,760 actual native layer
  decisions / 46,080 rows, 720 sky-pruned layers, 734,464 untouched
  poison slots, 162,560 unknown raw f32, first-tile and 49 existing
  refusal controls exact.
- `NativeOwnedDensityScratchTest`: 84 native whole frames,
  7,741,440 states / 690,944 bytes, 36 native raw frames / 891,648
  f32, interleaved scratch poisoning exact.
- `NativeGivenFillCrossTest`: 14 ordinary/given CPU fills,
  140,664 packed words, 1,890 aquifer cells, 950,272 native carve
  checks, 3,628 marks and original exact hash
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
- The existing actual Calx rig adapter and the Java candidate
  matched **83/83** sealed terrain frames, result metadata and
  every binary blob byte (1,105,852 bytes in total). Every prior
  native sealed digest was independently verified. To replay:
  `python3 java/tools/reference/verify-native-stock-shallow-min.py PINNED_NATIVE_CHECKOUT PINNED_ADAPTER JAVA_CLASSPATH VERIFIED_STOCK_ASSET_DIR`.

The feature remains opt-in until separately measured on the
complete exact two-frame protocol and broad warm terrain workload.
No default, whole-server speed, TPS or Calx timing claim follows.

### measured acceptance at 423ea6f (remain optional)

Base Java revision `423ea6fd4b1062ec0f62ba6c8d0d75d080f3caf9`
with the candidate compiled as a small overlay. Both lanes used the
same classes; A explicitly disabled the strict shallow min property
and B enabled it. The other ordinary native early/volume/tile
defaults were unchanged. No writer variant was included. All
project work halted for the separate CPU-isolated protocols below
(underlying host remains shared). OpenJDK 21.0.13.1+2 Debian,
AMD EPYC 9V74.

**Actual raw two-frame A/B.** CPU 8, fixed 512 MiB heap, six
fresh JVMs ABBAAB, 150 warm and 60 measured sweeps each, with
initial/final checks. Same 747-byte input SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`
and 56,976-byte binary output SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`.
Each sweep compared every actual native result object and raw
blob; all 2,544 frames and six independent native preflight
frames exact. Each fork's process CPU is its mean per measured
two-frame sweep.

| fork | lane | p50 ms | p95 ms | process CPU ms/sweep |
|---:|:---:|---:|---:|---:|
| 1 | A | 24.998 | 32.666 | 26.167 |
| 2 | B | 25.737 | 30.996 | 26.500 |
| 3 | B | 24.877 | 30.375 | 26.000 |
| 4 | A | 26.046 | 50.298 | 30.667 |
| 5 | A | 25.309 | 32.720 | 26.667 |
| 6 | B | 26.085 | 37.809 | 27.500 |

Pooled p50 A/B 25.402/25.580 ms (+0.70%), p95
42.528/32.357 ms (-23.92%), median fork mean process CPU
26.667/26.500 ms (-0.63%). Only one of three paired p50
and CPU comparisons favors B. Pair B/A changes (p50 / p95 /
process CPU): +2.96% / -5.11% / +1.27%; -4.49% / -39.61% /
-15.22%; +3.07% / +15.56% / +3.13%. One A fork has a larger
tail. This is not a robust material raw speed gain.

**Broad warm stock fills.** The raw two-frame sweep also
contains unaffected singleton columns, so separately exercise
the existing 48-chunk broad cut, CPU 7, fixed 500 MiB,
SerialGC, ActiveProcessorCount=1. All 180 warm and 18 measured
batches (9,504 chunks) compare to the complete block/height/mark
digest `c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.
Six ABBAAB fresh JVMs, each 30 warm batches followed by three
measured batches. The diagnostics are captured outside the
actual fill timer; process CPU includes background JVM work.

| fork | lane | p50 wall ms | p50 main CPU ms | p50 process CPU ms | allocated bytes |
|---:|:---:|---:|---:|---:|---:|
| 1 | A | 94.874 | 90.471 | 100 | 40,915,584 |
| 2 | B | 92.693 | 89.073 | 100 | 41,211,648 |
| 3 | B | 94.613 | 89.984 | 90 | 41,211,648 |
| 4 | A | 94.504 | 90.120 | 100 | 40,915,584 |
| 5 | A | 94.805 | 90.136 | 100 | 40,915,584 |
| 6 | B | 97.624 | 93.088 | 100 | 41,211,648 |

| metric | pooled p50 A | B | pooled p95 A | B |
|---|---:|---:|---:|---:|
| wall ms | 94.805 | 94.613 | 107.870 | 104.925 |
| main CPU ms | 90.136 | 89.984 | 92.633 | 95.638 |
| process CPU ms | 100.000 | 100.000 | 110.000 | 100.000 |
| allocated bytes | 40,915,584 | 41,211,648 | 40,915,736 | 41,211,800 |

Median-of-fork medians are the same as these pooled p50s:
wall 94.805/94.613 ms (-0.20%), main CPU 90.136/89.984
ms (-0.17%), process CPU 100/100 ms, allocated bytes
40,915,584/41,211,648 (+0.72%). Adjacent wall median
changes -2.30%, +0.11%, +2.97%; no consistent broad win.
The broad empirical p95 is the max of nine measured batches
per lane, so it is only a bounded observation, not a
tail-throughput claim.

**Decision:** retain the strict finite branch-mask proof as an
explicit source-reference flag only. The logical omission of
2,326 active lanes does not establish a meaningful wall/CPU
gain on either measured workload, and allocation increased.
Do not enable by default or run another speculative variant of
this proof. No change to the existing native cave volume and
tile-writer default decisions, no global speed/TPS claim.

Raw evidence:
- [raw per-fork and all 360 measured sweep samples](evidence/native-stock-shallow-min-raw.json)
- [broad 18 measured batches and diagnostics](evidence/native-stock-shallow-min-broad.tsv)
- [broad six warmup summaries](evidence/native-stock-shallow-min-warm.tsv)

Reproduction: Java classes from the specified base plus the
opt-in candidate, verified stock assets and pinned native
adapter. With an isolated available CPU, run
`taskset -c 8 python3 java/tools/bench_stock_shallow_min_raw.py --native PINNED_NATIVE --adapter PINNED_ADAPTER --classpath JAVA_CP --assets STOCK_ASSETS --tools java/tools --report RESULT.json --cpu 8`.
For the broad run compile `java/tools/NativeCaveVolumeLongWarm.java`
against the same classes, then use six independent JVMs ABBAAB:
`taskset -c 7 java -Xms500m -Xmx500m -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -Dcalcite.tileBenchWarmups=30 -Dcalcite.referenceStockShallowMin=false -cp BENCH_CP calcite.world.NativeCaveVolumeLongWarm bench`
(A false, B true). The harness verifies the full batch digest
after every warmup/measurement; no parity gate may be weakened.
