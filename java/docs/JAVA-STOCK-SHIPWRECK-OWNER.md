# stock shipwreck template block-entity lifecycle

The stock ShipwreckPiece.postProcess owner at Calx
0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0 delegates to
worldgen.template.place_in_world. For every included NBT-bearing template
block it reads the previous fluid, installs the temporary barrier (flags 820),
sets the final rotated block (flags 2), and loads the actual block entity with
the shared template decoder and random draw. Skipping the barrier leaves an
old real proto block entity in its original map slot; native removal and
reinsertion can change the order of the saved block-entity list.

ShipwreckPlacement now performs this same transition and delegates to
FeatureRegion.templateEntity, removing the duplicated chest-only NBT loader.
The existing chest-only stock placement fence, height and liquid handling,
marker loot and detached generation authority are unchanged.

## reference

java/tools/native_stock_shipwreck_owner.calx invokes the actual
template_piece with four official shipwreck templates: with_mast,
rightsideup_full, sideways_full_degraded, and upsidedown_full.
Each runs all four rotations, with its true beach/floor settlement against
nonuniform terrain and a repeated placement in the same stock region.
Twenty real chests are preexisting; after the first placement, an unrelated
chest with the same position hash as each eligible stock chest is added to
make the native map transition observable.

Before the fix, the second placement of the first template fails at saved
row 11: native keeps the real chest (4,0,5) first while Java erroneously keeps
the replaced chest (4,31,4) first.

The positive witness compares 32 actual placements, 786,432 central block
states, all block/fluid tick and postprocessing rows, both random streams,
and 736 ordered block-entity rows (64 stock shipwreck loot rows). Compound NBT
keys are canonicalized since compounds are unordered; list order and field
values are exact. Native reference raw SHA-256:
62225c4c07d784b8d38e477e35feafef96f01a2bf60886f5752a8420f36158f1.
Canonical 3,522,176-byte transcript SHA-256:
efccf3faa3e0a2156de77d673f46541ff3bb2f84ae099c10169b544984ac0d53.
Each of the 16 resulting detached center columns runs the ordinary stock
lighting/storage handoff, writes a real Anvil region, closes/reopens it,
and verifies the whole saved record bytes, ordered block entities and all
24,576 block states against the already-checked generated column.

Run the native fixture in the pinned Calx source checkout with its verified
26.4.1 stock jar; pass its stdout file to StockShipwreckOwnerTest. With no
argument the test asserts the canonical reference digest, when the usual
CALCITE_TEST_FEATURE_FACTS and CALCITE_TEST_JIGSAW_BUNDLE are available.
No live world/player admission or new block-entity/registry authority is granted.
