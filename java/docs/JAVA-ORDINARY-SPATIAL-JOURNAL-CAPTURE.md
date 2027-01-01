# Ordinary terrain and POI journal capture

The existing journaled terrain-queue writer and the POI repair writer now both capture the complete ordered spatial records before appending. The capture contains the original batch tick, accepted journal base generation, and immutable record payloads. Capturing does not append, touch an MCA file, acknowledge a dirty row, or imply a physical save.

Terrain keeps the accepted queue frame tick and each FULL's own LastUpdate. POI binds the current journal tick for its frame and all rows at publication, even if it has advanced since capture. The same checks still apply: terrain has 2..32 distinct canonical queue images in one region; POI has up to 128 distinct repairs. Both scalar writers retain their original physical preflight, exact append requirement, explicit force, and acknowledgment. Only the two physical owners may create a one-use ready witness, after their original descriptor/before-image and permit checks. Issuance rejects a different source owner or base generation. A journal receipt is returned only when the exact durable append succeeds; it is not a physical force or dirty-row acknowledgment.

The periodic queue owner preframes its existing compressed bytes at staging; validation of the compressed payload remains on the physical worker. A group that would exceed the existing 16 MiB staging limit with the additional frames keeps its previous late framing rather than changing admission or splitting the batch. The holding thread performs no extra NBT decode or compression. POI seals its whole selected prefix before the final source recheck.

The two families are not merged. This supplies source data for a future ordered save cut; it neither captures an entire world nor coordinates a barrier. No change to the separate async lanes, retained block-entity policy, or external data sources.

## Verification

- `OrdinarySpatialJournalCaptureTest`: immutable source order and bytes; a subsequent tick with a different fifth POI body does not change the prior cut. Six physical region files and the journal stay byte-identical through capture and refusal.
- `StockPoiJournalCheckpointTest`: 16 native-reference rows over three MCA files; stale fifth input leaves the remaining 12 pending, failed force and four process interruptions recover correctly.
- `OrdinarySpatialJournalReceiptTest`: the actual repair prefix is captured at tick 29, appended with 16 exact records at tick 41 and forced on its three original descriptors. Closing the journal at the same boundary produces no frame or MCA changes.
- `StockJournaledQueueRegionGateTest`: the synchronous storage caller waits for its staged source across an actual worker delay from tick 20 to 41; frame and terrain timestamps stay 20. Withdrawing the last permit leaves journal and MCA unchanged. Two actual process interruptions and a failed force with cold replay; refused inputs do not change the source.
- `OnlineJournaledPeriodicTerrainQueuesTest`: ordinary registered periodic save, four FULL columns and sixteen scheduled entries, exact at cold reopen. Force counts are unchanged regression controls, not a new optimization.

Pinned Calx independently reread the captures from these Java runs. Four native queue FULL after-images (2,044 bytes) and sixteen repaired POIs (1,824 bytes) matched byte-for-byte.

See [run evidence](evidence/ordinary-spatial-journal-capture.txt).
