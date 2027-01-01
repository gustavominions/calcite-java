# prepared stock five-grid singleton column (comparison only)

Base `80012a2f2414adc3d150f315c119185f11245480`, exact native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` / Calx `ff3db0fa`,
rig SHA-256 `563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.
The previous JFR evidence identified 323,656-byte C2 `sampleColumn`
with many inlined `ColumnLattice.plane` frames versus perf's 10,464-byte
corresponding loop. All sampled `NoiseLattice.p` leaves were already
inlined. This source-level comparison is motivated by that measured
code expansion, not by an assumption that smaller bytecode guarantees
less machine code or faster execution. No new JFR; independently paired elapsed/counter results follow below.

## Source-owned dataflow

`calcite.referencePreparedStockColumn=true` selects the new route only
for the existing eligible singleton grid. Default remains false. Both
complete raw columns and the retained part of existing material-only
sky prefixes keep the original whole-column volume and its guarded
owner. The new preparation loop stores the five native grid roles in
one bounded float array, a five-entry plane-presence mask, and one
byte of exact outside-range decisions per eight-block band.

Main/trigger are sampled first, then gap/a/b only if the same original
per-cell comparisons select that branch. First-touch callback order
is exactly main p,p+1, trigger p,p+1, then gap/a/b p,p+1; aligned
X/Z select the actual corner rather than weighting zero. No extra
callback, synthetic density, or cross-column retained values. The
context-independent output loop uses the prepared values and decisions;
all f32 interpolation, squeeze, gain, min, and final addition retain
the scalar operation order. Raw density, material, aquifer, chunk,
blended/given/legacy admission and sky-cut proof remain unchanged.

The old 398-byte scalar loop has ten static `ColumnLattice.plane`
invocation sites. The 365-byte new preparation method has one static
`columnPlane` call; its 142-byte corner loop has one `Corner.sample`
interface call site. The 304-byte interpolation method has no
`Corner`/context call at all. These are class-file bytecode sizes
from `javap -c`, not new C2 nmethod sizes or measured inline decisions.
The new storage is bounded by 49 original planes, five roles and
48 band decisions; no new work scheduling or provider.

## Untimed exact evidence

* The ordered callback tape proof covers 1,890 cuts, 131,040 raw f32
  words and 161,199 Corner calls, zero differences: 378 empty, 599
  inside-only, 913 outside and 1,134 nonempty partial prefixes.
  Signed seams, both coordinate extremes, every alignment shape,
  mixed/boundary trigger decisions, finite extremes and signed zeros.
  Actual Java callback order, not only a result hash, is checked.
* A synthetic same-callback/out-array ThreadMXBean **allocation-only**
  cut after 2,000 warm calls each: 3,360,000 versus 2,368,000 bytes
  across 2,000 further scalar/prepared columns (1,680 versus 1,184
  bytes/column, 29.52% fewer in this scoped counter). This is not
  a live-domain allocation or latency claim.
* Actual pinned native five-grid density: 36 frames/891,648 raw f32
  words exact. Existing guarded stock material prefix test: 672
  columns, 551 strict cuts (230 empty), 121 fallback; 47,632 retained
  exact raw values, 58,544 omitted negative AIR and 13 guard refusals.
* Actual native rig: all 83 original sealed terrain frames and 56
  additional source-matched frames (1,792 stock material columns);
  every structured result and every one of the 2,295,740 blob bytes
  equal. The 139 data rows match the existing
  [native-stock-column-prefix.tsv](evidence/native-stock-column-prefix.tsv)
  exactly, so no duplicate copy of those unchanged rows is needed.
  Prepared-column run output SHA-256 `146378a5dfefbfb6ce5ddea643030e1b660619a82ab2eaea6914d522e52807fc`
  (data rows only `e942cce2a3c15b538464e2096e951327692a9b2433deeaea1f2fec32457a409a`).

Run `StockPreparedColumnTest` for the independent ordered-tape test.
Use `-Dcalcite.referencePreparedStockColumn=true` with
`NativeStockFiveGridTest`, `StockColumnSkyPrefixTest`, and
`tools/verify-native-stock-prepared-column.py --help` for the
source-bound rig corpus. The latter reuses the already published
signed-extreme native material fixture generator, checks native and
asset hashes, and verifies all actual result objects and blobs.
The paired native output/latency measurements below did not justify
promoting this optional comparison.


## Isolated paired measurements (not promoted)

Same complete `80012a2` production classes with the exact candidate
overlay in both lanes, A=prepared false, B=true; raw run writer and
material prefix enabled, compact and shallow references disabled, cell
rectangle absent from this base. CPU8, Debian OpenJDK 21.0.13.1+2,
512 MiB fixed heap, six independent JVMs in order A/B/B/A/A/B.
The classpath fingerprint `c6cf6133e5df90a40ac06fad2490417deb0c54252b490dbab695bd5008b1c3d5`
was checked unchanged for both experiments. No JFR and no further variant.

### Pinned raw terrain adapter

150 warm/60 timed sweeps per fork, 180 timed per lane. Native
preflight metadata and complete blobs matched the input
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`
and all 2,544 protocol frames plus six separate preflight frames
returned exactly 56,976 binary bytes per two-frame sweep
(SHA-256 `746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`).

| fork | route | wall p50 ms | wall p95 ms | mean process CPU ms/sweep |
|---|---|---:|---:|---:|
| 1 | A | 21.776 | 35.159 | 24.000 |
| 2 | B | 22.522 | 33.489 | 24.333 |
| 3 | B | 22.315 | 30.676 | 23.667 |
| 4 | A | 21.548 | 33.477 | 23.333 |
| 5 | A | 21.673 | 30.526 | 23.167 |
| 6 | B | 21.242 | 32.069 | 22.333 |
| pooled/median fork CPU | A | 21.663 | 33.403 | 23.333 |
| pooled/median fork CPU | B | 22.174 | 32.951 | 23.667 |

Prepared wall median **increased 2.36%** and median process CPU
increased 1.43%; p95 decreased 1.35%. The first two interleaved pairs
worsened on both wall and CPU, the third improved. This is not a
robust speed improvement. Full samples and receipt hashes:
[raw report](evidence/native-stock-prepared-column-raw-ab.json).

### Actual broad reused-model material columns

The existing exact native corpus gives 28 frames and 392 ordinary
columns per batch across seven seeds, four extents, signed seams and
coordinate extremes. 478,464 native bytes (SHA-256
`12111dd605c9049b0e7a63f3d57a7f4e88c80cd7239e17acba26013520481ed4`),
input TSV SHA-256
`c90ebf8312da9220a8d66afba7a1102cf4683cb55a1c985881284635aa87cf22`.
Thirty warm/7 timed batches per JVM, start/end exact verification;
234 batches and 91,728 columns matched every material, extent and
height field (comparison outside timing). Serial GC and
`-XX:ActiveProcessorCount=1` are identical between lanes.

| fork | route | wall p50 ms | main CPU p50 ms | process CPU p50 ms | allocated bytes p50 |
|---|---|---:|---:|---:|---:|
| 1 | A | 96.042 | 95.978 | 100.000 | 17,404,512 |
| 2 | B | 103.346 | 103.287 | 110.000 | 17,236,840 |
| 3 | B | 98.194 | 98.074 | 100.000 | 17,252,520 |
| 4 | A | 97.387 | 97.345 | 100.000 | 17,404,512 |
| 5 | A | 98.937 | 98.903 | 100.000 | 17,404,512 |
| 6 | B | 97.353 | 97.303 | 100.000 | 17,236,840 |
| pooled | A | 97.447 | 97.345 | 100.000 | 17,404,512 |
| pooled | B | 98.682 | 98.329 | 100.000 | 17,236,840 |

Actual broad wall/main medians increased 1.27%/1.01%, process CPU
unchanged at the available counter granularity, allocated bytes
decreased 0.96%. Wall p95 118.228→117.112 ms, main p95
99.950→106.465 ms. First two paired wall/main medians worsened,
third improved. Full measurements: [broad report](evidence/native-stock-prepared-column-broad-ab.json).

**Decision:** keep `calcite.referencePreparedStockColumn` optional and
false. Static call-site reduction and the synthetic allocation savings
do not establish a production latency improvement. Both actual workload
medians regressed slightly; do not repeat minor variants or claim a
Java-vs-Calx speedup. Reproduce using the exact pinned classpaths/flags
and published drivers (same `StockColumnPrefixWarm` class and source
assets as before):

```sh
taskset -c 8 python3 java/tools/bench-stock-prepared-column-raw.py \
  --native "$NATIVE_SOURCE" --adapter "$NATIVE_ADAPTER" \
  --classpath "$CANDIDATE_CP" --assets "$ASSETS" \
  --tools "$JAVA_SOURCE/java/tools" --report prepared-raw.json
taskset -c 8 python3 java/tools/bench-stock-prepared-column-broad.py \
  --native "$NATIVE_SOURCE" --adapter "$NATIVE_ADAPTER" \
  --classpath "$CANDIDATE_CP" --tools "$JAVA_SOURCE/java/tools" \
  --work prepared-broad
```

The measured classpath uses the private compiled candidate/test overlay
first, full `80012a2` production classes next, then main/test resources.
A clean equivalent compilation may have a different root-indexed hash.
