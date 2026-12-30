# ocean ruin drowned markers

Stock `underwater_ruin` DATA markers use the pinned native
`template_piece → spawn_mob_from → spawn_mob` detached path. A freshly
placed drowned has two distinct random streams: the region finalizes the
mob and its equipment, and its position/type/ordinal-seeded body owns
its UUID and zombie attribute bonuses. The old generic fallback used a
different private stream for finalization, serialized an unrelated full
attribute list and left the shared region stream behind.

The marker now emits native ordinary body tags, both base and permanent
attribute instances, persistence, zero fresh fire, and actual hand/drop
chance rows. A baby acquires a speed instance, but the transient baby
modifier is not in its NBT. Its nearby-chicken attempt consumes one draw
and finds no existing mount in the detached native maker; the alternative
new-chicken attempt takes a second draw. A positive new chicken or
zombie-nautilus branch is refused before publishing a fake unmounted
body. This is not a live mob admission, mount implementation, or a
change to other template entities. Equipment rows are passive generated
stock data, not new player inputs.

## reference

At Calx `0a957126`, `java/tools/native_stock_ruin_drowned.calx` loads the
real 26.4.1 templates, calls native template placement on ten complete
warm, large warm, and layered cold ruin starts, and records every
intersecting column. The two true mounted columns explicitly name a
chicken and a zombie nautilus. The other 26 columns have 28 piece
placements, 688128 central block-state comparisons, all scheduled ticks
and postprocessing marks, both RNG tails, block entity rows, and 12
ordinary drowned including two babies, a fishing rod, an unmounted
trident, and a guaranteed-drop shell. Each accepted column is written
as FULL terrain to a real Anvil region and decoded cold; all eight
occupied entity sidecars are written and likewise verified separately.
Native NBT compound order is canonicalized only in the comparison;
all actual list order, scalar types and values are checked.

The native raw reference is SHA-256
`93b8539eeba32ae2766ebb1a434a134603823aef91d78a396bd19f5eda4fc6bd`.
The accepted canonical transcript is 2805848 bytes, SHA-256
`4c6d751c5bd0ad6843c62c2bc8286a09d532c0b626eaf624b2035d2e195cdc2c`.
One run of the 386112 re-read terrain bytes had SHA-256
`7320ee7467b0e9279b79af99cb54c2342de9538ed5c26f5fb9f60a05b78fb59c`.
The storage invariant is byte equality before/after reopening within each run, not a fixed ordering of unrelated compound keys across JVMs.
Run `StockRuinDrownedMarkerTest` with the stock feature facts and
verified vanilla bundle; pass the native binary transcript to compare
each native row, or omit it for the frozen corpus check.
