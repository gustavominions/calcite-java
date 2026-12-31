# Active ordinary retained mineshaft reference gap

An actual old normal mineshaft may reference a chunk without any of its
pieces intersecting the chunk. Native `placing.place_in_chunk` walks
each piece's bounding box; its `after_place` has no mineshaft hook.
Unlike a village gap, a stock mineshaft has NONE terrain adaptation.

The Java active saved-source owner now supports this bounded ordinary
case, separately from the existing adapted village gap. The physical
center has no starts and exactly the normal mineshaft reference family.
Only one normal mineshaft old start is allowed in the complete 17×17
physical start cut. Its exact saved-piece loader must be bound, there
must be one native reference to it, and its room/corridor/crossing/stairs
pieces must all miss the center's entire writable X/Z footprint. The
current stock seed must satisfy the existing negative initial farm
proof; PRE additionally refuses a newly generated wholly-below-zero
start. The existing current FULL imposter, rank dependency, strict
neighbor-write and compare-before-publication rules remain in force.

The old-mineshaft-only loader binds a distinct owner. Only that owner
can issue the newly explicit MINESHAFT_NONE active-gap receipt, after
rechecking the actual loaded start/ref proof and nonintersection.
A terminal proof from the previous general retained loader cannot
authorize either active generation or placement. The same receipt is
revalidated by the cohort and required for the physical FULL merge.
The existing VILLAGE receipt retains its old validation, and the
new NONE lane is limited to demanded FULL; level-34 park/hold
admission remains unchanged. No other structure family, mineshaft-mesa
source, intersecting piece, arbitrary provider/pack/guest, entity,
feature or live-region placement authority is gained.

## independent native source receipts

Native stock jungle, old seed 20261110: actual mineshaft start
(-12,-29), 151 pieces, actual reference-only center (-12,-32).
`java/tools/native_retained_none_gap.calx`, built with exact Calx
d41d6e119a66 release, generates the real start, executes
`reloaded_start`, `load_start`, `create_references`, and
`beardifier_for` (NONE), then invokes the actual
`place_in_chunk` on a complete detached region. All nine terrain
bodies, blocks, marks, entities, block entities, scheduled ticks,
old start and the next RNG word are unchanged. The source-derived
rank closure needs 225 terrain slots, all inside the physical 17×17.
Raw native 16,918 bytes SHA-256:
`40dc0231dfc3d1ed0437a1b06ad8c3abadd59fb806146a95b9951ff65e84d216`.
Canonical compound-key SHA-256:
`d31c601d20f2a939ca239c6c6ef1929b91eac04cc4e4c588bcacb189c2ae4bc6`.

The test authors the actual saved PRE center's stone/dirt/grass and
biome layers in ordinary physical NBT. The exact named root supplied to
the native reader is included (6,139 bytes, SHA-256
`ee077ff8805e1a24e667da38a081a1974563d033c29f3819efcb3c13eea48109`).
`java/tools/native_none_gap_terrain.calx` reads that root through the
actual native `ChunkData.parse`, `old_chunk_of`,
`Scheduler.peeked_old/blender_at`, `RegionChunk.saved`, and
`retrogen_terrain_program` followed by `RegionChunk.retrogen`,
with seed 45 and the actual stock jungle noise and carvers. The
resulting 98,304 states, both WG heightmaps and ordered marks match
Java's existing isolated blended PRE lane byte-for-byte (6,308 bytes,
SHA-256 `823e27f54bac777ab3156a73b6e4df471d0dd9198e4500083b89c6bb2c6cf8ef`).
No independent native file-layout equality is inferred from this
terrain serialization.

## physical PRE/TERRAIN proof

`RetainedMineshaftGapTest` uses `CALCITE_TEST_PLAY_ASSETS`, native
placement and terrain resources or two optional newly built native
transcript arguments. It holds the complete physical 17×17 start
window with ordinary finalized FULL neighbors. PRE yields a FULL
of 54,589 bytes and a 50,362-byte encoded packet, PARKED TERRAIN
55,288 and 50,878 bytes, respectively. The latter uses the separately
native-matched PRE terrain plus a sentinel gold block, quart palette,
tick and postmark controls; its terrain must not be regenerated.
The existing independent structure-free legacy/lighting control
provides exact complete FULL and packet bytes, and each result is
cold-reopened through the real saved-chunk owner. All above-zero
blocks and 288 neighboring physical NBT records per case are
unchanged. This is two physical Java saves/cold reopens, not an
independent native region file-layout assertion.

The actual native no-placement source rejects an intersecting old
mineshaft; the physical owner refuses an unbound loader, a bad
reference list, an incomplete FULL halo and the positive-farm
seed 43. A terminal-only proof cannot grant active NONE authority, and
the level-34 border lane remains refused. The existing adapted village
regression still passes three physical/cold FULL+packet pairs and
six refusal controls.

Build both Calx tools as sibling modules in the pinned checkout's
`src/` folder, using its verified local
`oracle/jars/server-26.4.1.jar`. The terrain helper takes the included
PRE root and decimal seed 45. These narrowly verified owners do not
establish arbitrary active retained structures, whole-server parity
or a performance claim.
