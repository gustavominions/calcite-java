# Native dry map raster terrain prerequisite

The non-ceiling branch of Calx `MapData.update`
(`src/world/maps.calx`) reads the WORLD_SURFACE height in every
block of an aligned scale-by-scale pixel. If the surface is above
the dimension bottom, it decrements the height and reads the block,
descending through map-color-none states until a visible map color
or the bottom is reached. An empty column starts at the dimension
bottom with the default bedrock color. Native then adds the selected
height divided by pixel area in dx-outer/dz-inner order and counts
the color, retaining the first encountered color in a count tie.
Fluid depth and its legacy fluid-block conversion are a different
part of the native loop. The final non-water brightness uses the
previous height and image parity with the native thresholds.

`WorldChunk.stockDryMapPixel` now ports this ordinary dry terrain
sample for all five map scales, using the existing version-pinned
state map-color table, stock fluid facts and actual live heightmap.
Only an aligned pixel within one stock chunk is admitted (native
pixel size divides 16). The returned immutable color/height/size
sample also produces the exact signed packed shade byte given the
native predecessor height and image parity. A visible fluid or
waterlogged state, appended custom state registry and malformed
sample coordinates are explicitly refused, not guessed.

`TicketedStockLevel.stockDryMapPixel` exposes that result only on its
existing owner. `TicketedStockChunks` looks up the **currently
sendable** FULL body and its already-held lighting column: it does
not call editable/full's inhabited-time drain, request a ticket,
read storage, generate terrain, pin a column, or advance lighting.
A physical saved but unheld/demanded-only/withdrawn body returns no
sample. A future map drawing consumer must still prove the exact
matching non-ceiling dimension and the rest of the native scan cut.
This slice does not change inventory map publication, add terrain
access to peers, draw any map pixels or implement map raster
checkpoint/dirty rectangles, water/ceiling, banners during drawing,
chunk-request continuations, column scan step, radius or dithering.

`StockMapDryTerrainOwnerTest` compares five scales, signed and
averaged heights, a transparent glass descent, first-color tie and
native brightness thresholds, empty bedrock fallback, visible
water/waterlogged refusal and appended custom-state refusal. It
opens a real physical stock Anvil world and published FULL holders
at negative coordinates, performs actual held lighting-owner edits,
then observes the current height/visible block values instead of a
stale disk image. Sampling leaves region bytes and demand unchanged;
unheld, demanded-but-not-published and ticket-withdrawn samples are
refused. Expected primitive values are derived from the native
source and the already pinned color table, not a new native
whole-raster replay.
