# Detached Overworld worker scaling fixture

This benchmark is deliberately not linked to the live server. It measures multiple independent fresh chunk-generation groups from generation through lighting, in-memory zlib frame, durable-mode Anvil region/sidecar writes and reopening. It does not exercise tickets, cross-region edits, saved neighbors, structure placement, admission, real sockets, auth, multiplayer, or TPS.

## Data and ownership

Seed 42 by default, stock multi-noise Overworld, Y -64..319, structure generation disabled. The fixed group list has origins (-3+64*g,-1), and each group contains a span×span grid (default 5×5). Every requested center's exact decoration dependency closure is computed; setup rejects intersecting terrain closures or Anvil file coordinates across groups. These are separate scratch save directories by design; there is no shared save owner. All requests arrive at the same measured instant. A bounded fixed platform-thread pool draws the same group list for each worker count. Only one worker owns each group; each lane holds its own asset instances, decoded template cache, feature facts, tick codec, frame codec, and each group has an independent source/history, RNG, memo, mutable columns and output. No mutable generation data crosses lanes.

The control uses production's structure-disabled `StockTerrainMemo.bounded(false)` across all centers within each group. Fresh batches create independent history guards. The experiment intentionally does NOT share the template cache: its mutable lazy decoding state is not a presumed concurrent structure. The run uses a fixed heap and the same CPU affinity *for all worker counts*, so machine capacity, GC selection and JIT CPU opportunity are not silently changed while comparing executor scaling. Keep that CPU set idle before running.

## Output acceptance

Every center is framed, saved under a fixed timestamp, reopened, and reloaded. Terrain, entity and POI writes are compared to their own original bytes. Staged tick NBT is compared to persisted fields, the frame is decoded to the original packet, and packet coordinates are checked. After timing, per-center witness files encode eight complete length-delimited fields: packet, block/biome sections, heightmaps, saved NBT, ordered ticks, entity NBT, POI NBT and reloaded packet. The separate raw witnesses include packet, compressed frame, terrain, entity/POI and reload packet. Cross-fork canonicalization normalizes only compound key order, never list/array data. Raw packet/frame/reload differences fail the runner; differences in raw saved NBT order are reported. The Python verifier compares all bytes against one frozen reference and requires every expected coordinate exactly once; SHA-256 also identifies each result. Empty entity/POI data is not positive proof of populated sidecar generation.

Every worker count receives the same input set. Asset setup, dependency plan and scratch directory setup are outside timed work and setup time is reported separately. Process CPU includes JIT/GC, worker CPU and allocation counter isolate worker threads, lifetime Linux peak RSS includes setup and ends at the measured workload boundary, and GC collection time is the sum of JVM collector-bean timings (Serial GC in the runner). Collection timing is not a general concurrent-pause metric. Completion timestamps end after the last reopened bytes, before witness export. Global nearest-rank p50/p95/p99 are computed across all centers within each run; first is the first completed request, not an individually prioritized chunk. The output file lists per-center completion times. Do not divide total wall by number of centers and label the result latency. The fixture retains only witness bytes per result; large full-load runs still require enough heap. A failed run, OOM, timeout or mismatch is not a speed result.

## Reproduce

From `java/` with a compiled classpath including the stock assets resources, the five generation benchmark sources and the matching JDK:

```sh
mkdir -p "$OUT_CLASSES"
"$JDK/bin/javac" --release 21 -cp "$CLASSES" -d "$OUT_CLASSES" \
  tools/benchmarks/{AnchorTerrainWitness,FreshUnstructuredBatch,OverworldBatchHistories,OverworldRankPrefixBatchBench,OverworldWorkerScalingBench}.java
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
