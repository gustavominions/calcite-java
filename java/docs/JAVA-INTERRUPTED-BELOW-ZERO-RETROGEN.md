# CAL-3243 — bounded interrupted below-zero retrogen

Base: java-port `05356a51`; source `ellipog/calcite@0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (#1821, `src/worldgen/generator.calx` parked_with, `src/worldgen/region.calx` RegionChunk.saved, `src/worldgen/scheduler.calx` goes_on_below_zero, `src/test/cal_3243.calx`). Native keeps the Retrogen record below its target status, uses the record's past_features / past_spawn on re-admission, and keeps Upgrade and the generated state. The native test target is SPAWN, not FULL.

Ported existing Java's conservative saved-prefix resume owner:
* Pre-terrain below-zero target SPAWN is equivalent to target FULL for past features/spawn.
* Parked modern TERRAIN or FEATURES with typed below-zero SPAWN/FULL retrogen, 24 stock Overworld sections, safe palettes, unlit/no unsupported sidecars, no entity/structure handoff: use saved terrain/quarts, marks and ticks rather than rerunning terrain. TERRAIN performs its own restricted -64..-1 decoration once; FEATURES doesn't replay. FULL dependencies are read-only.
* Bypass ordinary fresh spawn guard because target implies past spawn. Require exact stock generator/settings owner; preserve UpgradeData, blending, other saved metadata. Clear retrogen only on publication of completed FULL. Retain existing compare-before-write and withdrawn demand checks.
* Tighten noncenter parked retrogen handling: no fallback to fresh generation.

Regression (actual JDK21, asset files from the pinned stock generator, assertions enabled, physical Anvil):
* InterruptedBelowZeroRetrogenTest: 225 required inputs. TERRAIN resume performed one feature pass, changed 1,588 below-zero blocks, kept all 81,920 y>=0 states and a below-zero saved golden-block marker. No ordinary spawn guard (test seed's random first float <0.1f), no new mobs, UpgradeData/blending kept. Physical FEATURES save contains the original retrogen, reopened in a new owner, zero own feature passes. FULL 50,146 bytes exactly equal to first path, every one of 224 FULL neighbor slot bytes identical. Supported target FULL guard checked; invalid lit/target/entity input, foreign generator and partial dependent rejected.
* UpstreamSaveGuardsTest: pass.
* StockRetrogenBiomeOverlayTest: pass, 4 physical Anvil owners, 6,144 quart comparisons.
* StructuredEmptyTerrainResumeTest: pass, 225 physical inputs, same FULL bytes 17,707, all neighboring slots unchanged.

Scope/limitations: This does not implement native global parking/renewal of arbitrary unfinished neighboring terrain or FEATURES chunks, nor partial-disk serialization by the ticket owner, late cross-column writes into live FULL imposters, saved real entities/starts handoff or retrogen targets other than SPAWN/FULL. The test constructs a physical FEATURES record from real decoration output, not a Java automatic shutdown partially parked record. Deliberately impossible dependencies refuse without a write, and no whole-source or native cross-language equivalence is claimed. No change on performance branch or any publication.

### Positive reference-only village gap before terrain

The native `scheduler.calx::retro_starts` retains a saved start
under its ID, keeping the old structure set occupied, and only
adds an absent fresh start whose entire piece extent is below
zero and whose set was not occupied. The guarded Java positive
source now requires the actual current structure engine's
start maps to match every physical slot in the native 17×17
reference window; all 288 surrounding slots must already be
FULL. The center's exact fresh/saved structure metadata must
match and contain no own start, only one village-plains
reference family, with actual positive density inputs. Thus
this cut introduces no missing fresh start or new ownership.

The existing village pieces are actual immutable jigsaw
pieces, all above zero, and **none may intersect the center's
writable X/Z area**. Native `placing.calx::place_immutable_in_area`
skips every such piece; its `after_place` hook only handles
pyramids and mansions, not this village. This is not a blanket
permission to skip a structure placement above zero (native
entity addition itself is not restricted to below zero).
The center uses the real stock beardifier in its blended
retrogen terrain; it does not substitute zero density or
invent a structure. The next rank feature step uses the
existing below-zero write fence and strict imposter refusal;
it cannot write any neighboring slot or publish generated
entities, block entities or POIs. The ordinary physical
terrain/biome guard and past-SPAWN requirement remain.
The FULL receipt rechecks all physical source bytes before
writing, preserves the old starts/references and unrelated
saved fields, and refuses a starts-loader rewrite.

`StructuredGapRetrogenResumeTest` uses an actual stock
seed-42 fixed-plains village gap at (6,7): three rigid
density inputs and 77 genuine referenced jigsaw pieces, with
no intersecting center piece. Both the authored old **plains**
quart source and separate authored old **the_void** quart
source (current generator remains fixed plains) complete
through the real positive owner. The old terrain is authored;
the physical start/refs and active beardifier are the genuine
stock engine's. Their independent ordinary no-structure
old-terrain controls give the same blocks/light; the distant
village's density is above the regenerated old cut, and its
exact structural fields are retained. Plains changes 1,940
below-zero cells (50,001-byte FULL body / 46,248-byte packet);
void changes 860 (45,502 / 42,119 bytes). Both preserve all
81,920 y>=0 blocks and 288 neighboring physical FULL slots
byte-for-byte, with exact cold reopens and one center-only
feature pass. Six refusal controls cover withdrawn/foreign
generation, absent outer slot, mismatched center reference,
changed outer proof, and the actual reference-only center
(4,8) whose village piece intersects the writable area.
The latter never acquires the gap continuation. This is a
focused old-source family, not general positive retrogen,
new wholly-below-zero start placement, arbitrary custom
metadata or live performance evidence.

#### The same positive village gap already parked at TERRAIN

The native `make_terrain` branch reads the saved TERRAIN
body (not a new terrain job). The same exact positive
reference-window/no-placement proof therefore admits a marked
past-SPAWN TERRAIN source with both biome grids, complete
saved block columns, the canonical old range and valid
world-generation heightmaps. The stock cohort restores that
body instead of invoking the positive beardifier/terrain job
again; only the one center below-zero feature pass remains.
The strict FULL-halo imposter fence and entity/POI refusal
remain the same. The completed body uses the saved-prefix
merge, i.e. restores stored ticks/marks and biome containers
rather than treating it as a fresh old-range reconstruction.

The standalone village gap suite now also checks this
physical TERRAIN prefix with an authored gold block below
zero, distinct retained quart and upscaled biome cells, both
scheduled tick kinds and an inert post-processing mark. The
actual feature-only result matches the independent ordinary
saved-prefix owner and its cold packet exactly: 50,662 FULL
NBT bytes / 46,762 packet bytes; 1,536 quart cells, 98,304
upscaled biome cells, and all 81,920 y>=0 block cells retained.
The below-zero gold marker, two zero-delay saved ticks and
post mark survive, with 288 physical FULL neighbors unchanged
and only one center feature step. Missing WG heightmaps fail
the new source predicate. This does not enable a village
piece intersecting the center, ordinary non-upgrading feature
execution, new positive entities or new structure placement.

### Explicit empty retained starts, even where the fresh engine predicts a structure

Native `scheduler.calx::read_saved_starts` stores an explicitly
empty saved start list. For a physical FULL neighbor,
`in_fresh_order(fresh, saved=[])` remains empty regardless of
the fresh prediction. For the upgrading center,
`retro_starts(fresh, saved=[])` introduces only a nonempty
fresh start whose **entire** piece extent is within -64..-1.
An above-zero start or a start crossing y=0 must not be
introduced merely because the current stock engine predicts it.

The canonical past-SPAWN preterrain EMPTY/NOISE_BIOMES source
now goes through the actual structured zero-retrogen storage
owner rather than its generic fallback. The generic resume
entry cannot bypass that proof for a structure-enabled
canonical old source. The prior zero-fresh influence receipt
remains; when fresh influence is positive, an additional
source cut requires every one of the 289 physical current
slots to have the two **explicitly present, empty** starts and
References maps and all surrounding slots to be FULL. The
actual fresh center starts are inspected with the native
whole-extent predicate. If any fresh start would be added
below zero, the owner refuses. Otherwise the real
`StructureStarts` reference index receives a disposable view
of these exactly empty saved start slots, and the real
`StructureReferences`/beardifier construction proves its
effective influence empty. No generated structure replaces
the old structure data, and no additional ticket or chunk
generation is acquired. The demanded below-zero terrain
completion, strict FULL-imposter fence and the existing
whole-receipt compare-before-write remain in force.

`EmptyRetrogenStartWindowTest` uses the actual seed-42
fixed-plains stock engine and physical complete old sources.
The predicted above-zero village start at (9,11) is omitted
(54,375 FULL bytes / 50,370 packet bytes). The predicted
trial-chamber start at (17,7) has 313 pieces extending from
Y=-45 to +13 and is also omitted (50,099 / 46,256 bytes).
Both physical results match the independent ordinary
no-structure old-source owner and exact cold packets, keep
their explicitly saved empty structure metadata and leave
288 surrounding FULL slots byte-identical. Each performs
only the existing center feature step. The actual
mineshaft start at (0,-17) has 129 pieces entirely within
Y=-33..-15; that source refuses, without publishing or
discarding it, because native would add a new start. Direct
generic resume, an ambiguous missing explicit start map,
and a changed outer physical receipt also refuse. New
below-zero start placement, positive sidecar handoffs and any
custom generation are still outside.

### The canonical old village gap under a different current seed

The positive reference-only village gap can also use the
exact immutable stock jigsaw **saved loader** proof from
`JAVA-RETROGEN-LIT-RESUME.md`, even when the current fresh
engine predicts different starts. It remains a complete
physical 17×17 source receipt. The current generator's
terrain/biome owner is not replaced by the old seed; its
private start graph is the actual retained old graph, so
preterrain uses the real saved-structure beardifier with
the current seed and old blending. The actual retained
village must still have no own center start, all pieces
above zero and no piece intersecting the center X/Z area.
The single below-zero feature pass retains the strict
FULL-imposter/sidecar/POI refusal.

Native `retro_starts` would add a wholly-below-zero fresh
start to an empty old center before terrain. The positive
preterrain path now refuses exactly that situation even
when the old village loader proof is valid. Native saved
TERRAIN, on the other hand, retains its already-resolved
start list in fresh order; it must neither insert today’s
fresh start nor rerun terrain. The same proof therefore
admits an already-saved TERRAIN source, including one
whose current fresh prediction would have required adding
a start had it still been preterrain.

`RetainedSavedJigsawGapTest` uses the actual old seed-42
canonical saved village owner at (9,11), reference-only
gap (6,7), current seed 43. The old plains source and
actual retained density proof differ from the current fresh
prediction. The three physical/cold comparisons against
the independent current-seed ordinary old-terrain owner
give:
* preterrain seed 43: 50,090 FULL / 46,256 packet bytes,
  2,224 below-zero changed cells;
* saved TERRAIN seed 43: 50,796 / 46,773 bytes, 1,505
  below-zero feature changes;
* saved TERRAIN seed 194: 50,742 / 46,766 bytes, 1,794
  below-zero feature changes.

Both saved-TERRAIN routes preserve 1,536 stored quart
cells, 98,304 existing upscaled biome cells, a gold
terrain marker, two scheduled ticks and a saved post mark.
All three preserve 81,920 above-zero cells, exact old
structure fields and 288 surrounding physical FULL slots.
Actual current seed 194 predicts a wholly-below-zero
mineshaft at this same center: the preterrain input
refuses rather than erasing its native new-start
obligation, while the already-resolved TERRAIN source
retains its old starts and performs only the feature step.
An unbound saved loader and actual loaded village
intersecting center (4,8) refuse without publication.
This remains a no-placement gap, not general native
positive old-world structure or fresh below-zero placement.
