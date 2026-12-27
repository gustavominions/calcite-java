# CAL-3243: saved lit retrogen

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/server/chunk_jobs.calx` treats a lit-only saved retrogen as upgrading.
`lit_as_saved` suppresses initial mobs for upgrading chunks; a FULL
LevelChunk has no retrogen. Valid saved light need not spread again;
the worldgen-only heightmaps fall away on becoming FULL.

The guarded ordinary stock noise Overworld owner admits the current
fully-authored lit LIGHT→SPAWN/FULL or SPAWN→FULL records. Its exact
stock generator/settings must match. It checks typed saved marker,
terrain and biome palettes, 24 interior sections, dimensions, final
heightmaps, light arrays, ticks, and ordinary supported post-processing.
It rejects entities/structure handoff, noise-only palettes, unlit input,
already-reached target, custom data packs/registries, foreign generator
and unsupported stages. It promotes by the existing physical CAS
save/POI/rescue owner, preserves final light, terrain/biomes, delays,
metadata and old living-world timestamps, and removes retrogen and
worldgen-only heightmaps. No generation or original-mob step is run.

`tools/reference/reproduce-lit-retrogen-spawn.sh` compiles actual
native `lit_as_saved` with minimal mock saved bodies: 16 direct
boolean rows, SHA-256
`ce79fa71515931658b3edca754eb4a1eec42bed657c6f9cda9bdece67eec8212`.
The prior native #1821 stage/target fixture independently distinguishes
LIGHT and SPAWN. This is not a whole native-server replay.

Extended `InterruptedBelowZeroRetrogenTest` establishes terrain and
FEATURES/INITIALIZE_LIGHT baselines and then physically authors each
lit prefix using the actual lit center, two nonzero delays/priorities
and persisted LastUpdate/InhabitedTime. Three real independent owner
promotions and three physical cold reopens match 50,270 FULL bytes and
46,260 packet bytes, exact both delayed tick rows and all 224 original
FULL neighbors. The cancelled ticket and foreign-generator cases leave
the original physical marker/body byte-for-byte unchanged.

## Marker-free old LIGHT target

Native `parked_with` keeps the below-zero marker only while its target
status is ahead of the saved stage. On reaching LIGHT the marker is gone.
Native `chunk_jobs.calx:lit_as_saved` then no longer has the upgrading
exception to `mobs && unspawned && !upgrading`. The ordinary stock mob
step must be known empty before Java promotes that marker-free body.

The real stock border/readForTicket owner now admits this narrowly
validated already-lit ordinary Overworld source, with matching unkeyed
structure-disabled generator settings and the existing exact empty
original-mob seed proof. The source has the canonical old 0..255 blend
range, sides-only UpgradeData (or none), current data version, all 24
complete final block/biome sections, valid saved light including any
boundary sections, typed heightmaps (four live maps and any retained
`_WG` maps), no unsupported marks/tick rows, entities or structures. No
terrain, decoration, lighting or mob-generation job is run; the stored
light and delayed queues are carried unchanged and the obsolete WG maps
are removed at FULL. This does not admit arbitrary historical upgrade
indices, legacy providers, custom settings or positive original mobs.

The physical fixture builds a marker-free LIGHT source from the actual
empty-seed completed below-zero terrain, with two delayed ticks and
retained old metadata. Four-map and six-map saved stages independently
cold-promote to identical 50,165-byte FULL NBT and 46,256-byte chunk
packets. Cold reopen and repeated actual level34 withdrawal/rehold then
level33 admission preserve those same bytes and queues. A canceled or
foreign owner, six malformed light/metadata/entity/quart cases and a
positive original-mob seed do not publish a replacement. All previously
marked and unlit retrogen paths retain their independent regressions.

## CAL-3243: positive stock structure influence after light

Native `server/chunk_jobs.calx::lit_as_saved` leaves the saved
terrain/rest alone; for an upgrading body, it sets no initial-mob
step (`mobs and unspawned and not upgrading`). A current stock
Overworld LIGHT or SPAWN below-zero source that has already reached
its lit stage can therefore retain real positive structure data
without placing a structure again.

The demanded FULL storage owner now admits only the typed
past-SPAWN lit source (LIGHT targeting SPAWN/FULL, SPAWN targeting
FULL), exact existing stock settings/registry/generator, no saved
block entities or mobs, and a canonical physical body. Its actual
stock structure engine must prove nonzero density adaptation and
exact saved center starts/references. In the native 8-chunk radius,
each of the 289 physical current slots must be present, the 288
neighbors must already be FULL, the structure envelope must be
canonical, and each physical start map must equal the actual
stock engine's starts at that slot. The center's references
are compared to the exact engine result; the other slots'
references are retained, not recomputed or used as authority.
This verifies the physical source of the center's immutable
influence, not a newly generated terrain claim. No terrain,
feature, light or mob step is invoked, and no new tickets are
acquired. The saved starts loader may not rewrite that source
during promotion. The existing compare-before-write and
withdrawn FULL demand guard still apply.

`StructuredLitRetrogenResumeTest` uses actual seed-42 fixed
plains structure generation: a village start/ref and positive
stock density adaptation at (9,11), real terrain and lighting
from the stock owner, then an authored already-settled old save.
The 288 neighbor FULL Anvil slots contain actual matching stock
starts and references, with benign authored terrain. Three
physical LIGHT→SPAWN/FULL and SPAWN→FULL promotions retain exactly
70,311 FULL NBT bytes and 25,732 packet bytes, including old
terrain, light, structure fields and unrelated retained tags.
The cold reloads and every one of the 288 neighboring slot bytes
match. Eight controls refuse or leave the source unchanged:
unlit, saved mob, reached target, withdrawn demand, wrong
generator, missing outer slot, altered outer start and wrong
center reference. This does not admit noncanonical historical
start geometry, positive unlit/preterrain structure placement,
pending block entities, custom providers or a new border-only
holder. No native executable or live performance claim.

### Positive already-decorated light-only continuation

The exact same structure/start receipt now admits a still
upgrading, physically complete FEATURES or INITIALIZE_LIGHT
center with a SPAWN/FULL target, all six saved heightmaps and
both stored biome grids. The native saved-decorated stage has
no remaining feature/structure-generation work. The private
continuation restores the nine already-saved block and biome
columns, using the complete center quart grid and existing
upscaled biomes. Ordinary physical FULL neighbors need not
invent a generation-only quart grid; all nine columns must
have complete stock block/biome containers and no admitted
entity work. The cohort has no feature or late-structure
callback and does not reach the terrain generator. It calls
the actual stock neighborhood lighting owner, then merges only
light/status and removes the two generation-only heightmaps,
retrogen marker and center quart containers. The exact physical
block/biome palettes, final heightmaps, ticks, post-processing,
starts/references and unrelated saved fields are retained.
Before publication the same FULL owner rechecks all physical
source bytes, respects a withdrawn request, and refuses any
canonical starts rewrite. No new tickets or neighbor writes.

The extended `StructuredLitRetrogenResumeTest` uses the nine
real stock terrain bodies from the independently lit village
fixture above, with no generation-only quarts in the 8 FULL
neighbors. FEATURES→SPAWN and INITIALIZE_LIGHT→FULL each restore
only nine retained lighting columns. Both yield the same
70,311-byte FULL body and 25,732-byte packet as independent
fresh-neighborhood lighting, with exact cold reopens and all
288 surrounding FULL slots unchanged. The unperformed terrain
stage, positive mob row, withdrawn continuation, changed
outer source and non-FULL neighbor are rejected. Positive
unlit terrain that still requires actual feature/structure
placement, earlier-target initial mobs and new border-only
holder behavior remain outside.

### Positive marker-free reached legacy targets

Native `updateRetroGenStatus` removes the below-zero marker
when its target is reached. The old body may retain a positive
stock structure receipt, but native `lit_as_saved` no longer
treats it as upgrading: the ordinary original-mob step is
still due. The Java positive route now also accepts the
canonical already-decorated old range (FEATURES or
INITIALIZE_LIGHT) and already-lit LIGHT reached targets
without a marker, **only** with the actual stock empty
initial-mob seed proof. Both the demanded storage owner
and its generator check that proof. A positive original-mob
draw refuses before any new generation, not as if the source
were still past-SPAWN. The same immutable center starts/refs
and 17×17 native start-window proof, retained physical
lighting or nine-column light-only continuation, canonical
starts check and compare-before-write are unchanged.
Ordinary fresh decoration, terrain/structure placement, and
additional ticket ownership remain outside.

The updated physical test uses the same actual adapted
seed-42 village (9,11), whose ordinary spawn step proves
empty. Three new reached-target routes (LIGHT, FEATURES,
INITIALIZE_LIGHT) each retain exactly 70,311 FULL NBT and
25,732 packet bytes against the independent saved/light
reference, with identical cold reload and every one of
288 physical FULL neighbors unchanged. At the same actual
village's adapted position (4,7) the original-mob draw is
positive: both valid marker-free LIGHT and FEATURES old
source shapes are physically refused without mutation.
Removing the exact old blending range also rejects both
shape families. The three marked lit and two marked
decorated source controls still pass unchanged; these are
not claims of original-mob or general positive structure
generation parity.

### Saved native structure reference counters

Native `pieces.calx::load_start` and `Start.tag` retain the
start's i32 `references` field; the scheduler increments it
for recorded references. The geometry and beardifier in
`references.calx` use the start ID, position, pieces and
computed reference maps, not this counter. A physically
loaded old structure that has already been referenced is
not a newly generated zero-counter start.

The Java stock structure-start model now carries this
counter, defaulting to zero for fresh starts, and retains it
when replacing a saved piece. The bounded positive retrogen
proof uses a disposable actual start-index view for the
entire 17×17 physical source window. Each saved start must
still match every fresh serialized field and every piece
exactly after restoring **only** its valid nonnegative
i32 reference counter. The real structure-reference engine
recomputes its center references and density inputs from
this view; both remain equal to the verified fresh geometry,
and the resulting center tag must equal the precise saved
metadata, counters included. Unknown type/negative counters,
changed geometry and all other mismatches still refuse.
This does not implement arbitrary older piece decoding or
new structure placement.

The actual seed-42 village start at (9,11), with an authored
saved reference counter 7, now exercises four additional
physical and cold positive routes: marked and marker-free
LIGHT, marked and marker-free already-decorated light.
Each preserves 70,311 NBT and 25,732 packet bytes against
the saved-count reference; all 288 FULL neighbors remain
byte-equal. A LongTag counter, negative counter, and changed
piece box individually refuse without a physical write.
The independent positive village-gap preterrain plains/void
and parked-TERRAIN fixtures also retain an actual neighboring
village start with counter 1 or 7 (respectively), preserving
every surrounding saved byte through their center-only
feature work. No additional tickets, structure placement,
terrain rewrite or entity handoff are enabled.

### Retained canonical stock immutable jigsaws, not a fresh-seed prediction

Native `scheduler.calx::read_saved_starts`, the worker's
reloaded starts and `in_fresh_order` retain the saved
geometry of an already-decorated or already-lit chunk.
A different current generator seed does not itself replace
those pieces or insert a new start. The strict fresh-geometry
proof above remains the first route and is still required
for preterrain or TERRAIN feature work.

For an already-decorated or already-lit positive stock
source only, the actual bound saved-template loader can now
prove a different old structure shape. Every positive
physical start in the native 17×17 window must be a
canonical known stock immutable jigsaw: the actual
`SavedTemplateStarts` and `SavedTemplateGeometry` loader must
return the exact saved tags and reconstructed piece boxes,
the actual stock template sizes and named processor lists
must exist, and named feature-pool point boxes must have a
known verified stock placed-feature ID. Generated template
overrides and custom pack resources are refused. The one
new inline processor form is exactly the native empty
processor holder (native `jigsaw.calx::processors_key`
returns no processor for this); nonempty inline processors,
inline features and unresolved/corner-constrained elements
are still outside. Non-jigsaw positive saved starts outside
the strict fresh proof do not gain admission.

The bounded disposable start index retains those actual
loaded starts in native fresh-match order followed by the
remaining saved order, inserting **no** unsaved fresh starts.
The actual `StructureReferences`/beardifier owner then
proves the center's exact positive saved refs and complete
geometry. All 289 current physical slots and all raw start
counters are retained; unknown center references or a
different loader result refuse. The existing reached-target
empty original-mob seed proof, physical compare-before-write,
light-only continuation, and canonical-source preservation
are unchanged. No terrain, feature, structure placement,
mob generation or extra ticket is acquired.

`RetainedSavedJigsawRetrogenTest` creates real seed-42
adapted stock terrain and actual immutable stock starts,
then uses the supported saved loader to author their
canonical stored shape and a settled old body. Under a
different **current** seed 43, the native retained physical
start view proves both:
* Trial chamber (17,7), 313 actual template pieces:
  194,211 FULL NBT bytes / 15,472 packet bytes.
* Plains village (9,11), 77 actual pieces (67 legacy
  templates and 10 named stock feature point elements):
  70,283 / 25,732 bytes.

Each passes marked LIGHT, marked INITIALIZE_LIGHT and the
two marker-free reached equivalents (the actual current
spawn draw proves empty), against the independent old
lighting result with exact cold reloads and all 288
surrounding physical FULL slots unchanged. Unbound saved
loader, changed piece box, unknown named processor, nonempty
inline processor, wrong saved ref and generated template
override all refuse without publication; unknown named
feature also refuses in the village case. A changed
current seed with a positive ordinary initial-mob draw
refuses both marker-free light and decorated old shapes.
The saved-template layer precedence and fresh-start tests
also pass. This is the retained immutable stock saved-jigsaw
family, not general historical/custom/NBT structure decoding
or renewed positive structure placement.
