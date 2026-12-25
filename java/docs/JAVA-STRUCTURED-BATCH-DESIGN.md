# Structure-enabled fresh batch: dependency audit and staged design

The current batch shape gate deliberately rejects `generate_structures`.
Do not relax it by switching the function to `withStructures`. This
audit is based on the ordinary Java path at 3c6893d (tree
a8ac323d64e34d8830eb1d943da8c4cdd48192c0); the scoped tests are not a
new structure-enabled batch producer.

## The real ordinary pipeline

`StockWorldGeneration.begin` with structures creates an independent
`FreshStockDecoration` with its own `FreshWorldTerrain` (and
`StructureStarts`, `StructurePlacements`, carver/surface resolvers).
Each lane's sorted terrain plan calls `filteredTerrain`, which
constructs references before applying the exact density adjustment
and carving. Structure-enabled owners currently reuse only the
already-proven *pure pre-surface* `StockNoiseMemo` when no non-null
deformation/blending applies. They do not use the structure-free
whole-terrain transition memo.

Each fresh decoration pass creates `StockStructurePlacement` from
that lane's current starts owner. `StockDecorator` invokes structure
placement **before the features of each step**, not in a separate
global stage. At take, after all the lane's canonical passes, its
nine columns get both the block/tick/entity/POI handoff and newly
resolved `savedStructures` metadata from that lane's final owner.

The mutable structure owner is an additional dependency beyond the
three-by-three block read/write window:

- `StructureStarts.startsAt` caches start lists by start position;
  weighted member selection, potential/valid biome checks and
  initial height/geometry queries affect the chosen start. The
  resolver retains its previous leaf in multi-noise ties.
  `StructurePlacements` has another resolver and lazily cached
  concentric-ring positions; preferred-biome ring search scans
  candidate quarts in its specified order. Keep these distinct from
  carver, surface and retained-feature resolvers.
- `StructureReferences` scans start origins in x/z order in
  a 17×17 window, then visits structure IDs in registry order and
  reference keys in the original `OrderedKeys` traversal order.
  Rigids/junctions are appended in that reference/piece order.
  Never sort the scalar floating-point contributions or change
  accumulation order. Terrain needs the ordered deformation input,
  not only a bounding box, a count or an existence flag.
- `StockStructurePlacement.step` builds the structure RNG from
  world seed, chunk decoration seed, original per-step registry
  index and step. It advances that RNG over the ordered referenced
  starts and pieces; the index counts matching-step structure IDs
  even when a particular ID has no references. Do not reseed each
  piece, skip RNG-consuming branches or compress the indices.
- `replacePiece` retains updated boxes, flags and NBT fields in a
  structure start shared *within an ordinary lane*. Treasure, temple,
  hut, igloo, shipwreck, ruin, mineshaft, fortress and stronghold
  post-processing can affect later, spatially distant passes of the
  same start. A three-by-three rank-prefix proof for mutable block
  windows alone cannot justify sharing structure metadata.
  `StockStructurePlacement` constructs references from then-current
  metadata and uses their ordered start keys during the pass;
  `startsFor` reads current starts for each structure. Do not
  rebuild that reference list half-way through a recorded pass.
- `detachedPlacement` and `placementView` are an isolated feature
  oracle behavior, not the ordinary multi-pass mutation owner.
  Sharing a pristine view across ordinary passes would lose real
  piece mutations. Initial `Piece.extra` maps also need an explicit
  deep-immutable witness before any global start memo; their record
  declaration alone does not establish immutability.

## Exact footprint and external inputs

For every rank class the radius-one closure has 94 passes and
225 terrain columns. Taking the union of each terrain column's
17×17 reference-start window produces 961 start-query coordinates
(a 31×31 rectangle). The relative x extent is [-15,15], [-13,17],
or [-14,16] for center.x mod 3 of 0,1,2 respectively; relative z
extent is [-15,15], [-16,14], or [-14,16] for center.z mod 3 of
0,1,2. The actual world-boundary restriction for every required
structured terrain position is +/-8 chunks, stronger than the
feature-only +/-1 margin.

These footprints follow the actual reference-loop coordinates, not a
guess about structure radius. For the fresh ordinary Java path,
these additional starts and their geometry heights are generated
deterministically from the seed/settings/source/assets; concentric
ring searches and base-height queries may go still farther without
consulting saved files. The current save owner captures exact
required terrain and the old/blend input neighborhood within +/-16.
The +17 structure-start extent is a warning: if a future implementation
reads persisted starts/references outside that terrain neighborhood,
extend its actual saved read set before attempting admission. Do not
claim the existing +/-16 old-area witness covers those hypothetical
persisted inputs. For the first structured experiment require the same
all-absent fresh snapshot; no saved/blended inputs, retrogen, external
saved-start merging, structures from modded packs or partially
prepared regions.

The ordinary path has already queried every reference-start position
needed for later pass constructors and halo metadata: decoration
positions and output halo positions are subsets of the terrain plan,
whose references scanned their 17×17 windows before decoration.
This does not make the resulting mutable start metadata shareable.
It does make a separate per-lane initial-start phase feasible.

## Proposed stages (fail closed throughout)

1. **Measure structured ordinary first.** Profile start/ring decisions,
   reference/deformation assembly, density/surface/carving,
   structure/feature placement, light/save separately. Use the actual
   structure-enabled baseline with its existing pure noise memo, not
   a structures-off surrogate. Choose positive stock multi-noise
   structure fixtures and clearly separate actual starts generated
   from reference lookups. Verify shared template decoding is safe
   across workers (the separate decoded-cache race fix is prerequisite).

2. **Reuse pre-decoration terrain only, not starts.** Give each lane
   its own structured initial-start/placement owner and project its
   exact canonical terrain order. Prepare references exactly once at
   that job boundary, retaining its owner's immutable ordered
   deformation contribution. A future owner-bound prepare/consume
   API on `FreshWorldTerrain` should not add preflight calls that
   change which biome leaf is selected first. Compare terrain keys by
   actual seed/settings/source/position/level, both entering carver
   and surface leaves, and exact ordered deformation inputs. Equal
   inputs permit replay of the exact terrain output and exit leaves;
   different inputs must generate and compare complete pre-feature
   bodies before any join. A different start can produce equal
   deformation, but its metadata and all later placement still remain
   independent. Never reuse a mutable feature body or structure owner
   as the terrain witness.

   This change provides the narrow pure `StructureBeardifier.ExactInput`
   record and `StructureReferences.terrainInput()` accessor. Equality
   compares actual immutable ordered rigid/junction records, not a
   digest or an unordered set. No ordinary call site allocates it.
   No terrain join, structured eligibility or public policy changed.

   A possible conservative intermediate experiment is to admit only
   lanes whose exact structured reference scans prove *every* required
   position has no references/deformation and no saved starts that
   would appear in the output. It must run the actual canonical
   reference scan first, not call `hasStructureInfluence` as a
   preflight: the latter checks the center start before its reference
   window and can alter history at a tie. Such a scan may itself be
   expensive and most default closures may contain structures; measure
   its refusal rate instead of presenting it as general support.

3. **Add per-lane structured pass transitions.** Before sharing a pass,
   compare its exact ordered reference keys and current start/piece
   metadata (identity by start coordinate/structure ID, full ordered
   pieces, boxes, direction/depth and all typed NBT/flags) for each lane.
   Also preserve the existing terrain/block/tick/retained-biome
   compatibility checks and the original step ordering. During
   execution record exact ordered `replacePiece` events and replay
   them only to each compatible lane's independent starts owner.
   Refuse any lane with different current metadata/observations;
   generate that lane by the independent ordinary path. Start-list
   references and replaced pieces cannot be globally shared. For an
   initial proof, run transitions independently and compare every
   output field/mutation event before eliminating duplicate work.
   Do not weaken the reference order or RNG contract to increase hits.

4. **Reintroduce anchor reuse only after the structured transition
   proof.** The existing anchor geometry proof still orders actual
   overlapping block writers, but does not order distant metadata
   mutations. Record the complete per-pass structure input/observations
   and mutation stream; replay it for a later lane at that lane's
   canonical point, after its own earlier metadata writers. If the
   input differs, refuse it; never preload anchor-final starts into
   another lane. Keep actual block/tick/entity/POI rank-prefix
   snapshots at each last block writer, but build separate
   `savedStructures` from that lane's owner after **all** its own
   passes in the original halo take order. Prefix-time start metadata
   is not the lane-final metadata.

5. **Admission last.** Only after raw independent/sealed structured
   evidence, consider the scope of pure owner inputs and strict
   actual-save integration. Preserve legal scheduler observation
   order, same-snapshot owner/lease/permit capture, cancellation,
   stale fallback, sidecar/journal and holder/light boundaries.
   Structures and saved/blended modes remain refused by the current
   batch gate.

## Required exact tests

- Compare the initial-start reference query trace, ordered reference
  keys, rigid/junction fields and exit resolver leaves with the
  ordinary per-lane traversal. Exercise actual stock multi-noise tie
  cases, ring initialization, weighted choice failure/exclusion and
  signed/boundary positions; prove each of the nine rank classes'
  expanded start footprint and +/-8 boundary guard.
- On fixed authored fixtures and positive **real stock multi-noise**
  villages/camps, igloos, shipwrecks, pyramids/temples, mineshafts,
  strongholds, monuments, mansions and trial chambers, compare the
  ordinary full `FreshStockDecoration.withStructures` result on
  adjacent pairs and 25 centers (also reversed request/anchor order).
  Cover a structure spanning passes outside each other's block
  windows and a mutation that changes later references or bounds.
  The existing fixed-biome `PlacedFeatureOracle` cases are useful
  local regressions but not proof of ordinary lane-wide metadata.
- Check complete mutation traces, final per-lane starts/references
  NBT including child/reference order and counts, all raw terrain,
  packet, NBT, ticks and entity/POI sidecars. Force conflicts in
  current piece bounds/flags/order and retained-biome ties; verify
  actual independent fallback and no reused incompatible lane.
- Compare ordinary persisted/reloaded packet and raw NBT after an
  actual save/reopen, not a pre-save packet representation. Test
  real atomic capture, strict same-group invalidation, canceled or
  stale lane physical absence, externally changed sidecars and old
  blend/retrogen refusal separately before any activation.
- Measure end-to-end first-ready and p95/p99, actual start/terrain/
  feature jobs, allocations, GC, retained per-lane metadata and
  refusal frequency. Same build/seed/shape/assets and interleaved
  independent forks. Reject regressions and never extrapolate
  structure-free batch throughput to the default structured server.

The new pure ordered-deformation test passed 54,120 raw float
comparisons and distinguishes order, box, mode, ground-delta and
junction changes. The existing StructureBeardifierTest,
StructureWorldSliceTest and JigsawStockTest also pass. This is a
prerequisite for future structured terrain joins, not their
implementation or an enabled structure batch.
