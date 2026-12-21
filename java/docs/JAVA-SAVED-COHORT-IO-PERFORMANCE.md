# Saved cohort admission I/O

The locked, non-generating bootstrap reads up to four terrain regions for a
normal spawn cohort. Instead of reopening a region and reading its header for
every column, it reuses read-only handles during the one traversal. This also
applies to optional entity-sidecar inspection. No handles, absent-region
results, or loaded bodies survive the traversal; they cannot make a later
admission stale. Ticketed bootstrap keeps the previous per-column reader
because it may generate and publish between reads. Traversal order, wire
budget and digest, no-follow file opens, chunk validation, and persistence
are unchanged.

## Paired saved admission benchmark

`SavedCohortLoadBench` calls the same `SavedWorldStart.prepare` path on the
actual saved world from `SavedWorldStartTest`. One operation preloads 49 FULL
Nether chunks across four Anvil files, checks for valid empty entity slots,
and produces the final packets and digest. Two conditions were used: no
entity files; empty entity regions always present across the four regions.
Fixture generation, JVM startup, and an additional exact packet check were
outside the timed section. Total packet digest matched before and after in
every run:
`d6950bfb290df6146f97ec0f3574e49dd1264aedb628ecc8a396e77e1accb341`.

Compared with `8ac69cf`, OpenJDK 21.0.13.1, ext4 virtual block device, CPU 3,
192 MiB heap; three paired JVM forks in alternating order, median of fork
medians, 14 rounds of five preparations per fork (first four excluded).

| Entity region files | Elapsed ms/cohort before → after | Thread CPU ms/cohort | Thread allocation bytes/cohort |
| --- | ---: | ---: | ---: |
| Absent | 8.776 → 7.949 | 3.932 → 3.527 | 4,201,361 → 2,948,872 |
| Present | 9.998 → 8.142 | 4.586 → 3.640 | 4,586,074 → 2,989,872 |

This measures warmed saved admission, not live-server TPS, native Calcite,
or Vanilla. Before-and-after wall results varied across forks. The new test
covers multiple slots per reader, rejection of writes, handle cleanup, fresh
visibility between snapshots, and exact reading of the requested Anvil slot.
The existing admission and save/reopen tests additionally
exercise malformed saves, out-of-band entities, and write fencing.

Compile the benchmark with the baseline test classes (including
`SavedWorldStartTest`) on the classpath, then run it unchanged against each
build. Use an existing disposable disk-backed scratch directory.

```sh
javac --release 21 -cp "$BASE_CLASSES:$TEST_CLASSES" -d "$BENCH_CLASSES" java/tools/benchmarks/SavedCohortLoadBench.java
taskset -c 3 java -Xms192m -Xmx192m -cp "$BENCH_CLASSES:$TEST_CLASSES:$BASE_CLASSES" calcite.world.SavedCohortLoadBench "$SCRATCH" entity-files 14
taskset -c 3 java -Xms192m -Xmx192m -cp "$BENCH_CLASSES:$TEST_CLASSES:$CANDIDATE_CLASSES" calcite.world.SavedCohortLoadBench "$SCRATCH" entity-files 14
```
