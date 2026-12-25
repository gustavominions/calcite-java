# Preserved contents in the stock saved-map owner

The world-wide cache used by the existing crafting result owner now retains the
loaded raster (the immutable 16,384 bytes), its ordinary saved banner/frame
rows, and an opaque saved marks tag where one exists. It no longer retains only
the scale. The same cached snapshot supplies the recipe's scale lookup. A list
or array of numeric colors is narrowed to bytes; valid wrong-length colors
become a blank raster; a missing or nonnumeric raster gives no map. Scale uses
the native byte narrowing and clamp, and flags use native numeric truth. This
does not modify the source file, activate marks, or add custom map admission.

Scaling still creates a new blank raster, no markers, and an unlocked map.
For an owner-provided successful locked result, copy its actual stock color
raster and canonical saved banners, preserving dimension, center, scale,
tracking and unlimited tracking. Native locked_copy does not copy the saved
frame index. Unresolved rich banners or a saved guest marks tag disable this
new copy route rather than admitting ambiguous content. The existing map-index
and map publication writes both images in one rescue-journal family, exactly as
the existing scale route does; a result does not receive a fresh ID until both
have been written. The current crafting path still only constructs extending
recipes; no cartography GUI, live map drawing, carried-by/player/frame updater,
dynamic decoration list or network tracking is implemented here.

Calx source 0a957126 provides the independent fixture
java/tools/reference/stock_map_contents_fixture.calx. It calls MapData.read,
locked_copy, scaled and pack. Four raster shapes × four scale shapes, three
saved content projections, 49,152 individual pixels (in three complete
rasters) and metadata/marker presence are identical to Java's table.
The exact TSV SHA-256 is
`7eb007a54e4072b3dab7534e13e4bcb959b932a2d649e0ff542ea3b422fa2e03`.
Copy the fixture to src/rig/port_stock_map_contents.calx in the matching native
tree; compare stdout against calcite.world.StockMapContentsOwnerTest
--native-table. Saved banner fields and frame omission are asserted in the
physical owner test separately.

StockMapContentsOwnerTest creates a real saved world with arbitrary colors,
banner and frame, checks the shared owner and read-only snapshot, allocates the
new ordinary locked result, verifies two exact journal payloads, restores the
old index and removes the newly allocated map in a disposable test world, and
checks exact cold recovery. A subsequent scale result is blank, the original
source bytes are unchanged, and an opaque plugin mark is retained but cannot
produce a new locked result. StockMapFamilyRecoveryTest and
WorldStockInventoryCodecTest also pass. No speed claim or full #1791 parity.
