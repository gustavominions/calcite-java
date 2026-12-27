# standalone stock generator check (CAL-2493 / #1742)

Port of native Calcite `render/generate.calx` (`checked`, `each_way`,
`changed`), `render/compare.calx` (`difference`) and
`render/generator.calx` (`unnamed`) from
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`. This is the detached stock
generator portion. No plugin runner, server login, GPU, live ticket or
saved-neighbor or live scheduler is introduced or tested.

    --check-generator vanilla --assets DIR --seed 42 \
        --area -736,448,-721,479 --dimension overworld --workers 1,2

As in native, the defaults are worker counts 1,4,8 and the area's
512-by-512 block center around zero, seed zero and Overworld. Up to eight
counts of 1–256 are allowed. Each count runs the same requested centers
from north/west to south/east (z then x) and a final run uses the last count
with reversed request order. The area is bounded to 262,144 chunks before
opening assets. Actual jobs use the ordinary fresh-stock generator cohorts,
then settle lighting and write private physical Anvil files. Actual
requested workers are used, up to the number of chunks; they own
independent mutable stock generator and template decoder state. Verified
read-only data are shared. Worker completions are serialized to the
private region owner, not raced on a region header. This does not claim
equivalence to native's live ChunkJobs scheduler or Java's live admission
paths. All scratch files are retired on return or failure.

Comparison starts at the same first requested region/slot order as native,
not completion order. It compares:

* actual logical block states (bottom first, north/west first), ignoring
  physical block palette order/bit packing;
* actual stored, upscaled per-block biomes (all 4096 values per section
  in Java's modern format); the older quart-sized noise palette is
  preserved as separate strict metadata;
* the remaining section/root NBT, including heightmaps, light, structures,
  ordered post-processing, ticks, block entities, unknown fields and
  status, ignoring compound key order and logical list encodings only;
* the ordered generated entity sidecar values, ignoring only generated
  UUIDs and UUIDs of passengers recursively, as in native. An unrelated
  owner UUID or field/list order is not discarded;
* generated POI sections as an additional Java-side check. Native's
  standalone render comparator does not cover POI sidecars, so this is
  not a native POI parity claim.

A missing or malformed scratch chunk is an error, not an equal result.
A discrepancy reports the first chunk, run widths/order, first absolute
block/biome position and values, or sorted differing NBT parts. The
checker stops after the first differing run. Invalid options and failed
generation exit nonzero.

## Verification

The authored physical Anvil regression covers first-region scan order
rather than request order across a region boundary and refuses a missing
saved chunk. It checks equal physically reordered palettes/section order
and compound keys, first block before any biome mismatch, first biome
position, light and sorted NBT field differences, ordered block entity
lists, passenger UUID stripping and preservation of owner UUID values
and ordered entity lists. No change to generation maths or performance
claim.

The seven authored NBT files can also be exported by
`StockGeneratorCheckerTest` using `CALCITE_CHECK_GENERATOR_FIXTURE_OUT`.
The checked-in `java/tools/native-witnesses/generator_compare_witness.calx`
calls the actual native `render.compare.difference` on them. Place
that witness under `src/rig/generator_compare_witness.calx` in a scratch
native source checkout of the above revision, build with released Calx
`ff3db0faa`, then invoke it with `--folder` pointing to the fixture
directory. The five native outcomes were:

    base/layout=equal
    base/block=block:5,-61,6:minecraft:dirt:minecraft:stone
    base/biome=biome:0,-64,0:minecraft:plains:minecraft:desert
    base/parts=parts:LastUpdate,sections,structures
    ordered-a/ordered-b=parts:block_entities

The Java implementation agrees on all five; CLI diagnostics use absolute
coordinates rather than the native difference helper's local coordinates.

The optional actual stock test supplies the five existing verified stock
export environment variables and runs two adjacent normal stock shipwreck
centers (-46,28) and (-46,29), seed 42, with widths 1,2 and reverse 2.
`CALCITE_TEST_NATIVE_STRUCTURE_SCENE_WITNESS` supplies the same previously
sealed independent native `Generator.full` raw receipts (tested file
hashes are pinned in the test). The witness inspects each actual physical
Java FULL save before its private deletion, comparing every raw block ID,
all upscaled biome IDs, all four final heightmaps, ordered post-processing,
block/fluid ticks, complete structure metadata and ordered block entity
and entity tags to the independently generated native output. Native
light/POI are outside the unlit native receipt; those saved values are
checked exactly across Java checker runs instead.

Actual result on published Java-port `11b15788` (exact source tree
`39fa80b50380a6a3d4ab27ffc07c244b88d78dd7` plus this checker): all
three actual worker runs agree, with peak active jobs 1, 2, 2. All six
physical FULL saves were observed with settled light and then removed.
All 6/6 native source comparisons match: 589,824/589,824 block cells,
589,824/589,824 upscaled biome cells, 6,144/6,144 heightmap cells, and all
ordered post/ticks, starts and complete ordered block entity/entity
metadata. Java-to-Java comparison of the physical saved full NBT and
ordered sidecars including Java POIs matches across all runs. The native
helper's five-line diagnostic transcript SHA-256 is
`a60962b3e69a35b3c6ad52571288536679133ea15026a06b4e6cc21e44577511`.

### Shared detached requests

Native `render/generate.calx:each_way` submits all requested centers to the
shared generator rather than rebuilding independent dependencies for each.
The stock Java checker now shares a bounded adjacent pair on a worker
for the stock normal settings and up to eight workers, whenever the batch
still supplies enough jobs for every requested worker.
Its single rank-ordered dependency closure is the union of both centers'
required passes. Feature passes may share that union only with no stock
structure influence and while observational:
a block/marker, tick, entity or block-entity write attempt refuses the
shared mutable owner before publishing anything. This matters because an
added later pass might otherwise change another center's halo.

The complete immutable pre-decoration terrain of a refused write or known
positive structure owner is retained as a single-use receipt. Instead of regenerating it, two ordinary
independent feature owners construct their own mutable chunks from those
same bases, with independent resolvers, placement state, seeds and
original rank cuts. All shared mutable bodies/marks/feature caches are
discarded. Each independent owner must consume its entire admitted base
map with zero new terrain jobs. For known positive stock structures, the
terrain stage records the exact seed, noise, level and source owner, every
position's starts/reference metadata and its ordered density adjustment
inputs (rigid boxes and junctions) from the same structure references that
generate its base. This owner never begins the shared feature union;
each independent fork must reproduce that exact proof before consuming
the base. Unknown operations, an incomplete or changed proof, and
unsupported structure placement still use the former fully independent
generator. Shared jobs only return the two independently finished storage
documents; no mutable terrain/receipt leaves the job and no live ticket
has access to this path.

`SharedGeneratorCheckTest` requests two adjacent ordinary stock End gap
centers with widths 1/2/reversed-2. The serial worker admits one real shared
job: 450 independent terrain steps / 188 passes become 270 terrain steps /
118 observational passes. Each parallel run still uses both workers. All
six physically saved FULL NBT bodies (23,880 bytes) match byte for byte
for their positions, sidecars agree, and scratch folders retire. A known
nonadjacent pair refuses the lease. An actual End feature-write attempt
refuses the observational union; its immutable-bases fork cannot be
consumed twice.

The separate positive End spike pair (2,0)/(3,0) then runs through the
real checker using the shared-terrain, independent-features path. It
generates 225 immutable terrain bases instead of 450 independent jobs
and performs each original writable feature cut, rather than merging
their potentially interfering writes. Across widths 1/2/reversed-2,
six FULL NBT bodies (167,019 bytes) match exactly, including the
existing spike features, and one actual generated End crystal sidecar
row per run matches under native `render.generator.unnamed` (only its
generated UUID is ignored). This does not add any new entity-generation
admission. The two parallel workers still run their independent controls.
The slice is not native general mutable scheduler parity, arbitrary
shared feature writes, live pregen admission or an elapsed speed benchmark.

The known stock shipwreck scene now exercises the structure-positive path
in `StockGeneratorCheckerTest`: 270 once-generated immutable terrain bases
and 450 exact independently regenerated structure receipts, with 368,832
physical FULL NBT bytes matching across 1/2/reversed-2.

`SharedStructuredTerrainTest` uses the actual seed 42 normal-stock Nether
fossil at chunk (-12,0) and its east peer. This is a real beard-thin rigid
box at [-192,55,-1 .. -191,58,1], not a dummy structure flag: the center's
4,056 nonzero density samples change 781 terrain blocks versus the no-
structures control. The shared base matches the ordinary structure-aware
base at all 65,536 cells. The checker serial run generates 270 bases, four
with adaptation, and both independent feature owners revalidate all 450
actual terrain receipts. All six FULL physical NBT bodies (303,621 bytes),
three real fossil start records and native-unnamed sidecars match the
parallel/reversed independent controls. Wrong seed, source, position,
reference or changed ordered density inputs fail the same proof check.
This does not port a new structure type, arbitrary custom/provider terrain
or native shared mutable structure placement.

### Compact four-center checker closure

Native `worldgen/generator.calx:rank_of` has the same nine-color
ordering; `worldgen/scheduler.calx` states that a decoration depends
on the 3×3 terrain and lower-ranked decorations within two, and
finishing depends on the surrounding nine decorated chunks.
Transitive closure over that fixed lower-rank predecessor relation
distributes over union: the closure of four requested centers is
the union of their four independent closures, with rank order
unchanged by request permutation. Native `render/generate.calx:each_way`
requests each ordered batch (up to 1024) and checks alternate
worker widths and reversed order.

The actual private Java checker can now hand a bounded compact
2×2 of four **already requested, consecutive** centers to the
same read-only union owner. No new requested position, larger
live radius, mutation of shared terrain or additional ticket
is admitted. A noncompact/duplicate group is not admitted.
The batch still supplies at least the requested worker width.
Existing adjacent pairs and independent fallback remain.

Any actual feature write throws before changing the shared base;
all four normal mutable owners then independently redo their
feature cuts against the proven immutable terrain. For positive
stock structures, each immutable base carries its exact
starts/references/beardifier receipt, and each independent
mutable fork recomputes it with the actual stock owner before
using the base. No structure placement is shared. The checker
retains separate counters for four-center observational squares
and terrain-only squares (pairs retain their existing counters).

`SharedSquareGeneratorCheckTest` compares each checker result
to four explicit independent sequential stock owners, and to
actual width-2 and reversed-width-2 comparison runs; reads
physical NBT and decoded packet bytes, checks native unnamed
entity sidecars, and the checker also compares POIs. The runs
give the following exact results:

* No-write End square: 900 terrain / 376 feature passes vs
  270 terrain / 118 rank passes; 12 exact checker FULL bodies
  (47,760 bytes) and packets (12,492 bytes), no entity rows.
* Positive End feature square: 900 / 376 vs 225 / 94;
  four independent normal mutable cuts, 12 exact FULL bodies
  (327,843 bytes) and packets (289,398 bytes), two native
  unnamed End-crystal rows per run.
* Stock seed-42 Nether fossil square: 900 / 376 vs 270 / 118;
  270 real structure proofs, four density-adapted immutable
  bases and 900 independently recomputed receipts, 12 exact
  FULL bodies (579,153 bytes) and packets (504,141 bytes).
  Actual fossil starts survive in the physical saves.

These are work counts for the detached checker, not a native
executable timing, TPS or live generation performance proof.
An attempted four-worker comparison with a bounded 800 MB heap
exposed the prior repeated worker-local archive reads; the
above passing proof uses explicit independent sequential and
two-worker controls. The separate immutable-archive owner
follow-up addresses this memory issue rather than hiding it.

### One verified archive/catalog, private worker decoder ownership

The four-worker positive-cut failure above was in repeated
`VerifiedVanillaBundle.open` during worker-local template setup,
not in the square closure. The detached checker now opens one
authenticated archive for the whole check, passes the same
immutable nested server bytes to structure-set, pool and raw
template/processor loaders, and retains only their local parsed
data. The private Factory no longer retains the bundle pathname.
For the actual workers, the raw compressed template bytes are a
private immutable catalog; processor JSON maps/lists are recursively
immutable and preserve iteration order. The workers fork four
private mutable on-demand decoded-template maps; they do not
share template decoder objects or mutate the catalog.

This removes the previous worker-time archive verification and
template extraction work. For the three actual runs with widths
1, 4 and reversed 4, there are nine actual worker owners: the
old source called outer-bundle verification once for structure
assets, once for jigsaw pools and once per template owner (11
opens), and parsed the template archive nine times. The new
Factory authenticates the outer archive once, builds the raw
catalog once, and forks zero-decoded private owners. There is
no global/cross-check/live cache or changed hash authentication.

`SharedSquareGeneratorCheckTest` verifies that four independent
workers see the same catalog but have separate empty decoder
maps; concurrent decoding of the real fossil_1 template yields
separate equal template objects, decoding fossil_2 in one worker
does not populate the others, and attempts to mutate both the
processor map and its nested list fail. All three above scenarios
now also pass with 1, 4 and reversed 4 workers under the same
800 MB heap where the previous positive End case failed: 12
exact physical FULL bodies and packets per scene, same structure
proof and density-adaptation counts, native unnamed entity
sidecars and explicit sequential independent reference owners.
The four-worker controls actually have peak four and neither
pair nor square terrain reuse. This is an authenticated-input
work reduction and bounded memory proof, not an elapsed-time
or whole-server performance claim.

### Compact requested renderer cuts

The private map/slice/3D renderer uses the same bounded stock
owner as the checker. Native `render/generator.calx`'s
`Grown.open` submits the explicit `wanted` positions to
`Making.make` before opening their saved region. The Java
private renderer now also accepts a compact four-center
union of the native rank dependency graph, but its output
positions remain exactly the requested stream. It looks ahead
at most four distinct unmade positions; if they do not form a
2×2 square, the former adjacent-pair or single-center path
applies. Publication into disposable Anvil files remains in the
existing Java request order, including a reversed cut, separately
requested structure boxes and outside reference owners. Sparse
sampling never fills holes, and references remain nonrecursive.

Structure-positive and feature-positive squares use the same
independent mutable forks and exact immutable terrain/structure
receipts as the checker, not a shared mutable feature region.
The no-sharing comparison path still runs one independent
stock generator cohort per requested position. Each picture
authenticates its local pinned bundle once for structure assets,
pools and templates rather than three separate opens. The
template decoder remains owned by the single private renderer;
nothing is cached between pictures or shared with an active
server. The new receipt fields count feature-shared and
terrain-only squares separately from pairs.

The actual `SharedGeneratorRenderTest` passed eight byte-equal
encoded PNGs against independent private generation (18,564
pixels, 3,990 encoded bytes). The shaded End map requests
its two north-row and two drawing centers (one 270-terrain
read-only square); the positive End height map uses one
225-terrain independent-fork square. The seed-42 Nether fossil
scene produces exactly the four requested centers in the same
publication order, with 270 actual structure receipts, four
density-adapted bases and 900 rechecked independent receipts,
one terrain-only square. Prior positive reference/selected-box
scenes, reverse slice, public map and four widely spaced sampled
positions also preserve their exact output and request order.
These are actual private-render comparisons, not a live
server or native executable elapsed-time proof.
