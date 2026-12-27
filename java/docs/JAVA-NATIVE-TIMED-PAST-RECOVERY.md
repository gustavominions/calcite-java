# Native timed written-past recovery: single ordinary inline terrain journal

Historical terrain-only step. A separate [timed UUID player-file subset](JAVA-NATIVE-TIMED-PLAYER-RECOVERY.md) now also uses the persisted mark's strict file-mtime comparison. Mixed and other metadata families are still fenced.

Native source reviewed at 0a957126: CAL-2891 / #1745,
CAL-2953 / #1795 (D2667), CAL-3247 / #1838. In
src/storage/rescue.calx::mark_past the mark is for the next whole
second, while its actual file modification milliseconds are a
separate threshold for ordinary files. marks_in reads both. In
older_than_world for a terrain slot, the raw signed i32 header time
is compared with the i64 named second: a slot at or after the mark
that reads successfully is already newer. A slot before it is not.
The region file's own mtime and the terrain's LastUpdate field do
not determine this selection. The native test/cal_2953.calx::newer
sets header seconds separately from files' mtimes; test/cal_2891.calx
stop-cut cases exercise the region older/newer and readable/damaged
distinction. The source records the first set of skipped keys as
Attempt.older, rather than recomputing after writes.

This is the first **timed terrain-only** subset. The earlier mark-all
contract remains. One complete ordinary format-2 saver journal, known
level hash and single matching native hex-ID marker with signed-long
numeric suffix, real empty regular marker file, no other matching
timed/all marks. Every journal entry must be nonempty validated
current-version inline terrain, and every current target present,
readable, valid inline stock Anvil. Pure timed metadata witness is
(name, parsed second, actual marker mtime in milliseconds). File
mtime comparisons, entities/POIs, native provider paths, empty slots,
torn/oversized records, mixed journals, external streams, ambiguous
or changed marks, and unsupported existing attempts still refuse.
Native permits some of these, but this subset does not guess.

On initial plan, exact current raw slot timestamp selects the native
older keys. At startup the native format-2 attempt.bin still has
ordered older= lines and exact original journal/payload digest. A
new Java-specific separate timed-past.bin witness binds the exact
attempt marker SHA-256, marker filename, parsed second and actual
mtime. Both are forced inside the inert part directory before the
single atomic attempt-directory publication and directory sync.
This witness exists even when the older set is empty. An existing
native marker without the Java timed witness is not accepted as
a new timed attempt, and a mark, sidecar, older selection or original
journal mismatch refuses before applying. This deliberately keeps
the native attempt parser layout unchanged; it does not claim
native↔Java interrupted-attempt interoperability.

A resumed owner uses the persisted first older set and only
revalidates the current supported read shape; it never recalculates
the cutoff with the current slot seconds. A normal older slot is
applied using existing staged ordinary Anvil replay; a retained slot
is reissued as its actual saved current bytes, with existing exact
read-back/force. Existing before-images are preserved. Whole-region
original before-images, original journal, attempt marker and witness
are archived, and original written-past mark remains. Same-owner
live checkpoint may not retire a written-past journal. Preview
and the exclusive private-copy route use the source's first exact
selection, preserving the copied timed marker mtime. A failed
private copy keeps its incomplete marker, not a resumable live
world. No automatic rollback or destructive cleanup added.

Actual JDK21 Linux fixture copies stock Anvil roots into four
ordinary inline slots, header timestamps 99 / 100 / 101 /
-2147483648 for mark second 100. LastUpdate and physical file mtime
are deliberately inconsistent with that threshold. Preview selects
the equality and later slots only; private copy and actual cold
startup apply the earlier and signed-negative slots, keep the
others' exact current raw records/timestamps and the neighbor.
Original log and region before-image archived. Run actual stock
timed apply from the persisted decision, then model an interrupted
write leaving an old readable body with timestamp 200 (beyond
mark), and move the journal into the attempt. Real cold reopen
reapplies its original journal because older is immutable. Repeat
with no retained keys; timed witness still exists, and live
checkpoint refuses that input too. Actual native mark mtime/name,
sidecar presence/content, persisted older line change and pre-existing
unmarked attempt each refuse without writing. Earlier mark-all,
ambiguous marks and existing storage/recovery tests remain valid.
This is a physical source-derived Java witness, not a native Calx
binary run or a real power-failure experiment.

Remaining:
- Persist origin mark per latest record across mixed journals,
  including separate oversized newest provenance and native held
  absence rule; do not use a reread after partial replay to guess
  older choices.
- For metadata files native requires positive current size and file
  mtime strictly greater than actual mark mtime (not >=). Need
  exact valid current file bytes, before-image and reissue semantics
  separately. Native supports subsequent level identity by the mark;
  Java keeps its stricter original level identity.
- Native current-format timed attempts without the Java witness,
  arbitrary matching multiple markers and source-native rollback,
  provider, entity/POI/empty-slot/external cases are still unsupported.

Follow-up: [one timed stock terrain/player cut](JAVA-NATIVE-TIMED-MIXED-RECOVERY.md) also handles both validated families in a single ordinary saver with exact original mixed slot/file witnesses. The independent heterogeneous journal origins and other metadata listed above remain out.
