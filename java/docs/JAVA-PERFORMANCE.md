# Reproducible performance baseline

**Performance parity has not passed.** Comparing an idle Java development
listener to the full upstream server would be misleading. Treat speed as a
gate after verifying both implementations do the same work and produce the
same results.

## Pinned, comparable adapter A/B

- Upstream Calcite: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`, its
  `src/rig/adapter.calx` built with release optimizations using the checkout's
  required Calx commit `34c6db6258fa2dc92ddef2946e2702d3eb702c76`
  (nightly `v0.1.0-nightly.202612162121`) and LLVM 23.1.5.
- Java: Temurin 21.0.13.1+2; first public development snapshot.
- Linux 6.18.64, x86-64 AMD EPYC 9V45 cloud runner. Python driver and each
  adapter inherited the same one-logical-CPU affinity. Sweep order alternated
  Java-first and Calx-first, four fresh processes each.
- For each process a verification sweep matched every selected case against
  the original checked-in SHA-256 golden before timing. Then ten untimed
  sweeps warmed JIT and caches, and fifteen timed sweeps produced the figures
  below. The median is over 60 warmed sweeps per adapter. Driver reuses
  serialized inputs and waits for complete output. This measures the actual
  adapter round trip, including pipes, JSON, binary storage and computation,
  not isolated kernels or live server capacity.

| Probe | Cases per sweep | Java cases/s | Calx cases/s | Java / Calx |
|---|---:|---:|---:|---:|
| strictmath | 73 | 3,136 | 22,962 | 0.137× |
| rng | 182 | 12,661 | 55,371 | 0.229× |
| ticks | 193 | 1,569 | 3,642 | 0.431× |
| palette | 129 | 1,286 | 7,979 | 0.161× |

Cold process start through rig hello was 31.6–36.2 ms (Java) and
1.5–1.9 ms (Calx) by the per-probe medians. Median peak process RSS was
105.8–152.5 MiB (Java) and 5.5–7.2 MiB (Calx). RSS is not allocation
volume; the measurements do not claim GC allocation parity. This
single-host baseline should not be compared to upstream's published
i9-13900K live-server figures.

## Measured math-only improvement

A later trial isolated the per-record math dispatch and unary result-buffer
reuse, with no changes to general JSON or framing. Four processes per
implementation, ten warmup and twelve measured sweeps per process ran
against the same 73 exact `strictmath` cases on logical CPU 8:

| Implementation | Cases/s | Median sweep | Peak RSS (median) |
|---|---:|---:|---:|
| Java before | 4,466 | 16.35 ms | 113.2 MiB |
| Java math-only optimization | 6,855 | 10.65 ms | 90.5 MiB |
| Pinned Calx | 24,409 | 2.99 ms | 5.5 MiB |

Java gained 53.5% throughput on this narrow workload, but reached only
0.281× Calx throughput. All 1,959 implemented oracle hashes remain exact.
The optimized math class is not loaded while running the 129 palette cases.
A separate broader JSON/framing experiment reduced allocations but slowed
palette in its paired trial, so those broader changes were **not** merged.

## Rerun

Build the native adapter once from the pinned upstream worktree with the
pinned Calx toolchain, then build the Java adapter from this directory:

```sh
(cd /path/to/pinned/calcite && calx build --release src/rig/adapter.calx -o /tmp/calcite-calx-rig)
./build.sh build
taskset -c 3 python3 tools/bench_oracle.py \
  --upstream /path/to/pinned/calcite --probe strictmath \
  --warmup 10 --rounds 15 --forks 4 \
  --adapter 'calx-pinned=["/tmp/calcite-calx-rig"]' --report target/strictmath-ab.json
```

Use an available isolated logical CPU. Run one probe at a time for useful
attribution. Omit the peer to measure Java in isolation, which is not a
parity result. The JSON includes every round, every cold start, peak RSS,
the input-frame stream hash, and the adapter's own version metadata.

## Performance gate for a playable port

1. Verify identical game version, protocol behavior, fixtures and full
   session results before comparing time. Preserve warmed and cold measures.
2. Compare equivalent isolated kernels, official 100-player bot scenario,
   world generation, real client join and streaming, light and region
   scaling from upstream's benchmark suite. Keep seed, settings, hardware,
   threads, data packs, clients and workload identical.
3. Evaluate median and tail service time, throughput, process CPU, memory,
   and GC pause/allocation separately. Repeat on dedicated hardware and
   require the improvement to survive noise before declaring parity.
4. Never mark a missing workload as passing or compare a development stub
   with a full upstream system to claim the port is faster.

## Live tick phase sampling

The Java whole-owner loop exposes `calcite.TickPhase` as a JFR event. Enable
that event in a recording to measure packets, global, world, barrier, and
finish separately. A rejected packet phase or failed callback has
`accepted=false`; no later phases are recorded for that turn. Disabled
recordings do not allocate a phase event. This is a Java profiling boundary
inspired by upstream CAL-2866, not a reader/writer for the native capture
format or a claim of split-region profiling parity.

`calcite.TickWork` covers each paced turn, including rejected turns. On
Linux it also records scheduler run/queue-wait counter deltas from the tick
thread when available; the counters are read only while the event is
enabled. An unavailable counter is reported as such, not as a measured zero.
Cgroup quota and host steal counters are not included in this Java event.

## Reference-bound hot-path A/B

Run `tools/bench_hot_paths.py --reference 1478e4db --upstream <checkout>
--native <adapter> --receipt <receipt.json> --java <jdk>/bin/java
--classes <candidate> --baseline-classes <baseline> --probe strictmath
--cpu <allowed-linux-cpu> --report <report.json>` to compare the same sealed
inputs and exact output hashes before and after timing. The report records
the reference manifest, adapter receipt, Java class tree hashes, JVM,
affinity, input hash, startup and every measured round. It refuses an
adapter built from a different source/compiler profile. The normal timing
path does not enable the profiler. Adapter round-trip rates are not
live-server TPS.

## stock block loot lookup

The 26.4.1 table aliases and no-table entries are resolved by block type at
load time. A roll no longer formats a block's state as a command string, and
fixed entry expansions share immutable candidates, rather than creating a
new closure and list on each draw.

In an A/B/B/A sequence of four fresh JDK 21 JVMs (-Xms256m -Xmx256m),
`StockLootHotPathBenchmark` warmed each with three 100,000-roll rounds,
then measured five 200,000-roll rounds. Both implementations loaded the
same stock jar and registry and rolled identical sequences in eight common
stock tables. Baseline: `1caa456e`, candidate: this change.

| metric | baseline | candidate |
|---|---:|---:|
| median 200k rolls | 125.383 ms | 102.548 ms |
| median allocated bytes/roll | 1,454.7 | 1,108.7 |

All 20 rounds returned SHA-256
`026ba780770b8ecdc7a6f0fe6e57450f93f113c44f2f2113cb681d72121198fc`
over item IDs, counts, and persisted random sequences. The 112 actual
Calx table rolls also passed. This is a shared-host Java-only microbenchmark;
the allocation reduction is 23.8%, the median time reduction 18.2%.
It does not establish live server TPS or Java-versus-Calx throughput parity.

## pinned terrain comparison (2026-12-30)

Same sealed two-frame sweep (terrain/amplified-origin and
terrain/overworld-origin) and surface/carver assets as the previous
three-way comparison. Input SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
Calx source `0a957126` / reference Calx compiler `ff3db0faa92327a95489169732761d34c24ce9a7`;
Java correctness `371b39c25b611caae6b4ba7abc17b50839bf90bf`,
perf-hot-paths `87ae848d0017`. Shared cloud CPU8, JDK21, Xms/Xmx512m,
three independent forks each, 300 warmup and 100 measured sweeps,
interleaved A/J/C/C/J/A/A/C/J. All 7,236 binary frames matched
the pinned native outputs exactly.

| revision | median elapsed | p95 elapsed | median process CPU per sweep |
|---|---:|---:|---:|
| Calx | 15.063 ms | 35.802 ms | 18.4 ms |
| perf-hot-paths | 26.621 ms | 58.043 ms | 27.6 ms |
| java-port | 98.843 ms | 211.407 ms | 96.6 ms |

Fork medians vary substantially on the shared host, especially on the
correctness branch (74.783/92.909/115.680 ms). The perf baseline remains
1.77× slower than Calx in this experiment; correctness and performance
branches intentionally remain separate. This does not establish a
regression across different days/hosts, TPS, or an improvement against
Calx. Future work must transfer the already validated optimized terrain
owners only after source parity and measure the same workload again.

### Pre-surface repeat after biome/section integration

Published correctness revision `d4a30a38f74e51bec12754346523d614b22dad36`,
same perf reference and pinned Calx/input as above, identical registered
A/J/C/C/J/A/A/C/J CPU8 protocol. Same 7,236 binary frames exact.
The benchmark invokes TerrainOracle's pre-surface stoneChunk/stoneColumn,
not stock climate, material, carving, packet handoff or full live TPS.

| revision | median elapsed | p95 elapsed | median process CPU per sweep |
|---|---:|---:|---:|
| Calx | 17.900 ms | 40.035 ms | 21.6 ms |
| perf-hot-paths | 24.405 ms | 47.391 ms | 30.2 ms |
| java-port | 94.191 ms | 147.484 ms | 97.0 ms |

Correctness branch fork medians 94.797/81.273/93.669ms, shared workload
variance. The perf branch is 1.36× slower than Calx in this run.
The current gains in downstream climate/material/handoff do not resolve
the raw density/fill bottleneck; target the actual pre-surface owner next.
Do not interpret cross-run differences on this shared host as improvements.

### Native five-grid sky top (source port, 2026-12-30)

Native actual pre_sky_top and fill_noise_with_program witness gates the named stock 5-grid sky bound and same-fill XZ source reuse. 84 full frames / 7,741,440 states exact, 83 sealed terrain cases, and 891,648 independent raw density words unchanged. Same two pre-surface TerrainOracle frames on CPU8 (shared host), ABBAAB 3 fresh pairs, 100 warm + 50 measured per fork: p50 70.066 → 55.542 ms, p95 193.156 → 129.058 ms, median process CPU 77.2 → 66.6 ms. All 1,824 binary frames exact and three pairs favorable. This is java-port source-matched A/B, not a new Calx or perf-hot-paths baseline. See the corresponding native sky-top source proof.

### Exact three-way current source comparison (2026-12-30)

Pinned current java-port tree 19ddbbe6dd7b5fa9cf9d87451bf82d32f7e1a9ec (commit 11202cbe24f95956caafe61d4e8978ff54426255), live verified perf-hot-paths 87ae848d0017d90c000c54e49215c930f1593f9b, Calx 0a957126 + ff3db0fa. Same exact two raw pre-surface TerrainOracle inputs (cb4c...), CPU8/shared host, JDK21 512MiB, AJCCJAACJ three fresh processes per version, 300 warm + 100 measured; 7,236 byte-for-byte identical frames. Pooled p50/p95/median process CPU:
- Calx 19.904 / 49.913 / 21.2 ms.
- perf-hot-paths 31.816 / 78.858 / 41.4 ms.
- java-port current 62.360 / 163.977 / 78.9 ms.

Elapsed ratios 1.598x and 3.133x native. Shared-host variation (native process medians 20.124/18.444/37.882) is substantial; do not compute cross-session absolute speedup. These measurements are raw pre-surface terrain, not full chunk generation, TPS, startup or the 11ms target.

### Immutable terrain noise layer storage (allocation only)

Current native contiguous layer plan represented by private immutable array rather than immutable-list iteration. No arithmetic or ordering change. Same actual two pre-surface TerrainOracle inputs, CPU8, ABBA fresh JVMs (60 warm/30 measured each,720 exact binary frames independently native): thread allocation median of process medians 11,303,856→7,384,848 bytes/sweep, reduction 3,919,008 bytes (34.67%). Separate six-fork ABBAAB p50 52.524→52.418 ms, p95 104.694→108.916, median CPU60.4→59.8; mixed performance, no meaningful latency speedup claim. Native 1,001 noise frames,891,648 f32 and14 independent native plans exact. Selected reachable graph experiment rejected (p50 52.465→59.281, CPU63.8→67.4); not promoted.

### Rejected: replicated gradient permutation lookup

A private exact candidate used the same seeded 256-byte shuffle and exported 256-byte native table, internally repeated to 512 bytes to mask x/y/z once and remove inner corner permutation masks. No arithmetic or order change. TerrainNoise golden 3,675 values, native five-grid891,648 raw f32,84 native sky full frames,14 independent native plan bytes all exact. Same two native pre-surface probes, CPU8, ABBAAB fresh JVMs100 warm/50 measurement,1,824 binary frames exact: p50 52.072→58.891 ms, p95 105.030→111.648 ms, median process CPU54.6→70.4 ms. Two of three paired elapsed/CPU comparisons worsened. Candidate rejected; no default change and no repeated variant.

### Isolated three-way pre-surface comparison (2027-01-01)

The lost local benchmark runner was independently reconstructed from the
documented protocol and sealed two-frame input. This is a new measurement,
not a repeat of the same executable runner or a cross-session speedup claim.

- Native Calcite: `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
  Calx `ff3db0faa92327a95489169732761d34c24ce9a7`, LLVM 23.1.5, release.
  Rebuilt adapter SHA-256:
  `563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.
- Performance: `87ae848d0017d90c000c54e49215c930f1593f9b`
  (tree `d98995c31ee3e8b5a0b71bae4bf1742b1fbc8042`).
- Correctness: `69bd1c36f17754a9f1b21273da8eb4a26b0b0f62`
  (tree `f3bebc06e7a3bfad41d32d8532656ca2b4fcdf02`).
- Debian OpenJDK 21.0.13.1+2, `-Xms512m -Xmx512m`, default strict math;
  driver and all adapters on logical CPU 8, other project builds/tests halted.
  The underlying cloud host is still shared.
- Inputs `terrain/amplified-origin`, then `terrain/overworld-origin`
  (747 framed input bytes, SHA-256
  `cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`).
  Each sweep returns 56,976 binary bytes. Native sealed hashes, structured
  result metadata and every binary blob matched both Java revisions.
- Nine fresh processes, order A/J/C/C/J/A/A/C/J (A=performance,
  J=correctness, C=Calx). Each verifies one sweep before warming, runs
  300 warmup and 100 measured sweeps, then verifies once more.
  All 7,236 protocol frames matched, plus six separate preflight frames.
  Timing covers the complete two-frame adapter round trip; equality checks
  run after timing. CPU is the median of three per-fork mean process CPU
  deltas per measured sweep, not a per-round CPU median.

| revision | pooled p50 | pooled p95 | median process CPU / sweep |
|---|---:|---:|---:|
| Calx | 10.847 ms | 14.652 ms | 11.5 ms |
| perf-hot-paths | 19.593 ms | 40.447 ms | 22.4 ms |
| java-port | 32.506 ms | 43.815 ms | 34.3 ms |

Per-fork p50/p95/mean process CPU (ms):

| revision | fork 1 | fork 2 | fork 3 |
|---|---:|---:|---:|
| Calx | 11.570/12.929/11.5 | 10.796/17.349/11.8 | 10.488/11.605/10.9 |
| perf-hot-paths | 18.871/39.004/21.6 | 19.658/39.656/22.4 | 20.474/45.766/23.7 |
| java-port | 33.427/41.212/34.3 | 31.551/39.812/32.9 | 32.482/48.987/34.4 |

Perf is 1.806x native elapsed (8.745 ms slower); correctness is 2.997x
native elapsed. Perf is 1.659x faster than correctness on this workload.
Neither Java branch has met native timing. This measures only the raw
pre-surface `TerrainOracle` stone chunk/column path and adapter framing,
not full chunk generation, live server TPS, startup or overall parity.

Reproduction: use isolated checkouts of the three revisions above.
The official compiler/toolchain pair came from
[Calx CI run 51581977117](https://github.com/ellipog/calx/actions/runs/51581977117),
artifact `release-linux-x64` (ID 17768600600, archive SHA-256
`5abec52ed8f452e596a51646b671f4319f84a99d7fde0f04093e93ce69302f52`).
Verify both packaged checksums and the compiler version; build
`calx build --release src/rig/adapter.calx -o <adapter>` from the native
checkout. Use the official 26.4.1 server bundle (SHA-1
`20079a472e74225dc17f924ae69eb7710b372f58`) in its ignored
`oracle/jars/server-26.4.1.jar` path. Produce shared projections with
`java/tools/extract-surface-materials.py` and
`java/tools/extract-carver-assets.py`; their gzip SHA-256 hashes are
`3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b`
and `8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e`.
Build each Java revision independently with Java 21 and include its own
`java/src/main/resources` on the classpath. Launch
`calcite.oracle.Main --surface-assets <surface.gz> --carver-assets <carvers.gz>`
with the same heap settings; use `bench_oracle.py`'s framing helpers for
the two cases in the order above and compare each result with the actual
native response and sealed golden hash. Pin the driver, preserve the
nine-fork order, collect wall round trips and adapter process CPU separately,
and report the complete sample without claiming whole-server speed.

### Contemporaneous three-way raw terrain comparison (2027-01-01)

Latest correctness `a6bbefc5ee4f5cb41d87bdd661e92b9ac94315ba`,
perf-hot-paths `87ae848d0017d90c000c54e49215c930f1593f9b`, and native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` with `ff3db0fa`, same
release adapter SHA and official projections as above. All three lanes
were sampled in the same isolated comparison on AMD EPYC 9V74, Linux
6.18.64, logical CPU 8, Debian OpenJDK 21.0.13.1+2, `-Xms512m -Xmx512m`.
Nine fresh adapters ran in order A/J/C/J/C/A/C/A/J, with 150 warmup and
60 timed sweeps each (A=performance, J=correctness, C=Calx).

| revision | pooled p50 | pooled p95 | median process CPU / sweep |
|---|---:|---:|---:|
| Calx | 10.943 ms | 11.931 ms | 11.000 ms |
| perf-hot-paths | 19.510 ms | 33.854 ms | 21.833 ms |
| java-port | 26.572 ms | 43.570 ms | 28.833 ms |

Each sweep is two adapter frames: `terrain/amplified-origin` then
`terrain/overworld-origin`, 747 framed input bytes (SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`).
The result blobs total 56,976 bytes (SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`).
All 3,816 protocol frames, including warmups and start/end verification,
plus six independent preflight frames matched the native metadata and
raw blobs; preflight was also checked against the sealed reference.
The pooled percentiles use 180 timed sweeps per lane, nearest-rank p95;
CPU is the median of the three per-fork process-user+system means.

Perf is 1.783x slower than native (8.567 ms behind); correctness is 2.428x
slower than native. Perf is 7.062 ms ahead of correctness in this same
run. This is pre-surface `TerrainOracle` stoneChunk/stoneColumn plus
adapter framing, **not** whole stock generation, live TPS, throughput
under multiplayer load, or the whole-server performance gate.

[Full evidence](evidence/raw-terrain-a6bbefc.json) contains all 540 timed
sweeps, startup, peak RSS, per-fork CPU, revisions, classpath fingerprints
and asset hashes. It redacts the original local paths and host name only
from the captured observations and retains the original report fingerprint.
The [replay driver](evidence/raw-terrain-pinned.py) uses the existing
`bench_oracle.py` framing and `bench_hot_paths.py` classpath hashing helpers,
with only portable input paths and stock-asset identity checks added.
It was not rerun to create this evidence.

For a new run, use independent clean checkouts at the exact revisions
above and the same release native build/bundle instructions from the
previous comparison. In each Java checkout, run `java/build.sh build`
with a full JDK 21 and then launch from the documentation checkout:

```sh
taskset -c 8 python3 java/docs/evidence/raw-terrain-pinned.py \
  --native-source "$NATIVE_SOURCE" --native "$NATIVE_ADAPTER" \
  --compiler "$CALX_HOME/bin/calx" \
  --perf-source "$PERF_SOURCE" \
  --perf-classes "$PERF_SOURCE/java/target/jdk-build/classes" \
  --candidate-source "$JAVA_PORT_SOURCE" \
  --candidate-classes "$JAVA_PORT_SOURCE/java/target/jdk-build/classes" \
  --surface-assets "$SURFACE_ASSETS" --carver-assets "$CARVER_ASSETS" \
  --report raw-terrain.json
```

The original correctness classpath consisted of seven compiled overlay
roots (latest first) followed by its source resources; rerunning from a
clean compilation is source-equivalent but produces a different
root-indexed classpath fingerprint. For the original layout pass each
`--candidate-classes` root in precedence order; resource paths are added
by the driver. Keep machine, CPU affinity, JVM, native executable and
assets fixed for all lanes. The script requires the recorded native
binary and asset digests; a different build is not that binary even if
it comes from the same source. Do not interpret cross-session differences
on the shared host as improvements.

## Complete ordinary fresh stock cohort, Java-vs-Java

At `a6bbefc5ee4f5cb41d87bdd661e92b9ac94315ba`, the exact
normal fresh native-aligned cohort reduced the scoped median
complete generation time (through Finish, FULL and packet bytes)
from 3848.492 ms to 3296.670 ms (14.34% lower), process CPU
14.06% lower, and main-thread CPU 8.40% lower; main-thread
allocated bytes increased 1.49%. Six interleaved pinned JVMs,
36 exact FULL/packet and cold Anvil comparisons. See
[JAVA-NATIVE-STOCK-BIOME-BLOCK.md](JAVA-NATIVE-STOCK-BIOME-BLOCK.md)
for the full paired and pooled measurements, verified assets and
reproduction. This is a Java-vs-Java single-worker complete
stock cut; it is separate from the raw native terrain benchmark
above and does not establish native speed/TPS parity.

### JFR profile of the raw two-frame path (2027-01-01)

The release-adapter, asset and raw input pins from the previous comparison
were retained, now with java-port `480d9d9a5933b33ea100fb426b15c7f9c3e259a0`
and perf-hot-paths `87ae848d0017d90c000c54e49215c930f1593f9b`. Each
two-frame sweep actually contains six chunk fills and sixteen columns.
On CPU8/OpenJDK 21 with 512 MiB heap, each lane verified one sweep,
warmed 400 sweeps, recorded 600 sweeps using JFR `profile`, stopped the
recording, and verified one more sweep. All 4,008 Java frames and two
native preflight frames matched the full native metadata and binary
blobs; the same sealed input and output SHA-256 hashes were checked.
Only two valid recordings were retained; their SHA-256 and complete
metadata and sampled summaries are in [the evidence](evidence/raw-terrain-profile-480d9d9.json).
This is a profile **not an elapsed-speed comparison**.

| main-thread JFR observation | java-port | perf-hot-paths |
|---|---:|---:|
| execution samples | 1,342 | 1,005 |
| `stoneChunk` inclusive | 754 (56.18%) | 659 (65.57%) |
| `stoneColumn` inclusive | 518 (38.60%) | 268 (26.67%) |
| `NoiseLattice.p` exclusive | 423 (31.52%) | 391 (38.91%) |
| `ClimateRouter.Context.call` exclusive | 138 (10.28%) | 88 (8.76%) |
| main allocated counter delta (2 observations) | 4.852 GB | 3.393 GB |
| GC pauses / sum / max | 34 / 42.533 / 6.961 ms | 24 / 33.949 / 3.997 ms |
| JIT compilation events / summed durations | 1,768 / 16.656 s | 1,524 / 6.033 s |

The strongest actionable difference is the current column path: 424
main-thread samples include `StockFiveGrid.sampleColumn`, 420 include
`ColumnLattice.plane`. `NoiseLattice.p` is hot on both revisions; do not
repeat the rejected permutation replication trial. Perf's
`NoiseTerrain.column` admits a finite, guarded Overworld-only material
prefix through `TerrainDensity.stockColumnMaterialPrefix`,
`ClimateRouter.stockColumnMaterialPrefix` and
`OverworldDenseGrid.columnSkyPrefix`, then emits air only above its
aquifer sky floor. Current `NoiseTerrain.column` always computes
full-height `densityForBaseTerrain`, while the current chunk owner has
`stockSkyTop`. Native `terrain.calx` `base_column_program` itself fills
the whole column; its separate `base_height_program` owns bounded
sky proofs. The next optimization candidate is a correctly guarded
material-column proof, not a blind transfer, changed raw density export,
or an assertion that native `base_column` already skips the suffix.
Test current stock graph, aquifer bounds and full physical/native bytes
before considering promotion.

The largest current main-thread allocation weight was `float[]` in
`NoiseTerrain.fill` (3.897 GB of sampled allocation weight), then
`double[]` in `StockFiveGrid.BoundMemo.begin` (0.697 GB) and `float[]`
in `StockCaveDensity.VolumeScratch` (0.662 GB). Counter deltas suggest
about 43% more main-thread allocation in the current lane, but they
span the two JFR counter observations, not precisely timed sweep cuts.
Allocation sample weights can include initial accumulated allocation;
these are not exact allocated object counts. GC pause sums were small.
Compilation remained active after warmup, potentially including JFR
initialization/instrumentation: current JIT counts by observation third
1,156/553/59, perf 1,441/50/33. Summed compilation event durations
are not compiler CPU. The final observation third still has 299 column
and 411 chunk samples in current vs 110 and 291 in perf; these thirds
are not equal-work timing intervals. There were no recorded file/socket
events over the profile's 10 ms threshold, and no custom project phase
events for this rig. Main-thread native samples included 29 vs 28 writes;
shorter I/O is not ruled out. Evidence-only marker-watcher samples are
separated from the application thread.

Reproduce using the source, compiler, assets, classpath ordering and
framing helpers in [the pinned replay driver](evidence/raw-terrain-pinned.py),
substituting the correctness revision above. The measured correctness
classpath had eight compiled overlays (newest first) and source resources,
while perf had one compiled directory and source resources. A clean build
can use its own classes and resources, but its root-indexed fingerprint
need not match these artifacts. Run the original `calcite.oracle.Main`
on the main thread, inheriting `taskset -c 8`, with `-Xms512m -Xmx512m`
and `-XX:FlightRecorderOptions=stackdepth=128`. The JVM has the JFR module
even without a `jfr` or `jcmd` executable. Use `jdk.jfr.Recording` from a
small evidence-only daemon controller with a directory `WatchService`:
wait for a `start` marker after the warmup gate, create
`new Recording(Configuration.getConfiguration("profile"))`,
`setToDisk(true)`, `setMaxSize(32L<<20)`,
`enable("jdk.Compilation").withThreshold(Duration.ZERO)`, start,
and acknowledge before the 600 exact sweeps. Stop on a separate marker,
`dump` to a distinct `.jfr`, then acknowledge and run the final verified
sweep. Native sealed goldens and full metadata/blob comparisons must
precede and accompany every sweep. In the experiment, modular `jcmd`
attach failed before recording; the first perf recording attempt did
not preserve stdout framing and produced no retained file. Its single
retry added `-Xlog:all=warning:stderr` (diagnostics retained on stderr),
then passed the unchanged exact output gate. Never discard or parse through
a malformed stdout frame.

The recorded files can be read with
`java -m jdk.jfr/jdk.jfr.internal.tool.Main summary <recording.jfr>`
and `print --json --events jdk.ExecutionSample,jdk.NativeMethodSample,jdk.ObjectAllocationSample,jdk.ThreadAllocationStatistics,jdk.GarbageCollection,jdk.GCPhasePause,jdk.Compilation,jdk.Deoptimization <recording.jfr>`,
or with `jdk.jfr.consumer.RecordingFile`. Group execution samples only
for `sampledThread=main`, count inclusive frame/caller pairs once per
stack, separate native samples and use allocation `weight` and the
cumulative thread counters for their respective observations. Keep
profiling separate from uninstrumented timing comparisons.

### Combined default writer and material-column comparison (2027-01-01)

Current java-port `a404b10bc16e56012983799f4bf2c6c68f9c9874` now enables
the guarded raw run-pair writer and stock material-column sky prefix by
default. Compact early density and shallow-min references both remain
off. The same published [pinned replay driver](evidence/raw-terrain-pinned.py)
ran, unchanged, against perf-hot-paths
`87ae848d0017d90c000c54e49215c930f1593f9b` and native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` / Calx `ff3db0fa`.
No profiler or injected comparison flags. CPU8 on AMD EPYC 9V74, Debian
OpenJDK 21.0.13.1+2, `-Xms512m -Xmx512m`; 150 warm/60 measured per
fork, three fresh forks each, A/J/C/J/C/A/C/A/J.

| revision | pooled p50 | pooled p95 | median process CPU / sweep |
|---|---:|---:|---:|
| Calx | 10.505 ms | 11.284 ms | 10.667 ms |
| perf-hot-paths | 18.699 ms | 32.586 ms | 20.833 ms |
| java-port | 22.041 ms | 41.806 ms | 25.667 ms |

Per-fork p50/p95/mean process CPU (ms):

| revision | fork 1 | fork 2 | fork 3 |
|---|---:|---:|---:|
| Calx | 10.544/11.526/10.833 | 10.514/11.501/10.667 | 10.440/10.829/10.333 |
| perf-hot-paths | 18.842/31.066/20.833 | 18.773/31.116/20.833 | 18.268/35.514/21.167 |
| java-port | 21.828/32.709/23.500 | 22.961/44.667/26.833 | 22.090/41.719/25.667 |

The current correctness lane is 2.098x native (11.536 ms behind) and
3.342 ms behind perf; perf is 1.780x native (8.194 ms behind). The earlier
`a6bbefc` run measured 26.572/19.510/10.943 ms for correctness/perf/native,
with a 7.062 ms correctness-to-perf gap; this run's observed gap is
narrower, but the baselines were sampled in separate sessions, so those
figures are context only, not a controlled source-change speedup.

All 3,816 protocol frames and six separate preflight frames have exact
full native metadata and binary blobs. Each sweep executes six fills
and sixteen columns across the two pinned terrain cases (747 framed
input bytes SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`,
56,976 output blob bytes SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`).
Source and classpath fingerprints were rechecked unchanged.
The [full report](evidence/raw-terrain-a404b10.json) retains every timed
sweep (540 total), per-fork startup, CPU and RSS, exact source/asset
and binary hashes. It redacts only local commands' paths and hostname.
To reproduce the source-equivalent comparison, use the prior replay
command with `--candidate-revision a404b10bc16e56012983799f4bf2c6c68f9c9874`
and the corresponding independent Java checkout. The measured current
classpath had nine compiled overlays followed by its source resources;
a clean equivalent build need not have the same root-indexed hash.
The result covers only pre-surface `TerrainOracle` and adapter round
trips, not whole stock generation, live TPS, or server speed parity.
