# Fixed stock frames and comparator input

The live ticketed dimension now supplies its actual comparator's through-solid
frame input from the read-only frame projection of an activated entity Anvil
column. The level's current entity listing is checked on each lookup; a FULL
holder no longer listed or an unloaded entity column cannot supply a stale
signal. No new ticket, disk read, entity ID, RNG draw or sidecar rewrite is
performed by the query.

This slice covers same-column native-normalized fixed stock item frames and
glow item frames with a saved UUID and empty or supported saved item
stack. Empty is a present zero; a nonempty stack gives its rotation plus one.
A second frame at the same position and facing invalidates the match even if
its projection is unsupported. Other directions do not interfere. Frames with
unresolvable coordinates/facing disable the projection on that physical column.
The per-column index lives and retires with the original owner; the actual
saved rows stay untouched. This is not a mutable entity implementation:
placement/removal, general attachment survival, custom items, painting/rider
interactions, guest admission, player pairing and filled-map tracker ticks
are not implemented by this change. No speed claim.

The Calx fixture executes the **actual** Hanging and Entities.frame_output
at 0a957126, not a hand-coded expected formula. It tests 2 frame kinds ×
6 faces × 8 rotations, recording empty, filled, other-facing neighbor and
same-facing duplicate signals (384 comparisons, 96 output rows). Java's
table matches all bytes, SHA-256
`d3198a79d7cbe73f99d22aa7bcbaf812dc627647a6b154d993ed81c32138e45c`.
To rerun, put java/tools/reference/stock_fixed_frame_signals_fixture.calx
in the matching native source tree as src/rig/port_fixed_frame_signals.calx
and build with the matching compiler. Compare stdout against
calcite.runtime.LiveFixedFrameSignalsTest --native-table.

The physical owner regression drives the stock comparator and reads its actual
block entity's OutputSignal (0 → 6 → 0 → 6 → 0 → 6 across activation,
successful ticket withdrawal/relist, sidecar unload/reload); the original
sidecar digest and rows remain identical after cold reopen.


For saved stock frame loading, native `Hanging.load_onto` first floors the
body position. An int-array `block_pos` within 16 blocks (strict squared
distance <256) supersedes it, including the partial first three entries
of a longer array. Otherwise the floored body position is used. The
projection now supports this within the *same physical Anvil column*;
cross-column movement, nonfinite/clamped body positions, and other
block-position encodings remain unadmitted. Duplicate checks use the
normalized anchor, not the saved body position. The frame's actual
bounding box after recalculation is inside that anchor (including a map
frame's full-width box), so no neighboring block gets its signal.

Facing reads Codec.BYTE (integer truncation then byte wrapping, absolute
remainder six, default DOWN). Fixed and ItemRotation instead use
NumericTag.byteValue (floor+saturate a floating tag); rotation is set
using the signed remainder of eight. The projection accepts nonnegative
normalized rotations and refuses unsupported negatives. No unknown item,
nonfixed lifecycle or cross-column projection is introduced.

The second native fixture `stock_fixed_frame_load_fixture.calx` invokes
unmodified `Hanging.load_onto` and `Entities.frame_output` directly on
48 rows (two types, twelve saved encodings, empty/filled). It compares
the six facing queries at both possible anchors, alone and duplicated:
1,152 matching integer observations. The physical regression now
activates a saved frame whose stored body position differs in three
axes from its near anchor, with a fractional negative Facing tag;
the actual comparator still sees the proper six-signal at the stored
anchor and no signal at its old body cell. The same real held-column
withdraw/relist and cold sidecar-reopen test retains the exact saved
rows and digest.
