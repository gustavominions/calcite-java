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
  authoritative dimension and either a different map dimension or a
  same-level draw window fully outside every possible native read (below).
- Once any actual admitted holder's turn may read terrain for drawing
  (or a hand's actual dimension is unknown), that map is refused from
  the whole shared map owner. A later passive holder cannot receive an
  old raster from before the unported drawing path.

This is an actual existing inventory recipient path, not a map request or
lookup by arbitrary client-supplied ID. Other marker, visibility, dimension
and saved-content restrictions remain. Locked maps still work in hand.
No new chunk access, terrain generation, raster writes, frame tracker,
banner interaction, guest API or arbitrary recipient was added.
The terrain-backed same-dimension MapData.update sweep remains unported; it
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
exact. No terrain-backed drawing, full #1791/#1793, official-client
or end-to-end transport acceptance, or speed claim.


## Same-level held map outside the drawing window

The same admitted inventory owner now also accepts a selected/offhand
unlocked map in its **own** dimension when no step of Calx 0a957126
`MapData.update` can read a raster cell. This is not merely a distance
test: the native x range is half-open, and y includes row -1 to compute
the first visible row's shading. The wider non-ceiling radius is used
for both. Negative coordinates floor **before** signed integer division.
Any potentially overflowing native loop bounds or possible chunk reads
still refuse the map for every carrier. Native advances a private draw step
even when clipped; all phases are empty here and this subset never resumes
into an unsupported draw. Implementing a future drawing owner requires
preserving that per-life step rather than starting it at zero on reentry.

The Java test loads 40 separate map files across scales 0–4, probes the
closest admitted/refused position at each edge (with shifted centers and
fractional/signed coordinates), checks selected and offhand holders, a
second inventory holder, rejection on re-entry, and byte-identical map
files after close. The narrow source fixture in
`java/tools/reference/build-clipped-map-window-fixture.py` invokes **the
unmodified native MapData.update** on those positions with and without
a ceiling. The unloaded test level returns false from `is_loaded`;
unexpected block/height access traps. Across all 80 cases it confirms
60 entirely clipped sweeps and 20 that request chunks within 16 phases
(TSV SHA-256 `80f7112f3b32a7423902e77fa03491c68fed9f04e266c32d5388278bd7d03d03`).
The Java owner admits only the conservative intersection. No chunk was
generated, no roster was expanded, and no map pixel or frame was edited.

The later [passive unlocked fixed-map frame cut](JAVA-PASSIVE-UNLOCKED-FRAME-MAP.md)
extends the saved-only frame path only when actual current hand owners
cannot enter native drawing. The scope of this original witness and
its bytes remain unchanged.
