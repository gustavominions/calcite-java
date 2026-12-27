# Native dominant kind membership and scheduled saves

Ported `world/ticks.calx::ChunkTicks` dominant membership and
already-ordered pack path into actual Java whole-level block/fluid
queues at synchronized Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.

A container with no pending or full-key entries may pick a dominant
stock kind and absolute column. A per-section 64-long bitset indexes
4096 positions and preserves signed/high section coordinates. Other
kinds and saved or relocated rows retain exact full-position keys.
The last-section lookup stays a hint only; inserting, clearing and
polling repair membership, and >16 sections retire after the final
poll of an empty queue with no pending saved ticks. Raw kind -1
(native u32.MAX sentinel, not a stock kind) remains in full-key
fallback in Java. No pending row is normalized or silently replaced.

Saving uses the native nondecreasing subTickOrder check before
skipping the stable queue-order sort. A decrease still sorts all
scheduled rows stably; pending rows always precede those scheduled.

Java 21 tests:
- four full signed/high sections, 16,384 distinct dominant locations
  and 2,048 mixed-kind rows, duplicates, area clearing, 127-capped
  callbacks and subsequent bit reuse. 54,784 membership checks.
- before/after actual ordered Java scheduler trace SHA-256
  049995fa04840085604953422ec1c6975402536de6476f57c626c5ee55f91943.
  Source-backed comparison, not fresh native executable evidence.
- parked saved membership, 17-section retirement, small domain
  retention, sentinel and clearing controls passed.
- Existing ScheduledContainerIndexTest, IdleScheduledDrainOrderTest
  (six exact pinned native records), RelocatedScheduledTicksTest,
  ScheduledTickTieOrderTest, StockPartialChunkTicksTest,
  StockScheduledSculkTest and FrozenTicketQueueTest passed.
No throughput or region-shard claim.
