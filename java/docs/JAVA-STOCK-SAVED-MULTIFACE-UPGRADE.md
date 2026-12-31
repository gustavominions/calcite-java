# Existing retained dry multiface UpgradeData projection

Native `world.upgrade_data.upgrade_chunk` traverses the saved indices
and eight side passes. Its ordinary default fixer invokes
`SHAPE_MULTIFACE`, which keeps untouched faces, removes only the
notified face whose support no longer attaches, and considers the
block absent if no face remains. Native attachment is the full
static sturdy **or** full collision face toward the opposite
side. Its dry branch schedules no fluid tick. Existing saved dry
UpgradeData omitted this shape family even though generated
PostProcessing has a separate flags-276 path.

The active saved dry pass now accepts all three stock multiface
families (glow lichen, sculk vein and resin clump) in the native
six direction order (`DOWN,UP,NORTH,SOUTH,WEST,EAST`), reading all
six neighbors and applying only the native retained nonempty
dry face projection. It uses the existing pinned static attachment
and dynamic-support tables. It never adds a face, changes the
block kind, spreads a plant/catalyst, activates an actor, schedules
fluid work or converts a block to air. Initially empty or an
empty-result state requires native destruction and stays outside
the dry owner. Wet, unsupported unknown/dynamic or block-entity
face support and unheld reads refuse the whole before-mutation
plan. Same current stock FULL/version/3×3 physical recheck,
center-only durability and flags18 projection are unchanged.

## Native and physical proof

Pinned Calx `0a957126`, compiler `d41d6e119a66983359184bdde464281da7c4debb`.
`reproduce-stock-saved-multiface-upgrade.py` checks immutable source
hashes and compiles original `upgrade_chunk`, `upgrade_block`,
fixers and `update_or_destroy` with the actual native update_shape
and stock support facts. The adapter traps unwanted destruction,
RNG, scheduled ticks, inventory or BE/dynamic callbacks. Empty
controls execute only the original shape projection, not destruction.
This is actual local native source execution, not a complete native
Level/network session.

```
python java/tools/reference/reproduce-stock-saved-multiface-upgrade.py \
  <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

`StockSavedMultifaceUpgradeSourceTest` checks all three stock kinds ×
64 wire face masks ×64 static support masks: 12,288 cases. 10,101
have retained faces (8,106 changed, 1,995 quiet, native six-read
order); 2,187 initially/finally empty controls refuse. 108 actual
partial/full material decisions include top/bottom slabs, leaves,
glass, full solid and air, with 48 changes. Both arms of native
sturdy/collision attachment are exercised without guessing dynamic
geometry. All 192 wet states are refused without shape reads.
Native TSV SHA-256:
`e719271790047126d74c4140578651cb3c6cd9eb63219a0d06237479e94b86fa`;
compressed resource SHA-256:
`13e37ae30b71602bb131492e612aec445769301ebc63065919bfa25f10974f78`.

`SavedMultifaceUpgradeTest` reconstructs the original complete
native UpgradeData traversal on 458 sites (all 189 nonempty dry
states), 540 ordered indices including 90 duplicates and all eight
side scans. Each side's retained support extends into the held
neighbor, still read-only. 209 exact non-destructive native flags18
changes and 1,769,472 full body state words match. The actual signed
center stock FULL holder uses four physical MCA files, waits for
readiness and emits ordered block updates after the durable center
receipt. Separate stale-halo run leaves the source marker/center
byte-identical, no updates. Both cold reopens compare exact state
bodies and 32 unchanged raw halo comparisons. Seven preparation
controls refuse empty/lost-face, wet, dynamic/BE support, missing
halo and unowned neighbor scheduling. No performance, drop, live
spread or complete historical restoration claim.
