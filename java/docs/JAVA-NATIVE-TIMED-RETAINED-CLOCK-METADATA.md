# native timed written-past: already published clock-level and saved clock bank

CAL-3247 / #1838 at native 0a957126. Native ordinary
`storage.rescue.older_than_world` compares nonempty current file
modified milliseconds strictly greater than the timed mark's
modified milliseconds. The actual stock clock saver stages level
backup, level primary and changed clock bank, journals the level
and bank and publishes the metadata before its saved data.

This narrow recovery admits only a complete marked ordinary
saver in which every batch is the real level.dat and
data/minecraft/world_clocks.dat pair. No differing level
publication is permitted: the actual readable existing current
level.dat must be byte-for-byte the latest journal level image,
with strictly later timed-mark mtime on the initial selection.
On resume that exact original selection and immutable raw image
remain mandatory. The level is canonical current-format
DataVersion/Data metadata with exact LongTag Time and LastPlayed.
All other named root and Data fields must remain unchanged
between level records and the exact prior level backup; no
promotion, difficulty, game rules, spawn, pack, version, provider
or general level changes are admitted.

The existing level.dat_old is a distinct untouched witness, never
a journal target. Its exact raw SHA-256 must be the immediately
prior level record (or the actual journal header's known prior
level hash for one complete pair), its immutable level data
must agree, and it must remain that body before clock publication
and through retirement. The same retained level primary is checked
again immediately before the sole differing file is published,
including after the before-image callback, and after publication.
No backup replacement is made. The existing marked exact same-body
durable re-sync of the retained level is retained; it cannot
publish a different primary or rotate the backup.

Native `world.clocks.saved_id` and `Clocks.pack` write the
canonical bank of two stock clocks (minecraft:overworld and
minecraft:the_end) as a current GZIP DataVersion/data compound.
Each has exact long total_ticks, optional finite nonzero float
fraction in (0,1), optional finite positive nondefault float
rate, or optional byte 1 paused; no aliases, unknown/extra fields,
partial numeric coercions, missing clocks or noncanonical
defaults. The exact stock load/pack round trip is required.
Only a differing canonical bank may be recovered, with the
native earlier/equal/later physical mtime selection. No clock
advancement, new clock or override admission is made by recovery.

The existing timed-past.bin gains an independently checksummed,
sorted clock-metadata witness for all three exact raw files:
level.dat, world_clocks.dat, and read-only level.dat_old. The
earlier witness formats remain unchanged when absent. The original
level identity header, exclusive lease, mark, current original or
exact latest journal body, retained original and exact kept
before-image rules still apply. No -all metadata, missing/damaged
primary fallback, mixed journals or other metadata families
are admitted here.

The actual StockClockSave produces two physical paired checkpoints
with changed totals, rates, fractional and pause state, exact
journal order and exact immediately preceding backup body; also
one real journal pair following a previously completed canonical
save (header prior proof). The fixture captures the native-shaped
cut after newest level/backup publication and before its clock
write. Earlier/equal/later real clock mtimes verify private and
cold stock owner state, exact retained level and backup bytes, and
unchanged physical backup mtime in-place, unrelated generation
settings, gamerules, world border and region. Actual interruption
after the sole differing clock publication, completed publication
with earlier bank resurfacing at later mtime, and exact raw
journal/kept/witness reopens pass. Thirty-four malformed, level
earlier/equal/foreign, missing/damaged level/backup, mixed or
mutated paired records, unsupported bank, global/provider scope,
unknown-current, changed/lost kept, backup-as-target and
level/backup drift at the last before-image callback refuse
without changing the differing clock or retiring the journal.
This is a source-derived physical Java proof, not native binary
or power-loss proof.
