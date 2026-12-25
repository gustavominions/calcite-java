# fresh overworld batch: 25 requests, one durable round trip each

This is a one-worker Java component comparison, **not a TPS, live client, Calx, Vanilla or single-column noise benchmark**. A completed center has a lit packet, a compressed TCP frame in memory, and terrain/entity/POI region records closed and reopened. It does not record socket transmission, ticks, tickets, player activity, power-loss recovery, legacy blending or structure generation.

## Workload and output gate

Reference perf-hot-paths `cd06c130`; seed 42, stock multi-noise Overworld, skylight, structures off, Y −64..319, 25 fresh requests delivered at time zero. Centers in x-major order are x=−3..1, z=−1..3. Each center keeps a fixed, distinct save time. Standalone uses the stock Overworld policy `StockTerrainMemo.bounded(false)` **across** all centers, so repeated coordinates do not imply repeated generation. The candidate is detached and does not write into the live server.

One Java process per fork, same CPU 7 (AMD EPYC 9V74), Microsoft OpenJDK 21.0.13.1, 1 GiB fixed heap and Serial GC. Timing starts after opening surface, carver and template assets; feature facts are loaded once inside the timed scope on both paths. Timing ends after byte framing, Anvil DEFLATE writes (durable flag, fixed timestamp), reopens and reload. For comparability the fixture explicitly materializes both sidecars, including empty ones. Timing excludes the final byte-by-byte witness comparison. Record JVM, assets and `findmnt -T` before comparing runs. Ext4 and tmpfs results are separate; only the former used a backing block device.

For each center the runner retains packet, section data (states and biomes), heightmaps, complete Anvil NBT, ordered tick queues, entity/POI roots, and reloaded packet. It compares each length-delimited field byte for byte, not merely hashes. It separately saves raw packet, frame, NBT, sidecars and reload bytes. Compound-key order alone is canonicalized for the cross-process NBT gate; no list or array order is normalized. All four ext4 forks had identical raw packets, frames, entity/POI and reloaded packets. Raw terrain NBT can differ across JVMs, *including two unmodified baseline forks on tmpfs*. Direct same-JVM comparison additionally covered raw terrain bytes. This sample had 6,494 block ticks, 11 fluid ticks, zero projected block entities, zero generated entities and zero POI records. An empty sidecar comparison does not prove nonempty sidecar generation.

## Ext4 ABBA results: batch interface returns every center together

Four cold forks A/B/B/A. A1=29.912s, B1=13.646s, B2=12.048s, A2=26.831s; numbers below are medians per mode, not a claim of statistical precision.

| metric | standalone | batch |
|---|---:|---:|
| full workload | 28.372 s | 12.847 s |
| process CPU | 28.190 s | 12.835 s |
| main-thread allocation per center | 290.95 MB | 43.56 MB |
| Serial GC collection time, total | 1.536 s | 0.195 s |
| first requested center ready | **8.777 s** | **12.293 s** |
| simultaneous-request p95 ready | 27.896 s | 12.808 s |
| simultaneous-request p99 ready | 28.372 s | 12.847 s |

2.21× by elapsed time for this batch; **40% slower for the first center**. The p95 and p99 are nearest-rank order statistics across 25 requests *within each fork*, not estimates of server-wide percentiles. Baseline: 5,625 terrain visits (5,225 memo hits), 2,350 passes, 225 handoffs. Candidate: 378 unique positions, **400 actual terrain transition variants** (the same number as baseline misses), 190 passes, 87 handoffs, 389 quart variants, 0 refused centers. The win is mostly removing repeated decoration and materialization, not reducing native terrain generation from 5,625 calls to 378. A separate four-fork tmpfs comparison gave 29.165 s to 14.157 s (2.06×); not a substitute for ext4. All logical witnesses: SHA-256 `b41fcb8c7e5b5fd184420508bbccf6cc58379c6c8570943097857a60c9b724a5`.

## Reproduce

On the current branch the detached generation engine is already built into the production classes; the older benchmark-only source locations are retained only in historical revisions.

From `java/`, with compiled production classes in `CLASSES`, JDK 21 in `JDK`, verified 26.4.1 exports `surface.gz`, `carver.gz`, `features.gz`, and `server-26.4.1.jar` in `ASSETS`:

```sh
mkdir -p "$OUT_CLASSES"
"$JDK/bin/javac" --release 21 -cp "$CLASSES" -d "$OUT_CLASSES" \
  tools/benchmarks/OverworldRankPrefixBatchBench.java
python3 tools/benchmarks/run_overworld_rank_prefix.py "$RESULTS" \
    --java "$JDK/bin/java" --cpu "$CPU" --classes "$OUT_CLASSES:$CLASSES" --assets "$ASSETS"
```

`RESULTS` must not already exist. Each fork uses a new save directory. Keep an already populated directory for an independent comparison with `--summary-only`. A real deployment needs evidence beyond this: nonempty sidecars, multiple seeds/configurations, saved and structure-containing neighbors, ticket admission, first-ready latency, multi-worker scaling, cancellation and live client streams. The present experiment is not permission to change those paths.

## Progressive callback: same job graph, immediate storage per ready center

An independent ext4 A/B/B/A used the callback to frame, force and reopen each result **inside the callback**, before asking for the next. The verifier stores results keyed by coordinate, not callback sequence. At source c504ed56/6958ff2c for the worker, standalone forks took 26.632, 27.471 s; progressive forks took 13.347, 14.206 s. Median wall 27.052 to 13.777 s (1.96×), CPU 26.920 to 13.715 s, main-thread allocation 290.77 to 43.47 MB/center, GC collection 1.308 to 0.489 s. Within-fork p95 26.690 to 13.744 s; p99 27.052 to 13.777 s. First center 7.807 to 12.225 s. Delivering on completion alone does **not** solve the first-center delay: the shared terrain stage still runs first. This is a distinct paired experiment, not an increment to add to the batch result.

## Compact memo alone: reject as a throughput optimization

Same pre-decoration transition keys, exact resolver history replay, same 5,225 hits and 400 misses. Only the compact representation/owner restore policy changes. Its estimated retained memo-entry size dropped from 80,980,992 to 29,681,880 bytes; this is the memo's own estimate, **not peak RSS**. The ext4 A/B/B/A elapsed medians instead went from 28.300 to 29.052 s (2.66% slower); process CPU 28.140 to 28.820 s, allocation 290.52 to 297.17 MB/center, p95 27.811 to 28.698 s, first center 8.507 to 8.611 s. No output mismatch. Do not enable the compact memo unconditionally in the stock Overworld from these results.

## First-center anchor: a different latency/throughput tradeoff

The first requested center takes its own stock path; subsequent centers use interleaved batching, sharing the anchor's immutable terrain transitions. CPU7/ext4 independent ABBA: 27.200 to 14.655 s (1.86×), process CPU 27.075 to 14.560 s, allocation 290.19 to 58.17 MB/center, GC collection 1.610 to 0.594 s. First requested center was **8.024 to 8.391 s (+4.6%)**; p95 26.679 to 14.622 s, p99 27.200 to 14.655 s. All 25 logical witnesses, wire and reloaded packet bytes matched. This trades some throughput to recover much of first-center responsiveness. It is not evidence of no startup regression or a 2× speedup for this variant.

Each additional mode uses the same runner with a *new* result directory and `--candidate progressive`, `--candidate compact`, or `--candidate anchor`. All three use their own baseline forks. Do not combine improvements or select the fastest single fork.

The machine-readable fork receipts are in
[`overworld-rank-prefix-cd06c130.json`](../tools/benchmarks/evidence/overworld-rank-prefix-cd06c130.json).
They contain measured source and asset identities and per-center
witnesses for 20 forks. They do not contain world saves or the official
asset bytes.
