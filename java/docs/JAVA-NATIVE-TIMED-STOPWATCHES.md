# Native timed written-past recovery: stock stopwatches

Source CAL-3247 / #1838 at native 0a957126:
`storage.rescue.older_than_world` compares a nonempty actual ordinary
file's modified milliseconds strictly greater than the timed marker's
own modified milliseconds. `world.stopwatches.pack` writes
`data/minecraft/stopwatches.dat` as the saved-data stopwatches map,
with canonical Identifier keys and elapsed i64 milliseconds. The
native network saver uses `Save.Data(stopwatches_id(), ...pack(...))`.

The actual Java stopwatch owner already seals that map via its
monotonic handoff and checkpoint. Timed cold recovery now admits
only its exact current stock GZIP envelope: DataVersion/data,
data.stopwatches compound, canonical IDs and LongTag values. An
empty canonical map is a valid nonempty saved file. Alias inputs,
numeric-but-non-Long values, invalid IDs, partial/malformed input,
generic paths, missing or empty files and mark-all saved metadata
remain refused in this narrow recovery slice. No live stopwatch
clock, owner, generic loader or replay behavior changes.

The timed source decision and exact original SHA-256 are persisted
with the existing marker-bound `timed-past.bin`, adding a canonical
sorted stopwatches checksum and stopwatch row. Earlier admitted
file and terrain sidecars are unchanged when absent. Both pending
and current files validate, the retained bytes must match the
original and a replaced current file may only be its original or
exact intended journal image. If it already changed it needs the
original synced before-image. Private copy uses the same initial
decision, the world lease and exact level identity remain, and the
journal is archived only after the existing staged durable read-back
owner succeeds. A new process's stopwatch reads do not add stopped
time or rewrite recovered bytes.

The disposable JDK21 tests create two actual monotonic stopwatch
checkpoints per fixture via the real owner and the actual journal
after-images: race/lap at 250 ms first; race at 500 ms and lap
removed on the second. Earlier/equal/later actual file mtimes
98,000 / 99,000 / 100,000 ms against marker mtime 99,000 cover the
strict threshold. Removing the last watch also yields a nonempty
valid empty-map file. All private copies and actual cold owner
reads agree. Complete first apply with earlier bytes resurfacing
at a later mtime resumes from its immutable selection. A mixed
command-storage and stopwatch saver is interrupted after actual
command publication but before stopwatch replacement, then cold
resumed with exact original files/journal/witness. Fourteen
malformed, generic, unknown original/retained/after-apply, missing
or changed archive and witness controls refuse. Source-derived
physical Java test, not a native binary or power-loss experiment.
Other generic saved data and multiple journal origins remain out.

Follow-up: [bounded scalar scoreboard](JAVA-NATIVE-TIMED-SCALAR-SCOREBOARD.md) shares the guarded one-saver timed file selection and original-byte witnesses. Teams/rich content and unrelated saved data remain out.
