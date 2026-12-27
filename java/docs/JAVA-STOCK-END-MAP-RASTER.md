# Stock End raster and independent drawing holders

The ordinary non-ceiling branch of native `MapData.update` is not
Overworld-only. A canonical standard End dimension uses the same
stock surface/height, map colors, optional exactly-bound liquid
facts, radius, image parity and dirty-pixel scan. The actual prepared
inventory callback now additionally admits the current
`minecraft:the_end` level only when its proven dimension type is
also stock End and the ceiling flag is false. It keeps the existing
ordinary unlocked map/no-marker/no-guest/no-physical-frame gate,
world-data gate, and only reads current published FULL holders.
There is no custom realm, loading, marker/drawing authority or
receiver expansion.

`StockEndMapRasterOwnerTest` opens a real physical End Anvil realm
with twenty-five FULL end-stone columns. Two actual selected-map
carriers draw the **same** saved map. One starts drawing immediately;
the other keeps that map in an ordinary unselected slot for three
turns before selecting it, preserving its own native holding step.
Their different corner poses produce five changed pixels with
native consecutive/radius/dither semantics. The first holder's
step-14 two-pixel update is rejected by the second holder's sink.
The second holder draws its own two pixels on its step 12 before
retrying; its pending rectangle merges into the exact 4x2 patch
rather than a stale byte retry. The first holder receives only that
other holder's delta during its next inventory turn. A subsequent
one-pixel turn is delivered to both in their own cadence. All exact
raster and patch values, unchanged physical file before checkpoint,
no new terrain demand, and cold journal rescue are verified. This
is an actual held Java map/terrain owner with source-derived native
scan expectations, not a new complete native server run.
