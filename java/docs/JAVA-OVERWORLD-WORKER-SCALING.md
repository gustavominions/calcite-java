# Detached Overworld worker scaling fixture

This benchmark is deliberately not linked to the live server. It measures multiple independent fresh chunk-generation groups from generation through lighting, in-memory zlib frame, durable-mode Anvil region/sidecar writes and reopening. It does not exercise tickets, cross-region edits, saved neighbors, structure placement, admission, real sockets, auth, multiplayer, or TPS.

## Data and ownership

Seed 42 by default, stock multi-noise Overworld, Y -64..319, structure generation disabled. The fixed group list has origins (-3+64*g,-1), and each group contains a span×span grid (default 5×5). Every requested center's exact decoration dependency closure is computed; setup rejects intersecting terrain closures or Anvil file coordinates across groups. These are separate scratch save directories by design; there is no shared save owner. All requests arrive at the same measured instant. A bounded fixed platform-thread pool draws the same group list for each worker count. Only one worker owns each group; each lane holds its own asset instances, decoded template cache, feature facts, tick codec, frame codec, and each group has an independent source/history, RNG, memo, mutable columns and output. No mutable generation data crosses lanes.

The control uses production's structure-disabled `StockTerrainMemo.bounded(false)` across all centers within each group. Fresh batches create independent history guards. The experiment intentionally does NOT share the template cache: its mutable lazy decoding state is not a presumed concurrent structure. The run uses a fixed heap and the same CPU affinity *for all worker counts*, so machine capacity, GC selection and JIT CPU opportunity are not silently changed while comparing executor scaling. Keep that CPU set idle before running.

## Output acceptance

Every center is framed, saved under a fixed timestamp, reopened, and reloaded. Terrain, entity and POI writes are compared to their own original bytes. Staged tick NBT is compared to persisted fields, the frame is decoded to the original packet, and packet coordinates are checked. After timing, per-center witness files encode eight complete length-delimited fields: packet, block/biome sections, heightmaps, saved NBT, ordered ticks, entity NBT, POI NBT and reloaded packet. The separate raw witnesses include packet, compressed frame, terrain, entity/POI and reload packet. Cross-fork canonicalization normalizes only compound key order, never list/array data. Raw packet/frame/reload differences fail the runner; differences in raw saved NBT order are reported. The Python verifier compares all bytes against one frozen reference and requires every expected coordinate exactly once; SHA-256 also identifies each result. Empty entity/POI data is not positive proof of populated sidecar generation.

Every worker count receives the same input set. Asset setup, dependency plan and scratch directory setup are outside timed work and setup time is reported separately. Process CPU includes JIT/GC, worker CPU and allocation counter isolate worker threads, lifetime Linux peak RSS includes setup and ends at the measured workload boundary, and GC collection time is the sum of JVM collector-bean timings (Serial GC in the runner). Collection timing is not a general concurrent-pause metric. Completion timestamps end after the last reopened bytes, before witness export. Global nearest-rank p50/p95/p99 are computed across all centers within each run; first is the first completed request, not an individually prioritized chunk. The output file lists per-center completion times. Do not divide total wall by number of centers and label the result latency. The fixture retains only witness bytes per result; large full-load runs still require enough heap. A failed run, OOM, timeout or mismatch is not a speed result.

## Reproduce

From `java/` with a compiled classpath including the stock assets resources, the production engine classes and two benchmark sources and the matching JDK:

```sh
mkdir -p "$OUT_CLASSES"
"$JDK/bin/javac" --release 21 -cp "$CLASSES" -d "$OUT_CLASSES" \
  tools/benchmarks/{OverworldRankPrefixBatchBench,OverworldWorkerScalingBench}.java
# Correctness smoke on one otherwise idle logical CPU; 2 groups, 8 centers.
python3 tools/benchmarks/run_overworld_worker_scaling.py "$SMOKE_RESULTS" \
  --java "$JDK/bin/java" --classes "$OUT_CLASSES:$CLASSES" --assets "$ASSETS" \
  --cpus "$CPU" --workers 1 --groups 2 --span 2 --forks 1 --heap 768m
# Larger experiment only on a sufficiently quiet system; choose CPUSET yourself.
python3 tools/benchmarks/run_overworld_worker_scaling.py "$SCALE_RESULTS" \
  --java "$JDK/bin/java" --classes "$OUT_CLASSES:$CLASSES" --assets "$ASSETS" \
  --cpus "$CPUSET" --workers 1,2,3,6 --groups 12 --span 5 --forks 2 --heap 4g
```

Both result directories must be new; use a backing filesystem for persistence measurements and inspect the runner's recorded mount type. The second command is a recipe, **not a measured result or claim that 4 GiB is always enough**. The runner records classpath fingerprints, assets, JVM, CPU affinity, heap, run order and filesystem. To compare an existing complete run:
```sh
python3 tools/benchmarks/run_overworld_worker_scaling.py "$SCALE_RESULTS" --summary-only
```

## Small correctness scout

Full-height seed 42; two disjoint 2×2 groups; baseline followed by batch; single worker, logical CPU 7, fixed 768 MiB heap, OpenJDK 21.0.13.1, tmpfs scratch storage, one process per mode. The scout used a staged build with the dependency-stencil, saved-neighbor and schedule-liveness changes. The matching harness candidate sources were independently compiled, not fetched from a different machine.

- 8/8 logical output records exact, including 8 fields per center.
- Raw packet/frame/entity/POI/reload all matched; terrain compound serialization order differed between processes.
- Shared witness SHA-256: `f7750a4372faeaec1b4d1fc4385a62b56fc621b1746ce1b40cca76a2de155be8`.
- One-process wall 17.765s vs 13.524s is a **scout**, not a stable speedup or worker-scaling measurement.
- The later staged rank-prefix implementation (source SHA-256 prefixes e866c1bd / 6e86c6ab for worker/history) compiled against the same production classpath and repeated 8/8 exact on the same 1-worker input. This repeat confirms compatibility only, not performance.
- This scout did not exercise multiple workers; the full-height two-worker experiment below is separate. A shared-storage/admission benchmark is still required for production.


## Two disjoint full-height 5×5 groups: anchor-reuse comparison at 6925c45

The new `anchor-reuse` candidate explicitly uses the anchor mutation-reuse interface, not the older anchor-first interface. It preserves the same worker-local ownership contract. Two groups of 25 centers, seed 42, 702 distinct terrain-halo positions with no overlap, ext4, Microsoft OpenJDK 21.0.13.1, fixed heap 2304 MiB and Serial GC. Both worker counts were restricted to the same two logical CPUs (7,8) on an AMD EPYC 9V74; no intentional CPU-set changes between forks. All requests arrived at t=0.

```sh
python3 tools/benchmarks/run_overworld_worker_scaling.py "$RESULTS" \
  --java "$JDK/bin/java" --classes "$OUT_CLASSES:$CLASSES" --assets "$ASSETS" \
  --cpus "$TWO_IDLE_CPUS" --workers 1,2 --groups 2 --span 5 --forks 2 --heap 2304m --candidate anchor-reuse
```

Eight independent cold forks, A/B/B/A per worker count. 50/50 complete logical witnesses agreed byte for byte in all forks, against the same reference. All raw packets, frames, entity/POI records and reload packets agreed; some raw terrain NBT reordered compound keys, including an unchanged baseline versus another baseline. Witness SHA-256 `7b70074f34ce520951adb3b95afee9654bb88209ca8bfbe85685bed220065ba8`. The sample includes 3 projected block entities, 6,692 block ticks and 86 fluid ticks; generated entities and POIs are empty. This is a detached correctness claim for this input, not a proof of all world-generation cases.

| metric (median per mode) | 1 worker stock | 1 worker anchor-reuse | 2 workers stock | 2 workers anchor-reuse |
|---|---:|---:|---:|---:|
| wall (s) | 21.714 | 9.857 | 21.986 | 9.352 |
| process CPU (s) | 35.350 | 17.260 | 38.955 | 17.750 |
| worker CPU sum (s) | 19.959 | 9.365 | 22.413 | 10.755 |
| worker allocated MB/center | 203.36 | 32.47 | 205.37 | 33.85 |
| Serial GC collection (s) | 1.301 | 0.171 | 2.116 | 0.448 |
| peak RSS incl. setup (MiB) | 1278 | 934 | 1726 | 1059 |
| first ready (s) | 4.935 | 4.570 | 6.937 | 5.454 |
| p50 ready (s) | 15.203 | 7.226 | 14.289 | 8.292 |
| p95 ready (s) | 21.324 | 9.829 | 21.243 | 9.323 |
| p99 ready (s) | 21.712 | 9.854 | 21.985 | 9.352 |

Stock versus anchor-reuse is 2.20× at one worker and 2.35× at two workers by the elapsed median ratios. That is an **algorithm/pipeline improvement on a fixed detached workload**, not a 2× multicore scaling claim. For the candidate itself the wall improvement from 1 to 2 workers is only 1.054×, with worse first-ready/p50 (19.4% / 14.7%), higher CPU, allocation and GC collection time. The unchanged baseline's 2-worker median is slightly slower than its 1-worker median; the independent 2-worker stock forks varied from 19.274 to 24.698 s. All-at-once readiness and cold JIT/GC resource consumption may contribute to variance. These limited forks do not identify the cause, establish a confidence interval or support larger worker-count extrapolation. Prioritize profiling and bounded ownership/locality before adding 3/6 workers; prove actual shared-storage admission separately.

Raw exact per-fork metrics, per-center hashes/latencies, verified asset hashes, classpath and benchmark source fingerprints are in [overworld-worker-scaling-anchor-reuse-6925c45.json](../tools/benchmarks/evidence/overworld-worker-scaling-anchor-reuse-6925c45.json). No private paths or generated world files are included in that receipt.


## Bounded prewarm diagnostic at 9447585

The previous cold two-worker test did not scale in proportion to worker count. To separate some startup/JIT effects from the recurring workload, this diagnostic keeps the exact same two 5×5 measured groups (50 centers, seed 42) and candidate, and prewarms with a **different** bounded workload: two 3×3 groups (18 centers), seed 43, origins (4093,-1025) and (4157,-1025). Warm dependency closures are checked to be disjoint from the measured closures. Both worker counts perform the same total prewarm group work; the warm groups are statically assigned so each worker participates. Scratch saves, templates, facts, memo and mutable generation owners are distinct. Warm tasks and byte witnesses are discarded and the warm pool terminated before invoking explicit GC (outside measured work, recorded). The measured lane assets and pool are newly created, with a start barrier after both are ready. Global immutable class state/JIT and backing filesystem page caches can stay warm; this is **not an isolated compiler-only experiment**.

With the same compile command above, execute:

```sh
python3 tools/benchmarks/run_overworld_worker_warmth.py "$WARM_RESULTS" \
  --java "$JDK/bin/java" --classes "$OUT_CLASSES:$CLASSES" --assets "$ASSETS" \
  --cpus "$TWO_IDLE_CPUS" --heap 2304m --warm-groups 2 --warm-span 3 --warm-forks 2 --mode anchor-reuse
```

The runner performs a single cold 1-worker and 2-worker pilot, then warms independent processes in worker-count order 2/1/1/2. In every process only the 50 measured centers are compared. All six forks returned the full same witnesses, raw packets/frames and reload bytes, with full canonical field comparison. Witness SHA-256 `7b70074f34ce520951adb3b95afee9654bb88209ca8bfbe85685bed220065ba8`. Raw terrain compound order varies across processes. The same two pinned CPUs (7,8), ext4, EPYC 9V74, Microsoft OpenJDK 21.0.13.1, fixed 2304 MiB heap and Serial GC were used. Asset/setup, prewarm and explicit cleanup wall time are not included in the measured interval.

| measured metric | cold 1 (one fork) | cold 2 (one fork) | warm 1 (median of two) | warm 2 (median of two) |
|---|---:|---:|---:|---:|
| wall (s) | 11.709 | 9.565 | 7.259 | 5.238 |
| process CPU (s) | 19.940 | 17.630 | 9.985 | 9.990 |
| worker CPU sum (s) | 10.723 | 9.839 | 6.908 | 7.180 |
| worker allocated MB/center | 32.16 | 32.71 | 30.60 | 30.91 |
| accumulated compilation time (ms) | 10626 | 10498 | 3251 | 3843 |
| GC collection (ms) | 430 | 634 | 114.5 | 362.5 |
| first ready (s) | 5.634 | 5.491 | 2.495 | 2.302 |
| p95 ready (s) | 11.677 | 9.530 | 7.231 | 5.202 |
| p99 ready (s) | 11.708 | 9.564 | 7.258 | 5.236 |

The cold pilot worker-count ratio varies from the earlier revision's cold experiment (1.224× here, single forks). After bounded prewarm, 1→2 workers improved wall by **1.386×**, not 2×. Warm individual measured walls: 1 worker 7.272, 7.247 s; 2 workers 5.469, 5.006 s. Warm work itself took roughly 8.6–9.5 s excluding setup; it is not free startup. The compilation bean delta falls from around 10.5 s to 3–4 s, but it remains active; we cannot label this stable steady state. Its accumulated elapsed time is not compiler-thread CPU, and GC bean times are not per-worker CPU. The measured process used about 1.91 effective CPU-seconds per wall second in the two-worker warmed case, and worker threads about 1.37 CPU-seconds per wall second, so assuming that only one CPU is active is inconsistent with these measurements. Total worker CPU and GC time rise with two workers; the heavier of the two lanes used about 63% of combined worker CPU (4.872 vs 2.821 s, then 4.210 vs 2.458 s). That indicates uneven work and non-worker costs, without identifying an exact JIT/GC/memory bandwidth split. Adding workers blindly is unwarranted. A future warm-to-plateau experiment should measure per-group costs across more disjoint groups, use a larger bounded warm input if compilation still fluctuates, and separately profile VM threads and allocation without contaminating final throughput comparisons. Do not extrapolate to six workers or live server TPS.

Full measurements and per-center receipts: [overworld-worker-warmth-9447585.json](../tools/benchmarks/evidence/overworld-worker-warmth-9447585.json).
