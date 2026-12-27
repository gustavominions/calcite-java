# native timed written-past: mixed oversized terrain and ordinary UUID primaries

CAL-3247 / CAL-3267 (#1838), native 0a957126. A separate
one-complete-ordinary-saver slice admits existing canonical
`players/data/<uuid>.dat` primaries with the bounded inline
stock newest-oversized terrain history. The existing current
GZIP DataVersion, exact destination UUID, readable nonempty
primary and raw original/intended/before-image fences apply.
It does not read old backup as authority or create a primary.
A command-storage file cannot be mixed with UUID primaries
in this oversized slice; no progress JSON, stats, additional
saved-data class, provider, unknown path, missing/external
terrain or oversized-only record. No live player admission,
login/rejoin, authentication or permission changes.

Native ordinary file mtime > marker milliseconds decides
the initial player retained selection, while the existing
signed slot timestamp >= marker seconds and LastUpdate
comparison decide terrain fallback and newest omission.
The original retained order, exact player and terrain SHA
sections and distinct oversized-newer subset remain fixed
through interruption. A later timestamp after a prior recovery
does not prove that the old file/body or unreadable newest
chunk was saved. Existing player's previous .dat_old files
are not targets and remain byte/time identical.

Before each differing player publication, after its before-image
hook, all pending files must have their exact prepared raw
before-image, retained files their exact original, already
published files their exact selected after-image, and all
terrain must still have its prepared raw slot digest, stock
pins and retained oversized header classification. Shared
links are refused. After each region hook, all selected file
bodies and all pins plus the pending region's retained
oversized header classification are checked. Final exact
file/terrain bytes, pins and retained header checks before
and after durable retirement preserve the bounded attempt.
Any inconsistent callback/partial cut leaves the original
journal and witnesses retained. These cross-fences strengthen
the preceding isolated and command-mixed oversized slices
without changing their source selection or witness formats.

The physical JDK21 fixture creates three existing synthetic
UUID primary/backup pairs and an unrelated existing player,
then holds the exclusive session.lock. Actual
PlayerSaveFiles.captureCheckpoint, prepareCheckpoint and
publishCheckpoint call the production
StockWorldRescue.playerCheckpoint(id,bytes,null,null,tick)
before first physical rename, exactly the ordinary serialized
storage chain without a client session. Two actual checkpoints
per player keep the exact real previous primary in .dat_old.
The same ordinary StockWorldRescue writer and Anvil storage
components preflight and publish five real readable terrain
records. Eleven actual complete saver frames and exact
physical source receipts exist before one valid
native-format frame adds four inflated-quota fixtures
(33,600,000-byte valid trailing arrays in inline compressed
current stock compounds). The actual earlier journal prefix
remains byte-exact; no live oversized producer is admitted.

Three simultaneous earlier/equal/later ordinary primary
mtimes, two real MCA regions, one suppressed header-newer
slot, one LastUpdate-retained omission, two fallback-restored
slots and one ordinary sibling prove exact copy/cold bodies,
eight original raw witness rows, original primary/MCA
before-images, complete original journal, untouched backups
(other player and level/neighbor too). Five killed JVMs
model actual first player publication before second, all
players before terrain, first MCA before second, journal moved
before archive, and resurfaced exact original primary/slot
under later times. Twenty-one strict controls cover
UUID/primary/schema/path and mixed-scope refusals,
pending/retained/already-published file drift, terrain raw or
retained header/pin drift in first player hook, later region
and final file callback drift, unknown or damaged kept/current
bodies and corrupt witness. This is source-derived physical
Java evidence only, not native runtime or power-loss testing
and not a full #1838 or player-session parity claim.
