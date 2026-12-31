# Stock immutable held saved row read

Native `storage/chunk.calx` retains each current packed rest, its no-block-entity fact,
and the offset of its block entities (`RestStore.put`, `has_block_entities`,
`block_entity_at`). Java already owns the decoded immutable chunk document. The
normal existing `LivePlayWorld.blockEntity` and exact unique-row guard now reuse a
document-local empty witness or primitive sorted position/row words rather than
rescanning every saved tag on each read. A word packs full signed int y, the two
column nibbles and the source row ordinal; lookup returns the same immutable
compound, not a copy. A new document gets a new witness. This does not implement
the native packed-rest arena/compression or change its persistence.

Only current-version FULL documents with known stock IDs and typed, distinct
coordinates in their own column use the compact path. Unproved IDs, malformed
rows, duplicate coordinates, historical/proto roots, mismatching column, and
over 4,096 rows keep the old scalar coordinate and uniqueness behavior. Native's
duplicate last-row choice is not used to change Java's existing first-row and
strict unique-row guard. No new holding, admission, block-entity content, tick,
permission, receiver, or write authority; no raw order/content change.

## Actual source proof

`StockRestBlockEntityRowsTest` seeds ordinary physical signed stock FULL columns
with 0/1/4/12/32/48/80/160/256 rows across eight known stock block-entity types.
Real `SavedWorldStart`, `TicketedStockLevel` and `LivePlayWorld` read all present
rows and selected misses, verify exact row object identity, the existing
unique-row guard, unchanged complete document bytes, and an unheld refusal.
The existing owner changes one saved row; the new immutable document must
return the replacement, reject the old expected row, and leave the old immutable
receipt unchanged. Actual cold reopening verifies the renewed physical source.
Detached duplicate/malformed/unproved and extreme signed-key controls do not
admit anything to the live owner.

The pinned actual native witness `stock_rest_block_entity_rows.calx` reads those
before/after MCA files with `RegionStorage.read`, constructs `PackedRest.of` and
calls `RestStore.put/has_block_entities/block_entities/block_entity_at`. Native
1,330 receipts (1,186 actual compounds/125,094 raw NBT bytes plus 144 misses),
complete manifest SHA-256
`5334127372a76d133c7191652c1aa164157189098afd2a9da5589ba9887e5ec4`, equal to Java
and sealed in the test resource. Java final resource-check test passes.

## Scoped performance

Same physical seeded world, actual live held read and unique check, identical
deterministic precomputed query sequence and result identity/sum; 65,536 pairs
per measured round. JDK 21, one CPU (7), fixed 500 MiB, SerialGC, fresh processes
ABBAAB, four warmups and five measured rounds per workload; median of five per
fork, then median of three forks. Host contention makes wall values variable,
so thread CPU is retained independently.

| work | old wall p50 | indexed wall p50 | old CPU p50 | indexed CPU p50 | allocated old/new |
|---|---:|---:|---:|---:|---:|
| 9 equally represented held columns | 289.429 ms | 27.056 ms | 285.884 ms | 13.692 ms | 23,554,128 / 21,456,976 B |
| dense 256-row holder | 1,112.225 ms | 17.613 ms | 1,060.766 ms | 17.634 ms | 26,152,704 / 24,055,552 B |
| empty held column | 11.823 ms | 11.508 ms | 11.845 ms | 9.632 ms | 22,020,096 / 19,922,944 B |

All three paired mixed and dense wall/CPU medians favor the candidate (10.70×
mixed wall/20.88× CPU; 63.15× dense wall/60.15× CPU). Empty wall is not a robust
gain, and the p50 CPU/allocations are lower. This is a warm repeated actual
holder read comparison, not whole-world tick or Calx performance; initial
index construction and short-lived document lifetimes are not timed. The
primitive array contains one word per eligible row (plus a bounded owner);
no global cache, no persistent bytes, no copied row bodies. Existing unrelated
`BlockEntityTypedSaveTest` expects unsupported lock-codec rejection and failed
the same assertion with the old exact two changed production classes too.
Existing `StockLateBlockEntityOrderTest` actual weather/note/resident and late
campfire drop order with physical entity age/pickup cold reopening passes.
