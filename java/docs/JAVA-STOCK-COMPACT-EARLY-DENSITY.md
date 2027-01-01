# Stock early material density scratch

Candidate only: `-Dcalcite.referenceCompactEarlyDensity=true`.
The default remains dense after isolated measurement below.

## Source and allocation owner

Pinned native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`. In native `src/worldgen/terrain.calx`
(SHA-256 `1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b`),
`fill_noise_impl` takes the `SurfaceLevels.fn_density/fn_part`
buffers, computes a 4x4 tile's first/last UNKNOWN layer, evaluates
only runs of unproved layers, and never reads a proven layer's
density (D310). It then uses the actual raw values for material and
aquifer pressure.

The actual Java-port JFR at `480d9d9`, 400 warm sweeps plus 600
profiled sweeps of the pinned two-frame workload, shows weighted
allocation sample `float[] @ NoiseTerrain.fill`: 3,897,016,256 B
(48.02% of main-thread sample weight). Main ThreadAllocationStatistics
delta across the profile extent is 4,851,837,824 B. These are allocation
sample weights and extent observations, not exact per-method counts.
The recorded JFR SHA-256 is
`22a542b06c3f28a63691eb3cd97d3a434f27540312cce87cb5c62e3cebe42c26`.
The source allocated full 16x16xH f32 slices before the first tile even
when native-style early proof left most cells untouched.

`StockEarlyDensity` gives Java's existing early material route an
explicit bounded per-fill layout: each unproved 4x8x4 cell gets exactly
128 raw f32 words, in local Z/X then the eight Y values. First tile
storage is allocated before its original interpolation; each other tile
is allocated after the unchanged existing global proof. Proven cells
have no storage. The first tile and all later cells retain their
original mathematical sampling order. No f32 is truncated, replaced by
its sign, or recomputed. This is particularly important for the real
nonpositive density in the aquifer's pressure comparisons.

Native can return the tile-local capacity earlier because it consumes
material within the tile loop. Java intentionally retains all unknown
cells until its current post-density row reduction and material writer
have finished. Those complete proof and aquifer learning phases retain
their prior order; no classification or material writes are moved
forward to reduce memory. Each real row reduction and material/deferred
pressure read is the same value in the new physical storage. The
active part split no longer wastes cells excluded by the early proof.

No global, thread-local, world/graph or cross-fill cache. Mutable
storage is allocated for this one admitted fill only, never retained
by the returned chunk, aquifer, caller-owned scratch or density graph.
The fixed empty array contains no writable elements. A receipt cannot
be filled again. Given corners, adjustments, blending, legacy,
foreign/custom, existing owned cohort scratch, the old post-only
writer, the early proof disabled lane and raw density/column sampling
remain on their previous paths. The exact existing early source guards
and bounded height still select the owner. Refusal before sampling
falls through to the existing full-density route.

## Correctness and storage proof

`NativeCompactEarlyDensityTest` directly compares dense and compact
receipts for 15 real early stock cuts: Overworld, Amplified, and Large
Biomes; distant/negative coordinates, different seeds, signed Y and
full/partial heights including limits across the 192 split. The actual
early proof decisions and every UNKNOWN raw f32 match. The dense
proof-only slots are poisoned, the compact holes have no storage and
reject access. Exact receipt capacities:

| metric | value |
| --- | ---: |
| full dense float words | 1,056,768 |
| stored raw float words | 197,632 |
| absent proved holes | 859,136 |
| same raw f32 | 197,632 |
| refusals checked | 6,775 |

The float payload capacity is 81.30% smaller (not a claim of total
allocator savings, because tile arrays and indexing have overhead).
All 15 receipts are retained until later independent cuts have run,
checking every nonempty tile array is distinct and every earlier
receipt digest is unchanged. Two real chunks are kept across subsequent
fills on the same and another graph; exact serialized bytes remain
unchanged. The existing ordered lifetime and foreign-owner refusals
remain effective.

Independent actual pinned native verifier exercised all 83 sealed
`terrain` cases, including seven presets, mixed fill/column operations,
distant/border, aquifer, repeated, partial, whole/tall and refusal cases.
The actual Calx rig SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.
Native/dense/compact outcomes all identical, 249 total actual frames,
1,105,852 unique payload bytes SHA-256
`ebe737ebfc679080efd2c14252c2c6a65b0eb72928a19e17e0508390a44311e3`,
each checked against the native sealed golden hash.

With compact explicitly enabled, the targeted existing native tests
also pass:

- `NativeEarlyAquiferTileProofTest`: 5,760 native decisions / 46,080
  rows, 720 omitted native sky layers, exact SHA-256
  `7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`.
  162,560 unknown raw f32 and 734,464 solved poison slots.
- `NativeGivenFillCrossTest`: 14 whole ordinary/given fills, 140,664
  packed words, 1,890 aquifer cells, 950,272 native subsequent carve
  queries and 3,628 ordered schedules; SHA-256
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
- `NativeStockGeneratedSectionsTest`: 9 native columns/98 sections,
  401,408 cells, 92,869 raw/95,589 wire packet bytes, 7 actual cold
  MCA reopens, zero wrong profiles; exact native fixture SHA-256
  `7ead73bff1ee21acc3b38dda413defc3802e9c37f7dcbeadb6a0ea352c909b5a`.

Actual captured regression/protocol outputs are retained in
`evidence/stock-compact-early-density-tests.txt` and
`evidence/stock-compact-early-density-protocol.txt`.

## Reproduction and measurement gate

Compile the Java main/test classes and execute
`calcite.world.NativeCompactEarlyDensityTest`,
`NativeEarlyAquiferTileProofTest`, `NativeGivenFillCrossTest` and
`NativeStockGeneratedSectionsTest` in separate JVMs with the
explicit flag. The last requires verified `CALCITE_TEST_SURFACE_ASSETS`.
The actual native protocol comparison uses:

```sh
python java/tools/reference/verify-native-compact-early-density.py \
  --upstream <pinned-native-source> --native <pinned-native-rig> \
  --classpath <compiled-java> --classpath java/src/main/resources \
  --surface-assets <verified-surface-asset> --carver-assets <verified-carver-asset>
```

An optional `--report /tmp/compact-raw-ab.json` under `taskset -c 8`
runs six fresh JVMs in dense/compact/compact/dense/dense/compact
order, 150 warm and 60 measured two-frame sweeps per fork, every
warm/timed/post output exact against the actual native pair. Compare
full wall, process CPU and tails; measure allocation separately. The isolated results below determine the current default; the
compact lane remains explicit.

## Isolated measured decision (keep explicit)

Java revision `3f328ce`, production source unchanged from `480d9d9`,
plus this exact private overlay. Both lanes use the same classes, the
promoted raw terrain writer, native early proof/cave volume/tile writer
on, shallow-min/blended-volume/post-only off. No singleton column
candidate or other variable. Only the compact property differs.
Project CPU-intensive work otherwise stopped; physical host remains
shared. OpenJDK 21.0.13.1 on AMD EPYC 9V74.

### Complete 48-chunk fill batches

Existing `NativeCaveVolumeLongWarm` harness, CPU 7, 500 MiB fixed heap,
SerialGC, ActiveProcessorCount=1, ABBAAB six fresh JVMs. Thirty warmed
and three measured 48-chunk batches each. Output digest checked outside
measurement; all 198 batches match the existing pinned complete
state/height/mark SHA-256
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.
The independent full native/cold proof remains as above.

| fork | lane | p50 wall ms | p50 main CPU ms | p50 process CPU ms | p50 caller allocation bytes |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | dense | 133.737 | 128.567 | 130 | 40915584 |
| 2 | compact | 95.595 | 89.089 | 110 | 32116736 |
| 3 | compact | 93.718 | 89.626 | 100 | 32116736 |
| 4 | dense | 94.585 | 89.288 | 100 | 40915584 |
| 5 | dense | 103.401 | 98.235 | 110 | 40915584 |
| 6 | compact | 100.595 | 96.052 | 100 | 32116736 |

| pooled measured batches | dense p50 | compact p50 | dense p95 | compact p95 |
| --- | ---: | ---: | ---: | ---: |
| wall ms | 103.401 | 95.595 | 140.971 | 111.525 |
| main CPU ms | 98.235 | 90.056 | 129.033 | 96.194 |
| process CPU ms | 110.000 | 100.000 | 140.000 | 110.000 |
| thread allocated bytes | 40915584 | 32116736 | 40915736 | 32116888 |

Pooled p50 wall -7.55%, main CPU -8.33%, process CPU -9.09%.
Caller allocation falls 8,798,848 bytes / 21.50% per 48-chunk
batch in all three pairs. Pair p50 percentage changes (wall/main
CPU/process CPU/allocated bytes): -28.52/-30.71/-15.38/-21.50;
-0.92/+0.38/0.00/-21.50; -2.71/-2.22/-9.09/-21.50. First dense
fork is materially slower than the other dense forks, and the
second pair has essentially unchanged CPU. GC, compiler and
scheduler observations are retained, not conflated with this cost.
Only nine measured batches per lane; nearest-rank p95 is the
maximum. Raw broad evidence `evidence/stock-compact-early-density-broad-ab.json`
SHA-256 `df864aacdd311db2468b0c50ffed567363fbf62f3489d21bc735991174099094`,
with full stdout beside it.

### Complete raw two-frame adapter

CPU 8, 512 MiB fixed heap, six fresh JVMs ABBAAB, 150 warm and 60
timed sweeps each. Same exact native pair and same 747-byte input
SHA-256 `cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`,
56,976-byte output. All 2,532 warm/timed/post frames equal the
actual native response metadata and bytes; all 249 actual native/
dense/compact preflight cases also exact.

| fork | lane | wall p50 ms | wall p95 ms | mean process CPU ms/sweep |
| --- | --- | ---: | ---: | ---: |
| 1 | dense | 23.673 | 36.630 | 25.833 |
| 2 | compact | 23.320 | 30.964 | 24.500 |
| 3 | compact | 24.415 | 32.789 | 25.833 |
| 4 | dense | 23.592 | 29.981 | 24.500 |
| 5 | dense | 23.440 | 29.863 | 24.500 |
| 6 | compact | 24.491 | 37.742 | 26.333 |
| pooled / median fork CPU | dense | 23.602 | 31.370 | 24.500 |
| pooled / median fork CPU | compact | 24.248 | 33.981 | 25.833 |

Pooled p50 +2.74%, p95 +8.32%, median fork mean process CPU
+5.44%. Only one of three paired forks shows a gain in raw median
wall and mean process CPU. Pair wall/CPU changes:
-1.49/-5.16%; +3.49/+5.44%; +4.48/+7.48%.
Process CPU is aggregate over each timed fork, rather than a
per-frame percentile. Raw evidence
`evidence/stock-compact-early-density-raw-ab.json` SHA-256
`fe312182d465934f7103b9865e399846bf7f945570d8d74adee8267ee3adfa8f`,
with exact stdout beside it.

**Decision:** keep the compact representation explicitly selectable.
The substantial actual broad allocation reduction is valuable
evidence, but the broad timing is mixed in paired CPU and the
complete raw adapter regresses. No default promotion, further variant,
or whole-server speed claim follows.
