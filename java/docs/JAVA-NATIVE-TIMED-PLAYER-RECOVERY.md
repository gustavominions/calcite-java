# Native timed written-past recovery: UUID player primary files

Source: CAL-2891 / #1745, CAL-2953 / #1795 (D2667) and CAL-3247 /
#1838 at native 0a957126. In src/storage/rescue.calx::older_than_world,
world_file yields the actual current file and its metadata (native
can use _old if primary is missing); the journal record is treated
as older when the existing file is nonempty and its actual modified
Unix milliseconds are strictly greater than the timed mark's actual
modified milliseconds. Equality is not past. Unlike the
terrain mark, the filename's second is not the file-mtime criterion.
The native test/cal_2891.calx stop-cut case writes one player's file
after the mark and sets another player's mtime exactly equal to the
mark. The latter is restored from the journal; the former's existing
bytes remain. Native write_again reissues current bytes before the
journal is let go (CAL-2953).

The original slice admits one narrower timed **homogeneous player-primary NBT**
case in addition to the earlier separate timed/mark-all inline terrain
cases. One complete ordinary format-2 saver with exact current level
identity and exactly one matching real empty timed native marker.
Every record must be a nonempty valid current-version GZIP player
save with UUID matching its canonical players/data/<UUID>.dat key.
Every actual primary must exist, be a regular nonempty readable file
with the same UUID/version, and have a stable byte read and actual
mtime/extent/file identity where available. No _old fallback, malformed
or missing primary, future/foreign player, mark-all player records,
mixed terrain/file/level/progress/other saved data/provider targets (at that slice),
or ambiguous marks. Native supports some of those states; this slice
does not guess unsupported semantics. The existing level identity
check remains, even where native allows a marked newer level identity.

Initial selection is the exact strict > mark-mtime comparison, not
the journal's tick, filename second, or any current file timestamp
after replay. Persist the native format-2 older= selection plus the
already force-synced Java timed-past.bin. For metadata only the latter
also holds canonical sorted per-player original raw SHA-256 rows and
their checksum; earlier terrain-only sidecars are byte-identical.
The mark identity and attempt marker SHA-256 still bind the decision.
On resume, a retained player's bytes must equal the initially observed
current bytes. A replaced player's current bytes may equal either its
original or precisely its intended journal payload, never an unknown
valid newer snapshot. A primary already differing from its original
requires the persisted exact original before-image; any existing kept
image must match its initial SHA-256. Do not replace a missing or
changed before-image with the already-written primary. A before-write
raw digest check protects the initial stable observation. The existing
staged replacement/force and exact matched rewrite paths handle actual
writes, with original before-images kept; previous _old files are
untouched. Native attempt marker, sidecar, original journal and
before-images are archived, leaving original native mark in place.
Live checkpoint remains unable to use this cold route. Private copy
uses the source selection and exact byte witnesses rather than newly
copied filesystem mtimes, leaves originals unchanged, and marks
incomplete copies on failure. No new rollback or data deletion.

Actual stock JDK21 disposable save fixture uses PlayerSaveFiles to
write valid player UUID records and existing backups. Marker mtime
99,000 ms, current primary mtimes 98,000 / 99,000 / 100,000 ms:
earlier and equal are applied, later is retained and reissued as
its actual saved bytes. Previous backups, unrelated player and
level are exact; preview and private copy agree with actual cold
startup. First actual apply and modeled cut leaves one earlier
body visible with later mtime, and original journal moved into
active attempt; real cold resume reapplies according to persisted
selection. Also repeat with zero retained keys, witness still
required. Archive has exact original primary before-images, original
log, native marker and Java witness. Unknown valid current and
retained snapshots, modified witness/marker, missing sidecar, prior
unmarked attempt, wrong/missing/empty/malformed player, all mark,
valid mixed level/terrain/stat records (at that slice), duplicate timed mark,
and missing/corrupt original before-image after actual first apply
are refused; source/attempt bytes remain untouched. No live user
world, actual disk-failure or native binary test.

Remaining: ordinary saved data without UUID identity, progress
JSON, level identity changes, native player _old fallback semantics,
empty/deleted files, mark-all metadata, external/entity/POI and
mixed journal record origin, native rollback and arbitrary provider
worlds. Retain conservative refusal until their actual owners can
validate identities and persisted dispositions.

Follow-up: [one timed stock terrain/player cut](JAVA-NATIVE-TIMED-MIXED-RECOVERY.md) now admits both validated families in a single ordinary saver, preserving the homogeneous sidecars. Other mixed files and multi-journal origins remain refused.
