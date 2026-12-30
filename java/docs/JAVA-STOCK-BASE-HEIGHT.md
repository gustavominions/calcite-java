# stock structure height query

The native `StructureWorld.base_height_program` scans downward with the
shape's clamped noise volume, but returns the level bottom when no material
matches. In the End's void this is not necessarily the clamped noise bottom.
The previous Java structure query reused `getBaseColumn` and its clamped
fallback; an extended, detached stock level produced 64 wrong first-occupied
queries. Column probe semantics are unchanged.

Structure starts now call a dedicated stock height query. It walks 32-lane
bands from the top using the existing immutable seed/shape graph, the same
whole-volume boundary, exact Java binary32 interpolation and ordinary
stock aquifer material selection. It stops when a material qualifies,
without sampling and storing the entire base-column result. No approximate
density-sign proof, alternate RNG, external result, mutable cross-owner
cache, new live world admission or device execution is involved.

`java/tools/native_stock_headwater.calx` builds the native shape from the
official 26.4.1 data and calls `fill_chunk`, `base_column_program`, and
`base_height_program` at native revision `0a957126`. It emits the
pre-material stone terrain (not the later Nether/End surface material
replacement). The Java test `StockBaseHeightTest` checks 28 whole fills
across all seven stock noise presets and signed, clipped, extended and
disjoint extents: 1,232,896 states, 14,336 WG heights, 223 ordered marks,
102,400 base-column states and 1,792 actual structure-owner queries.
The 5,415,072 bytes are exact, SHA-256
`16444e3245571dda0f91071b6b71e93b4b90c9682270d855c39eec09c729250a`.
Use the native transcript as the single argument for per-field comparisons
or use the committed hash without arguments. This is not a whole-server
parity measurement. Native interval bounds skipping remains separate.
