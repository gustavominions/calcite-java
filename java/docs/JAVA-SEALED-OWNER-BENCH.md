# Sealed owner scheduler pilot (default off)

Measured published `perf-hot-paths` source **3c6893d** (tree
`a8ac323d64e34d8830eb1d943da8c4cdd48192c0`) on Microsoft OpenJDK
21.0.13.1+2-LTS, AMD EPYC 9V74, affinity CPUs 2 and 3, 768 MiB fixed
heap, default GC, two physical workers and budget two. Seed 42, stock
Overworld full height [-64,320), structures disabled, verified 26.4.1
assets. This uses real exclusive world leases, real Anvil publication
and the actual `PlayerChunkWorkQueue -> TicketedStockLevel -> TicketedStockChunks`
owner seam. It is not a running game server or a TPS test.

## Workload and controls

Two adjacent absent columns (-33,31), (-32,31) arrive on owner tick
100. A genuinely generated full distant saved column (160,160) is
requested on the next owner tick. That independent column and all
initial save metadata are generated once, before measurement, then
copied into **separate disposable saves** for each trial. The ordinary
and experimental cases use identical Spec parameters except
`withSealedFreshGroups()`, via the direct owner seam. Workers are
prestarted; owner advances the actual queue on a target 50 ms cadence.
The observer delegates every load, actual publication and save to the
real storage; it records each result. Controlled A releases both
ordinary worker reads only once both actually obtained empty neighbor
lists. This is one allowed old parallel observation schedule; the gate
does not substitute data. B uses the actual sealed capture, not a
forced storage result. Gate cost is separately recorded (sum of the
two workers' waits, not subtracted). In natural BA no gate is used.

## Result

Primary independent JVM sequence A/B/B/A (first measured trial in each
JVM, after the common D generation warmup; n=2 per mode):

| Metric | Default A | Opt-in B | Change |
| --- | ---: | ---: | ---: |
| All three owner-ready wall, median | 3906.228 ms | 3227.039 ms | -17.39% (1.210x) |
| Process CPU, median | 7655 ms | 6385 ms | -16.59% |
| JVM Java-thread allocation, median | 657,198,616 B | 416,180,156 B | -36.67% |
| First requested fresh body ready, median | 3544.843 ms | 2717.646 ms | -23.34% |
| Three-demand nearest-rank p95, median | 3906.226 ms | 3227.038 ms | -17.39% |
| Independent saved D load start (from t0), median | 3480.904 ms | 2711.507 ms | separate demand |
| Gate wait sum, median | 3.238 ms | 0 ms | control only |

A wall range 3701.736--4110.719 ms, B 3202.474--3251.604 ms. All
four first-only runs had actual empty snapshots. Per trial A: three
ordinary loads, two neighbor reads, two ordinary fresh publications.
B: one ordinary load (D), one successful sealed capture and two
sealed READY receipts, zero ordinary fresh publications, stale or
withdrawn receipts. The independent request can be queued earlier by
A's ordinary queue limit; B's logical active-slot cap applies until a
lane completes. Do not attribute all D latency to generation.

The earlier alternating within-JVM pairs reveal warm/JIT order bias:
controlled AB 4455.628 vs 2401.349 ms; controlled BA 3551.946 ms (B)
vs 2601.425 ms (A); a second controlled AB 4401.868 vs 2451.692 ms.
Natural BA without a gate 2751.457 ms (B) vs 2304.890 ms (A); this
also happened to read both empty ordinary snapshots. A second trial
can be faster irrespective of mode. The independent first-only
comparison therefore supersedes the attractive individual AB ratios.
There are too few forks for a stable population percentile; the p95
above describes three scheduled demands per fixture, not player or
production tail latency. Owner-ready timings are sampled on the
50 ms owner loop. The time includes owner work and actual durable
result completion, but not asset opening, base preparation, clone,
or post-run verification.

## Correctness receipts

12 successful trials, all three demands ready per trial (36/36
reopened owner packets exactly matched saved packets). In all four
within-JVM pairs, the **three present decompressed Anvil terrain
records** were byte-identical, and six absent entity/POI slots were
identically absent, for 9/9 equal slot observations per pair.
No claim that external sidecars, nonempty entity/POI workloads or
region-file headers/compression envelopes were tested here.
The corresponding three packet bodies are exactly 78,481 bytes total;
terrain NBT is exactly 92,343 bytes total. Their saved LastUpdate
values are 100, 100 and 42. Canonicalized NBT (only compound key order
normalized) and packet SHA-256 match for each of the three columns
across all 12 trials; raw NBT key serialization can differ between
independent JVMs. Packet SHA-256 and actual read membership are retained in
the measurement log; storage is reopened after the original world
lease closes. No new generation input is selected for a fallback in
this particular workload; stale, cancellation and save uncertainty
are covered by the separate actual scheduler correctness fixture.

## Run

Compile the exact source and standalone test classes, including
`SavedWorldStartTest`, with JDK 21. Use the five verified
`CALCITE_TEST_{SURFACE_ASSETS,CARVER_ASSETS,FEATURE_FACTS,STRUCTURE_ASSETS,VANILLA_BUNDLE}`
environment variables. From `java/`, for existing main/test class
directories:

```sh
mkdir -p "$BENCH"
javac --release 21 -cp "$MAIN:$TESTS" -d "$BENCH" tools/benchmarks/SealedOwnerTickBench.java
for mode in A B B A; do
  taskset -c 2,3 java -ea -Xms768m -Xmx768m -XX:ActiveProcessorCount=2 \
    -cp "$BENCH:$MAIN:$TESTS" calcite.runtime.SealedOwnerTickBench controlled "$mode"
done
```

Use `controlled AB`, `controlled BA` or `natural BA` to compare
exact raw output within one JVM and expose order variance.
`tools/benchmarks/sealed-owner-evidence.json` contains per-run
metrics and receipts, asset hashes and the exact tested source hash.

**Decision:** retain the explicitly opt-in experiment, not a default
change. The scoped pilot suggests less redundant work/allocation and
a modest latency benefit, not a reliable 2x improvement. Need larger
independent warmed cohorts, more seeds, mixed saved/blended workloads,
failure/fallback costs, and full playable-server measurements before
production activation. It does not establish universal native
observation-order parity or improvement in gameplay TPS.
