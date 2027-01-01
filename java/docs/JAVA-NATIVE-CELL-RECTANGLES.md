# Native corner-volume cell grouping (measured reference only)

Native `worldgen/noise_vol.calx:stack_vol_3d_5x5_core` separates
lattice preparation from the sampled coordinates. Its `same_x && same_z`
route computes the four XY permutations and eight gradient permutations
once for a Y-cell run across all actual XZ lanes. Its mixed route also
takes the real prepared axis cells as the sharing boundary.

The existing Java bounded bulk lattice already prepares axes and
Y-cell runs, but resolved those same twelve dependent permutation
probes for every XZ column even when many columns mapped to the same
integer cell. This optional implementation groups contiguous equal
X- and Z-cell runs in that bounded shape (at most 5×49×5), then
intersects them with the existing Y runs. A run with no active
column is skipped; the live column mask has at most 25 bits.
Within one nonempty cell rectangle the twelve probes occur only
once, but all active samples still compute their own exact f32 XZ
partials, Y contribution, lerps and layer accumulation. Output
order within the caller's X/Z/Y layout is unchanged, including
nonzero accumulated buffers and poison in inactive lanes.

No replicated permutation table, LastCells, cross-layer/cross-cut
sample cache, changed noise formula or floating-point reassociation
is introduced. All per-layer runs are rebuilt from actual axis
cells, so signed boundaries/wrap create distinct runs; only the
normal bounded bulk lattice with shared cell coordinates is
selected. Singleton, unshared, oversized, smeared, nonfinite
scale/amplitude, raw scalar and point owners retain their original
route. The existing masks are authoritative; no additional sample
is omitted on the basis of an approximate noise bound.

Enable only with `-Dcalcite.referenceNativeCellRectangles=true`.
Default false: measured full-workload benefit was not robust (below).
`-Dcalcite.countNativeCellRectangles=true` independently enables
diagnostic counts; leave it off for timings.

## Untimed exact proof

Production parent `a404b10` (compile classpath full `80012a2`,
identical production source). Native Calcite
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, Calx
`ff3db0faa92327a95489169732761d34c24ce9a7`, native adapter SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.

* 34 actual sealed native noise volume frames: 36,854 f32 words
  (normal, perlin, legacy Nether plus larger/smeared/fbm controls),
  20,311 mixed active words and 16,543 untouched poison words,
  all-inactive output unchanged. 24 grouped cases, ten fallbacks.
  Native receipt `/native-cell-rectangles/noise-cases.json` has
  SHA-256 `dd9a6049e020b47bae4b16662ed9f0e8d8f4932457d84f620f6365a67036dbe8`.
  Retained counts across grouped unmasked and masked operations:
  28,380 original column-runs → 8,140 actual rectangle-runs,
  242,880 dependent permutation probes avoided.
* Actual early-corner owner from the six stock raw benchmark
  fills: 270 grouped octave-volume calls; 13,973 original live
  column-runs → 1,819 actual cell rectangles. Each group resolves
  four XY and eight XYZ permutation indices. This eliminates
  145,848 dependent permutation probes (87.0% of the counted
  grouped-run probes; the two per-X axis lookups and unshared
  calls are unchanged). This is a count, **not** a speedup ratio
  or a count of all scalar permutation calls in the benchmark.
* Existing native cave oracle: 15,996 independent native f32
  words, 2,202 exact mixed active (735 deep) lanes, 1,797 inactive
  poison, all-inactive and bound refusals.
* Actual native 83/83 sealed terrain frames, every original
  digest, all metadata and 1,105,852 raw blob bytes exact;
  independent existing stock sky/full gate: 84 actual frames,
  7,741,440 block states, 2,656 fluid marks and 690,944 exact
  bytes; 1,425,408 negative/retained raw samples and 891,648
  independent native raw density words exact.

Regenerate the actual native receipt with
`tools/verify-native-cell-rectangles.py` using the pinned
repository/adapter and run
`calcite.world.NativeCellRectangleTest`,
`calcite.world.NativeCellRectangleOwnerTest`,
`calcite.world.NativeCaveVolumeTest` and
`calcite.world.NativeStockSkyTopTest` with assertions enabled.
Use the two explicit properties above for diagnostic counts.
These preceding results establish exact behavior, not elapsed latency,
Calx performance parity, or server TPS.

## Isolated A/B

Base `80012a2f2414adc3d150f315c119185f11245480` full production
compile with the exact same optional proof overlay in both lanes.
A=false, B=true; only cell grouping changes. Diagnostic counts
off, measured run writer and material-column sky prefix on,
prepared-column, compact scratch and earlier shallow-min off.
Linux, AMD EPYC 9V74 shared host, Debian OpenJDK 21.0.13.1+2.
All correctness comparisons are outside the measured windows.

### Complete pinned raw terrain adapter

CPU8 affinity, fixed 512 MiB heap, six independent ABBAAB JVMs,
150 warm / 60 measured sweeps per fork. Two sealed input frames
(Amplified and Overworld origin; SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`).
All 2,544 fork frames plus six preflight frames match the
actual pinned native metadata and 56,976 blob bytes per sweep
(SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`).

| fork | route | wall p50 ms | wall p95 ms | mean process CPU ms/sweep |
| --- | --- | ---: | ---: | ---: |
| 1 | original | 21.398 | 32.138 | 23.000 |
| 2 | grouped | 21.964 | 31.889 | 23.333 |
| 3 | grouped | 21.839 | 33.080 | 24.000 |
| 4 | original | 22.492 | 34.973 | 24.167 |
| 5 | original | 22.305 | 32.931 | 24.000 |
| 6 | grouped | 21.829 | 33.554 | 24.000 |
| pooled / median fork CPU | original | 22.178 | 33.454 | 24.000 |
| pooled / median fork CPU | grouped | 21.859 | 33.152 | 24.000 |

Pooled p50 wall -1.44%, p95 -0.90%, median fork mean process
CPU unchanged. Adjacent p50 wall +2.64%/-2.91%/-2.14%; process
CPU +1.45%/-0.69%/0%. Mixed pairs and no robust gain.
Process CPU is aggregate procfs delta divided by 60 measured
sweeps, not per-frame CPU percentiles.
The 360 timed sweep values and per-fork process CPU evidence are
in `evidence/native-cell-rectangle-raw-ab.json`, SHA-256
`9bfbe79e7f89e22dc012f05eeee7b010d6e370802f50405d7cb2dc4d2c6b6c35`.

### Broad existing long-warm terrain owner

The existing `NativeCaveVolumeLongWarm` harness, same three
Overworld-family stock models, 48 whole pre-surface chunks per
batched observation, native-defined full states, heightmaps
and ordered fluid marks. CPU7 affinity, fixed 500 MiB heap,
SerialGC and ActiveProcessorCount=1, assertions enabled.
Fresh ABBAAB JVMs, 30 warm and three timed batches each.
All 198 batches (9,504 chunks) have exact full SHA-256
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | route | wall p50 ms | main CPU p50 ms | process CPU p50 ms | allocated bytes p50 |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | original | 99.625 | 90.086 | 100 | 40917504 |
| 2 | grouped | 98.444 | 90.589 | 100 | 40923264 |
| 3 | grouped | 95.661 | 90.965 | 100 | 40923264 |
| 4 | original | 94.077 | 90.782 | 90 | 40917504 |
| 5 | original | 98.580 | 95.936 | 100 | 40917504 |
| 6 | grouped | 101.578 | 90.347 | 100 | 40923264 |

| per 48 chunks | original p50 | grouped p50 | original p95 | grouped p95 |
| --- | ---: | ---: | ---: | ---: |
| wall ms | 98.580 | 97.229 | 105.502 | 110.389 |
| main CPU ms | 90.782 | 90.634 | 96.142 | 98.020 |
| process CPU ms | 100 | 100 | 100 | 110 |
| allocated bytes | 40917504 | 40923264 | 40917656 | 40923416 |

Pooled p50 wall -1.37%, main CPU -0.16%, process CPU unchanged,
allocation +0.014%. Adjacent wall changes -1.19%, +1.68%,
+3.04%; main CPU +0.56%, +0.20%, -5.83%. Process CPU is coarse
10ms units and one pair worsens by 10ms. Broad p95 is a maximum
of nine samples per lane, not a tail-throughput claim.
All 18 actual timed observations with diagnostics and six warm
receipts are in `evidence/native-cell-rectangle-broad-ab.json`,
SHA-256
`6d1013a9c85ff5474da6b99bb8140f01bf9617fd6e7f1a092ae34a8f5d6df93c`.

Reproduction: `taskset -c 8 python3 java/tools/bench-native-cell-rectangles-raw.py
--native PINNED_NATIVE --adapter PINNED_ADAPTER --classpath JAVA_CP
--assets STOCK_ASSETS --tools java/tools --report RESULT.json --cpu 8`.
For the broad run compile the existing
`java/tools/NativeCaveVolumeLongWarm.java` into the benchmark
classpath and use
`taskset -c 7 python3 java/tools/bench-native-cell-rectangles-broad.py
--classpath BENCH_CP --work OUTPUT_DIR`.
Both drivers hard-gate exact outputs and preserve independent
forks, with explicit controls for other candidate flags.

**Decision:** no default promotion. The real reduction of 145,848
dependent permutation lookups in the six benchmark corner owners
does not produce a robust complete raw or broad wall/CPU win.
The exact optional source-reference route may be retained, but
do not run another variant of this failed performance proposal.
Neither measurement is a new timed Calx baseline or a whole
server TPS/latency claim.
