# Stock cartography table: ordinary filled-map cloning

The existing actual block-use ingress opens its real private virtual
station when the held stock block is a cartography table. It uses the
pinned protocol-779 menu registry ID 24 and
`container.cartography_table`, three workstation slots plus the ordinary
36 inventory slots, and the existing station close/validity rules. No
plugin menu or new recipient authority is supplied.

This first cartography route accepts a known stock filled map and an
empty map. The real world saved-map owner supplies its data; absent or
unreadable map data gives no result. The result is two copies of the
same stack and map ID, including a locked map and its named exploration
target. No fresh map ID, raster copy, decoration rewrite or extra
provenance is required. The existing map receipt still verifies the
actual carried map and exact originally admitted target. Whole cursor
pickup or complete quick-move consumes one map and one empty map per
result; repeated complete transfers are supported. Native partial
quick-move is now covered separately: if exactly one of the two copies
fits, one of each input is consumed and the result refreshed. See
[JAVA-CARTOGRAPHY-PARTIAL-CLONE.md](JAVA-CARTOGRAPHY-PARTIAL-CLONE.md).
Other result actions and paper/glass-pane postprocessing were outside
this initial clone slice. No preview or creative codec is widened.

The live station sends the native registered
`ui.cartography_table.take_result` at the actual block center through
the current level's ordinary sound publication owner. It uses the
existing independent level sound seed, block sound source, includes the
actor and nearby viewers, and suppresses further sounds from that
opening within the same authoritative game tick. No recipe ID or
counterfeit crafting statistic is awarded.

The regression `StockCartographyCloneOwnerTest` opens an actual physical
FULL Anvil cartography table with the ordinary block-use packet, reads
the saved player inventory and real map files, clicks the actual
container, and compares the stock preview and four copies from a repeated
complete quick-move. A truly full destination leaves both two-copy inputs
unchanged. The actual packet sound occurs once for the two same-tick
takes. A separate whole cursor take and close returns both cursor and
unused input maps. The actual map carrier emits its ordinary locked map
data only to that existing holder. The source map and original index
bytes remain identical, no next ID is created, and the held terrain
reads back from its physical region.

The narrow fixture `stock_cartography_clone_fixture.calx` invokes the
unchanged native `Menu.click` with actual cartography kind, saved map
facts and inventory, the original stack/packet writers, and
`MapData.tick_carried_by`/`update_for`. Two native Charted effects
in the same tick produce the first level sound only (as native
`cut_sound` specifies); its bytes use the native registry and first
Stafford13 seed. The five outputs (open packet, two-copy preview,
four-copy result, exact sound body and map data packet) match the Java
table byte-for-byte, 33,285 bytes, SHA-256
`8b638e146230a5fc6bac1134702a1a1266d1f5b74ac4cdc3d13d127c093ba147`.
Build the fixture in the matching Calx source tree as
`src/rig/port_cartography_clone.calx`. Compare stdout to the Java
test with the pinned server bundle and registry export and
`--native-table`.

This proves the initial ordinary complete clone station cut, not full cartography
scale/lock, map drawing, frame tracking, exploration loot generation,
all server playability or a speed gain.
