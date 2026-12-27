# Bounded native dry map drawing from actual inventory holders

This slice connects the previous dry-terrain sample to the ordinary
inventory MapData owner. For an unlocked canonical Overworld map
without a banner/frame/guest index or named stack decoration, and
without any observed physical frame using that map, the actual
prepared player uses their existing current stock non-ceiling level.
No terrain capability is available in other realms, on custom world
data, to detached ordinary map handlers, or from user-supplied map
coordinates. The level callback reads only its already-published FULL
stock holder. It never loads, generates, pins or takes a ticket for
a missing column. Other map shapes continue to use the existing
no-drawing proof and permanent owner refusal for unproved drawing.

`StockDryMapRaster` ports the dry non-ceiling scan of native
`MapData.update` (`src/world/maps.calx`), using the same image
position division, radius, per-holder step (same-level clipped turns
advance it), selected column parity, previous height and row -1,
distance/edge dithering and consecutive-column continuation. Matching
dimension is required; coordinate arithmetic outside the verified
native integer interval is refused. Every candidate sample, even
one outside the write radius, must be a proved dry sample. The entire
turn is staged on a private raster copy (only allocated on the first
change), so finding a missing, wet, custom or unsupported sample
does not publish any of its partial changes. This is deliberately
not native's missing-chunk load/resume path. On an unsupported turn
the existing owner-wide refusal prevents later stale packet delivery.

The exclusive map store validates the canonical current-version
cached physical before-image and publishes only the raster change
through the existing map-family CAS and journalled checkpoint. The
lock flag, dimension, center, scale, tracking flags and absence of
marker indexes must remain exact. Each actual holding gets its own
merged dirty rectangle, initially the whole raster, and successful
sends clear only that holder's rectangle; rejected sends retain the
exact pending pixels. Decoration cadence and receiver membership are
unchanged. New holdings get the latest full raster, not a cached
pre-drawing image.

`StockDryMapRasterOwnerTest` uses a physical Anvil world and two
actual ordinary map carriers (selected and unselected slot). Three
clipped drawing turns advance the step. The step-14 edge scan at
scale 4 changes exactly two pixels: the first makes the next column
consecutive, and odd-edge dithering determines the writes. Both
existing holders receive the expected 2x2 patch, including retry
after one rejects its packet. The map file is unmodified before the
actual checkpoint and the exact final image is recovered cold from
the journal. A different map requesting an unheld sample is refused;
an actual wet block in the final consecutive column makes another
map's staged turn fail *after* its first valid change would have
occurred, with neither pixel committed. No new terrain demand is
added. These are native source-derived raster/delta expectations
over real held Java terrain, not a new full Calx world replay.
Other scales use the previously verified same dry pixel sampler.
Water/ceiling/guest/banner drawing, native synchronous chunk
acquisition, replay, official clients, and general map/server
parity remain unclaimed.
