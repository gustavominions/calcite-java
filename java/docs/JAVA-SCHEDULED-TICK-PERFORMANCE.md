# Scheduled tick performance

A conservative earliest-trigger bound lets the owner skip a table scan when
nothing can run yet. The normal scan reads primitive slots directly instead of
allocating boxed entries. It keeps the same reverse traversal, wrapped-cluster
deletions, and order of insertion into the due heap; future and stalled ticks
retain their original behavior. An unload can make the bound stale, but only
in the safe (too early) direction, and the next scan refreshes it.

Against Java `fc68bbd` and native Calcite `faf2c24c`, all 193 scheduled-tick
oracle cases produced identical hashes in every process. On a shared Linux
EPYC 9V45 runner (OpenJDK 21.0.13.1, logical CPU 5), four processes per
implementation, each with 10 warmup and 15 measured sweeps:

| Implementation | Cases/s | p95 (ms/sweep) |
| --- | ---: | ---: |
| Java before | 1473.2 | 192.66 |
| Java after | 1570.6 | 167.20 |
| Native Calcite | 3871.7 | 69.19 |

That is +6.6% throughput and −13.2% p95 for the adapter workload, not
server TPS. Native still reaches 2.46× the Java candidate's throughput.

For a scheduler-only benchmark, compile and run
`tools/benchmarks/ScheduledFutureTickBench.java` with the classpath of each
build. It measures drains on a fixed 1,024-chunk queue with all triggers in the
future. The medians across four JVMs per build, six warmup rounds and ten timed
rounds each were 5,997 ns to 66 ns per drain (90× on this isolated synthetic
load). Both builds drained all 1,024 ticks in the same order afterward, with
digest `924666489628000768`. This does not quantify the speed of ready-tick
execution or whole-game ticks.
