# Native written-past recovery: bounded ordinary mark-all

Historical first subset. See [timed ordinary inline terrain](JAVA-NATIVE-TIMED-PAST-RECOVERY.md) for the subsequent separate timed-mark case. Its narrower retained-decision witness does not enable mixed or other target classes.

Native source: CAL-2891, CAL-2953 and CAL-3247 (upstream #1745, #1795
and #1838, head 0a957126). In `src/storage/rescue.calx`, the
`mark_all_past` rename says every record of that journal has been
written past. `older_than_world` adds each latest record belonging
to this mark to the older set without consulting its timestamps. It
then leaves those records as the world has them, and reissues
existing physical writes before retirement. `Attempt.older` records
that selection before any replay. The native
`test/cal_2891.calx` stop-cut branch with `whole` specifically
keeps current chunks even where some were not written since the
earlier journal; `test/cal_2953.calx::newer` is the distinct timed
mark and forced-write case.

The earlier Java guard deliberately refused every matching native mark.
The first admitted subset is now **one complete ordinary format-2 saver
journal**, whose nonempty native hex ID has exactly the matching
`rescue-past-ID-all` empty regular file. Its existing level identity
must match as before; the mark does not relax that test. Every journal
record must be nonempty valid current-version ordinary terrain fitting
inline Anvil, and the actual saved target must exist, be a readable
valid inline terrain record at its own position, and use the existing
unpinned safe stock filesystem. No other record type, tombstone, torn
tail, oversized record, mixed journal set, matching timed mark (even
beside all), missing/damaged saved target, orphan/external sidecar,
provider or level-replacement ambiguity enters this slice. Nonmatching
marks do not alter already-supported ordinary recovery.

The exact latest keys remain in the native-order plan digest but now
also carry a deterministic all-older selection. Preview/copy preserve
the actual saved records, report each retained key, and never put stale
journal bytes back. Cold startup publishes an attempt marker with
`older=key` in order before even reissuing the matching current
inline bytes. Those are reissued through existing exact matched-region
write/force and read-back handling (not reconstructed/compressed again),
and exact region before-images are kept. Recovery resumes only when
the persisted older set and validated journal identities, digest and
stores still equal the same supported mark-all plan. No changed
timestamps are evaluated on resume. Unmarked attempts with a newly
present mark, incomplete/changed older selections and pending
retirement ambiguity still refuse. The original log and attempt are
archived, rather than deleted, and the original mark is left intact
(as are unrelated marks); future normal writer IDs are new. Live
checkpoint retirement cannot use this cold written-past route.
Offline invalid target preflight refuses before creating the copy.
A failed reissue can leave an attempt and its exact before-images for
inspection; no new automatic rollback is attempted.

Actual JDK21 physical stock fixture, baseline refused a safe all-past
input with zero changes. Patched preview/private-copy/real cold start
retain two actual current saved inline terrain records and their exact
MCA bytes, timestamp fields and independent neighboring slot; one
current record has later time than its journal, one earlier, proving all
is unconditional. Physical region mtime changes on reissue. Original
mark bytes/mtime, journal archive and current region before-image match.
A controlled cut after actual matched reissue and moving the original
log inside the persisted attempt resumes and archives identically. A
changed older selection is refused, as is a pre-existing unmarked
attempt with a new mark. Ten independently unsupported cases (timed
beside all, mixed logs, empty terrain, missing target, unknown level
identity, malformed mark, malformed current terrain, external current
terrain, >32MiB inflated journal record, torn journal) refuse
preview/copy/start, preserve exact remaining inputs, and neither
create a private copy nor start a changing attempt. Existing timed
guard, retirement refusal and unrelated-marker control remain valid.
No actual native binary or disk-failure experiment in this slice.

## Remaining written-past work

1. Represent a mark by its own exact identity and timing witness, rather
   than merely its name: native `marks_in` reads the timed marker's
   modified unix milliseconds and parses a signed epoch second. Native
   all wins if both forms match; otherwise the first matching timed
   mark in the native directory order is used. Keep ambiguity fenced
   until those rules are explicitly supported. Implement per-latest
   origin tracking across journal order: files use last occurrence,
   spatial records highest unsigned saved tick and later tie; oversized
   newest has separate provenance.
2. For timed records, ordinary nonempty file mtime must be strictly
   after marker mtime; the region-slot signed timestamp must be at
   least marker second and the current slot must read successfully.
   Native entity/POI clear/absence distinguishes a genuinely absent
   slot from transient I/O and damaged content; held attempts do not
   count missing slots as newer. A later file/missing target is not
   proved by directory mtime or LastUpdate alone. Add exact source
   witnesses for same/later millisecond, same/later second, missing,
   damaged, external, deletion and mixed record types.
3. Persist the first selected older keys before any write, and validate
   restart against that immutable selection and plan identity. Never
   recompute with a timestamp produced by applying the journal. The
   native timed attempt format also handles earlier replacement copies,
   native retry/rollback and changed level identity; those remain
   outside this bounded stock owner. Do not drop the level hash check
   without equivalent native world identity proof.
4. For CAL-3247 oversized newest records, derive separately whether
   each omitted latest record is already surpassed by the world;
   re-evaluate only native untouched cases on resume using the held
   absence rule. Oversized unaccounted records must retain the archive
   and warnings. Do not infer from the readable fallback's timestamp
   after a cut. Support native empty-terrain and all-marked file/entity
   current-image reissue under their exact owners separately.
