# CAL-3084 / D2657 — keep light only for saves when a neighboring column unloads

Native #1760, commit c383734e207894f2a62801df1f9e6e868e11c199, current upstream 0a957126. Source: docs/decisions/D2657.md, src/world/light.calx (keep_for_save, drop_save_only, drop_changed_save_only, mark_new_inconsistencies, column_went, layers_data), src/server/light_service.calx, src/test/cal_3084.calx. This is distinct from #1848: the column is already FULL and lit, but an empty section loses its live layer when its only adjacent source of light topology departs. The native owner retains a nonempty departing layer for the still-held column's saves, never its packets or propagation. On renewed occupancy the current layer supersedes it. A checked block edit can invalidate retained sky on a changed column at most one chunk away; retained block light cannot be affected while the layer is absent. Entire column overlays go away with their holder.

Before: Java LiveChunkLighting / TicketedStockChunks propagates and persists all changed topology sections immediately, and SavedWorldWritePlan projected packet-only light. Consequently the roofed column's formerly present saved layers were explicitly removed on neighbor retirement, even if FULL and lit and saved earlier. The physical baseline test fails at "departed neighbor erased saved block layer".

Patch: LightSectionTopology identifies real transitions to no occupancy caused by a departure; a canceled departure is cleared at reactivation. BlockLightLayerStore retains nonempty layers only for still-admitted columns, with ordinary queued-retention priority untouched (save-only state grouped by column and discarded when its owner leaves). WorldLighting marks admitted and withdrawn columns; ordinary block removal cannot enter this path. SavedWorldWritePlan alone consumes the save-only fallback when there is no current/queued live layer. Normal packet masks, active light values, propagation and notifications remain separate. PersistentSkyLight records columns whose blocks were checked only while a saved-only sky overlay exists, and its existing pre-publication changed footprint invalidates retained sky within adjacent affected columns, persisting the deletion without sending an extra layer. Reinitialized layers replace old overlays, as native outside bulk pregen.

Validation on exact current integrated source, JDK21, CPU3. New AdjacentLightSaveWithdrawalTest uses real SavedWorldStart, TicketedStockChunks and Anvil region storage. The test stages existing 7x7 physical FULL bodies directly at the ordinary owned bulk-light admission seam (reflection for deterministic arrival only, no mock saver). Actual owner graph retirement, collection, compare-before-publication, physical storage and cold reopen. Six variants: roof first; adjacent glowstone first; changed roof above; distant edit; already-lit neighbor returns and goes again; ordinary block removal. Equal 27,269-byte reopened FULL roof NBT for either departure order, seam BlockLight=14, both saved-only sky/block absent from active packet masks. Roof edit removes retained sky only, distant edit preserves exact roof record, normal block removal and already-lit neighbor return discard the old layers. Separate SaveOnlyLayerLifecycleTest proves pending withdrawal canceled, later ordinary removal not mislabeled, empty layers not retained, no active-light/packet reads, own owner removal drops overlay.

Final frozen patch results: both new suites pass; 12 existing suites pass, including pinned native packet hashes (LightColumnWithdrawalTest/LightArrivalBatchTest/LightChunkReplacementTest), topology and fixed block-light exact hashes, 9,879 wire/state operations, 150 continuation columns with 164,001 same reopened packet bytes, actual SavedLightingWorld 435,400 native-matching bytes, preexisting ready-light and ticket withdrawal owners. Two older golden-count/hash suites fail identically on the unmodified current tree and this patch: BlockLightLayerStoreTest actual SHA-256 2467bc9731c47bdd740e3a2e5a845a57384a274c6884bd8f2da4df6b5d36a4c2; SkyLightLayerStoreTest actual SHA-256 f7297da71b02c22a344f0da3c442780975995db4dd38e75581a6fe0e9fcd0233. They are not counted as passing. No golden updates.

Scope: production Java single-owner live light/save layer semantics. Native light-router sharding, ghost copies, transfer between independent light engines and server bulk-pregeneration-only reuse (goes_on) remain unported; the Java owner is not changed to revive these save-only layers in ordinary light propagation. No native full lifecycle parity, performance or TPS claims. Logs: baseline.log, candidate.log, lifecycle.log, regression.log.

## Follow-up: original block/sky storage goldens restored

The identical failures described above predate the native sync and all
save-only changes: the relevant four Java sources at `504e7778`,
`0309a9df9` and `05356a51` have identical bytes, and recompiling the
`05356a51` storage over the current fixtures reproduces both earlier
hashes. The operation/observation counts are unchanged. The goldens
themselves are not modified.

The untouched Mojang 26.4.1 outer archive (SHA-1
`20079a472e74225dc17f924ae69eb7710b372f58`) was used with Temurin
25.0.5.1+2 (Linux x64 JRE archive SHA-256
`2edef9e4f81ec5ee426d023336d4cfbd7b4644e99884e7a73a6a867b70b17acf`).
Both original `--official` comparisons fail first on the native
inconsistency bit immediately after a write into an already published
layer. Vanilla's bit indicates structural/queued reconciliation, not
a changed voxel's pending payload/callbacks. The Java worker now has a
separate pending-publication predicate, keeping dirty payload, callback
and save-only changes runnable without conflating them with the native
storage bit. A separate persistent sky prefill-only regression ensures
that the broader worker predicate still schedules a real publication.

Both unmodified official tests now report:

```text
Saved block light layers official Mojang matches: operations=1617, publications=601, layer observations=11112, SHA-256=a4fd28877ceb945339ed956a2ded95b3a00a1699e6507e8a8060e9af0db400c4
Saved sky light layers official Mojang matches: operations=1191, publications=243, layer observations=4756, top markers=1859, level pairs=3380, SHA-256=1c273a8833502be55fdbdf2851720bcfe97fc874e72f29584b7c8ad2c3e9852b
```
