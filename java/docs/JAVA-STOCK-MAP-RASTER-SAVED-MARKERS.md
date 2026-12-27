# Existing saved markers alongside a real map raster transaction

Native `MapData.update` does not modify the frame position index in
either terrain branch. In a ceiling dimension it also explicitly
skips `check_banners`. When the raster becomes dirty, however,
`MapData.pack` still enumerates the independently keyed frame and
banner position indexes in native order. These durable indexes are
not the live decoration list: the latter retains its own input and
entity-key ordering until a later cold read.

The bounded inventory raster owner now permits the previously
proved canonical saved frame index in a matching stock Overworld
or End (no banners), and canonical saved banner/frame indexes
together in the matching actual stock Nether ceiling. All existing
canonical field, passive label, duplicate-last-value, row-bound
and list-only native hash proof gates remain. The map-only raster
CAS accepts the exact native packed marker values and order as
well as the changed raster; arbitrary marker insertion, removal,
label or position changes cannot use that gate. Updating the raster
does not rebuild the held live markers. The actual physical-frame
observation gate is unchanged: a map referenced by an observed
physical frame still cannot use this raster drawing slice. No
world banner reads, mutable banner interaction, new readers or
frame/recipient authority are added.

`StockMapRasterSavedMarkersOwnerTest` opens real stock Nether
ceiling and End non-ceiling Anvil worlds. Their saved maps contain
duplicate canonical frame anchors with two different entity keys;
the ceiling map additionally has duplicate canonical banner
positions and passive names. Two actual inventory map holders
receive the native full and dirty 2x2 raster patches. One receives
both dirty pixels and the exact still-live marker sequence in
the same packet. An actual later holder receives the latest full
raster rather than the pre-drawing initial image. The map-only CAS
packs the independent marker indexes with their correct last
values/order; exact cold rescue restores the raster and indexes.
The cold inventory holder sees that packed marker order, without
the earlier orphaned frame decoration. An actual later physical
frame discovery while the map is being drawn remains refused and
does not update either terrain/map/sidecar through this slice.
All expected raster and decoration values are source-derived over
physical held Java terrain, not a new complete native Calx replay.
