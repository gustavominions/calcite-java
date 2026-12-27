# Native timed written-past recovery: one stock terrain and player cut

CAL-3247 / #1838, native 0a957126. The source
`storage.rescue.older_than_world` visits record keys in source order. Its
terrain decision is the signed slot timestamp >= the mark's filename
second, with readable saved data. For an ordinary file it is the
nonempty current file's actual modified milliseconds > the mark file's
actual modified milliseconds. These are different thresholds for one
journal, not alternative global recovery modes.

The stock Java recovery now admits both earlier independently supported
families in one complete ordinary saver: canonical UUID player primary
files and current readable inline Anvil terrain. It validates every
record and exact current level identity before any change. Empty/missing
primaries or slots, external/oversized terrain, providers, other file
classes, multiple logs/marks and mark-all metadata still refuse.

The format-2 attempt persists the one ordered older selection.
`timed-past.bin` preserves the original homogeneous sidecar formats, but
mixed cuts add a separate canonical sorted and checksummed terrain
section. Each targeted compressed raw Anvil record has a SHA-256 witness
as well as each original player's raw file. Both sections remain bound
to the initial timed mark and attempt digest. Private copies reuse the
original source decision and byte witnesses. On cold resume, a retained
record must be the original; a changed one can only be original or its
exact journal payload. A slot already different from the original must
have its matching kept region before-image. Existing archived targets
must agree with the initial witnesses, never be replaced with newer
current data. Stock provider and ordinary physical-file checks precede
reads and writes. Exact write-back and durable archive remain the
established stock recovery owners.

The physical disposable Java test interleaves 3 UUID player records and
4 inline terrain records: two player replacements (earlier/equal), two
terrain replacements (earlier/signed-negative), one later player and
two equal/later terrain records retained. All 7 original byte witnesses
and the interleaved older order match the source thresholds. Preview,
private copy, cold recovery, complete first apply with newer timestamp
but resurfaced earlier original bytes, and interruption after actual
player publication before first terrain write all succeed with exact
original archived player files, whole region, journal and witness.
Seven mixed integrity controls refuse: unknown changed/retained terrain,
missing/altered before-image, unknown post-publication terrain even
with the original kept image, altered witness, newly pinned dimension.
Earlier homogeneous player/terrain and all-past behaviors remain.
This is a source-derived physical Java test, not a native binary run or
real power-loss claim. Mixed journal origin, generic files, level
identity changes, provider storage and broader rollback remain unported.

Follow-up: [stock command storage](JAVA-NATIVE-TIMED-COMMAND-STORAGE.md) also admits its canonical current namespace file; other generic saved-data types remain outside this scope.
