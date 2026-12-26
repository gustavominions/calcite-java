# Ordinary unlocked maps with no drawing

The actual existing stock inventory/map carrier now publishes an unlocked
map's persisted raster and its supported marker state (with locked=false
on the packet) while it is used only in the source's no-drawing subset.

Calx 0a957126 server/network.calx inventory_tick / equipment_tick /
map_carried call MapData.update only for an unlocked map in a hand.
world/maps.calx MapData.update returns before accessing the level if the
ticking carrier's dimension differs from the map's. Accordingly:

- A direct inventory stack not in the actual selected slot, or equipment
  other than a hand, does not enter drawing.
- A selected/offhand unlocked map is eligible only with a present
  authoritative dimension different from the saved map dimension.
- Once any actual admitted holder's turn needs same-dimension drawing
  (or a hand's actual dimension is unknown), that map is refused from
  the whole shared map owner. A later passive holder cannot receive an
  old raster from before the unported drawing path.

This is an actual existing inventory recipient path, not a map request or
lookup by arbitrary client-supplied ID. Other marker, visibility, dimension
and saved-content restrictions remain. Locked maps still work in hand.
No new chunk access, terrain generation, raster writes, frame tracker,
banner interaction, guest API or arbitrary recipient was added.
The actual same-dimension MapData.update algorithm remains unported; it
does not silently emit approximate pixels.

The independent Calx fixture
java/tools/reference/stock_passive_unlocked_map_fixture.calx compares the
actual MapData.tick_carried_by, update_for and native 779 writer for 34
no-drawing observations: three complete unlocked raster packets,
two marker-only deltas and 29 silent outcomes. The fixture asserts that no
case would enter drawing; the native dimension mismatch early return is
verified in source, not by instantiating a separate native Level or
generating terrain. All raw packets and silent outcomes match, TSV SHA-256
`f1f04049ac0e621bd8deca579ee8d23fe474f4623f8bc95382e965cd698df410`.
Copy the fixture to src/rig/port_unlocked_passive_map.calx in the matching
Calx tree and compare stdout against
calcite.runtime.StockPassiveUnlockedMapOwnerTest --native-table.

The Java owner test reads actual physical map saves through the existing
stock inventory owner, exercises ordinary slots, nonzero selected slot,
different-dimension selected and offhand, two holders and another
nonholder, and explicitly verifies that same-level hand drawing blocks
the map before publication, even on subsequent passive turns of another
holder. Missing authoritative dimension fails closed; ordinary locked
maps remain eligible. Every original map file is byte-identical after
closing the save. Existing carrier/Nether/marker/durability suites remain
exact. No same-dimension drawing, full #1791/#1793, official-client
or end-to-end transport acceptance, or speed claim.
