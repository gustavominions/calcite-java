# Keep newer saved terrain when the last journal record exceeds the inflate limit

Source: upstream #1814 (CAL-3208/D2678), merge
`ce8dc1871f7badda4a3433c6167e6df41f29f5a7`, current
`src/storage/rescue.calx::too_large`, `recover_marked`, `kept_as_saved`
and `src/storage/region.calx::uncompress_into`.

This is an ordinary stock Anvil terrain subset implemented on
`05356a51` plus the missing-primary recovery patch. The complete journal
frame and its CRC, ordinary terrain target, supported record kind and
compressed-size cap are still checked. The gzip/deflate decoder can
distinguish the existing explicit 32 MiB inflated byte limit from an
ordinary malformed stream or I/O failure. The plan keeps the newest
readable record and tracks a newer record crossing that limit. It does not
raise any read budget or claim to decode the discarded NBT. A subsequent
valid record at an equal or higher unsigned journal tick supersedes the
oversized record, as in the source. The exact older plan fingerprint is
unchanged; the complete journal is still identified by its byte hash.

Only a fallback necessitated by an oversized newest **terrain** record
compares the actual saved slot's signed NBT `LastUpdate` against the
readable journal fallback's `LastUpdate`. A strictly later valid saved
position stays byte-for-byte as it is. Equal, earlier, absent, no-time, or
a clearly damaged in-memory compressed stream uses the validated fallback.
A normal latest valid record follows the original replay regardless of the
world's time. Existing filesystem read failures, unknown decompression and
NBT budget failures stop recovery instead of guessing that the save is
corrupt. Damaged region headers still refuse replay. A pinned provider is
not an ordinary Anvil store, even if the only journal entry is too large
and has no fallback.

If the newest data remains omitted, the whole original journal is kept:
even an otherwise no-op startup takes the normal marked recovery/archive
path, not the no-op deletion/retirement path. The full-save checkpoint
cannot authorize deleting it. An owned replay without the before-image
callback refuses. The successful archive reports restored older vs left
as saved, and offline preview/private-copy CLI reports the predicted/actual
disposition while leaving original journal files intact. The initial
valid newer slots are never rewritten, so the same comparison after a
controlled interruption before archive selects the same result. Native
markers with the broader `older=`/past-mark semantics are still not
supported. No claim of behavior under concurrent out-of-band world edits.

Validation in disposable actual stock saves, JDK 21:
- Baseline refuses the 33,600,000-byte inflated well-formed terrain
  journal fixture. The overlay uses the bounded decoder and passes the
  targeted test with nine terrain positions: newer, older, absent,
  no-time, equal time, later ordinary record, oversized-only, damaged
  saved stream and equal-tick superseding valid record.
- Seven omitted newest records: five recover their readable fallback;
  two leave their saved slots. Seven actual changed records including
  ordinary replacements, two preserved slots with timestamps, unrelated
  slot preserved. Offline preview/copy, actual cold startup and another
  startup after archiving use exact raw Anvil streams. A controlled
  marked replay cut (fixture before-image captured before applying, stop
  before archival) resumes with the same output and notices.
- No-op with only a kept newer saved chunk and omitted-only absent slot
  both archive the original journal without rewriting a region.
- A malformed pre-limit stream, a stored save with a valid but
  unsupported NBT collection length, and an omitted-only pinned
  dimension all refuse and keep source/journal bytes. An unmarked owned
  apply also refuses instead of allowing deletion.
- Twelve existing local suites pass: RescueJournalPlanTest,
  StockRescueReplayTest, NativeRecoveryAttemptTest, JavaRecoveryMarkTest,
  RescueRetirementTest, OfflinePreviousLevelTest, RescueSaverHistoryTest,
  SavedWorldStartTest, RecoveryRenameRetryTest, RescueLevelReplacementCutTest,
  DynamicAnvilRescueTest and RescueCompletedExternalClearTest.

No claims of full #1814/#1838 parity: oversize handling for POI/entity
records, stored and LZ4 streams, oversized compressed inputs beyond the
existing cap, the native past-mark decision and header repair remain
unsupported. Plugin storage deletion is not in this ordinary Java journal
target set, and no plugin file deletion or durability mechanism has been
added. This is a local save/recovery correctness improvement, not a
performance measurement or whole-server source-parity result.
