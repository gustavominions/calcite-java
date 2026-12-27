# Native stock Nether ceiling map raster

Calx `MapData.update` in `src/world/maps.calx` halves the normal
map radius for a ceiling level. Each aligned global block origin
still needs a loaded chunk. The ceiling branch then ignores its
actual terrain blocks and computes the wrapping signed 32-bit noise,
`n = ax + az * 231871; n = n * n * 31287121 + n * 11`. Bit 20
selects the default dirt or stone map color (their counts are 10 or
100, so the only chosen color wins). Height is exactly 100. The same
predecessor shading, radius/dither, column step and consecutive
logic determine which pixels are written.

The existing real map drawing transaction now admits the actual
current stock Nether realm with its verified Nether dimension type
and ceiling flag, and the same canonical unlocked no-marker map
shape. The production player must be in that dimension, with no
custom world data. The read callback passes only a matching current
published FULL holder; it never reads terrain blocks, requests a
ticket, loads a missing chunk, or infers a ceiling from an unrelated
realm. The pure ceiling pixel color uses global coordinates and
native wrapping arithmetic; actual fluid/visible terrain states do
not change the result. Coordinate alignment, stock state registry,
the existing staged scan, map-only CAS, dirty rectangles, receiver
set and unsupported-turn refusal are preserved. No custom ceiling
type, banner/frame drawing, arbitrary dimension, or acquisition of
missing terrain is admitted.

`StockCeilingMapRasterOwnerTest` verifies 320 wrapped global origin
samples over five scales, including signed extreme coordinates,
and exact half-radius corner candidate order (eight reads and two
different changed dirt/stone pixels). A real physical stock Nether
Anvil world and current FULL owner is used by two actual inventory
map carriers. A live water block changes the dry sample admission
but not the actual Nether ceiling result. The selected holder's
step-14 consecutive column produces the expected 2x2 dirty patch for
both holders, without altering the file until the real checkpoint.
A map whose required FULL sample is absent is refused without a
terrain request or mutation. Physical checkpoint and cold journal
rescue restore the exact new bytes and leave the refused map's file
unchanged. The expected noise/scan/patch values derive from native
source, not a new complete Calx server replay.
