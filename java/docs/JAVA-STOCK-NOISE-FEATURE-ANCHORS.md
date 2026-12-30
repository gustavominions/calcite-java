# stock noise feature anchors in clipped worlds

Native `material.calx::materials_with_temps` prepares
`Materials.gen` directly from the noise shape's bottom, depth and sea
level. Native `generator.calx` uses this context for noise biome
features, and `rig/features.calx` uses it for both registered decoration
and explicit placement. The actual region still limits writes to its
world height. This differs from native `StructureWorld.gen_context`
(the structure generator's explicitly clamped context).

The stock detached `PlacedFeatureOracle` and `ExplicitFeatureCohort`
were incorrectly giving the clipped world bottom/depth to feature
providers. This changed actual placed-feature `above_bottom` and
`below_top` positions, ore placement and subsequent positional draws.
Both use the original noise shape now. Actual ordinary
`FreshStockDecoration` already uses those source bounds; its
authority is unchanged. Structure/jigsaw and flat/debug generator
contexts are not changed here.

## native proof

Pinned Calx 0a957126 actual features rig: 11 complete frames (1,210,940
bytes), nine previous frame mismatches corrected. Actual stock tuff,
diamond, gravel, quartz and iron placed-feature definitions are
compared to the verified feature facts: explicit probe placement omits
only the final registry-bound biome filter, which the native
unregistered placement itself rejects. Registered entire Overworld
and Nether decoration frames use every stock modifier, including that
biome check. Absolute-height iron and relative-to-sea controls already
matched and remain exact.

The clipped End shared nine-pass cohort also writes exact source
above-bottom Y40 and below-top Y87 marker pairs, instead of the former
clipped Y72/Y55. The native final 25-column region supplies nine
transferred real body receipts: 147,456 states, 36 prior mismatches
removed; generation/final heightmaps, post marks, empty typed
sidecars, sealed order and one real lit FULL Anvil write/read-only
cold reopen match. No new placement/guest/structure/provider authority.

Run `NativeStockFeatureAnchorsTest` with verified
`CALCITE_TEST_SURFACE_ASSETS`, `CALCITE_TEST_CARVER_ASSETS` and
`CALCITE_TEST_FEATURE_FACTS`. The native reproducibility verifier
`java/tools/reference/reproduce-native-stock-feature-anchors.py`
replays all 11 actual native frames and checks the complete packed
cohort bits and every hash.
