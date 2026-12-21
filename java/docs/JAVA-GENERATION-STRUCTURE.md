# Remove duplicate generation between adjacent chunk requests

Compared with Java `e03eebc`. The production loader builds an independent
cohort for each missing FULL center. A normal center has 225 terrain columns
and 94 rank-ordered feature passes for its lightable 3×3. Neighboring centers
share 180 of the 225 terrain coordinates in the measured pair. A contiguous
5×5 rectangle requests 5,625 terrain jobs at just 378 distinct positions and
2,350 feature passes at 190 positions. This is a structural count, not a 10×
measurement: identical positions are not always identical jobs.

## What is reused

- For fresh worlds without saved inputs or structure placement, the generator
  keeps a bounded memo of **pre-decoration transitions**. The incoming
  multi-noise resolver leaves are in the key and the exact outgoing leaves are
  replayed on a hit. The cache stores a compact immutable snapshot; each cohort
  still takes ownership of its own blocks and performs its own feature passes.
- In cohorts with saved neighbors or structures, a smaller memo reuses only
  pure blocks, heights and fluid marks **before** the surface and carver passes.
  A non-null density adjustment or blend bypasses it. Neither memo shares
  decoration, structure starts, published light, entity state or saved data.
- If a flat preset has no structures, lakes or features, only its local
  deferred fills can contribute. The complete border check still runs.
  The common case needs 9 terrain columns and no decoration passes. In the
  measured deferred-fill case it needs 25 terrain columns and 9 local passes.
- A current-version FULL reload reuses the already parsed document while
  holding the same owner lock and permit; no rules for old chunks, slot/format
  checks, or durable writes are relaxed.

The transition memo is limited to one eighth of max heap, at most 128 MiB,
per scoped generator. The pure noise memo is limited to one sixteenth, at most
64 MiB, and is not used by the full transition path. Neither holds a lock over
generation. Out-of-range IDs are not packed, and oversized entries are skipped.

## Measurements and limits

- Adjacent full-height Overworld centers (0,0), (1,0), seed 42, no structures:
  generator→decoration→light→frame→write→reopen, two cold JVMs per build in
  counterbalanced order on logical CPU7/JDK21. The two-center total was
  **27.57→20.26 s (1.36×)**. The second center was **12.38→5.31 s (2.33×)**.
  Both runs found 179 transition hits out of its 225 columns. The canonical
  packet/save/reload witness and frame length for each center matched.
- Flat whole pipeline: **33.32→22.20 ms** without fills and **94.72→29.71 ms**
  with local deferred fills; CPU2/JDK21, four alternating JVMs total,
  eight warmups and twelve rounds with two centers. Four canonical output
  witnesses and frame lengths matched across 192 timed samples.
- Current FULL load: **1,074→792 µs** average per-load median by sweep on
  dense DEFLATE Anvil fixtures; four paired runs with 16 chunks and four
  reads each per sweep. Packets, ticks and region bytes matched.

No claim of a universal 90% reduction or 10× server speedup. The next
structural target is a shared dependency graph with versioned per-stage
neighbor state, not a cache of final decorated chunks. The decoration graph
would need to retain precisely the rank-prefix states observed by each center,
plus model structure and saved-legacy dependencies. A final neighboring state
can differ from the state observed by one center even with the same seed.
Live admission, write permits and player-visible timing need separate tests.

Run `TerrainWindowBench noise SURFACE CARVERS FEATURES 1 0 2 STRUCTURES BUNDLE`
against both builds with the same JDK/heap/CPU. See
[JAVA-CHUNK-PIPELINE-BENCH.md](JAVA-CHUNK-PIPELINE-BENCH.md) for assets and witness
semantics. Memo hit/miss and retained-byte counts are emitted outside timing.
