# Durable region I/O

Compared with Java branch `perf-hot-paths` at `553b8e0`, not with native Calcite
or Vanilla. OpenJDK 21.0.13.1, 192 MiB heap, Linux ext4 virtual block disk, CPU 3.
Three independent paired JVM forks in A/B, B/A, A/B order per codec. Each JVM
runs 30 batches; the last 18 are measured. Each batch writes eight 24-section
mixed chunks (two alternating fixed payload sets), forces both payload and header
for each chunk, closes, opens a fresh read-only region handle, inflates, verifies
all bytes plus timestamp, and closes. Timings exclude generating chunk NBT and
initial JVM startup. Reported aggregation is median of per-fork medians.

| codec | wall µs/chunk before → after | thread CPU µs/chunk | thread-allocated bytes/chunk |
|---|---:|---:|---:|
| LZ4 | 2,289.7 → 2,169.6 | 508.4 → 378.1 | 1,153,027 → 739,129 |
| STORED | 1,610.5 → 1,607.2 | 236.8 → 231.4 | 620,051 → 468,411 |

LZ4 used about 26% less CPU and 36% less allocation per chunk; STORED avoided an
unnecessary copy of an exclusively owned disk buffer, saving 24% allocation.
STORED elapsed time was effectively unchanged. Wall time includes variable
filesystem flush latency: do not generalize these timings to server TPS.
All three paired forks yielded identical whole-region bytes per codec before
and after, including header offsets, padding, and timestamps:

* LZ4: `9d9a031cdb7b2b516f50ee1ce5f8bad361566d15d96225ece3ae9465dd693043`.
* STORED: `4d40814f5922b73badf9499653120a1c35bd99a215ec9db93d1ea62004482cfa`.

The GZIP/DEFLATE buffering experiment was not retained: CPU and elapsed did not
consistently improve. No change to either codec, compression level, or fsync
policy. LZ4 uses the existing block format and the existing bounded decode rules;
back-references cannot reach earlier blocks. Public STORED decode still copies
caller-owned data.

To reproduce, build the Java classes at baseline and candidate, then compile and
run the same benchmark source against each. Pass an **existing disk-backed
scratch directory**; do not substitute a tmpfs when comparing durable I/O.

```sh
javac --release 21 -cp "$BASE_CLASSES" -d "$BENCH_CLASSES" java/tools/benchmarks/DurableChunkIoBench.java
taskset -c 3 java -Xms192m -Xmx192m -cp "$BENCH_CLASSES:$BASE_CLASSES" calcite.world.DurableChunkIoBench LZ4 "$SCRATCH"
taskset -c 3 java -Xms192m -Xmx192m -cp "$BENCH_CLASSES:$CANDIDATE_CLASSES" calcite.world.DurableChunkIoBench LZ4 "$SCRATCH"
```
