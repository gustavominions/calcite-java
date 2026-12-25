# Fixed stock frames and comparator input

The live ticketed dimension now supplies its actual comparator's through-solid
frame input from the read-only frame projection of an activated entity Anvil
column. The level's current entity listing is checked on each lookup; a FULL
holder no longer listed or an unloaded entity column cannot supply a stale
signal. No new ticket, disk read, entity ID, RNG draw or sidecar rewrite is
performed by the query.

This slice covers canonically anchored fixed stock item frames and glow item
frames with a saved UUID, valid direction, and empty or supported saved item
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
