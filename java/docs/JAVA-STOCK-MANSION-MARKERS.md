# stock mansion marker residents

Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0 places the mansion's
Mage, Warrior and Group of Allays markers via worldgen.template_pieces.
Its normal detached placement draws the group count from the region random
(level.getRandom), not the caller's piece stream. The residents are freshly
constructed and finalized by world.structure_mobs.WorldgenMobs.spawn_from,
not loaded as template entities or finalized using a synthetic position random.

The existing detached mansion caller now shares the real fresh mob's seeded
UUID path and actual region's finalization stream. It consumes the native
follow-range bonus, handedness, and vindicator weapon enchantment roll (zero
special difficulty in the existing normal fresh stock cohort). Native fresh
save fields include only the instantiated follow-range attribute, the
raider's initial patrol/raid metadata, the evoker's SpellTicks, the
vindicator's equipped axe, and the allay's empty listener/inventory.
No live species, entity factory, arbitrary NBT, or difficulty authority is added.

## reference

java/tools/native_stock_mansion_marker_owner.calx binds the verified stock
26.4.1 templates woodland_mansion/2x2_a1 and woodland_mansion/2x2_b1 and runs
the real native template_piece, all rotations and all three mirrors, at
two signed chunk locations/world seeds on nonuniform terrain. The previous
first room produced 8 residents instead of 10 and diverged in both random streams.

StockMansionMarkerOwnerTest compares 48 complete placements, 1,179,648
central states, both random streams, and the 324 ordered entity NBT rows
(228 allays, 72 vindicators, 24 evokers). It writes each resulting private
entity sidecar in a physical Anvil region, closes/reopens the file and
checks the whole record and its decoded owner rows. NBT compound keys are
canonicalized for the reference transcript without changing list order.

Native raw 4,948,848-byte transcript SHA-256:
60a1de12951f15a4fa72f6f32ec66e7749efc27a155dd60b66b8ab76ddef590f.
Canonical SHA-256:
500f6b9c5343850f99c162a33f7eae4de93f39b49d3b21e796613c831d96e377.

The test can take the actual native fixture's stdout file, or assert the
pinned canonical digest using the usual CALCITE_TEST_JIGSAW_BUNDLE and
CALCITE_TEST_FEATURE_FACTS. This is normal detached stock only; no general
worldgen difficulty or live raid behavior is claimed.
