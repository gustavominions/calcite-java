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


## Actual ordinary 3×3 map-extending result

The stock crafting-table owner already matched the pinned map-extending
recipe, but the result preview carried the wire-only
`minecraft:map_post_processing` and normal stock inventory codecs
refused it. A scoped outbound **result slot zero** codec now validates
the persistent components with the unchanged ordinary stock view,
requires a filled-map stack of count one, a valid map ID and exactly
one SCALE transient, then emits the native preview bytes. It is used
only for this real crafting table's result slot (including full menu
resync). The read side remains the ordinary codec, so the transient
cannot enter inventory or creative input. Only the actual current
result's prediction hash omits this transient in the same way native
component hashes omit it. Ordinary slot, persistent and creative
codecs are not widened.

The real existing result postprocessor allocates the scaled map.
The crafting-table owner records a derived explorer target tuple only
when the source in its actual center grid cell matches the proven
source map and target exactly. The pending receipt is committed only
after the existing `PlayerCrafting.take` has actually published the
new result into the player's inventory or cursor. A newly manufactured
or modified marker cannot obtain provenance via this recipe. An
unproductive full destination does not allocate an ID. The result
THROW route explicitly resynchronizes/refuses rather than allocating
an ID before an independently fallible physical drop. A separate
transactional throw/overflow implementation is still required.

`StockExplorerMapScaleOwnerTest` loads the pinned 26.4.1 server
resources and registry, physical player/map index and source files,
then drives nine ordinary incoming crafting table SWAP clicks,
an exact result prediction, blocked THROW and full-inventory presses,
and a successful QUICK_MOVE. It verifies source map 3 unchanged,
the fresh map 4 written at scale 1 and center (64,64) with a blank
raster, the transient absent from the real result, and its previously
proven target available to the existing passive map carrier. A
changed unproven target on another source can complete its normal
recipe but cannot issue map data for its new ID. The map store is
opened cold to verify the created save. No external authority,
arbitrary marker coordinates or extra recipient are granted.

`stock_explorer_map_scale_fixture.calx` invokes actual Calx
`world.crafting.result`, `map_post_processed`, the original
`Streams` stack writer, component hashes, and scaled map
`tick_carried_by`/`update_for` and packet writer. It uses the pinned
recipe declaration and resolved `extendable_maps` stock tag (filled
map only). Exact Java/native table: preview stack body, two numeric
component hashes, created stack body, and full scaled-map raster/
marker packet; 33,152 bytes, SHA-256
`85629aa3102f28d283ee660a10e6ea8b81055d6bc17db02c5e75a67cbb01f3de`.
Run the native fixture as `src/rig/port_explorer_map_scale.calx`
and compare stdout to `StockExplorerMapScaleOwnerTest` with the
pinned jar and registry plus `--native-table`.

This is the existing ordinary 3×3 map-extending recipe, not the
cartography station GUI, exploration loot generator, map drawing,
or all unlocked map behavior. No full #1791/#1793 parity claim.
