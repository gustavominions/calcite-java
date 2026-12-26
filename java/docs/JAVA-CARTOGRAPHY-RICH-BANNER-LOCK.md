# Saved-only cartography LOCK: passive rich banner labels

The native `MapData.locked_copy` keeps saved banner rows, raw banner
names, raster and current decoration order. Network decoration names
are parsed into canonical component NBT when sent. Its durable
`MapData.pack` also iterates the banner index in native JavaHashMap
bucket order, so blindly accepting an arbitrary rich row order could
give a different order after the physical map is loaded again.

The stock cartography LOCK owner now also admits passive rich labels
on its existing saved-only banner source. This uses the same bounded
source-proved static label projection as the ordinary saved map
carrier, but preserves the actual raw label tag in the copied map
file. The existing canonical dye and unique-position rules remain.
For rich copies only, the additional bound is at most seven rows with
strictly increasing distinct initial JavaHashMap buckets, avoiding a
collision, resize or changed native packed row order. Other rich row
orders remain unsupported. The existing literal-only copy route is
unchanged. No dynamic labels, guest marks, frame index, previously
changed runtime markers or unproved live raster is admitted.

`StockCartographyTrackingLockOwnerTest` retains its prior literal
witness. The rich fixture uses actual physical player and map files
and a FULL Anvil cartography table for a fresh tracking source, an
already observed passive tracking source and a nontracking source.
All use three canonical distinct-bucket banners containing Unicode,
RGB, explicit style booleans, nested siblings and component lists.
The ordinary result take creates only map 4 from map 3, preserving
the raw three rows, raster and tracking flag, with the native sound
and existing actual inserted explorer-target receipt. Its ordinary
holder receives the actual map packet, and a cold reopen of the
physical map and player files yields the same body. Interactive,
oversized, unordered/colliding rich rows and a source with a changed
runtime projection are refused before consuming inputs or allocating
a map. Existing physical frame denial remains unchanged.

The native fixture `stock_cartography_rich_banner_lock_fixture.calx`
uses real `Menu.click`, `MapData.read`, `locked_copy`, `pack`,
`decoration_name` and ordinary map update writers. It asserts exact
native raw banner-list equality and order in the packed locked map,
then freshly reads that native packed map and emits its own holder
packet. Compare with the Java test's `--native-rich` stdout:
21 lines, 200,532 bytes, SHA-256
`57e57436cf52d90567c5d09b3bc54da422199cbc34882012c8c54242e30670f7`.
This is a bounded actual saved-only rich banner LOCK, not arbitrary
banner mutation, live map drawing, guest marks or full map parity.
