# Stationary loaded stock owner: measured profile and rejected candidates

This follows the [stationary loaded owner fixture](JAVA-STATIONARY-STOCK-TICK-OWNER.md), with 153 FULL, 105 block-ticking and 65 entity-ticking columns; four synthetic stationary ticket holders, scheduled stone-button releases, deterministic direct button inputs, random tick speed zero, real exclusive-lease Anvil writes and no generation. It does not include official clients, worlds with entities/stations ticking, network delivery or server TPS.

## JFR diagnostic

A distinct process at build 3c6893d used the same 128 warm and 640 measured owner cycles. The recording starts immediately before the measured loop and stops before held/reopened witness export. To reproduce using an isolated copy of the benchmark, create a JFR Recording configured with "profile", enable jdk.ObjectAllocationSample with stack traces, use jdk.ExecutionSample with 5 ms period, and jdk.FileWrite with zero threshold; call start immediately before the measured counters, stop immediately afterward, and dump. Recompile only the benchmark. Inspect jfr summary and jfr print JSON for ObjectAllocationSample, ExecutionSample, NativeMethodSample, FileWrite, GarbageCollection and GCPhasePause, with stack depth 36. Do not use profiler timings as candidate throughput.

The profiled run matched all three full baseline witness files. JFR had 306 main-thread allocation samples; the first carried an anomalous 764 MB weight (likely previous allocations accumulated before recording began), so the following diagnostic excludes it and records the original weight in the receipt. Remaining estimated allocations total 2,609 MB, consistent in scale with the independently measured owner-thread allocation counter. Sample weights are estimates, not exact object counts, and inclusive call stacks overlap:

- SavedWorldStart storage save: ~1,964 MB inclusive sampled allocation.
- Named NBT encoding: ~881 MB inclusive. Inflated Anvil read accumulation: ~381 MB attributed to AnvilCompression.readBounded.
- Defensive byte-array reads: ~283 MB from ByteArrayTag.value; ~280 MB from NibbleLayer.toBytes.
- Of 157 main-thread native samples, 112 were file force, 28 deflate and 13 inflate. Of 84 execution samples, 48 included the storage save in the stack. These are sample counts, not additive percentages of wall/CPU time.
- 2,560 file-write events in 640 measured cycles. Actual synchronous persistence is part of this workload and was not removed, deferred or weakened.

The internal NbtCodec writer already accesses the nested private array fields directly for byte, int and long arrays without invoking defensive accessors. There is no writer-side accessor clone to eliminate. Defensive reads observed here are in decoding/projection, not that serialization implementation. ChunkSectionNbt.light already transfers the defensive ByteArrayTag.value copy using NibbleLayer.fromOwnedBytes, and ChunkPacket.Light.fromLayers already takes ownership of each newly materialized layer. The local-palette heightmap path already consumes the private copy via setOwnedHeightWords. No duplicate clone remains at those ownership boundaries; the NBT parser record constructors still defend their arrays, which is a separate representation/API problem and was left unchanged.

## Independent candidate experiments (not promoted)

Both candidates were separately compared against the same unmodified build 3c6893d via independent A/B/B/A JVM forks: 128 warm and 640 measured cycles per fork, logical CPUs 7,8 fixed, Microsoft OpenJDK 21.0.13.1, 1536 MiB fixed heap, Serial GC, ext4. Every fork matched actual admission order, counts, complete packet witness, held state and reopened save bytes. Each candidate was isolated from the other.

**Carry section-edit sizing hint.** ChunkNbtDocument.SectionEdits.finish discards the prior encoded size hint despite ordinary withSection and withTag preserving it. Candidate carries the existing field into the new document; it changes allocation capacity only, retains the existing bounded writer limit, and changes no serialized fields or storage logic. Existing NamedNbtSizeHintTest and ChunkNbtBatchEditTest both passed. Allocation fell ~3.3%; median cycle wall essentially unchanged and sampled p95/p99 worse. Rejected as a throughput optimization.

**Stream exact saved-byte comparison.** The existing compare-before-write rule serializes the prior expected document, materializes a full decompressed current body, and compares bytes. Candidate shares the exact same record read/codec dispatch, compares GZIP/DEFLATE output against expected bytes in bounded blocks rather than a growing ByteArrayOutputStream, continues to EOF even after an early mismatch to preserve limits and integrity errors, and delegates STORED/LZ4 to their unchanged decoder. It retains prior expected serialization, replacement NBT validation, POI checks, preflight, durable writes, cancellation and failure fencing. Isolated differential test exercised all codecs/length changes/corrupt and truncated stream/trailing or concatenated semantics/early mismatch/read cap/inline and external region records/reopen, plus an actual stale-save rejection preserving disk and subsequent valid save: 468 checks passed. Existing codec bounds and stock full-load tests passed. Allocation fell ~18.3%, but median/p95 wall and CPU worsened; one candidate fork saw 186 ms GC collection vs 15 ms in the other. Rejected for throughput in the measured fixture. No stale acceptance, durability weakening or promotion is proposed.

Median of fork-specific nearest-rank percentiles:

| metric | original for hint | hint | original for stream | stream |
|---|---:|---:|---:|---:|
| allocated MB/cycle p50 | 4.074 | 3.940 | 4.082 | 3.336 |
| world.tick wall p50 (ms) | 2.189 | 2.155 | 2.134 | 2.313 |
| owner-cycle wall p50 (ms) | 4.240 | 4.196 | 4.162 | 4.497 |
| owner-cycle wall p95 (ms) | 6.681 | 6.890 | 7.569 | 8.767 |
| owner-cycle wall p99 (ms) | 8.801 | 10.046 | 16.964 | 15.814 |
| owner CPU p50 (ms) | 2.627 | 2.531 | 2.545 | 2.663 |

No combined speedup should be claimed from the two discarded changes. Reduction in allocated bytes alone is not evidence of faster wall-clock performance, especially in a synchronous storage workload. The next justified experiments are validation-preserving data reuse and allocation ownership (e.g., the second complete chunk decode in the save path) and separately measured disk force latency; any change must retain exact saved bytes, comparison, validation, publication ordering and durability.

Diagnostic and both negative ABBA receipts with all per-cycle samples: [stationary-stock-tick-profile-negative-3c6893d.json](../tools/benchmarks/evidence/stationary-stock-tick-profile-negative-3c6893d.json). The original raw JFR and full scratch saves/witness files are not included.
