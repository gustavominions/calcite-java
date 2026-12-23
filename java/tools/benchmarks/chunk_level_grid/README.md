# Native bounded chunk level FIFO

The native level tracker uses a 64×64 intrusive FIFO grid for local queued
chunks and a maximum of 64 levels. Java now preserves the same priority
buckets and computed membership with unsigned bytes/char indices, spills
in priority and FIFO order, and returns to grid mode only on complete
drain. A separate fallback loop keeps nonlocal graphs on the established
boxed path; allocation is lazy.

The old implementation's observer hashes (level reads, writes, source
reads, remaining budgets, queue sizes, and final graph) are pinned by
ChunkLevelGridTraceTest, with local, mixed grid-edge, nonlocal and
65-level traces. The four native LevelsOracleFixtureTest hashes,
ChunkDistanceManagerTest, ChunkLevelTrackerTest and FrozenTicketQueueTest
also pass.

JDK 21, CPU 8, 256 MiB heap, 40 warmups, 12 measured replays/fork,
three fresh JVM forks per variant A/B/B/A/A/B. Current-thread CPU and
allocation medians:

| case | old CPU | new CPU | old bytes | new bytes |
| --- | ---: | ---: | ---: | ---: |
| near | 3.445 ms | 2.343 ms | 4,187,160 | 2,980,624 |
| mixed | 4.375 ms | 4.293 ms | 5,754,952 | 5,318,320 |
| far | 3.762 ms | 3.257 ms | 3,411,704 | 2,723,224 |
| 65 levels | 3.359 ms | 3.256 ms | 4,191,360 | 4,191,368 |

Local trace: 32.0% lower CPU and 28.8% less allocation. The far/wide
measurements depend on JVM optimization of the fallback; no claim of
general nonlocal throughput improvement. Mixed paths preserve behavior
and reduce allocation without a clear timing gain. Not server TPS.
