# Detached Overworld worker scaling fixture

This benchmark is deliberately not linked to the live server. It measures multiple independent fresh chunk-generation groups from generation through lighting, in-memory zlib frame, durable-mode Anvil region/sidecar writes and reopening. It does not exercise tickets, cross-region edits, saved neighbors, structure placement, admission, real sockets, auth, multiplayer, or TPS.

## Data and ownership

Seed 42 by default, stock multi-noise Overworld, Y -64..319, structure generation disabled. The fixed group list has origins (-3+64*g,-1), and each group contains a span×span grid (default 5×5). Every requested center's exact decoration dependency closure is computed; setup rejects intersecting terrain closures or Anvil file coordinates across groups. These are separate scratch save directories by design; there is no shared save owner. All requests arrive at the same measured instant. A bounded fixed platform-thread pool draws the same group list for each worker count. Only one worker owns each group; each lane holds its own asset instances, decoded template cache, feature facts, tick codec, frame codec, and each group has an independent source/history, RNG, memo, mutable columns and output. No mutable generation data crosses lanes.

The control uses production's structure-disabled `StockTerrainMemo.bounded(false)` across all centers within each group. Fresh batches create independent history guards. The experiment intentionally does NOT share the template cache: its mutable lazy decoding state is not a presumed concurrent structure. The run uses a fixed heap and the same CPU affinity *for all worker counts*, so machine capacity, GC selection and JIT CPU opportunity are not silently changed while comparing executor scaling. Keep that CPU set idle before running.

## Output acceptance

Every center is framed, saved under a fixed timestamp, reopened, and reloaded. Terrain, entity and POI writes are compared to their own original bytes. Staged tick NBT is compared to persisted fields, the frame is decoded to the original packet, and packet coordinates are checked. After timing, per-center witness files encode eight complete length-delimited fields: packet, block/biome sections, heightmaps, saved NBT, ordered ticks, entity NBT, POI NBT and reloaded packet. The separate raw witnesses include packet, compressed frame, terrain, entity/POI and reload packet. Cross-fork canonicalization normalizes only compound key order, never list/array data. Raw packet/frame/reload differences fail the runner; differences in raw saved NBT order are reported. The Python verifier compares all bytes against one frozen reference and requires every expected coordinate exactly once; SHA-256 also identifies each result. Empty entity/POI data is not positive proof of populated sidecar generation.

Every worker count receives the same input set. Asset setup, dependency plan and scratch directory setup are outside timed work and setup time is reported separately. Process CPU includes JIT/GC, worker CPU and allocation counter isolate worker threads, lifetime Linux peak RSS includes setup and ends at the measured workload boundary, and GC collection time is the sum of JVM collector-bean timings (Serial GC in the runner). Collection timing is not a general concurrent-pause metric. Completion timestamps end after the last reopened bytes, before witness export. Global nearest-rank p50/p95/p99 are computed across all centers within each run; first is the first completed request, not an individually prioritized chunk. The output file lists per-center completion times. Do not divide total wall by number of centers and label the result latency. The fixture retains only witness bytes per result; large full-load runs still require enough heap. A failed run, OOM, timeout or mismatch is not a speed result.

## Reproduce

From `java/` with a compiled classpath including the stock assets resources, the four generation benchmark sources and the matching JDK:

```sh
mkdir -p "$OUT_CLASSES"
"$JDK/bin/javac" --release 21 -cp "$CLASSES" -d "$OUT_CLASSES" \
  tools/benchmarks/{FreshUnstructuredBatch,OverworldBatchHistories,OverworldRankPrefixBatchBench,OverworldWorkerScalingBench}.java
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
- No higher-worker measurement has been run with this fixture. A useful conclusion needs repeated paired forks at each worker count, actual multi-core CPU time, peak RSS and p95/p99; a separate shared-storage/admission benchmark is still required for production.
