# generated block entity save order

Native source on Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`worldgen/region.calx`, `saved_block_entities`, `real_order`,
`pending_order` and `set_order` (CAL-1212, CAL-1305). The Java detached
feature owner previously sorted real block-entity tags by y/z/x and
explicitly refused mixed pending/real tags. That sort is not the native
FULL output order.

Real map positions are now retained at the actual existing Java
materialization and removal transitions in the detached FeatureRegion owner.
The order table follows native `OpenHashMap<BlockPos,bool>`'s default map:
32 initial slots, a .75 load factor, `HashCommon.mix` of the existing
Vec3i position hash, linear probing, backwards-shift removal, reverse-order
rehash and table iteration, including growth and shrink. A repeated
realization/update of the existing position keeps its slot; deletion then
insertion may change it. Missing or inconsistent ownership is rejected.

At a FULL handoff, the existing block-state/type checks still determine
which actual real tags survive. The retained positions are inserted into
the new LevelChunk real map in their ProtoChunk order. The pending map is
copied as native does, then a Java HashSet sized by the pending positions
takes waiting positions followed by real map iteration. Only that final
order determines the list. Real tags still have `keepPacked=0`; pending
DUMMY tags retain `keepPacked=1` and no synthesized real tag is substituted.
The source-backed collision comparator is kept on a private position key
used for entity-save map/set ordering only. The ordinary `FeatureRegion.Pos`
type, all other feature set iteration, RNG, states, heights, and tick order
are unchanged.

## Direct native order witness

`java/tools/native-witnesses/block_entity_order_witness.calx` was run using
the native OpenHashMap and JavaHashMap/Set implementation in released Calx
compiler `ff3db0faa`, against the same native position source:

* expected native SHA-256
  `1cb87cf71eb545e6a7c26d237997db49737faf4d987ebb8427bd71462771dc9e`
  for all 18 ordered proto/save rows;
* expected native SHA-256
  `24cea64b3538a762d53fb7db4f0002de3f4d49e469a2a20d9eff86b4bc1e1d75`
  for the nine saved-order rows alone.

To regenerate the receipt, place the checked witness source in an
isolated native source checkout at `src/rig/block_entity_order_witness.calx`,
build with the pinned native compiler and run it, retaining stdout
as-is. This witness uses actual native generic collection types, not a
sort adjusted to match the Java result. It exercises growth, shrink,
repeat insert, deletion, reinsertion, mixed transfers and same-hash
keys that treeify. `GeneratedBlockEntityOrderTest` matches all 18/18
rows without external assets. When the verified stock feature export
is supplied, it also drives the actual FeatureRegion owner through the
same nine saved-order phases, with real chest tags and pending sculk
markers, checking repeated save reads, realization, removal and tags.
All 9/9 rows match. The prior real/pending refusal test now checks native
mixed list order; existing stock deep-dark generation still persists
35 pending markers across the neighborhood and 14 in its FULL center.

This correction concerns order of generated real/pending tags at the
FULL handoff. It does not implement arbitrary custom block entities,
plugin realization on queries, reconstruction of absent block entities
from legacy saves, live ticking or other unimplemented worldgen actions.

## Actual native shipwreck cohort

The previous mixed-palette renderer investigation identified the one
strict metadata difference in four actual generated centers. The stock
normal Overworld, seed 42, structures enabled, z-outer/x-inner 2×2 centers
(-46,28), (-45,28), (-46,29), (-45,29) were regenerated through the same
ordinary Java owner and compared with the sealed native `Generator.full`
receipts. The sole mismatch was the owner shipwreck's two chest list order,
with identical per-position fields and loot seeds. With the new map
ownership, the previously failing owner matches the native ordered list
and canonical metadata SHA-256
`4deef3c3ed1efb8b47f11279a753d8ed02389bca7002f91f8cef3df4768e4e9f`.

Final direct outcome: 4/4 whole dense receipts byte-identical (393,216
block IDs, 393,216 upscaled biomes, 4,096 height cells, ordered
post-processing and ticks), 4/4 structures, 4/4 ordered generated entities
and block-entity lists, 4/4 canonical metadata receipts exact. Only
compound-map key order is normalized; lists and scalar values are
not sorted or normalized. This closes that fixture's former 3/4 metadata
gap. Physical compression, light, world-level runtime and all other
structure generation are outside the witness.
