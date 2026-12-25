# Saved banner and frame decorations in locked maps

The ordinary locked map owner now consumes the actual saved stock banner and
frame rows it loaded with the raster. They are hydrated in native order
(banners, then frames), before any live holder's markers. Banner colors use
the stock DyeColor order and the stored literal name. A frame's saved integer
entity ID is just its decoration key, never a lookup of a resident entity.
Native same-key replacement retains order; range checks omit non-player
icons off the map unless unlimited, including the inclusive edge behavior.
Saved banners use yaw 180 degrees and saved frames use their saved rotation.
Hydration has no level even for Nether maps, so it does not spin their
saved icon; live holder markers retain their actual level-time rotation.

This is a bounded ordinary saved subset: canonical three-int anchor,
stock dye or default white, optional literal name, integer frame rotation
and marker ID, at most 256 saved rows and bounded literal/wire cost.
Malformed, oversized or other nonstock rows refuse this projection rather
than emitting partial or fabricated markers. No new map request, entity
lookup, guest marks, or recipient/broadcast path was added. Recipients are
still precisely the existing admitted holders; the saved file stays intact.
This does not implement placing/removing a frame, live framed_map updates,
banner interaction, unlocked raster drawing or arbitrary saved component
formats. It is not full #1791/#1793 parity.

The independent fixture java/tools/reference/stock_saved_map_decoration_fixture.calx
runs the actual native MapData.read and its tick_carried_by/update_for,
including protocol-779 map packet encoding at 0a957126. The 33 observations
cover all 16 dyes, literal Unicode names, duplicate marker keys, edges,
off-map/unlimited, saved yaw in the Nether and moving live held players.
Four initial full rasters, four marker-only packets and 25 silent outcomes
match raw Java output exactly: TSV SHA-256
`8e56016ecfc60fce4ec913f7df9a9f2b55108ff41f26cd2a4b7bc23e9eb7e061`.
Copy it to src/rig/port_saved_map_decoration.calx of the matching native tree
and compare stdout to calcite.runtime.StockSavedMapDecorationOwnerTest
--native-table.

The Java test uses a temporary physical world, actual cached map data and
stock inventory owners, refuses nonholders, invalid rows and oversize rows,
and compares all original map bytes after close. The stock static/ordinary/
Nether carrier and durable map tests remain exact. No official-client or
end-to-end transport acceptance or performance claim.
