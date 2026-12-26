# Scoped LOCK: combined saved banners and frame icon lifetime

Native map loading builds separate banner and frame indexes and
an ordered live decoration map. Native `locked_copy` copies the
banner index and the live decorations, but not the frame index.
Packing the resulting map iterates the copied banner HashMap
(including resize order). A true cold reopen loads that banner
list only; the old saved frame icons have vanished. Ordinary
holder rejoin is not a world restart and retains those icons.

The actual cartography result owner can now combine multiple
canonical saved literal banner rows with the already proven
saved frame-icon copy. Its existing separate strict projections
and actual allocation path retain source live order and native
durable banner index order. The existing 256-row total display
bound remains enforced: duplicates, numeric-normalized banner
positions/dyes and rich banner text remain refused for this
combination. The saved frame rows retain their earlier strict
bounded numeric projection. The source must still carry unchanged
saved-only decoration state, stock dimension, no guest marks, no
unproved raster draw or physical frame observation. Copied frame
icons carry no physical entity or recipient authority, and still
deny actual fixed-frame admission until the cold world reopen.
Generic copy and frame/recipient/authentication gates are unchanged.

Actual FULL Anvil table and player/map/index owner tests combine
3, 13 and 249 reverse-order literal banners with seven numeric
saved frame rows (six native icons after replacement). The
source files remain immutable. A full inventory retains exactly
one made map and subsequent insertion consumes the inputs once.
The exact packed banner list preserves all raw names in native
order; live and ordinary rejoined packets retain all six frame
icons, while cold player/map publication removes them. The
nontracking 249+7 case exercises the combined 256-row bound,
and 257 rows, rich, duplicate, numeric-banner and observed
physical/nested frame or dynamic sources still refuse without
allocation.

The native `stock_cartography_combined_saved_decoration_lock_fixture.calx`
uses physical file-form NBT, native menu and retained-result
semantics, map read/locked copy/pack/cold read and native packet
writers. Its stdout equals Java `--native-combined-decoration-lock`:
27 observations, 327,471 bytes, SHA-256
`1224d6ed5ca41852f8c894719ae3c99a493f491a84c672e32f5fae2b14862ef4`.
