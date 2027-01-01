# native mixed known missing level and UUID backups

CAL-3121 (#1751), D2654 and native
src/test/cal_3121.calx::past_the_journal. For an
already-written-past saver, native recovery asks
the previous file when level.dat or the primary
player file is absent. A nonempty strictly
later previous file stays; an earlier/equal
previous one does not suppress a readable journal
record. This is separate from the earlier pure
UUID backup and existing level/clock pair families.

A complete ordinary timed one-saver stock history
may additionally select the known mixed missing
level and UUID cut when each actual source level
checkpoint is level-only (clean clocks, no unrelated
saved metadata) and all other records are canonical
existing UUID primaries with strictly earlier
readable per-key records. Up to 64 UUIDs and
one level. Original current level and UUID primary
names must all be absent; every current .dat_old
must be regular nonempty exact known raw data.
The level metadata is current canonical immutable
stock apart from Time/LastPlayed; all actual level
source rows must agree on immutable content and
increase tick, and the observed prior level (where
retained by the physical cut) must match that
immutable content. The exact preceding level
identity is the prior real level record, or the
verified exact source header hash for a single
actual level checkpoint. An earlier/equal backup
must match that exact prior body; strictly later
backup must match the exact latest journal body.
With a single source record and already-later
latest backup, no unavailable prior level body is
invented or reconstructed. A valid different raw
level, unknown later backup, current unexpected
primary, additional clock/data/terrain/other
player records, multiple saver, all mark, provider
or ambiguous tick are refused. No time/size-only
identity, new UUID, migration, auth/session/rejoin
or broader authority is introduced.

The new separately checksummed sorted
backup-level-players witness binds the observed
precise FileTime epoch seconds/nanos and raw
backup bodies, exact native retained source order,
original attempt marker and journal. Previous
pure player and ordinary timed witness formats
are unchanged. Every pending/retained/published
level and UUID primary, all observed backup raw/
instant/current file identity, native mark and
stock pin are rechecked before/after the actual
before-image callbacks and final durability.
A matching already-published primary may reissue
the exact known intended raw through the normal
failed-writeback fence. A primary that was absent
never has a fabricated original kept primary.
Each backup is read-only observed in the archive,
never renamed, rewritten, forced or retimestamped;
its existing exact observed raw copy is mandatory
when a primary has already been restored. Unknown/
missing original proof refuses. Current backup
time is preserved only in the scoped private
destination. Complete original journal kept.

Native recovery itself leaves an already-later
level primary absent (private copy and marked
recovery before the loader). The actual existing
Java startup level loader subsequently publishes
the already verified previous level data as the
current primary while retaining the prior filename,
the earlier documented copy-first safety difference.
The older/equal branch restores the exact pending
level directly during recovery; the loader leaves
that exact current untouched. UUID current versus
previous read selection is unchanged. No newer
backup is treated as a differing journal
replacement.

Physical JDK21 fixture creates two existing UUID
players and saves their actual prior/latest
PlayerSaveFiles.captureCheckpoint, prepareCheckpoint,
publishCheckpoint pair via the same bound
StockWorldRescue.playerCheckpoint callback, under
one actual SavedWorldStart world lease (offline,
no client session). Actual StockClockSave receives
already clean existing world clock snapshot, thus
one or two real level-only metadata checkpoints
in the same ordinary saver without clock bank
writes; six or five complete physical source
frames and exact raw prior/latest/header source
identities. No hand-constructed readable journal
file rows. Native half-replacement fixture leaves
the prior or actual latest level/UUID backup and
removes current primary names. Earlier, equal,
single-header-prior earlier, later and all
retained cases prove the strict native selection.
Actual private and cold level/PlayerSaveFiles
readers, retained native absence before startup
loader, correct copied current level afterward,
all backups exact raw/FileTime/file identity
in-place, preserved original observed backup
archive and inactive primary before-image,
complete source journal and unrelated clocks,
worldgen, rules, player/terrain unchanged.

Seven actual halted child JVMs cover older marked,
level restored before first player, all
publications, moved original journal and
resurfaced absent level, plus already-later level
marked and moved cuts before loader. Twenty-two
integrity controls cover missing/unknown corrupt
or valid different raw level backup, wrong
earlier/later exact source, current primary
present, unrelated/ambiguous and immutable
changed journal, all mark, unknown/resurfaced
wrong primary, changed/missing observed level
copy, foreign kept primary, corrupt/missing
witness, sub-ms level backup time and cross
level/player/mark callback drift. Baseline
rejects the native timed level-only source.

This is actual level-only Java metadata saver
frames plus existing actual UUID callback frames,
not a claim of every literal native combined
multi-target batch shape. Native time/size-only
level identity, unknown strictly newer backups,
arbitrary malformed/mixed/provider histories and
native consume-old-name behavior remain partial.

## mixed present and absent source names (CAL-3121 / CAL-2953)

This follow-up supersedes the original all-primary-absent limitation
only for this existing clean level-only + known UUID family. Native
`world_file` in `storage/rescue.calx` selects the current primary for
each individual Level/Player key when present; it consults its
`_old` only if that primary is absent. The strict file-mtime cutoff
then chooses whether the journal body goes back. CAL-2953's actual
`recover_with` also calls `write_again` for a retained **present**
primary; its readable bytes might have survived a failed sync in
cache alone. A retained absent primary has no such write.

The ordinary one-saver level+UUID source may now have both original
name shapes, still requiring at least one original missing primary,
the exact same existing typed keys, complete frames/prior hashes and
immutable level metadata. For an existing primary the strictly
earlier/equal body must be the exact previous journal/header-proven
body; a strictly later body must be the exact latest journal body.
The earlier/equal primary must have distinct prior/latest bytes to
make its interrupted publication unambiguous. An unselected backup
does not authorize a write. All-absent legacy sidecars and the pure
UUID-only family remain unchanged. Completely present level+UUID,
unknown primaries, time-only identity, additional keys/families,
multi-saver/provider histories and general recovery remain fenced.

The existing checksummed mixed sidecar now has one canonical
`primary:seconds:nanos:sha256` row for each originally present
primary; absent rows retain the exact old backup time/body digest
format. The original source mode is never inferred from a resumed
primary's current presence. A present original before-image is
archived at its original primary name. An absent primary's observed
backup is still archived under its previous name only. A matching
already-published current primary may be reissued only with the
required original exact before-image. Source raw, exact initial
time, existing physical identity while active, mark, all pending
and finished siblings and the archive are checked across callbacks.
A distinct old primary is staged/replaced in existing source order;
the absent-primary branch retains no-replace publication. Native
CAL-2953's retained present primary gets a fresh forced staged write
and directory sync under the existing exclusive startup owner, even
when its exact intended bytes are already readable. Java deliberately
preserves its captured modification instant on the forced stage so
the stricter persisted selection remains exact across another crash,
where native's reissue gets a newer mtime. Both use new physical
publication; its exact old bytes, access mode, and every backup
are preserved. Existing primary write/reissue requires a real
writable open (no replacing a protected file via writable parent).
An ordinary POSIX access mode is carried through that replacement.
No backup write, permission grant, inferred replacement, destructive
rollback or new access authority is introduced. Private copies
preserve selected source instants; unselected backup contents remain
exact and source backup timestamps/inodes are never changed.

Actual JDK21/Linux test uses the same stock clock metadata saver
and two real UUID checkpoint callbacks, 6 source frames. Four
arrangements cross both level and UUID current/backup precedence,
including an unselected backup with the opposite time/body. Every
arrangement passes private-copy and exclusive cold reopen, exact
current bodies, actual level/player readers, unchanged unrelated
data/clocks/terrain/player files, original in-place backups
raw/time/inode, correct source before-image and native missing
primary retention. Present retained primaries get a distinct forced
new inode and identical raw/precise time; an absent-retained level
is still copied by the existing actual cold loader only.
Seven killed JVMs cover marked, level-first, first UUID replacement,
all publications and moved journal, with both missing and present
level forms. Ten additional refusals cover foreign/ambiguous raw,
wrong strict time choice, all-present history, source-name/time
drift after marking, replaced/missing before-image, wrong already
published primary and cross-row callback drift. Two actual POSIX
readable-but-not-writable primaries (earlier and retained) refuse
publication/retirement with exact already accepted sibling intact,
then replay correctly after permissions are restored. Earlier
all-missing cases (7 halted, 22 controls) and 9 existing recovery
suites remain green.

Independent native source comparator
`java/tools/reference/rescue_mixed_level_primary_backup.calx` (Calx
0a957126/verified ff3db0fa) takes those actual six encoded Java
saver source bodies, uses real `Journal.open/add/close`, and runs
actual `recover` for all four mixed arrangements plus two genuine
protected-primary write failures and resumed recovery: 18 per-key
dispositions, 12 replacements and 6 retained. Native independently
emitted the 2,011-byte journal SHA-256
`59af1c45a530755a8c874c1b1559c34f589bc553380873b6201484926bf8130b`.
The independent native journal itself was then replayed through
the actual Java private/cold owner across all four cases, one
halted post-UUID replacement JVM and both real protected-primary
failures/restarts. All six native frames match the supplied exact
stock saver bodies. Evidence: `evidence/native-mixed-level-primary-backup.tsv`
(SHA-256 `f7872a0e45e5832adc5fd3ff7f56515a949f813e3b524ef309737c820ce82439`).
To reproduce, run the test with `--mixed-export <new-path>`, run
the native comparator with that path, then run the test with
`--mixed-native <same-path>` in the same compiled Java context.
This is a concrete ordinary local mixed metadata owner and a
failed-sync reissue, not arbitrary native rollback or full
#1751/#1795/official-client/server parity.
