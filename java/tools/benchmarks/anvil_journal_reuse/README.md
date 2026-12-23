# Exact stock Anvil journal frame reuse

The normal stock chunk writer preflights its zlib payload before publishing.
The rescue journal stores that same codec and length-prefixed payload. Reuse the
already encoded body rather than deflating the same NBT a second time. No
synchronization, fsync, validation, limits, ordering, or entity-pair journal
semantics change. In the performance branch’s older publication owner,
terrain encoding and slot preflight move ahead of journal admission; the
paired entity journal record still uses its existing separate encoding.

StockAnvilJournalReuseTest uses the actual stock storage owner, writes a valid
FULL chunk with dense standard palettes and computed lighting, checks the
generated and replacement record bytes against independently encoded frames,
and cold-recovers the exact region stream. It is a deterministic dense fixture,
not a procedural-worldgen witness.

## Reproduce

Build baseline and candidate production classes with the same JDK 21+, and
compile the current standalone regression and its SavedWorldStartTest
fixture against them. Put those test classes/resources in the witness
classpath, with the matching production dependencies in each runtime
classpath. The runner freezes one generated named-root NBT image before the A/B:
independent JVM hash-map iteration can otherwise change field order despite
equal semantics.

    python3 run.py --java /path/to/java \
      --baseline "$BASELINE_CLASSPATH" --candidate "$CANDIDATE_CLASSPATH" \
      --witness "$WITNESS_CLASSPATH" --cpu 4 --out /path/on/disc/new-ab

The optional exact codec call counter is deliberately a separate overlay:

    python3 count_overlay.py --source /path/to/repo/java/src/main/java/calcite/world/AnvilCompression.java --out /tmp/count-source
    javac --release 21 -cp "$BASELINE_CLASSPATH" -d /tmp/count-classes \
      /tmp/count-source/calcite/world/AnvilCompression.java

Pass --counter-overlay /tmp/count-classes to the runner. Both count runs
use the identical overlay, then all timing runs use uninstrumented classes.
The counter uses a single-thread fixture, not production instrumentation.
The output retains the frozen NBT, each result and exact digest, and refuses
to report timings if any journal payload digest differs.

## Measured on perf-hot-paths e0d639947

Same JDK, CPU 4, workspace disk, 48 warm-up and 120 complete saves per
process, five alternating runs per version. All ten uninstrumented runs
produced identical frames (aggregate SHA-256
7c5a7824a9337accf9a8b0af587ffd94bd0492cf613ab2e528c795a94849f680).
Frozen NBT: 34,611 bytes, SHA-256
315ea61bbeda927a6e4a1f55ea55accfa0d2bcff459fabbecd65e426d827f73b.
Final journal/region frame: 25,951 bytes.

| Metric for 120 real saves | Baseline median | Reuse median |
| --- | ---: | ---: |
| Owner CPU time | 345.078 ms | 322.672 ms |
| Owner allocated bytes | 149,914,368 | 139,175,464 |
| Elapsed time | 1,045.046 ms | 1,027.681 ms |

Allocation decreased 7.16% with nonoverlapping samples. CPU and elapsed
medians decreased 6.49% and 1.66%, respectively, but the ranges overlap
substantially; neither is a reliable wall-clock speedup.

Separate actual instrumented runs of 32 saves observed 64 vs 32 deflate
calls, and the newly generated chunk used 2 vs 1. Their digest matched
exactly too. This is the stock save+rescue path, not a standalone codec
microbenchmark, native-worldgen timing or TPS claim. Physical filesystem
flush behavior and workload determine end-to-end gains.
