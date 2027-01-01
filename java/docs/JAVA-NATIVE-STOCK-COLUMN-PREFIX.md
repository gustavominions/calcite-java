# Measured ordinary stock base-column sky prefix

The candidate operates only in the material column owner of
`NoiseTerrain` for the authenticated 26.4.1 Overworld table,
unblended modern scalar corners and its actual ordinary singleton
aquifer/extent. The measured implementation is now selected by default. Retain the
original explicit control
`-Dcalcite.referenceStockColumnSkyPrefix=false`.

Native `worldgen/terrain.calx:base_column_program` evaluates the
whole density column and calls `Aquifer.substance`. The nearby
`base_height_program` already proves negative bands above
`skip_above`; `pre_sky_top` applies analogous proof to full terrain.
The existing Java native-derived sky bound checks the selected cave
range's lower and upper endpoints, the old blended sampler's
seed-independent range, the exact lower/upper slide, scale and native
f64 widening margin. This candidate shares that same bound (not the
historical fixed noise radius or a guess about terrain height) and
walks only contiguous complete eight-block cells from the upper edge.
Each plane's 1, 2 or 4 incident corners must prove negative. Aligned
axes never introduce an unused weighted-zero corner. Once the bound
fails, the remaining material is sampled exactly with the original
whole-volume lattice and native f32 arithmetic. Proof-local pure XZ
fields are retained for this material call alone.

Omitted cells must additionally be above the actual constructed
aquifer's `max(sea,skip_above+1)`; their nonpositive substance is
global AIR with no flow mark. No synthetic raw density is returned.
The complete retained terrain still uses the ordinary aquifer,
including every fluid, stone, and material decision and both height
maps. The raw density owner and full chunk (including ore/deco),
beardifier, given-corner, legacy, blended, non-Overworld and uncertain
or inadmissible cuts are not changed. Refused proof returns to the
original full sampler.

## Untimed evidence

Source parent `480d9d9`, native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0faa92327a95489169732761d34c24ce9a7`.
Native rig SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.

* 672 direct material columns from seven signed seeds / eight
  extents; 551 shortened, 230 of those wholly AIR, 121 full
  fallback. 47,632 retained raw f32 values, 58,544 omitted strictly
  negative AIR values (no fluid marks); complete material and height
  equality. Raw volume after the proof is checked against fresh
  raw volume on every column; 13 explicit owner/boundary refusals.
* Actual native rig: all 83 sealed terrain frames, verified against
  original goldens, plus 56 new frames of 1,792 ordinary stock
  columns covering signed seams, both coordinate extremes, broad
  random coordinates, seeds and clamped extents. Both original and
  prefix paths match all native metadata and all 2,295,740 blob bytes.
  Rows in
  `evidence/native-stock-column-prefix.tsv` (SHA-256
  `d6ac38450795078c8ef4bdc10c818c05999a434cd39ed0214a978b7324240937`).
* Existing native sky cut suite, unchanged: 84 actual full frames,
  7,741,440 states, 2,656 marks, 690,944 bytes; 1,425,408
  negative/retained raw words and 891,648 independent native raw
  stock words exact.

Use the existing build/classpath and
`calcite.world.StockColumnSkyPrefixTest` with assertions and the
flag enabled. The standalone
`tools/verify-native-stock-column-prefix.py` takes exact upstream,
rig, Java classpath and verified surface/carver assets; run with
`--help` for arguments. It compares actual raw blobs, not hashes
alone. These preceding results are correctness checks, not timings or whole
server performance claims.

## Isolated measurements

Correctness and timing used the exact same candidate compiled over
`3f328cecc3223ade1119eca06fb9b5a3422c0b5a` (production source
unchanged since `480d9d9`). A/B differed only by explicit false/true
for the column proof, with the measured raw run writer enabled and
the previously rejected shallow-min disabled. Linux CPU affinity 8,
Debian OpenJDK 21.0.13.1+2, 512 MiB fixed heap, independent fresh JVMs
ordered A/B/B/A/A/B; native comparisons outside the timed windows.

### Complete pinned raw terrain adapter

The 747-byte input `cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`
contains two sealed origin frames (Amplified and Overworld: six
whole pre-surface fills plus base columns). All 2,544 fork frames
(including 150 warm, 60 measured and initial/final sweeps per fork)
and six native/Java preflights exactly matched native output (56,976
blob bytes, SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`).

| fork | route | wall p50 ms | wall p95 ms | mean process CPU ms/sweep |
| --- | --- | ---: | ---: | ---: |
| 1 | original | 24.223 | 32.694 | 25.667 |
| 2 | prefix | 21.800 | 35.446 | 23.667 |
| 3 | prefix | 21.762 | 33.428 | 23.833 |
| 4 | original | 24.570 | 36.718 | 26.167 |
| 5 | original | 24.826 | 41.058 | 27.333 |
| 6 | prefix | 22.703 | 31.790 | 24.167 |
| pooled/median fork CPU | original | 24.581 | 38.720 | 26.167 |
| pooled/median fork CPU | prefix | 22.052 | 33.454 | 23.833 |

Pooled p50 wall -10.29%, p95 -13.60%, median fork mean process
CPU -8.92%. Three adjacent pairs favor p50 wall (10.00%, 11.43%,
8.55% reductions) and process CPU (7.79%, 8.92%, 11.59%). One pair
has worse p95; not uniform tail improvement. Process CPU is procfs
aggregate over each measured fork, not per-frame percentiles.
Raw 360 timing samples and CPU results:
`evidence/native-stock-column-prefix-raw-ab.json`, SHA-256
`6c127a0210dafa1b32590d6c5bdca825714d2290760fcc3b8bce8bf9f34ef9c6`.

### Broad material owner

A reused actual `NoiseTerrain.column` model per stock seed,
not an adapter/serialization benchmark. 392 columns per batch from
seven signed seeds (224 full-height columns and 168 clipped across
three lower/middle/upper extents); signed seam positions, world-edge
and far random coordinates. Calx produced 28 native frames whose
combined 478,464-byte result SHA-256 is
`12111dd605c9049b0e7a63f3d57a7f4e88c80cd7239e17acba26013520481ed4`.
The generated ordered cut list SHA-256 is
`c90ebf8312da9220a8d66afba7a1102cf4683cb55a1c985881284635aa87cf22`.
The harness verifies every native word (extent, material and six
heights) on every batch, including all warmups; no encoding or
reference checking inside measurement.

Same CPU, JDK and heap, with SerialGC and ActiveProcessorCount=1.
Six fresh ABBAAB forks, initial and final verification, 30 warm
and seven measured batches each. 234 checked batches = 91,728
actual material columns.

| fork | route | wall p50 ms | main CPU p50 ms | process CPU p50 ms | caller allocated bytes p50 |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | original | 162.354 | 161.618 | 160 | 16946120 |
| 2 | prefix | 96.986 | 96.954 | 100 | 17404512 |
| 3 | prefix | 100.891 | 100.712 | 100 | 17404512 |
| 4 | original | 167.331 | 164.601 | 170 | 16946120 |
| 5 | original | 156.994 | 156.896 | 160 | 16946120 |
| 6 | prefix | 101.857 | 100.184 | 100 | 17404512 |

| per 392 columns | original p50 | prefix p50 | original p95 | prefix p95 |
| --- | ---: | ---: | ---: | ---: |
| wall ms | 164.109 | 100.380 | 175.231 | 121.188 |
| main CPU ms | 161.618 | 99.633 | 167.150 | 102.093 |
| process CPU ms | 160 | 100 | 170 | 120 |
| caller allocated bytes | 16946120 | 17404512 | 16946272 | 17404664 |

Pooled p50 wall -38.83%, main CPU -38.35%, process CPU -37.50%;
caller allocation +2.70% (bounded proof and axis scratch).
Adjacent pairs all favor wall (40.26%, 39.71%, 35.12%), main CPU
(40.01%, 38.81%, 36.15%) and process CPU (37.50%, 41.18%, 37.50%).
OS process CPU has coarse 10ms granularity. The 42 actual timed
samples plus all six warm receipts are recorded in
`evidence/native-stock-column-prefix-broad-ab.json`, SHA-256
`2b8689f2579007012b13c0e823c8acd056118486587b4cd4cb6c8a275df468b1`.

Reproduce with `tools/bench-stock-column-prefix-raw.py` and
`tools/bench-stock-column-prefix-broad.py` on the CPU-pinned
classpath including compiled `calcite.world.StockColumnPrefixWarm`
for the latter. Each harness validates the exact native revision,
binary, and actual output, and records independent A/B values.

The exact native gate and all paired raw and broad wall/CPU
improvements warrant the narrow default promotion. Modest caller
allocation growth is a documented tradeoff. These are measured
Java-versus-Java pre-surface adapter and ordinary material-column
results, not a new timed comparison against Calx or whole server
TPS/latency.
