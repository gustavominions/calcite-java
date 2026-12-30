# native static dry collision cells for initial stock farms

The existing ordinary initial-farm planner previously used a
small hand-selected dry block family for the collision collar.
Actual normal noise with forest decoration could therefore
refuse on a leaf-litter cell even though the pinned native
spawn collision shape is empty. It now first uses a compact
exact static stock cell classification indexed by the existing
26.4.1 state ID.

The table is generated from the pinned native collision and
movement shape selectors, box coordinates, and block flags
in Calx `0a957126`. A newly proved state must have the same
native spawn/movement geometry, be dry, have no block entity,
large/contextual or offset collision flag, and have every
box inside its cell. Native scaffolding and powder snow
state ranges remain excluded explicitly. A state is then
empty, whole cube, or a cell-contained partial shape.
The previous narrow already-proved fallback is retained
for its existing inputs; unknown/new dynamic or wet shapes
still refuse. The existing pure-liquid obstruction gate,
stock placement/tag checks, retry ordering, selection and
regional random streams, species/constructor ownership, and
private managed/negative-farm gates are unchanged.

Empty collision is not an optical fact: detached open-sky
fallback now additionally verifies actual stock dampening
and downward face occlusion for newly supported empty cells.
The actual production path still uses the same independently
settled center LIGHT receipt.

## Native complete table and collision predicates

`extract-stock-farm-cell-shapes.py` checks the three exact
native source file hashes before extracting the bounded
37,840-state table; the existing native decoder and movement
catalog are reused. Its compressed resource is only 659 bytes:

| exact native static class | states |
| --- | ---: |
| empty | 3,382 |
| whole cell | 2,509 |
| contained partial | 7,902 |
| excluded from new proof | 24,047 |

Total 13,793 states are independently proven by this table
(including previously supported stock states). The native
`native_stock_farm_cell_shapes.calx` executes the actual
native shape and flag tables, then independently calls the
native CollisionStates.meets or native full-cube
Aabb.intersects for eight queries per admitted state,
including exact touch and epsilon overlap. The Java
`StockFarmCellShapesTest` checks the pinned actual movement
catalog and the actual planner partial overlap helper.
All 37,840 class bytes and 110,344 collision predicate
answers match native exactly (148,184 bytes SHA-256):

`a0c4c50880d8ce00a1e1bcd21325fc9378e23558f9111658d5e28f33d374fc7e`

Class table SHA-256:
`06162baa720767fcbaaee9e8cc58583b0be72169d5febedeca1c83e3b5a3ed54`

Compressed resource SHA-256:
`e50d3b088b87cc8cc7b08063a91e8eaf10bcb4d79f7840b3d0c232762eeacc07`

Native witness uses compiler ff3 SHA-256
`310ba01f18f4dd9092e26ff827bc372b4a5d10682a46e3081c5b5549658df47c`.

## Actual new positive normal noise forest

The real existing ordinary normal Overworld multi-noise
generator, seed 5, chunk (1,14), executes 319 real generation
and decoration steps with actual forest corner biome. The
unchanged baseline refuses its real collision collar at
stock state 35825, `minecraft:leaf_litter[facing=east,segment_amount=1]`.
The native proof table identifies precisely that state as
dry, nonoffset, cell-contained empty collision.

The candidate uses the same actual center LIGHT receipt as
the production worker and now prepares one existing stock
sheep: position (24,64,228), yaw 166.30957f, white, adult,
follow-range modifier 0.030168301364584944 and right-handed.
Its existing body constructor/sidecar owner publishes a
real local FULL column and one actual entity record, and
cold-reopens through the same ordinary existing owner with
no duplicate entity. All generator and selection source
gates remain intact. One additional actual forest cohort,
seed 5 chunk (2,15), previously refused and now proves the
empty result rather than inventing a spawn.

This is exact native state/collision table proof and actual
Java positive real terrain, lighting, generation-plan,
FULL/sidecar/cold proof; it is not a second complete native
server run of the actual forest terrain, or an expansion of
live species/admission. Run `StockGenerationFarmTest forest_cells`
with CALCITE_TEST_JIGSAW_BUNDLE and the existing complete
stock asset folder next to that bundle. The existing
`surface` focused regression also passes all 21 native
rows/six physical cases, including liquid overlap refusal,
dirt path and thin/layered snow. Run `StockFarmCellShapesTest`
optionally passing the raw native witness; otherwise its
pinned byte transcript is checked.
