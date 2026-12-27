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
