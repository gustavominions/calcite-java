# Existing healthy dry door UpgradeData fixer

Native `world.upgrade_data.upgrade_chunk` (CAL-74) processes marked
flattened indices in section/list order, then all eight Direction8
side scans. `upgrade_block` reads the current state and its six
neighbors in `DOWN, UP, NORTH, SOUTH, WEST, EAST` order. The ordinary
`SHAPE_DOOR` takes the properties of its opposite half and retains its
own half. A lower half additionally performs the native below-support
read and full sturdiness test. `update_or_destroy` sets a changed,
non-air state with flags 18. The earlier Java saved dry UpgradeData
owner omitted doors, despite its separate generated PostProcessing
owner already having the exact half-state projection.

The existing active saved dry pass now accepts all 22 stock door
families when the physically held door pair is same-material,
opposite-half and supported by known static full upward support.
The upper-half preflight also checks the lower half's support, to
admit only healthy retained pairs. It reuses the same native half
projection and the existing ordered read overlay: marking one half
first affects the later marked half, including duplicate indices.
No destructive repair is admitted. Missing/mismatched material or
half, unsupported floor, unknown/dynamic support or absent held
neighbor refuse the entire before-mutation plan. The ordinary full
source, version, unchanged held 3×3 physical receipt, storage lane,
lighting, center-only write, flags-18 publication and stale-source
checks are exactly the existing ones. No new drops, entities, fluids,
neighbor ticks, holders, placement, network or guest/player action.

## Native and physical proof

Pinned Calx `0a957126`, compiler `d41d6e119a66983359184bdde464281da7c4debb`.
`reproduce-stock-saved-door-upgrade.py` checks immutable source hashes,
extracts native `upgrade_chunk`, `upgrade_block`, fixers and the
`update_or_destroy` body unchanged. The adapter calls the real
stock `update_shape` and `can_survive` implementation against all
actual stock block states and a held 3×3 local body. Unowned random,
block entity, schedule, destructive/drop and inventory callbacks trap.
This is actual native source execution in a local static adapter, not
full native Level/server startup or broadcast equivalence.

```
python java/tools/reference/reproduce-stock-saved-door-upgrade.py \
  <native-checkout> <calx-compiler> <server-bundle.jar> > native.tsv
```

712 complete pairs cover all 22 types and all 704 lower state variants
(facing, hinge, open and powered), with intentionally different
counterpart properties, both marker orders, 141 duplicate markers,
all 1,549 ordered indices and eight side cuts. Three valid static
support shapes are used: stone, dirt and top stone slab. The native
fixture records exactly 712 flags-18 edits and all final pair/support
states. Native TSV SHA-256:
`009f60a8d2cc7aa45b5d5c95701c7187f8ef3ffccb644c9a04e9b169da453bd9`;
compressed resource SHA-256:
`89caff409737de3cb4deb2fa163271ea22bbd4a6765f7af03248b718b9ba4343`.

`SavedDoorUpgradeTest` reconstructs the complete native input and
output, compares all 712 ordered changes and 1,769,472 body state
words. It exercises the existing actual signed-center stock Anvil FULL
readiness owner across four region files. The marker remains while
held but not ticking; it clears in the healthy physical center receipt,
then all ordered updates publish. A separate stale physical halo run
leaves the center and pending marker byte-identical with no update.
Both cold reopens are exact, with 32 unchanged read-only halo raw
comparisons. Seven explicit preparation refusals cover absent or
wrong counterpart/floor, dynamic support, missing halo and unowned
neighbor tick rows. No performance or full historical restoration claim.
