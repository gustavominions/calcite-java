# native timed written-past: mixed omitted terrain and retained UUID primaries

CAL-3247 / CAL-3267 (#1838), native 0a957126. Separate from
the retained command-storage scope, the exact mixed omitted
terrain cut may contain ordinary existing canonical
`players/data/<uuid>.dat` primaries only. Every such file must
be nonempty/readable current GZIP NBT, matching destination
UUID and DataVersion, exact latest real journal record and
have native modification milliseconds strictly greater than
the timed marker. No current differing player publication,
earlier/equal time, another well-formed newer raw body,
missing primary or old backup fallback. A command namespace
cannot be mixed with players here; no stats, advancements,
progress, other saved file, new path, provider or live
authentication/session/rejoin/permission changes.

The native file retained test stays distinct from the signed
terrain-slot header and LastUpdate selection. The initial
native retained order includes all already-later UUID
primaries and only legitimately retained readable terrain.
A new independently checked sorted readonly-players SHA
section binds each file's precise original FileTime instant
(eight big-endian seconds and four nanoseconds) plus raw
current data. Native retained criterion is still strict
millisecond comparison; even sub-millisecond later-than-mark
timestamp drift refuses the stricter observed witness.
Current exact latest source and persisted retain choice are
rechecked. Source raw observed copies don't confer write
authority. All previous timed sidecar families remain byte-
identical when this additional family is not present.

No retained primary is renamed, rewritten, forced or
retimestamped. No .dat_old is an observed/kept replacement
target; a foreign backup row in the attempt is refused.
Before and after every actual region publication and
after the final before-image callback, the exact current
time/body of all retained primaries is rechecked along with
the existing mixed omitted terrain raw/header, shared staged
slot, level/pin and readable original/intended/kept fences.
The actual current and observed raw evidence is checked again
before moving the original journal to the archive. Missing
observed primary copy may be recreated from the unchanged
exact current file; changed copy/current/time refuses.
The private destination preserves these specific verified
primary instants only (the original copier does not carry
attributes). Source primaries or .dat_old are never
retimestamped or treated as a fallback in this scope.

Physical JDK21 fixture under a held offline world lease uses
three synthetic existing UUID primary/backup pairs and an
unrelated player. Actual PlayerSaveFiles.captureCheckpoint,
prepareCheckpoint, publishCheckpoint and the production
StockWorldRescue.playerCheckpoint(id,bytes,null,null,tick)
journal-before-rename callback (without a player session)
write two real primary/backup cuts each. The latest real
primary remains physically saved. In the same actual saver,
four readable physical StockWorldRescue/Anvil terrain records
yield ten original durable journal frames. A subsequent
valid native-format oversized fixture frame has five current
inline compressed NBT bodies with 33,600,000-byte arrays;
the exact real journal prefix stays byte-identical and the
live oversized producer remains bounded.

Three exact latest primaries with distinct >marker
nanosecond times, two no-fallback slots (shared/separate
MCA), three oversized-with-prior slots and an ordinary
readable replacement: zero primary writes, three exact
terrain replacements, native retained/suppressed disposition
and nine exact source witnesses. Private copy and actual
cold PlayerSaveFiles reader see latest ordinary data, current
primary raw/instant/file identity unchanged in-place;
.dat_old raw/mtime/file identity retained in-place, raw
backup preserved in private copy. Other player, neighbor
and level remain raw exact. Standalone observed-only
MCA bytes/mtime/inode, shared observed raw slot/header and
every original observed/kept MCA, observed primaries and
complete oversized-containing journal exact.

Six actual stopped JVMs cover first real replacement MCA
before next, both terrain replacements before first player
observation, one observed primary copy before next, journal
moved before archive, prior restored terrain resurfaced with
later header, and a missing observed primary copy safely
reconstructed only from exact unchanged current. Twenty
controls include earlier/equal mtime, older/unknown later
or wrong UUID body, missing primary, mixed command/stats/
progress, raw/time/same-millisecond drift, wrong observed
copy, unexpected .dat_old in archive, witness change,
other retained primary drift or omitted-header change in
first region callback, second-region and final observed
player timestamp drift. Source-derived physical Java proof
only, not native runtime/power-loss proof.

CAL-3208 native literal written_past also exercises a second
entity journal, differing level replacement, and damaged/
missing terrain slots; those are not silently admitted by
these stock bounded slices. Full #1838 remains partial rather
than claiming unsupported mixed/provider/damaged recovery.
