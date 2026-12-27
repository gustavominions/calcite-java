# Native near-level caches in the live distance owner

Native source: `world/levels.calx::NearLevels` and
`world/distance.calx::{ChunkHolders,Simulated,RadiusLevels}` at the
synchronized Calx tip 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
This is a continuation of the chunk tracking/storage reduction work,
not a new performance measurement.

`NearChunkLevels` is the same bounded 128 × 128 read-through index.
The low 50 bits identify the full remaining signed chunk coordinates;
the next 13 bits encode level+1. The first occupant retains the slot.
When a collision or oversized level has been displaced, an unknown
lookup goes to the existing ordered authoritative table. Neither the
order of that table nor loading/ticket/readiness/dispatcher semantics
is changed. The live loading, simulation, natural-spawn radius and
player-distance owners use this index. The loading owner withdraws the
cache entry immediately when a holder drops; regaining a pending
holder restores the entry without changing its identity. After actual
unload draining, the cache storage is discarded only if both active
and pending holder tables are empty and its own authoritative table
is empty; next wave rebuilds it lazily. This ports the cache-storage
portion of native idle shrinking, not all queue/table shrinking.

## Java 21 verification

- Reproduced source `test/levels.calx::near_levels` initial
  displacement/removal sequence, 200,000 seeded operations / 400,000
  probes, plus signed tag and maximum-level cases. 74,665 definite
  indexed reads; remaining reads deliberately use fallback.
- Live `ChunkDistanceManager` test: 91,091 checks across two initially
  colliding source chunks and a third relocation, dropped/pending and
  reclaimed holders, monotonic holder serials, full idle drain and
  reentry. The actual cache changes storage lifetime as asserted.
- Ordered owner trace produced with the pre-cache and new implementations
  is identical: SHA-256
  f44d5cd2adbaa85615f212a3c8feb037788f5b951796a5a0f0ea64f03e807443.
  This trace is Java-before/Java-after, not a fresh native executable run.
- Existing `ChunkDistanceManagerTest`, `StockWeatherRangeOrderTest`
  (all 335 pinned native rows), `TicketedStockWithdrawalTest`,
  `FrozenTicketQueueTest` and `StockReadyReceiptTest` passed.
  No claim of application-wide throughput, complete idle shrink,
  concurrent region work, or full upstream revision completion.
