# old terrain blend lookups

Calx `0a957126`, `src/worldgen/blending.calx` SHA-256
`6ee2dc5e7369e316593bdccb6efa73d13b6390ef0315418392017a6777a000e4`:
`blender_of` retains both an ordered near traversal and a key-to-near index.
`value` probes the cell's own chunk, then northwest, west, north on the
corresponding grid boundaries. `prepare` buffers the target volume's 25
alpha/offset pairs in z-major order.

Java now keeps the primitive table it already built to reconstruct that
traversal. The zero key remains separate, and collisions, negative keys,
rehashes, and weighted/tie iteration order are unchanged. Exact height and
density queries no longer scan up to 193 near entries or build four shift
arrays. The 5×5 height buffer is prepared on its first in-volume read; a
biome-only or receipt-only holder pays no height-generation cost. Reads
outside it retain the old memoization. No generation policy, saved source,
noise function, weighted sum, biome tie, or auth gate changed.

## correctness

* `LegacyBlendLookupTest`: 193 saved old sources across four cold MCA files;
  five signed target chunks, all four boundary owners, prepared cells and
  outside-volume queries. Separate JVMs using the original `213a506` class
  and the candidate produced **705,740 byte-identical bytes** of raw alpha,
  offset and five densities (176,435 floats); SHA-256
  `4adb5ac22e659151c53ff6ebc9d6137c947fe69c3022f29f9251b9654ad4adc8`.
  This larger differential is Java vs Java, not claimed as a native trace.
* Replayed checked-in native fixtures with the pinned 26.4.1 stock assets:
  `LegacyBlendColumnTest` (80 raw edge rows/400 densities, five reopened
  old sources, 81,920 retained old blocks in retrogen) and
  `StockBlendDensityTest` (4,250 raw densities, 37,840 ground/surface facts,
  5,505 changed states vs unblended, all 98,304 generated states exact after
  physical cold reopen).

## scoped measurement

`LegacyBlendLookupTest bench` compares the two versions of this class
against an identical production classpath. OpenJDK 21.0.13.1, Linux CPU 4
affinity, one active processor, 192–650 MiB heap, no profiler. Each fresh JVM
opens the same 193 sources before timing. After 384 warm-up rounds, 1,536
rounds over 25 positions × 33 block y levels read alpha, offset and density
(1,267,200 triples). Every run produced sum `-1081088030306304`.

| run | version | wall ms | current-thread CPU ms | current-thread allocated bytes |
|---|---|---:|---:|---:|
| 1 | original | 253.958 | 212.877 | 271,687,832 |
| 2 | indexed | 96.557 | 82.116 | 152 |
| 3 | indexed | 70.733 | 59.121 | 152 |
| 4 | original | 492.979 | 401.984 | 271,687,832 |
| 5 | original | 535.479 | 455.066 | 271,687,832 |
| 6 | indexed | 249.489 | 78.800 | 152 |

Wall times varied under shared load. The reproducible result is the removal
of per-read allocation in this dense old-source case. Median wall
492.979→96.557 ms, median CPU 401.984→78.800 ms for the entire loop;
these do not measure current-world generation, server tick time, or a
whole-server Java-vs-Calx speedup.
