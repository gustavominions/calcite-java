# native primitive tile bound memo

The native `sampler.calx FastMemo` stores scalar bounds separately
and vector bounds as contiguous low/high f64 arrays, with a byte
choice vector and explicit scratch lifetime. The existing Java
typed stock early tile proof used immutable per-layer `Bound`
records. It skipped 734,464 density values in the representative
direct witness, but its earlier isolated full fill lost wall time
and increased allocation.

## measured allocation evidence, before the primitive port

One isolated pair of JFR recordings, CPU 7, OpenJDK 21.0.13.1,
500 MiB fixed heap / SerialGC, one active processor, same exact
early-proof candidate classpath. Both modes warm four batches,
record four more batches of 48 complete stock raw chunks and
check all blocks, heights and marks after the recording. Every
batch has exact SHA-256
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.
A has the early flag false; B true. The older post-density-only
flag is false in both. The caller's exact measured allocation
in the recordings is 143,969,232→175,637,392 bytes (+31,668,160).

The first allocation sample in each recording carries pre-recording
weight (A 169,432,576 and B 203,853,872 bytes, each larger than
the exact entire recorded allocation). Exclude that one main-thread
sample in each mode; later weighted samples total A 141,380,704
(40 events), B 171,026,040 (53 events), reasonably close to the
actual totals. JFR class weights estimate attribution, not exact
class sizes.

B's `StockFiveGrid$Bound` alone is 45,677,248 sampled bytes
(26.7% of B's later sampled weight); A has no Bound events.
Allocation sites in B:

| site | sampled bytes |
|---|---:|
| Bound.widen | 20,840,264 |
| Lattice.hull | 9,036,064 |
| Bound.min | 6,379,808 |
| Bound.abs | 6,149,680 |
| earlyFill | 3,271,432 |

20 B new-TLAB events were triggered by Bound, with 53,777,856 bytes
of associated TLAB capacities (not exact Bound sizes). The allocation
hotspot is therefore actual observed proof records, rather than a
hypothetical extra cache. CPU samples still concentrate in stock
NoiseLattice and the real corner/interpolation/fill operations.
A had 70 Java execution samples, B 155. Sample percentages/counts
are not valid wall or CPU timing claims. JFR recordings are local;
their SHA-256 digests:
A `5e8c94d4c381402c7103e7516e731c7ccd0a9e6eb3d726947bd70931a3f76ae6`,
B `bbf954eb95b042ab4cf9199e8b5fffe73eb883cfc01d99a0f6dd2f4923de6f32`.

The exact workload capture is reproducible using the existing
`NativeAquiferTileRowsTest profile PATH.jfr` mode on the
reference before the primitive port, setting
`-Dcalcite.referenceNativeEarlyAquiferTiles=false` or `true`.
Pin CPU and JVM as above; JFR enables two-ms execution samples,
1000/s allocation samples, TLAB/outside allocation and GC events.
Use `jfr print --json --events jdk.ObjectAllocationSample,jdk.ObjectAllocationInNewTLAB,jdk.ExecutionSample`
to inspect class/weight and stacks. Retain the main-thread sample
filter and initial carry-in exclusion.

## selected primitive owner

The authenticated fixed graph now uses a bounded contiguous
low/high f64 vector bank, with four live slots recycled at their
last use, one scalar inside bound and one choice byte per box.
Native first-tile and proof order, corner hulls and widening math
are unchanged. The vectorized bound operations precede the actual
proof decisions in native tile-major order. Every active slot is
overwritten before use; unreachable choice lanes never read an
old vector. No Bound object is created per cell. Maximum
primitive capacity is 5,760 doubles (46,080 bytes) and 720 choice
bytes; smaller active cuts reuse available context storage.
The memo is owned by the existing sampling Context, never shared
globally or with another density owner. It is allocated only for
the selected early-proof material lane, never by public raw density
sampling, unverified routes or the explicit scalar lane.

## exact native regression

With primitive bounds, the source-derived 5,760 native decisions /
46,080 row values retain normalized SHA-256
`7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`.
All 720 earlier native sky-pruned layers remain exact air.
734,464 solved density slots are still unwritten poison with
independent exact scalar states/no-schedules; 162,560 unknown
f32 values match exactly. 49 owner/cut/shape/blend refusal controls
and native first-tile behavior remain unchanged.

The actual 14 native CPU fill and subsequent carve witness still
matches 950,272 queries / 3,628 schedules on both candidate and
default routes, SHA-256
`846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
84 whole native frames (7,741,440 states / 690,944 bytes) and
891,648 public raw f32 values match with poisoned interleaved
scratch and different active extents. 98 native generated sections /
401,408 cells and seven cold MCA reopens remain exact;
565,248 surface/carver states and 505 marks unchanged;
the 98,304 cold physical raw terrain state digest remains
`f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

These are native selected CPU source and cold evidence, not GPU
execution or a whole functional revision.

## isolated primitive layout decision

Nine fresh JVMs on CPU 7, OpenJDK 21.0.13.1, one active processor,
fixed 500 MiB heap / SerialGC. A is the scalar flag-off lane on
the primitive classpath; B the exact earlier object-bound early
lane; C the primitive early lane. Interleave ABC/BCA/CAB.
`NativeAquiferTileRowsTest bench` with
`-Dcalcite.tileBenchWarmups=4` warms four identical 48-chunk
batches, then measures three 48-chunk batches per fork. Hash
outside timing; all 27 batches match complete block/height/mark
SHA-256 `c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | lane | median wall ms | median caller CPU ms | allocated bytes |
|---:|:---:|---:|---:|---:|
| 1 | A | 167.127 | 147.736 | 35,837,696 |
| 2 | B | 159.024 | 140.865 | 38,573,504 |
| 3 | C | 163.073 | 139.479 | 38,066,496 |
| 4 | B | 198.768 | 130.538 | 43,731,008 |
| 5 | C | 149.222 | 124.318 | 38,066,496 |
| 6 | A | 156.978 | 154.103 | 35,837,696 |
| 7 | C | 171.978 | 127.885 | 38,066,496 |
| 8 | A | 212.534 | 156.107 | 35,837,696 |
| 9 | B | 274.668 | 127.124 | 43,382,528 |

Median of fork medians:

| lane | wall ms | CPU ms | bytes |
|---|---:|---:|---:|
| scalar A | 167.127 | 154.103 | 35,837,696 |
| object-bound B | 198.768 | 130.538 | 43,382,528 |
| primitive C | 163.073 | 127.885 | 38,066,496 |

C vs A: -2.43% wall, -17.01% CPU, +6.22% allocation. All three
interleaved trios favor C over A in wall and caller CPU. C vs B:
-17.96% wall, -2.03% CPU, -12.25% bytes (all three trios allocate
less; two of three favor C on both time axes). The earlier
JFR-identified objects are gone, but the primitive vector bank
still adds bounded allocation relative to scalar.

## independent raw two-frame adapter confirmation

Pinned actual native 0a957126 / compiler ff3db0fa, official stock
assets, CPU 8, two original terrain cases `amplified-origin`,
`overworld-origin`. Same 747 input bytes SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
Independent native golden preflight, and exact native metadata
and raw blobs compared after **every** warmup/measured round.
56,976 output binary bytes per two-frame sweep, SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`.
Each of nine interleaved fresh processes has 150 warmup and 60
measured sweeps (order A/C/N/C/N/A/N/A/C), 3,816 verified
frames total after preflight. Java heap fixed at 512 MiB, same
candidate classpath and asset paths, only early flag false (A)
or true (C); old post-only property off. N is the pinned native
adapter. This is the same raw two-case workload as the existing
pinned comparison harness, with the explicitly shorter warmup
and measured counts, not a new whole-server benchmark.

| lane | p50 wall ms | p95 wall ms | median fork mean process CPU ms/sweep |
|---|---:|---:|---:|
| Calx N | 10.514 | 11.163 | 10.500 |
| scalar Java A | 33.302 | 51.083 | 35.167 |
| primitive early Java C | 30.033 | 49.155 | 32.333 |

C reduces two-frame adapter p50 9.81%, p95 3.77% and CPU 8.06%.
Every fork trio favors C in median wall and CPU; two of the three
favor C in p95. Java is still 2.86× slower than native on this
scope, +19.519 ms median, not at the user's Calx parity objective.

## promotion

These results support enabling the primitive early proof for the
existing guarded ordinary stock path by default, not the former
object-bound lane. All previous native/cold/source tests remain
exact after the flag default changes (including ordinary default,
explicit scalar and explicit post-density-only 14-cut native
carve streams). Given corners, blended/bearded, legacy, foreign
owner, corner-face and other unsupported routes are untouched.

Use `-Dcalcite.referenceNativeEarlyAquiferTiles=false` to select
scalar when the post-density comparison property is also false.
The separate historical `-Dcalcite.referenceNativeAquiferTiles=true`
property still selects post-density only, unless the early flag
is explicitly true as well. The default change grants no new
source/world/provider/device authority. The measured gain is
limited to the raw stock generation and two-frame adapter
workloads described above; no whole-server speedup or whole
upstream revision closure is claimed.
