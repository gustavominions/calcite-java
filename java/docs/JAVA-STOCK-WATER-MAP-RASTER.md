# Native fluid depth and water brightness in bounded stock map drawing

Calx `MapData.update` in `src/world/maps.calx` first picks the
visible map-color surface. When this block contains a fluid above
the minimum height, the native code starts at y−1 and reads downward,
counting even the terminal nonfluid below-block. It decrements the
solid cursor **before** its minimum-height test, and a continuing
below-fluid can be any fluid, not just the selected fluid. The
visible sample height remains its original y. When the visible
state is not sturdy on UP with FULL support, the native
`legacy_block` maps its fluid to an ordinary water/lava block; a
sturdy waterlogged state retains its own map color.
The stock water/lava state-level clamp in
`src/worldgen/facts.calx` does not change those states' map color.

This branch is now ported using the existing verified
`StockFluidFacts` already bound by `LiveSimulationHooks`, including
exact fluid IDs and FULL support flags. The sampler also checks
their agreement with the pinned per-state fluid flag. All sixteen
map-color values of each stock water/lava liquid's levels must be
equal before using that legacy color. No absent facts, unknown fluid
ID, custom state, guessed dynamic support or other fluid model is
accepted. The dry-only sample remains available with no loaded fluid
facts. The original native dx/dz sample loop accumulates the fluid
depth across the pixel and divides by the sample area as an integer,
independent of which color won the sample. A chosen water color uses
the exact f64 depth and image parity thresholds: high below .5,
low above .9, normal in between. Other chosen colors retain the
ordinary height shading.

The actual player inventory callback now calls the existing level's
stock map sample, which uses its bound exact facts when available.
It still accesses only current published FULL holders and retains the
same staged native scan, no new terrain requests, matching stock
dimension, map-only CAS, dirty rectangles and existing receivers.
A wrong/missing holder or unsupported sample aborts the staged turn;
there is no arbitrary world access or inferred fluid authority.
This slice does not add generic chunk-load/resume, drawings with
saved banner/guest/frame indexes, or custom fluid/realm handling.

`StockWaterMapRasterOwnerTest` accepts a local
`CALCITE_TEST_FEATURE_FACTS` file (or first command-line argument).
It uses the existing SHA-verified stock export
`7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4`,
checks all 37,840 pinned fluid flags, all 32 water/lava levels,
sturdy versus nonsturdy waterlogging, a mixed sample's truncated
average fluid depth, mixed fluid descent, the exact minimum-height
edge, and water shading threshold values (including the source f64
7*.1+.2 > .9 rounding). Two physical Anvil water columns at native
pixel origins with depths seven and two produce the exact low/high
2x2 pixel patch to two existing inventory holders. A no-facts dry
sample refuses the same wet terrain. Actual saved bytes remain
unchanged until the map-only checkpoint, and exact cold rescue
restores the resulting raster. Expected primitive values and packed
pixel patches follow the native source and verified stock facts;
this is not a fresh full Calx world replay.
