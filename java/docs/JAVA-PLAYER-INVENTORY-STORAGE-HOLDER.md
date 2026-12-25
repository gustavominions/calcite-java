# player inventory storage holder

The current saved player file owner (`PlayerSaveFiles`) now owns one immutable
ordinary stock inventory layout/codec binding by default. The existing
`SavedWorldStart` retained stock inventory snapshot uses that holder's pure
write path (the same StockPlayerSlots encoder). It does not change the world's
stock admission, player session lease, or its checkpoint publication order.

An explicit detached typed inventory holder can be constructed on the same file
owner with the already frozen selected TypedItemEntityRegistry. It reuses the
named storage codec and does not replace the store's default stock binding.
Capture uses the existing current-only checkpoint source and its exact primary
and previous fingerprints; missing current remains absent, recovered-only and
unreadable data refuse. The captured inventory and prior data are tied to the
holder that resolved their item names. Preparing validates that holder, encodes
the ordinary snapshot while preserving other saved fields, and returns existing
PreparedCheckpoint bytes detached from later inventory edits. Preparing does not
create/write files or grant a player lease. Publication still requires the
existing serialized PlayerSaveFiles publishCheckpoint path and caller-owned
UUID reservation/fence. There is no new live typed inventory admission.

Validation: the default stock holder produces exactly the same compressed
prepared checkpoint as the direct pre-holder stock encoder/prepare path.
Actual current mixed stock/custom player data is rejected by the default stock
owner but read/prepared/published by an explicitly bound detached typed holder;
reordered custom IDs resolve again by durable names. The test checks that a
different holder, a foreign registry instance, stale capture, recovered-only
file and read-only publish all refuse, that the stale source rejects before
publication begins, and that old file bytes remain in the normal backup.
Six existing regressions pass, including the previous named save fixture's
exact stock SHA, gzip current/previous/checkpoint paths, prepared local slot,
actual world edit/placement save and lifecycle/writer-drain fences, and cosmetic
inventory. No new wire/guest registry admission, permission, or performance claim.
