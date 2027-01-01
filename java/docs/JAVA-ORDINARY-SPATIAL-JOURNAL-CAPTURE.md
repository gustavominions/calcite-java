# Ordinary terrain and POI journal capture

The existing journaled terrain-queue writer and the POI repair writer now both capture the complete ordered spatial records before appending. The capture contains the original batch tick, accepted journal base generation, and immutable record payloads. Capturing does not append, touch an MCA file, acknowledge a dirty row, or imply a physical save.

Terrain keeps the accepted queue frame tick and each FULL's own LastUpdate. POI keeps the current journal tick for the frame and its records. The same checks still apply: terrain has 2..32 distinct canonical queue images in one region; POI has up to 128 distinct repairs. Both scalar writers retain their original physical preflight, exact append requirement, explicit force, and acknowledgment. Their shared append operation is private to the journal owner.

The two families are not merged. This supplies source data for a future ordered save cut; it neither captures an entire world nor coordinates a barrier. No change to the separate async lanes, retained block-entity policy, or external data sources.

## Verification

- `OrdinarySpatialJournalCaptureTest`: immutable source order and bytes; a subsequent tick with a different fifth POI body does not change the prior cut. Six physical region files and the journal stay byte-identical through capture and refusal.
- `StockPoiJournalCheckpointTest`: 16 native-reference rows over three MCA files; stale fifth input leaves the remaining 12 pending, failed force and four process interruptions recover correctly.
- `StockJournaledQueueRegionGateTest`: two actual process interruptions and a failed force with cold replay; refused inputs do not change the source.
- `OnlineJournaledPeriodicTerrainQueuesTest`: ordinary registered periodic save, four FULL columns and sixteen scheduled entries, exact at cold reopen. Force counts are unchanged regression controls, not a new optimization.

Pinned Calx independently reread the captures from these Java runs. Four native queue FULL after-images (2,044 bytes) and sixteen repaired POIs (1,824 bytes) matched byte-for-byte.

See [run evidence](evidence/ordinary-spatial-journal-capture.txt).
