# resident movement cell order

The existing resident fall-fluid walker, used by the stock item, orb and
mob physics owner, now reads each movement group in the order defined by
Calx 0a957126, `world/inside.calx:walk,walk_box,walk_box_plain`. For near-
stationary groups it walks z then y then x from low to high. In moving
axial groups y is outermost; z then x for a z stretch, x then z for x/y
stretches. Each moving axis is read from its travel-facing start.
The existing per-leg deduplication, shared step budget, section filter
and short-circuit upon finding water are unchanged.

The eight independently authored 2x2x2 groups cross four chunks and two
vertical sections, cover all signed axes and both stationary cases, and
fail on the old implementation. The 256 seeded-by-index corner paths
are a **Java regression digest**, not a measured native replay:
`44e7da35bbd91e534e6e2cf6616135ca4cd48191857f1567da0d2656cbd31994`.
The existing ResidentWaterFallTest also passes its 4,608 previously captured
native wet/dry comparisons and its actual stock item/orb Anvil reopen tests.

A fresh direct comparison is reproducible by building
`java/tools/reference/stock_resident_motion_order_fixture.calx` as
`src/rig/port_resident_motion_order.calx` in a disposable Calx 0a957126
checkout (matching compiler ff3db0faa, standard pinned registry assets),
running it from that checkout, and byte-comparing its output to
`ResidentMotionReadOrderTest --emit` without JVM logging. That comparison
has not been run as part of this change.

This is a prerequisite for #1829, not the full feature. Java has no
native four-slot FULL read-cache owner, no equivalent pending UNKNOWN
ticket cut for this walker, and no fast slime tick. Walking cells in
native order is not proof of identical chunk requests or tickets.
