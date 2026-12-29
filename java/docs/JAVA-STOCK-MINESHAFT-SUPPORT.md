# stock mineshaft floor and pillar support

Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0 places corridor and crossing
floor planks in worldgen.mineshaft_pieces.planks_at. That owner tests the
world position's upper sturdiness and writes directly, rather than going
through the oriented piece's keep-wood/fence/chain filter. A previous
mineshaft's fence or chain is therefore repaired into a floor plank.

The same native file's pillar_or_chain refuses a hanging support on every
FallingBlock class, even if the block has a sturdy downward center. The
old Java support could choose a chain hanging from sand/concrete powder
rather than continue the search for sturdy ground underneath. The exact
stock shape projection includes ConcretePowderBlock and FallingBlock; the
native class hierarchy audit checks every one of the 1,311 registered block
IDs (23 positives), without confusing brushable blocks with falling blocks.

MineshaftPlacement now makes the direct floor write and uses
FeatureFacts.fallingBlock in the existing above/below support search.
The existing detached region, piece placement, loot/minecart and live
admission boundaries are unchanged.

## reference

java/tools/native_stock_mineshaft_support.calx invokes actual
mineshaft_piece with two signed chunk positions, two stock woods, all four
corridor orientations, six canopy controls (stone, sand, concrete powder,
suspicious sand, gravel, air), and both crossing floor counts. Genuine prior
stock fence/chain supports and an independent sturdy floor expose both gaps.
Rails and cave spider spawner are actual native piece paths. The first
corridor's old Java floor retains a fence instead of the native plank;
with only the floor correction it still misses the native solid log pillar
under the sand ceiling.

The witness compares 52 actual placements (48 corridors and 4 crossings),
1,277,952 ordered central block states, all block/fluid ticks,
postprocessing rows, both RNG tails, all 1,311 block class predicates,
and 40 ordered block-entity rows, including 8 materialized stock cave spider
spawners. No cart/entity is drawn in this support cohort. Native raw
SHA-256: 528c5f6ebda309c577f1ef39113f8e398c773bb934c15f32a78200598c0be34e.
The canonical 5,123,920-byte transcript (compound keys are unordered,
list order and field values exact) SHA-256:
43bb35728b1717ff6df8ad88892c30ee4b97c4610658f145a29ad962b3d98383.

Each resulting column enters the ordinary physical stock lighting/storage
handoff, writes a real Anvil record, closes/reopens it, and checks the
complete saved bytes, ordered block entities and every central block state.
The test accepts the actual native fixture's stdout, or verifies the fixed
canonical digest with CALCITE_TEST_FEATURE_FACTS. No live or new species
authority or unsupported custom block classification is provided.
